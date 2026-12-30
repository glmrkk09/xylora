package com.xylora.app.data.network

import com.xylora.app.AppLog
import com.xylora.app.data.prefs.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.random.Random

data class ProxySpec(
    val raw: String,
    val type: Proxy.Type,
    val host: String,
    val port: Int,
    val user: String = "",
    val pass: String = ""
) {
    val isSocks: Boolean get() = type == Proxy.Type.SOCKS

    fun javaProxy(): Proxy = Proxy(type, InetSocketAddress(host, port))

    fun client(base: OkHttpClient): OkHttpClient {
        val b = base.newBuilder()
            .proxy(javaProxy())
            .retryOnConnectionFailure(false)
        if (user.isNotEmpty() && !isSocks) {
            val auth = Credentials.basic(user, pass)
            b.proxyAuthenticator { _: okhttp3.Route?, response: okhttp3.Response ->
                if (response.code == 407) {
                    response.request.newBuilder().header("Proxy-Authorization", auth).build()
                } else null
            }
        }
        return b.build()
    }

    companion object {
        fun parse(input: String): ProxySpec? {
            var s = input.trim().trimEnd(',').trim()
            if (s.isBlank() || s.startsWith("#")) return null
            if (!s.contains("://")) s = "http://$s"
            val uri = try {
                java.net.URI(s)
            } catch (_: Throwable) {
                return null
            }
            val scheme = (uri.scheme ?: "").lowercase()
            val type = when (scheme) {
                "http", "https" -> Proxy.Type.HTTP
                "socks5", "socks5h", "socks" -> Proxy.Type.SOCKS
                else -> return null
            }
            val host = uri.host ?: return null
            val port = uri.port.takeIf { it in 1..65535 } ?: return null
            if (host.isBlank() || !host.contains('.')) return null
            val userInfo = uri.userInfo
            val user = userInfo?.substringBefore(':')?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }.orEmpty()
            val pass = userInfo?.substringAfter(':', "")?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }.orEmpty()
            val raw = if (userInfo != null) "$scheme://$host:$port" else "$scheme://$host:$port"
            return ProxySpec(raw, type, host, port, user, pass)
        }
    }
}

private class ProxyEntry(val spec: ProxySpec) {
    var lastUsedAt: Long = 0L
    var bannedUntil: Long = 0L
    var failStreak: Int = 0
    var successes: Int = 0
    var failures: Int = 0
    var latencyMs: Long = 0L
}

data class RotationEvent(val time: Long, val message: String, val proxy: String = "")

data class ProxyStatus(
    val enabled: Boolean = false,
    val reason: String = "No proxies",
    val active: String = "",
    val total: Int = 0,
    val healthy: Int = 0,
    val banned: Int = 0,
    val bans: Int = 0,
    val lastBan: String = "",
    val lastFetch: String = "",
    val busy: Boolean = false
)

/**
 * Ban-driven IP rotator for anonymous playback. Signed-in sessions bypass it completely.
 *
 * Rotation triggers: YouTube LOGIN_REQUIRED / bot gates, HTTP 403 / 429 on YouTube or
 * googlevideo hosts, NewPipe SigninConfirmNotBotException, ExoPlayer 403 stream errors,
 * and proactive rotation after a configurable number of requests to avoid IP reputation buildup.
 * Banned proxies get exponential cooldown; fresh anonymous cookies and visitorData are
 * cleared on every switch so the new IP does not inherit a burnt session.
 */
class ProxyRotator(
    private val prefs: AppPreferences,
    private val directClient: OkHttpClient,
    private val onRotated: suspend () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val entries = ArrayList<ProxyEntry>()
    private val clients = ConcurrentHashMap<String, OkHttpClient>()
    private val recent = ArrayDeque<String>()
    private val fetching = AtomicBoolean(false)
    private val generation = AtomicInteger(0)

    @Volatile
    private var rotationJob: Job? = null

    /** Waits for the post-rotation reset (cookies/visitor/epoch) to finish. */
    suspend fun awaitRotation() {
        rotationJob?.join()
    }

    @Volatile
    private var signedInExplicit = false

    @Volatile
    var signedIn: Boolean = false
        set(value) {
            signedInExplicit = true
            field = value
            if (value) {
                synchronized(lock) { activeRaw = "" }
                generation.incrementAndGet()
            }
            emit()
        }

    @Volatile
    var autoFetchProxies: Boolean = true

    @Volatile
    var requestsPerRotation: Int = 15

    @Volatile
    private var activeRaw: String = ""

    @Volatile
    private var lastBanReason: String = ""

    @Volatile
    private var lastFetchText: String = ""

    @Volatile
    private var busy: Boolean = false

    private var totalBans: Int = 0
    private var sinceRotation: Int = 0

    private val _status = MutableStateFlow(ProxyStatus())
    val status: StateFlow<ProxyStatus> = _status

    private val _events = MutableStateFlow<List<RotationEvent>>(emptyList())
    /** Newest first, kept for this app session. */
    val events: StateFlow<List<RotationEvent>> = _events

    private fun record(message: String, proxy: String = "") {
        val clean = message.replace(Regex("""\?\S+"""), "?…").take(160)
        synchronized(lock) {
            _events.value = (listOf(RotationEvent(System.currentTimeMillis(), clean, proxy)) + _events.value).take(100)
        }
    }

    fun clearEvents() { _events.value = emptyList() }

    @Volatile
    private var initialized = false

    init {
        scope.launch {
            val current = prefs.current()
            if (!signedInExplicit) signedIn = current.signedIn
            autoFetchProxies = current.autoFetchProxies
            val saved = prefs.getRaw("proxy_pool").orEmpty()
            importProxies(saved, persist = false)
            initialized = true
            emit()
        }
    }

    fun isEnabled(): Boolean = initialized && !signedIn && synchronized(lock) { entries.isNotEmpty() }

    fun activeSpec(): ProxySpec? {
        if (!initialized || signedIn) return null
        val raw = activeRaw
        if (raw.isBlank()) return null
        return synchronized(lock) {
            val e = entries.firstOrNull { it.spec.raw == raw }
            if (e == null || e.bannedUntil > SystemClockElapsed.now()) null else e.spec
        }
    }

    fun currentClient(): OkHttpClient = activeSpec()?.let { spec ->
        clients.getOrPut(spec.raw) { spec.client(directClient) }
    } ?: directClient

    fun currentGeneration(): Int = generation.get()

    /** Sends a media request out through the IP that minted its URL, unless that proxy is banned. */
    val routedCalls: okhttp3.Call.Factory = okhttp3.Call.Factory { request ->
        clientFor(request.url.toString()).newCall(request)
    }

    fun clientFor(url: String): OkHttpClient {
        val route = StreamRoutes.of(url) ?: return currentClient()
        val spec = route.proxy ?: return directClient
        // A signed-in account never goes through a proxy.
        if (signedIn) return directClient
        return clients.getOrPut(spec.raw) { spec.client(directClient) }
    }

    /** Retry budget when a ban happens mid-request. */
    fun banRetries(): Int = if (isEnabled()) 3 else 0

    fun importProxies(text: String, persist: Boolean = true): Int {
        val parsed = text.lineSequence()
            .mapNotNull { ProxySpec.parse(it) }
            .distinctBy { it.raw }
            .toList()
        synchronized(lock) {
            val known = entries.map { it.spec.raw }.toSet()
            parsed.filter { it.raw !in known }.forEach { entries.add(ProxyEntry(it)) }
        }
        if (persist) {
            val combined = synchronized(lock) { entries.joinToString("\n") { it.spec.raw } }
            scope.launch { prefs.putRaw("proxy_pool", combined) }
        }
        if (activeRaw.isBlank() && synchronized(lock) { entries.isNotEmpty() }) selectNext(reason = "pool loaded")
        emit()
        return parsed.size
    }

    fun clearProxies() {
        synchronized(lock) {
            entries.clear()
            activeRaw = ""
            recent.clear()
        }
        clients.clear()
        record("Proxy pool cleared")
        scope.launch { prefs.putRaw("proxy_pool", "") }
        emit()
    }

    /** Discards banned/cooled-down entries from the saved list. */
    fun pruneBanned(): Int {
        val now = SystemClockElapsed.now()
        val removed = synchronized(lock) {
            val before = entries.size
            entries.removeAll { it.bannedUntil > now || it.failStreak >= 5 }
            if (activeRaw.isNotBlank() && entries.none { it.spec.raw == activeRaw }) activeRaw = ""
            before - entries.size
        }
        scope.launch {
            prefs.putRaw("proxy_pool", synchronized(lock) { entries.joinToString("\n") { it.spec.raw } })
        }
        if (activeRaw.isBlank() && synchronized(lock) { entries.isNotEmpty() }) selectNext("pruned")
        emit()
        return removed
    }

    /** Forces a different IP right now, clearing the anonymous session first. */
    fun rotateNow(reason: String = "manual rotation"): String {
        val chosen = selectNext(reason)
        emit()
        return chosen
    }

    /** Called on YouTube bot gates, 403/429, or NewPipe's SigninConfirmNotBotException. */
    fun onBan(reason: String) {
        if (!isEnabled()) {
            record("Blocked, not rotated (${if (signedIn) "signed in" else "no proxy ready"}): $reason")
            // First bot check with an empty pool: get some proxies, or rotation never starts.
            val empty = synchronized(lock) { entries.isEmpty() }
            if (initialized && !signedIn && empty && autoFetchProxies) {
                lastBanReason = reason.take(120)
                scope.launch { fetchPublicProxies() }
            }
            return
        }
        val now = SystemClockElapsed.now()
        totalBans++
        record("Blocked: $reason", activeRaw)
        lastBanReason = reason.take(120)
        synchronized(lock) {
            val current = entries.firstOrNull { it.spec.raw == activeRaw }
            if (current != null) {
                current.failures++
                current.failStreak++
                val step = min(totalBans - 1, 6)
                val cooldown = (30_000L shl step) + Random.nextLong(0, 15_000L)
                current.bannedUntil = now + min(cooldown, 30L * 60 * 1000)
                recent.addLast(current.spec.raw)
                while (recent.size > 6) recent.removeFirst()
            }
            activeRaw = ""
        }
        generation.incrementAndGet()
        selectNext("ban: $reason")
        if (autoFetchProxies && healthyCount() < 3 && !fetching.get()) {
            scope.launch { fetchPublicProxies() }
        }
        emit()
    }

    fun onTransportFailure() {
        if (!isEnabled()) return
        val now = SystemClockElapsed.now()
        synchronized(lock) {
            val current = entries.firstOrNull { it.spec.raw == activeRaw } ?: return
            current.failures++
            current.failStreak++
            if (current.failStreak >= 2) current.bannedUntil = now + 20_000L
            activeRaw = ""
        }
        generation.incrementAndGet()
        selectNext("connection failure")
        emit()
    }

    fun onSuccess(latencyMs: Long) {
        if (!isEnabled()) return
        synchronized(lock) {
            val current = entries.firstOrNull { it.spec.raw == activeRaw } ?: return
            current.successes++
            current.failStreak = 0
            current.latencyMs = if (current.latencyMs == 0L) latencyMs else (current.latencyMs * 3 + latencyMs) / 4
        }
        val count = ++sinceRotation
        if (count >= requestsPerRotation.coerceAtLeast(3)) {
            sinceRotation = 0
            selectNext("proactive rotation after $count requests")
        }
        emit()
    }

    /** Fetches public HTTP/SOCKS5 lists, checks each proxy, and keeps the fastest working ones. */
    suspend fun fetchPublicProxies(): String = withContext(Dispatchers.IO) {
        if (!fetching.compareAndSet(false, true)) return@withContext lastFetchText
        busy = true
        emit()
        val sources = listOf(
            "https://api.proxyscrape.com/v4/free-proxy-list/get?request=displayproxies&protocol=http,socks5&proxy_format=protocolipport&format=text",
            "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/http.txt",
            "https://raw.githubusercontent.com/TheSpeedX/SOCKS-List/master/socks5.txt",
            "https://raw.githubusercontent.com/monosans/proxy-list/main/proxies.txt",
            "https://raw.githubusercontent.com/ShiftyTR/Proxy-List/master/http.txt",
            "https://raw.githubusercontent.com/ShiftyTR/Proxy-List/master/socks5.txt"
        )
        val candidates = LinkedHashSet<ProxySpec>()
        sources.forEach { url ->
            runCatching {
                // Read inside use: the body is gone once the response closes.
                directClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        body.lineSequence().mapNotNull { ProxySpec.parse(it) }.forEach { candidates.add(it) }
                    }
                }
            }.onFailure {
                record("Failed: proxy list download from ${java.net.URI(url).host}")
                AppLog.error("Proxy", "List fetch failed: $url", it)
            }
            if (candidates.size >= 160) return@forEach
        }
        val gate = Semaphore(8)
        val checked = candidates.take(140).map { spec ->
            async {
                gate.withPermit {
                    val start = SystemClockElapsed.now()
                    val ok = runCatching { probe(spec) }.getOrDefault(false)
                    if (ok) spec to (SystemClockElapsed.now() - start) else null
                }
            }
        }.awaitAll().filterNotNull().sortedBy { it.second }.take(30)

        checked.forEach { (spec, latency) ->
            synchronized(lock) {
                val existing = entries.firstOrNull { it.spec.raw == spec.raw }
                if (existing == null) {
                    val e = ProxyEntry(spec)
                    e.latencyMs = latency
                    entries.add(e)
                } else {
                    existing.bannedUntil = 0L
                    existing.failStreak = 0
                    existing.latencyMs = latency
                }
            }
        }
        val saved = synchronized(lock) { entries.joinToString("\n") { it.spec.raw } }
        prefs.putRaw("proxy_pool", saved)
        lastFetchText = "${checked.size} working of ${candidates.size} tested" +
            (checked.firstOrNull()?.let { " • best ${it.second} ms" } ?: "")
        if (activeRaw.isBlank()) selectNext("fresh proxies")
        record("Proxy test: $lastFetchText")
        busy = false
        fetching.set(false)
        emit()
        lastFetchText
    }

    private fun probe(spec: ProxySpec): Boolean {
        val client = spec.client(directClient).newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("https://www.google.com/generate_204")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            .get()
            .build()
        client.newCall(req).execute().use { resp -> return resp.code in 200..299 }
    }

    fun snapshot(): ProxyStatus {
        val now = SystemClockElapsed.now()
        return synchronized(lock) {
            val healthy = entries.count { it.bannedUntil <= now && it.failStreak < 5 }
            val banned = entries.size - healthy
            ProxyStatus(
                enabled = isEnabled(),
                reason = when {
                    signedIn -> "Off while signed in"
                    entries.isEmpty() -> "No proxies in pool"
                    healthy == 0 -> "All proxies cooling down"
                    else -> "Active"
                },
                active = activeRaw,
                total = entries.size,
                healthy = healthy,
                banned = banned,
                bans = totalBans,
                lastBan = lastBanReason,
                lastFetch = lastFetchText,
                busy = busy
            )
        }
    }

    private fun healthyCount(): Int {
        val now = SystemClockElapsed.now()
        return synchronized(lock) { entries.count { it.bannedUntil <= now && it.failStreak < 5 } }
    }

    private fun selectNext(reason: String): String {
        if (signedIn) return ""
        val now = SystemClockElapsed.now()
        var chosen = ""
        synchronized(lock) {
            val eligible = entries.filter { it.bannedUntil <= now && it.failStreak < 5 }
            val pool = eligible.ifEmpty { entries.filter { it.bannedUntil <= now } }
            if (pool.isEmpty()) {
                activeRaw = ""
                return@synchronized
            }
            val scored = pool.map { e ->
                val recency = now - e.lastUsedAt
                val freshness = if (e.lastUsedAt == 0L) 40.0 else min(recency / 1000.0, 30.0)
                val latencyBonus = if (e.latencyMs > 0) 5000.0 / (e.latencyMs + 200.0) else 0.0
                val repeats = recent.count { it == e.spec.raw } * -35.0
                val score = freshness + latencyBonus + e.successes.coerceAtMost(20) * 0.6 - e.failStreak * 12.0 + repeats + Random.nextDouble(0.0, 8.0)
                e to score
            }.sortedByDescending { it.second }
            val top = scored.take(min(3, scored.size))
            val picked = (top.firstOrNull { it.first.spec.raw != activeRaw } ?: top.first()).first
            picked.lastUsedAt = now
            activeRaw = picked.spec.raw
            recent.addLast(picked.spec.raw)
            while (recent.size > 6) recent.removeFirst()
            chosen = picked.spec.raw
        }
        if (chosen.isBlank()) {
            record("No proxy available ($reason)")
            return ""
        }
        sinceRotation = 0
        generation.incrementAndGet()
        record("Switched: $reason", chosen)
        AppLog.error("Proxy", "Rotated to $chosen ($reason)")
        rotationJob = scope.launch {
            runCatching { onRotated() }
                .onSuccess { record("Done: rotation finished, session reset", chosen) }
                .onFailure { record("Failed: session reset after rotation (${it.javaClass.simpleName})", chosen) }
        }
        return chosen
    }

    private fun emit() {
        _status.value = snapshot()
    }
}

private object SystemClockElapsed {
    fun now(): Long = android.os.SystemClock.elapsedRealtime()
}
