package com.xylora.app.party

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * Play together: the client half of the Listen Together protocol.
 * It holds membership, the socket and
 * the clock; [PartySync] is what applies it to the player.
 */
object PartyClient {

    data class Fx(val kind: String, val from: String, val to: String)

    private val _effects = kotlinx.coroutines.flow.MutableSharedFlow<Fx>(extraBufferCapacity = 16)
    val effects: kotlinx.coroutines.flow.SharedFlow<Fx> = _effects

    /** A reaction (no target) or a prank aimed at one member. */
    fun fx(kind: String, to: String = "") = send(buildJsonObject {
        put("type", "fx")
        put("kind", kind)
        put("to", to)
    })

    /** Voice is dropped rather than queued when the connection cannot keep up. */
    fun sendVoice(audio: ByteArray) {
        val open = socket ?: return
        if (_state.value.live && open.queueSize() < 32_000) open.send(audio.toByteString())
    }

    data class State(
        val code: String? = null,
        val you: PartyMember? = null,
        val members: List<PartyMember> = emptyList(),
        val maxMembers: Int = 10,
        val hostOnlyControl: Boolean = false,
        val playback: PartyPlayback = PartyPlayback(),
        val queue: PartyQueue = PartyQueue(),
        val live: Boolean = false,
        val busy: Boolean = false,
        val error: String? = null,
    ) {
        val inParty: Boolean get() = code != null
        val controlsLocked: Boolean get() = inParty && hostOnlyControl && you?.isHost != true
    }

    private const val INITIAL_BACKOFF_MS = 500L
    private const val MAX_BACKOFF_MS = 6_000L

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = ServerClock()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var http = OkHttpClient()
    private var server = ""
    /** The server the current party is on. */
    val serverUrl: String get() = server
    private var token: String? = null
    @Volatile private var socket: WebSocket? = null
    private var loop: Job? = null
    private var appContext: Context? = null
    private var networkWatcher: ConnectivityManager.NetworkCallback? = null
    /** Woken up the moment the network comes back, so reconnects don't sit out the full backoff. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** [context] lets the client keep the connection alive in the background and reconnect
     * the instant the network returns; both are optional but strongly recommended. */
    fun init(base: OkHttpClient, context: Context? = null) {
        http = base.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
        if (context != null && appContext == null) {
            appContext = context.applicationContext
            watchNetwork()
        }
    }

    private fun watchNetwork() {
        val ctx = appContext ?: return
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { wake.trySend(Unit) }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ) wake.trySend(Unit)
                }
            }
            cm.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                callback,
            )
            networkWatcher = callback
        }
    }

    /** Keeps the app in a party even once it's backgrounded, instead of the socket dying silently. */
    private fun startKeepAlive() {
        val ctx = appContext ?: return
        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, PartyConnectionService::class.java)) }
    }

    /** `https://host`, from whatever was typed; blank when nothing usable was. */
    fun normalizeServer(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return ""
        return when {
            PartyLink.isLocal(trimmed) -> "http://$trimmed"
            "://" !in trimmed -> "https://$trimmed"
            trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("http://") && PartyLink.isLocal(trimmed.removePrefix("http://")) -> trimmed
            else -> ""
        }
    }

    /** Where the party should be right now, or null until the clock has synced. */
    fun positionMs(): Long? {
        val playback = _state.value.playback
        if (!playback.isPlaying) return playback.positionMs
        val now = clock.serverNowMs() ?: return null
        return playback.positionMs + (now - playback.anchorMs).coerceAtLeast(0L)
    }

    fun untilStartMs(): Long {
        val playback = _state.value.playback
        val now = clock.serverNowMs() ?: return 0L
        return if (playback.isPlaying) (playback.anchorMs - now).coerceAtLeast(0L) else 0L
    }

    fun ready(seq: Long) = send(buildJsonObject {
        put("type", "ready")
        put("seq", seq)
    })

    suspend fun create(serverUrl: String, userId: String, name: String) =
        enter(serverUrl, "/api/parties", userId, name)

    suspend fun join(serverUrl: String, code: String, userId: String, name: String) {
        val cleaned = code.filter { it.isLetterOrDigit() }.uppercase()
        if (cleaned.length != 6) {
            _state.update { it.copy(error = "A party code is six characters.") }
            return
        }
        enter(serverUrl, "/api/parties/$cleaned/join", userId, name)
    }

    private suspend fun enter(serverUrl: String, path: String, userId: String, name: String) {
        val base = normalizeServer(serverUrl)
        if (base.isBlank()) {
            _state.update { it.copy(error = "Enter your party server address first.") }
            return
        }
        leave()
        _state.update { State(busy = true) }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val body = json.encodeToString(
                    JoinRequest.serializer(),
                    JoinRequest(userId = userId, deviceId = userId, displayName = name.ifBlank { "You" }.take(80)),
                )
                val request = Request.Builder().url("$base$path")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val message = runCatching { json.decodeFromString(ApiError.serializer(), text).message }.getOrNull()
                        error(message?.takeIf { it.isNotBlank() } ?: "The server answered ${response.code}.")
                    }
                    json.decodeFromString(PartyMembership.serializer(), text)
                }
            }
        }
        result.onSuccess { membership ->
            server = base
            token = membership.token
            clock.reset()
            _state.value = State(code = membership.code, you = membership.you).apply(membership.party)
            connect()
            startKeepAlive()
        }.onFailure { failure ->
            _state.value = State(error = failure.message ?: "Couldn't reach the server.")
        }
    }

    fun leave() {
        val code = _state.value.code
        val held = token
        val base = server
        token = null
        loop?.cancel()
        socket?.close(1000, "left")
        socket = null
        _state.value = State()
        if (code != null && held != null) {
            scope.launch {
                runCatching {
                    val request = Request.Builder().url("$base/api/parties/$code/leave")
                        .header("Authorization", "Bearer $held")
                        .post("".toRequestBody(null))
                        .build()
                    http.newCall(request).execute().close()
                }
            }
        }
    }

    // ---------- Controls ----------

    fun setTrack(track: PartyTrack, positionMs: Long, isPlaying: Boolean) = control("setTrack") {
        put("track", json.encodeToJsonElement(PartyTrack.serializer(), track))
        put("positionMs", positionMs)
        put("isPlaying", isPlaying)
    }

    fun setQueue(tracks: List<PartyTrack>, index: Int) = control("setQueue") {
        put("queue", json.encodeToJsonElement(ListSerializer(PartyTrack.serializer()), tracks))
        put("queueIndex", index)
    }

    fun play(positionMs: Long) = control("play") { put("positionMs", positionMs) }
    fun pause(positionMs: Long) = control("pause") { put("positionMs", positionMs) }
    fun seek(positionMs: Long) = control("seek") { put("positionMs", positionMs) }
    fun setHostOnly(enabled: Boolean) = control("setHostOnlyControl") { put("enabled", enabled) }
    fun kick(memberId: String) = control("kick") { put("memberId", memberId) }

    /** Replaces the up-next list. Applied here first, so quick taps build on each other. */
    fun updateQueue(tracks: List<PartyTrack>) {
        if (!_state.value.live || _state.value.controlsLocked) return
        _state.update { it.copy(queue = it.queue.copy(items = tracks)) }
        setQueue(tracks, -1)
    }

    private fun control(action: String, extra: JsonObjectBuilder.() -> Unit) {
        send(buildJsonObject {
            put("type", "control")
            put("action", action)
            extra()
        })
    }

    private fun send(frame: JsonObject) {
        socket?.send(frame.toString())
    }

    // ---------- Socket ----------

    private fun connect() {
        loop?.cancel()
        loop = scope.launch {
            var backoff = INITIAL_BACKOFF_MS
            var pings = 0
            while (token != null) {
                if (socket == null) {
                    open()
                    pings = 0
                    // Waits out the backoff, but a reconnect fires the instant the network returns.
                    withTimeoutOrNull(backoff) { wake.receive() }
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                    continue
                }
                if (_state.value.live) {
                    backoff = INITIAL_BACKOFF_MS
                    send(buildJsonObject {
                        put("type", "ping")
                        put("clientMs", clock.nowMs())
                    })
                    pings++
                }
                // A quick burst to lock the clock, then only often enough to track drift.
                delay(if (pings < 5) 700L else 15_000L)
            }
        }
    }

    private fun open() {
        val code = _state.value.code ?: return
        val held = token ?: return
        val request = Request.Builder().url("$server/ws/parties/$code")
            .header("Authorization", "Bearer $held")
            .build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket === socket) runCatching { receive(text) }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (webSocket === socket) PartyVoice.receive(bytes.toByteArray())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                drop(webSocket)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === socket && (response?.code == 401 || response?.code == 404)) {
                    end("This party has ended.")
                } else {
                    drop(webSocket)
                }
            }
        })
    }

    private fun drop(dead: WebSocket) {
        if (dead !== socket) return
        socket = null
        _state.update { it.copy(live = false) }
    }

    private fun end(reason: String) {
        token = null
        loop?.cancel()
        socket?.cancel()
        socket = null
        _state.value = State(error = reason)
    }

    private fun State.apply(party: PartySnapshot) = copy(
        members = party.members,
        maxMembers = party.maxMembers,
        hostOnlyControl = party.hostOnlyControl,
        playback = party.playback,
        queue = party.queue,
    )

    private fun receive(text: String) {
        val received = clock.nowMs()
        val frame = json.parseToJsonElement(text) as? JsonObject ?: return
        fun string(key: String) = (frame[key] as? JsonPrimitive)?.contentOrNull
        when (string("type")) {
            "welcome" -> {
                val party = json.decodeFromJsonElement(PartySnapshot.serializer(), frame.getValue("party"))
                val you = frame["you"]?.let { json.decodeFromJsonElement(PartyMember.serializer(), it) }
                _state.update { it.apply(party).copy(you = you ?: it.you, live = true, error = null) }
            }
            "state" -> {
                val playback = json.decodeFromJsonElement(PartyPlayback.serializer(), frame.getValue("playback"))
                // Anything older than what is already applied is dropped unread.
                _state.update { if (playback.seq < it.playback.seq) it else it.copy(playback = playback) }
                if (playback.queueSeq > _state.value.queue.seq) send(buildJsonObject { put("type", "syncQueue") })
            }
            "queue" -> {
                val queue = json.decodeFromJsonElement(PartyQueue.serializer(), frame.getValue("queue"))
                _state.update { it.copy(queue = queue) }
            }
            "members" -> {
                val members = json.decodeFromJsonElement(ListSerializer(PartyMember.serializer()), frame.getValue("members"))
                val max = string("maxMembers")?.toIntOrNull()
                val locked = string("hostOnlyControl")?.toBoolean()
                _state.update { old ->
                    old.copy(
                        members = members,
                        maxMembers = max ?: old.maxMembers,
                        hostOnlyControl = locked ?: old.hostOnlyControl,
                        you = members.firstOrNull { it.memberId == old.you?.memberId } ?: old.you,
                    )
                }
            }
            "fx" -> _effects.tryEmit(Fx(string("kind").orEmpty(), string("fromId").orEmpty(), string("to").orEmpty()))
            "pong" -> {
                val sent = string("clientMs")?.toLongOrNull() ?: return
                val serverMs = string("serverMs")?.toLongOrNull() ?: return
                clock.record(sent, serverMs, received)
            }
            "error" -> _state.update { it.copy(error = string("message")) }
            "bye" -> end(string("message") ?: "You left the party.")
        }
    }
}
