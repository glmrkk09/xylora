package com.xylora.app.data.network

import android.content.Context
import com.xylora.app.AppLog
import com.xylora.app.data.prefs.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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

    /** Persistence form: keeps credentials, unlike [raw] (identity and display). */
    fun stored(): String {
        if (user.isEmpty()) return raw
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        return raw.replaceFirst("://", "://${enc(user)}:${enc(pass)}@")
    }

    fun javaProxy(): Proxy = Proxy(type, InetSocketAddress(host, port))

    fun client(base: OkHttpClient): OkHttpClient {
        val b = base.newBuilder()
            .proxy(javaProxy())
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS)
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
            val uri = try { java.net.URI(s) } catch (_: Throwable) { return null }
            val scheme = (uri.scheme ?: "").lowercase()
            val type = when (scheme) {
                "http", "https" -> Proxy.Type.HTTP
                "socks5", "socks5h", "socks" -> Proxy.Type.SOCKS
                else -> return null
            }
            val host = uri.host ?: return null
            val port = uri.port.takeIf { it in 1..65535 } ?: return null
            if (host.isBlank() || !host.contains('.')) return null
            val userInfo = uri.rawUserInfo?.replace("+", "%2B")
            val user = userInfo?.substringBefore(':')?.let {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull()
            }.orEmpty()
            val pass = userInfo?.substringAfter(':', "")?.let {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull()
            }.orEmpty()
            return ProxySpec("$scheme://$host:$port", type, host, port, user, pass)
        }
    }
}

private class ProxyEntry(@Volatile var spec: ProxySpec) {
    @Volatile var lastUsedAt: Long = 0L
    @Volatile var bannedUntil: Long = 0L
    @Volatile var botGated: Boolean = false
    @Volatile var failStreak: Int = 0
    @Volatile var successes: Int = 0
    @Volatile var failures: Int = 0
    @Volatile var latencyMs: Long = 0L
    @Volatile var lastResetAt: Long = 0L
}

data class RotationEvent(val time: Long, val message: String, val proxy: String = "")

data class RotationAlert(
    val title: String,
    val progress: String,
    val result: String,
    val success: Boolean = false,
    val id: Long = System.nanoTime()
)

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

class ProxyRotator(
    private val ctx: Context,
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
    private val totalBansCounter = AtomicInteger(0)
    private val sinceRotationCounter = AtomicInteger(0)

    @Volatile private var rotationJob: Job? = null
    @Volatile private var signedInExplicit = false
    @Volatile var signedIn: Boolean = false
        set(value) {
            signedInExplicit = true
            field = value
            if (value) {
                synchronized(lock) { activeRaw = "" }
                generation.incrementAndGet()
            }
            emit()
        }

    @Volatile var autoFetchProxies: Boolean = false
    @Volatile var requestsPerRotation: Int = 15
    @Volatile private var activeRaw: String = ""
    @Volatile private var lastBanReason: String = ""
    @Volatile private var lastFetchText: String = ""
    @Volatile private var busy: Boolean = false
    @Volatile private var initialized: Boolean = false

    private val _status = MutableStateFlow(ProxyStatus())
    val status: StateFlow<ProxyStatus> = _status

    private val _events = MutableStateFlow<List<RotationEvent>>(emptyList())
    val events: StateFlow<List<RotationEvent>> = _events

    /** Traffic goes direct unless YouTube recently blocked or refused it. */
    @Volatile private var engagedUntil = 0L

    private val deadInARow = AtomicInteger(0)

    private fun engaged(): Boolean = SystemClockElapsed.now() < engagedUntil

    private fun engage() { engagedUntil = SystemClockElapsed.now() + ENGAGED_MS }

    suspend fun awaitRotation() {
        rotationJob?.join()
    }

    private fun record(message: String, proxy: String = "") {
        val clean = message.replace(Regex("""\?\S+"""), "?…").take(160)
        synchronized(lock) {
            _events.value = (listOf(RotationEvent(System.currentTimeMillis(), clean, proxy)) + _events.value).take(100)
        }
    }

    fun clearEvents() { _events.value = emptyList() }

    private val _alerts = MutableSharedFlow<RotationAlert>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val alerts: SharedFlow<RotationAlert> = _alerts

    fun alert(title: String, progress: String, result: String, success: Boolean = false) {
        _alerts.tryEmit(RotationAlert(title, progress, result, success))
    }

    fun reroutes(): Boolean = isEnabled() && engaged()

    private fun gateTitle(reason: String): String =
        if (listOf("bot", "login", "signin").any { reason.contains(it, ignoreCase = true) }) "Bot check detected"
        else "Request blocked"

    private fun alertSwitch(title: String, chosen: String) {
        when {
            chosen.isNotBlank() -> alert(title, TRYING, "Switched to a new IP", true)
            autoFetchProxies -> alert(title, "Fetching new proxies to rotate IP…", "")
            else -> alert(title, TRYING, "No healthy proxy to switch to")
        }
    }

    init {
        scope.launch {
            if (prefs.getRaw("direct_default_v1").isNullOrBlank()) {
                prefs.setAutoFetchProxies(false)
                prefs.putRaw("proxy_pool", "")
                prefs.putRaw("direct_default_v1", "done")
            }
            val current = prefs.current()
            if (!signedInExplicit) signedIn = current.signedIn
            autoFetchProxies = current.autoFetchProxies
            val saved = prefs.getRaw("proxy_pool").orEmpty()
            importProxies(saved, persist = false)
            restoreBanLedger()
            initialized = true
            emit()
        }
    }

    private suspend fun restoreBanLedger() {
        val raw = prefs.getRaw("proxy_bans").orEmpty()
        if (raw.isBlank()) return
        val now = SystemClockElapsed.now()
        val wall = System.currentTimeMillis()
        val saved = raw.split('\n').mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 3) return@mapNotNull null
            val url = parts[0].trim()
            val until = parts[1].toLongOrNull() ?: return@mapNotNull null
            val bot = parts[2] == "1"
            // Saved as wall-clock time, so it survives reboots.
            val remaining = (until - wall).coerceAtMost(BOT_GATE_COOLDOWN_MS)
            if (remaining <= 0) return@mapNotNull null
            url to ((now + remaining) to bot)
        }.toMap()
        synchronized(lock) {
            entries.forEach { e ->
                saved[e.spec.raw]?.let { (until, bot) ->
                    e.bannedUntil = until
                    e.botGated = bot
                }
            }
        }
    }

    private fun persistBanLedger() {
        val now = SystemClockElapsed.now()
        val wall = System.currentTimeMillis()
        val snapshot = synchronized(lock) {
            entries.filter { it.bannedUntil > now }
                .joinToString("\n") { "${it.spec.raw}|${wall + (it.bannedUntil - now)}|${if (it.botGated) "1" else "0"}" }
        }
        scope.launch { prefs.putRaw("proxy_bans", snapshot) }
    }

    fun isEnabled(): Boolean = initialized && !signedIn && synchronized(lock) { entries.isNotEmpty() }

    fun activeSpec(): ProxySpec? {
        if (!initialized || signedIn || !engaged()) return null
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

    val routedCalls: okhttp3.Call.Factory = okhttp3.Call.Factory { request ->
        clientFor(request.url.toString()).newCall(request)
    }

    fun clientFor(url: String): OkHttpClient {
        if (signedIn) return directClient
        val route = StreamRoutes.of(url) ?: return currentClient()
        val spec = route.proxy ?: return directClient
        val now = SystemClockElapsed.now()
        val banned = synchronized(lock) {
            entries.firstOrNull { it.spec.raw == spec.raw }?.let { it.bannedUntil > now } ?: false
        }
        if (banned) {
            record("Rerouting stream URL from banned proxy", spec.raw)
            return currentClient()
        }
        return clients.getOrPut(spec.raw) { spec.client(directClient) }
    }

    fun banRetries(): Int = if (isEnabled()) 5 else 0

    fun importProxies(text: String, persist: Boolean = true): Int {
        val parsed = text.lineSequence()
            .mapNotNull { ProxySpec.parse(it) }
            .distinctBy { it.raw }
            .toList()
        synchronized(lock) {
            val known = entries.associateBy { it.spec.raw }
            parsed.forEach { spec ->
                val existing = known[spec.raw]
                if (existing == null) {
                    entries.add(ProxyEntry(spec))
                } else if (spec.user.isNotEmpty() && existing.spec != spec) {
                    existing.spec = spec
                    clients.remove(spec.raw)
                }
            }
        }
        if (persist) {
            val combined = poolText()
            scope.launch { prefs.putRaw("proxy_pool", combined) }
        }
        if (engaged() && activeRaw.isBlank() && synchronized(lock) { entries.isNotEmpty() }) selectNext(reason = "pool loaded")
        emit()
        return parsed.size
    }

    private fun poolText(): String =
        synchronized(lock) { entries.joinToString("\n") { it.spec.stored() } }

    fun clearProxies() {
        synchronized(lock) {
            entries.clear()
            activeRaw = ""
            recent.clear()
        }
        clients.clear()
        record("Proxy pool cleared")
        scope.launch {
            prefs.putRaw("proxy_pool", "")
            prefs.putRaw("proxy_bans", "")
        }
        emit()
    }

    fun pruneBanned(): Int {
        val now = SystemClockElapsed.now()
        val removed = synchronized(lock) {
            val before = entries.size
            entries.removeAll { it.bannedUntil > now || it.failStreak >= 5 }
            if (activeRaw.isNotBlank() && entries.none { it.spec.raw == activeRaw }) activeRaw = ""
            before - entries.size
        }
        scope.launch {
            prefs.putRaw("proxy_pool", poolText())
            persistBanLedger()
        }
        if (activeRaw.isBlank() && synchronized(lock) { entries.isNotEmpty() }) selectNext("pruned")
        emit()
        return removed
    }

    /** Drops the proxy and goes back to the direct connection until something is blocked again. */
    fun standDown(reason: String) {
        if (!engaged()) return
        engagedUntil = 0L
        deadInARow.set(0)
        generation.incrementAndGet()
        record("Back to direct: $reason")
        emit()
    }

    fun rotateNow(reason: String = "manual rotation"): String {
        engage()
        val chosen = selectNext(reason, excludeRaw = activeRaw)
        emit()
        return chosen
    }

    fun onBan(reason: String) {
        val title = gateTitle(reason)
        if (!signedIn) {
            val wasDirect = !engaged()
            if (wasDirect) deadInARow.set(0)
            engage()
            // The block hit the direct connection, so no proxy is to blame yet: just switch one on.
            if (wasDirect && isEnabled()) {
                lastBanReason = reason.take(120)
                alertSwitch(title, selectNext("blocked while direct: $reason"))
                emit()
                return
            }
        }
        if (!isEnabled()) {
            record("Blocked, not rotated (${if (signedIn) "signed in" else "no proxy ready"}): $reason")
            val empty = synchronized(lock) { entries.isEmpty() }
            val fetch = initialized && !signedIn && empty && autoFetchProxies
            when {
                signedIn -> alert(title, "", "IP rotation is off while signed in")
                fetch -> alert(title, "Fetching proxies to rotate IP…", "")
                else -> alert(title, "", "No proxy ready. Add proxies in Settings")
            }
            if (fetch) {
                lastBanReason = reason.take(120)
                scope.launch { fetchPublicProxies() }
            }
            return
        }
        val now = SystemClockElapsed.now()
        totalBansCounter.incrementAndGet()
        record("Blocked: $reason", activeRaw)
        lastBanReason = reason.take(120)
        val justBanned = activeRaw
        synchronized(lock) {
            val current = entries.firstOrNull { it.spec.raw == justBanned }
            if (current != null) {
                current.failures++
                current.failStreak++
                val step = (current.failStreak - 1).coerceIn(0, 6)
                val cooldown = (30_000L shl step) + Random.nextLong(0, 15_000L)
                current.botGated = reason.contains("bot", ignoreCase = true) ||
                    reason.contains("login", ignoreCase = true) ||
                    reason.contains("signin", ignoreCase = true)
                current.bannedUntil = now + if (current.botGated) BOT_GATE_COOLDOWN_MS else min(cooldown, 30L * 60 * 1000)
                current.lastResetAt = now
                recent.addLast(current.spec.raw)
                while (recent.size > 6) recent.removeFirst()
            }
            activeRaw = ""
        }
        sinceRotationCounter.set(0)
        generation.incrementAndGet()
        persistBanLedger()
        val next = selectNext("ban: $reason", excludeRaw = justBanned)
        alertSwitch(title, next)
        if (next.isBlank() && autoFetchProxies && !fetching.get()) {
            scope.launch {
                fetchPublicProxies()
                if (signedIn.not() && activeRaw.isBlank()) selectNext("post-fetch rotation")
            }
        } else {
            refillIfLow()
        }
        emit()
    }

    fun onTransportFailure() {
        if (!isEnabled() || !engaged()) return
        val now = SystemClockElapsed.now()
        val justFailed = activeRaw
        synchronized(lock) {
            val current = entries.firstOrNull { it.spec.raw == justFailed } ?: return
            current.failures++
            current.failStreak++
            current.bannedUntil = now + (20_000L shl (current.failStreak - 1).coerceIn(0, 5))
            activeRaw = ""
        }
        sinceRotationCounter.set(0)
        generation.incrementAndGet()
        persistBanLedger()
        refillIfLow()
        // Two dead proxies in a row: stop chaining through the list and go back to direct.
        if (deadInARow.incrementAndGet() >= MAX_DEAD_PROXIES) {
            deadInARow.set(0)
            engagedUntil = 0L
            record("Proxies unreachable, back to direct")
            alert("Connection error", TRYING, "Proxies unreachable, back to direct")
        } else {
            alertSwitch("Connection error", selectNext("connection failure", excludeRaw = justFailed))
        }
        emit()
    }

    private val lastRefillAt = AtomicLong(0L)

    /** Tops the pool up before it runs dry, at most once every 2 minutes. */
    private fun refillIfLow() {
        if (!autoFetchProxies || fetching.get() || healthyCount() >= 8) return
        val now = SystemClockElapsed.now()
        val last = lastRefillAt.get()
        if (last != 0L && now - last < 120_000L) return
        if (lastRefillAt.compareAndSet(last, now)) scope.launch { fetchPublicProxies() }
    }

    fun onSuccess(latencyMs: Long) {
        if (!isEnabled() || !engaged()) return
        deadInARow.set(0)
        val currentRaw = activeRaw
        synchronized(lock) {
            val current = entries.firstOrNull { it.spec.raw == currentRaw } ?: return
            current.successes++
            current.failStreak = 0
            if (current.botGated) {
                current.botGated = false
                current.bannedUntil = 0L
                current.lastResetAt = SystemClockElapsed.now()
            }
            current.latencyMs = if (current.latencyMs == 0L) latencyMs else (current.latencyMs * 3 + latencyMs) / 4
        }
        val count = sinceRotationCounter.incrementAndGet()
        if (count >= requestsPerRotation.coerceAtLeast(3)) {
            sinceRotationCounter.set(0)
            selectNext("proactive rotation after $count requests", excludeRaw = currentRaw)
        }
        emit()
    }

    suspend fun fetchPublicProxies(): String = withContext(Dispatchers.IO) {
        if (!fetching.compareAndSet(false, true)) return@withContext lastFetchText
        try {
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
        }
        val gate = Semaphore(16)
        val now = SystemClockElapsed.now()
        val notBanned = synchronized(lock) {
            val banned = entries.filter { it.bannedUntil > now }.map { it.spec.raw }.toSet()
            candidates.filter { it.raw !in banned }
        }
        val checked = notBanned.shuffled().take(250).map { spec ->
            async {
                gate.withPermit {
                    val start = SystemClockElapsed.now()
                    val ok = reachable(spec) && runCatching { probe(spec) }.getOrDefault(false)
                    if (ok) spec to (SystemClockElapsed.now() - start) else null
                }
            }
        }.awaitAll().filterNotNull().sortedBy { it.second }.take(50)

        checked.forEach { (spec, latency) ->
            synchronized(lock) {
                val existing = entries.firstOrNull { it.spec.raw == spec.raw }
                if (existing == null) {
                    val e = ProxyEntry(spec)
                    e.latencyMs = latency
                    entries.add(e)
                } else if (!existing.botGated || existing.bannedUntil <= SystemClockElapsed.now()) {
                    existing.botGated = false
                    existing.bannedUntil = 0L
                    existing.failStreak = 0
                    existing.latencyMs = latency
                    existing.lastResetAt = SystemClockElapsed.now()
                }
            }
        }
        val saved = poolText()
        prefs.putRaw("proxy_pool", saved)
        persistBanLedger()
        lastFetchText = "${checked.size} working of ${candidates.size} tested" +
            (checked.firstOrNull()?.let { " • best ${it.second} ms" } ?: "")
        if (activeRaw.isBlank()) selectNext("fresh proxies")
        record("Proxy test: $lastFetchText")
        lastFetchText
        } finally {
            busy = false
            fetching.set(false)
            emit()
        }
    }

    /** Layer 1: cheap TCP check that drops dead hosts before the HTTPS probe. */
    private fun reachable(spec: ProxySpec): Boolean = runCatching {
        java.net.Socket().use { it.connect(InetSocketAddress(spec.host, spec.port), 1500) }
        true
    }.getOrDefault(false)

    private fun probe(spec: ProxySpec): Boolean {
        val client = spec.client(directClient).newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("https://www.youtube.com/generate_204")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            .head()
            .build()
        return try {
            client.newCall(req).execute().use { resp -> resp.code == 204 }
        } catch (_: Throwable) { false }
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
                bans = totalBansCounter.get(),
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

    private fun selectNext(reason: String, excludeRaw: String = ""): String {
        if (signedIn) return ""
        val now = SystemClockElapsed.now()
        var chosen = ""
        synchronized(lock) {
            val eligible = entries.filter {
                it.bannedUntil <= now && it.failStreak < 5 && it.spec.raw != excludeRaw
            }
            val pool = eligible.ifEmpty {
                entries.filter { it.bannedUntil <= now && it.spec.raw != excludeRaw }
            }.ifEmpty {
                entries.filter { it.bannedUntil <= now }
            }
            if (pool.isEmpty()) {
                activeRaw = ""
                return@synchronized
            }
            val scored = pool.map { e ->
                val recency = now - e.lastUsedAt
                val freshness = if (e.lastUsedAt == 0L) 40.0 else min(recency / 1000.0, 30.0)
                val latencyBonus = if (e.latencyMs > 0) 5000.0 / (e.latencyMs + 200.0) else 0.0
                val repeats = recent.count { it == e.spec.raw } * -35.0
                val penalty = if (e.botGated) -80.0 else 0.0
                val reliability = (e.successes + 1.0) / (e.successes + e.failures + 2.0) * 30.0
                val score = reliability + freshness + latencyBonus + e.successes.coerceAtMost(20) * 0.6 - e.failStreak * 12.0 + repeats + penalty + Random.nextDouble(0.0, 8.0)
                e to score
            }.sortedByDescending { it.second }
            val top = scored.take(min(3, scored.size))
            val picked = (top.firstOrNull { it.first.spec.raw != activeRaw && it.first.spec.raw != excludeRaw } ?: top.first()).first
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
        sinceRotationCounter.set(0)
        generation.incrementAndGet()
        record("Switched: $reason", chosen)
        AppLog.error("Proxy", "Rotated to $chosen ($reason)")
        rotationJob?.cancel()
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

private const val BOT_GATE_COOLDOWN_MS = 6L * 60 * 60 * 1000

private const val MAX_DEAD_PROXIES = 2
private const val TRYING = "Trying to rotate IP…"
private const val ENGAGED_MS = 30L * 60 * 1000

private object SystemClockElapsed {
    fun now(): Long = android.os.SystemClock.elapsedRealtime()
}