package com.xylora.app.party

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

class PartyServer(
    private val preferredPort: Int = 8765,
    private val maxMembers: Int = 10,
    private val onStopped: (PartyServer) -> Unit = {},
) {
    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private class Member(val id: String, val device: String, val name: String, val host: Boolean, val token: String, val joinedAt: Long) {
        var peer: Peer? = null
        var lastFx = 0L
    }

    private class Peer(private val socket: Socket, private val output: OutputStream) {
        private val sender = Executors.newSingleThreadExecutor()

        private val voiceWaiting = AtomicInteger()

        /** A slow listener misses some voice instead of hearing it later and later. */
        fun sendVoice(payload: ByteArray) {
            if (voiceWaiting.get() >= 15) return
            voiceWaiting.incrementAndGet()
            send(2, payload) { voiceWaiting.decrementAndGet() }
        }

        fun send(opcode: Int, payload: ByteArray, sent: () -> Unit = {}) {
            runCatching {
                sender.execute {
                    runCatching {
                        output.write(0x80 or opcode)
                        when {
                            payload.size < 126 -> output.write(payload.size)
                            payload.size < 65_536 -> {
                                output.write(126)
                                output.write(payload.size shr 8)
                                output.write(payload.size and 0xFF)
                            }
                            else -> {
                                output.write(127)
                                for (shift in 56 downTo 0 step 8) output.write((payload.size.toLong() shr shift).toInt() and 0xFF)
                            }
                        }
                        output.write(payload)
                        output.flush()
                    }.onFailure { socket.close() }
                    sent()
                }
            }
        }

        fun send(frame: JsonObject) = send(1, frame.toString().toByteArray())

        fun close() {
            send(8, byteArrayOf(0x03, 0xE8.toByte()))
            sender.shutdown()
            thread {
                sender.awaitTermination(1, TimeUnit.SECONDS)
                runCatching { socket.close() }
            }
        }
    }

    private val random = SecureRandom()
    private val lock = Any()
    private val connections = AtomicInteger()
    private val sockets = HashSet<Socket>()
    private val members = LinkedHashMap<String, Member>()

    private var listener: ServerSocket? = null
    private var ticker = Executors.newSingleThreadScheduledExecutor()
    private var code: String? = null
    private var createdAt = 0L
    private var hostOnly = false

    private var seq = 0L
    private var track: JsonElement? = null
    private var playing = false
    private var position = 0L
    private var anchor = 0L
    private var waiting = false
    private val ready = HashSet<String>()
    private var startedBy: Member? = null
    private var queueSeq = 0L
    private var queueIndex = -1
    private var queueItems = JsonArray(emptyList())

    @Volatile private var stopped = false

    var port = 0
        private set

    fun start() {
        val socket = runCatching { bind(preferredPort) }.getOrElse { bind(0) }
        listener = socket
        port = socket.localPort
        thread(isDaemon = true, name = "party-accept") {
            while (!stopped) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                if (connections.incrementAndGet() > MAX_CONNECTIONS) {
                    connections.decrementAndGet()
                    client.close()
                    continue
                }
                synchronized(lock) { sockets.add(client) }
                thread(isDaemon = true, name = "party-client") {
                    try {
                        runCatching { serve(client) }
                    } finally {
                        synchronized(lock) { sockets.remove(client) }
                        connections.decrementAndGet()
                    }
                }
            }
        }
        ticker.scheduleAtFixedRate({ runCatching { synchronized(lock) { broadcast(stateFrame()) } } }, 5, 5, TimeUnit.SECONDS)
    }

    private fun bind(port: Int): ServerSocket {
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(port))
        } catch (failure: Exception) {
            socket.close()
            throw failure
        }
        return socket
    }

    fun stop() {
        val peers: List<Peer>
        val open: List<Socket>
        synchronized(lock) {
            if (stopped) return
            stopped = true
            peers = members.values.mapNotNull { it.peer }
            members.values.forEach { it.peer?.send(notice("bye", "The host ended the party.")) }
            members.clear()
            code = null
            open = sockets.toList()
        }
        ticker.shutdownNow()
        runCatching { listener?.close() }
        peers.forEach { it.close() }
        thread {
            Thread.sleep(1_200)
            open.forEach { runCatching { it.close() } }
        }
        onStopped(this)
    }

    private fun now() = System.nanoTime() / 1_000_000L

    private fun serve(socket: Socket) {
        socket.use {
            socket.soTimeout = 10_000
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val request = read(input) ?: return
            val output = socket.getOutputStream()
            val parts = request.path.substringBefore('?').trim('/').split('/')
            when {
                request.method == "GET" && parts.size == 2 && parts[0] == "j" -> invitePage(socket, request, parts[1], output)
                request.method == "POST" && parts == listOf("api", "parties") -> {
                    if (!socket.inetAddress.isLoopbackAddress) fail(output, 403, "Only the host phone can start a party.")
                    else enter(output, request, null)
                }
                request.method == "POST" && parts.size == 4 && parts[1] == "parties" && parts[3] == "join" -> enter(output, request, parts[2])
                request.method == "POST" && parts.size == 4 && parts[1] == "parties" && parts[3] == "leave" -> leave(output, request, parts[2])
                request.method == "GET" && parts.size == 3 && parts[0] == "ws" -> upgrade(socket, input, output, request, parts[2])
                else -> fail(output, 404, "Not found.")
            }
        }
    }

    private fun read(input: DataInputStream): Request? {
        var budget = MAX_HEADER_BYTES
        fun line(): String? {
            val text = StringBuilder()
            while (true) {
                val next = input.read()
                if (next < 0 || --budget < 0) return null
                if (next == '\n'.code) return text.toString().trimEnd('\r')
                text.append(next.toChar())
            }
        }
        val first = line()?.split(' ') ?: return null
        if (first.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val header = line() ?: return null
            if (header.isEmpty()) break
            headers[header.substringBefore(':').trim().lowercase()] = header.substringAfter(':', "").trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > MAX_BODY_BYTES) return null
        val body = ByteArray(length).also(input::readFully)
        return Request(first[0], first[1], headers, String(body, Charsets.UTF_8))
    }

    private fun respond(output: OutputStream, status: Int, type: String, body: String) {
        val bytes = body.toByteArray()
        output.write(
            "HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Type: $type; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        )
        output.write(bytes)
        output.flush()
    }

    private fun OutputStream.write(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))

    private fun fail(output: OutputStream, status: Int, message: String) =
        respond(output, status, "application/json", buildJsonObject { put("error", "party"); put("message", message) }.toString())

    private fun invitePage(socket: Socket, request: Request, wanted: String, output: OutputStream) {
        val header = request.headers["host"].orEmpty()
        val address = when {
            header.endsWith(".trycloudflare.com") -> "https://$header"
            PartyLink.isLocal(header) -> header
            else -> "${socket.localAddress.hostAddress}:$port"
        }
        val by = synchronized(lock) { members.values.firstOrNull { it.host }?.name.orEmpty() }
        val live = synchronized(lock) { code?.takeIf { it.equals(wanted, ignoreCase = true) } }
        respond(output, if (live == null) 404 else 200, "text/html", PartyLink.page(address, live, by))
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun enter(output: OutputStream, request: Request, wanted: String?) {
        val body = Json.parseToJsonElement(request.body) as? JsonObject ?: return fail(output, 400, "Bad request.")
        val device = body.text("deviceId")?.take(100).orEmpty()
        val name = body.text("displayName")?.take(80)?.ifBlank { null } ?: "Listener"
        var status = 200
        var reply = ""
        synchronized(lock) {
            val host = wanted == null
            val refusal = when {
                stopped -> 404 to "This party has ended."
                host && code != null -> 409 to "A party is already running."
                !host && !wanted.equals(code, ignoreCase = true) -> 404 to "No party with that code."
                else -> null
            }
            if (refusal != null) {
                status = refusal.first
                reply = refusal.second
                return@synchronized
            }
            members.values.filter { !it.host && device.isNotEmpty() && it.device == device }.forEach {
                it.peer?.close()
                members.remove(it.id)
            }
            if (members.size >= maxMembers) {
                status = 409
                reply = "This party is full."
                return@synchronized
            }
            if (host) {
                code = (1..6).map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.joinToString("")
                createdAt = now()
            }
            val token = UUID.randomUUID().toString()
            val member = Member(UUID.randomUUID().toString(), device, name, host, token, now())
            members[member.id] = member
            reply = buildJsonObject {
                put("code", code)
                put("token", token)
                put("you", member.json())
                put("party", snapshot())
                put("serverMs", now())
            }.toString()
            broadcast(membersFrame())
        }
        if (status == 200) respond(output, 200, "application/json", reply) else fail(output, status, reply)
    }

    private fun authorized(request: Request, wanted: String): Member? {
        if (!wanted.equals(code, ignoreCase = true)) return null
        val token = request.headers["authorization"]?.removePrefix("Bearer ") ?: return null
        return members.values.firstOrNull { it.token == token }
    }

    private fun leave(output: OutputStream, request: Request, wanted: String) {
        val member = synchronized(lock) { authorized(request, wanted) } ?: return fail(output, 401, "Not in this party.")
        respond(output, 200, "application/json", "{}")
        if (member.host) {
            stop()
        } else synchronized(lock) {
            member.peer?.close()
            members.remove(member.id)
            broadcast(membersFrame())
            release()
        }
    }

    private fun upgrade(socket: Socket, input: DataInputStream, output: OutputStream, request: Request, wanted: String) {
        val member = synchronized(lock) { authorized(request, wanted) } ?: return fail(output, 401, "Not in this party.")
        val key = request.headers["sec-websocket-key"] ?: return fail(output, 400, "Bad request.")
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WEBSOCKET_GUID).toByteArray())
        )
        output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n")
        output.flush()
        socket.soTimeout = 60_000
        val peer = Peer(socket, output)
        synchronized(lock) {
            member.peer?.close()
            member.peer = peer
            peer.send(buildJsonObject {
                put("type", "welcome")
                put("party", snapshot())
                put("you", member.json())
            })
            broadcast(membersFrame())
        }
        try {
            receive(input, peer, member)
        } finally {
            synchronized(lock) {
                if (member.peer === peer) {
                    member.peer = null
                    broadcast(membersFrame())
                    release()
                }
            }
            peer.close()
        }
    }

    private fun receive(input: DataInputStream, peer: Peer, member: Member) {
        val message = java.io.ByteArrayOutputStream()
        val id = member.id.toByteArray(Charsets.US_ASCII)
        while (!stopped) {
            val head = input.readUnsignedByte()
            val second = input.readUnsignedByte()
            if (second and 0x80 == 0) return
            val length = when (val short = second and 0x7F) {
                126 -> input.readUnsignedShort().toLong()
                127 -> input.readLong()
                else -> short.toLong()
            }
            if (length < 0 || length > MAX_FRAME_BYTES - message.size()) return
            val mask = ByteArray(4).also(input::readFully)
            val payload = ByteArray(length.toInt()).also(input::readFully)
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (head and 0x0F) {
                8 -> return
                9 -> peer.send(10, payload)
                // Voice: pass it to everyone else, marked with who is speaking.
                2 -> if (head and 0x80 != 0 && payload.size <= MAX_VOICE_BYTES) synchronized(lock) {
                    if (members[member.id] === member) {
                        val out = id + payload
                        members.values.forEach { if (it !== member) it.peer?.sendVoice(out) }
                    }
                }
                0, 1 -> {
                    message.write(payload)
                    if (head and 0x80 != 0) {
                        val frame = Json.parseToJsonElement(message.toString("UTF-8")) as? JsonObject
                        message.reset()
                        if (frame != null) synchronized(lock) { if (members[member.id] === member) handle(frame, peer, member) }
                    }
                }
            }
        }
    }

    private fun handle(frame: JsonObject, peer: Peer, member: Member) {
        when (frame.text("type")) {
            "ping" -> peer.send(buildJsonObject {
                put("type", "pong")
                put("clientMs", frame.text("clientMs")?.toLongOrNull() ?: 0L)
                put("serverMs", now())
            })
            "syncQueue" -> peer.send(queueFrame())
            "ready" -> if (waiting && frame.text("seq")?.toLongOrNull() == seq) {
                ready.add(member.id)
                release()
            }
            "control" -> control(frame, peer, member)
            "fx" -> if (now() - member.lastFx >= 700) {
                member.lastFx = now()
                broadcast(buildJsonObject {
                    put("type", "fx")
                    put("kind", frame.text("kind").orEmpty().take(16))
                    put("fromId", member.id)
                    put("to", frame.text("to").orEmpty().take(64))
                })
            }
        }
    }

    private fun control(frame: JsonObject, peer: Peer, member: Member) {
        val action = frame.text("action")
        val hostAction = action == "setHostOnlyControl" || action == "kick"
        if (!member.host && (hostAction || hostOnly)) {
            peer.send(notice("error", "Only the host can do that."))
            peer.send(stateFrame())
            return
        }
        val at = frame.text("positionMs")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        when (action) {
            "setTrack" -> {
                track = frame["track"] as? JsonObject ?: return
                startedBy = member
                if (frame.text("isPlaying")?.toBoolean() != false) gather(at) else move(at, false)
            }
            "play" -> if (!waiting) move(at, true, LEAD_MS)
            "pause" -> move(at, false)
            "seek" -> if (playing || waiting) gather(at) else move(at, false)
            "setQueue" -> {
                queueItems = frame["queue"] as? JsonArray ?: return
                queueIndex = frame.text("queueIndex")?.toIntOrNull() ?: -1
                queueSeq++
                broadcast(queueFrame())
                broadcast(stateFrame())
            }
            "setHostOnlyControl" -> {
                hostOnly = frame.text("enabled")?.toBoolean() ?: false
                broadcast(membersFrame())
            }
            "kick" -> {
                val target = members[frame.text("memberId")] ?: return
                if (target.host) return
                target.peer?.send(notice("bye", "The host removed you."))
                target.peer?.close()
                members.remove(target.id)
                broadcast(membersFrame())
                release()
            }
        }
    }

    private fun move(to: Long, isPlaying: Boolean, lead: Long = 0L) {
        seq++
        waiting = false
        position = to
        playing = isPlaying
        anchor = now() + lead
        broadcast(stateFrame())
    }

    private fun gather(at: Long) {
        seq++
        waiting = true
        ready.clear()
        position = at
        playing = false
        anchor = now()
        broadcast(stateFrame())
        val expected = seq
        ticker.schedule(
            { synchronized(lock) { if (waiting && seq == expected) move(position, true, LEAD_MS) } },
            GATHER_LIMIT_MS, TimeUnit.MILLISECONDS,
        )
    }

    private fun release() {
        if (stopped || !waiting) return
        if (members.values.all { it.peer == null || it.id in ready }) move(position, true, LEAD_MS)
    }

    private fun broadcast(frame: JsonObject) = members.values.forEach { it.peer?.send(frame) }

    private fun notice(type: String, message: String) = buildJsonObject {
        put("type", type)
        put("message", message)
    }

    private fun Member.json() = buildJsonObject {
        put("memberId", id)
        put("displayName", name)
        put("isHost", host)
        put("connected", peer != null)
        put("joinedAtMs", joinedAt)
    }

    private fun playback() = buildJsonObject {
        val time = now()
        put("seq", seq)
        track?.let { put("track", it) }
        put("queueSeq", queueSeq)
        put("queueLength", queueItems.size)
        put("queueIndex", queueIndex)
        put("isPlaying", playing)
        put("positionMs", position)
        put("anchorMs", anchor)
        put("waiting", waiting)
        put("effectivePositionMs", if (playing) position + (time - anchor).coerceAtLeast(0L) else position)
        startedBy?.let {
            put("startedBy", it.id)
            put("startedByName", it.name)
        }
        put("updatedAtMs", time)
    }

    private fun queue() = buildJsonObject {
        put("seq", queueSeq)
        put("index", queueIndex)
        put("items", queueItems)
    }

    private fun JsonObjectBuilder.membership() {
        put("members", JsonArray(members.values.map { it.json() }))
        put("maxMembers", maxMembers)
        put("hostOnlyControl", hostOnly)
    }

    private fun snapshot() = buildJsonObject {
        put("code", code)
        put("createdAtMs", createdAt)
        membership()
        put("playback", playback())
        put("queue", queue())
        put("serverMs", now())
    }

    private fun membersFrame() = buildJsonObject {
        put("type", "members")
        membership()
    }

    private fun stateFrame() = buildJsonObject {
        put("type", "state")
        put("playback", playback())
    }

    private fun queueFrame() = buildJsonObject {
        put("type", "queue")
        put("queue", queue())
    }

    private companion object {
        const val LEAD_MS = 600L
        const val GATHER_LIMIT_MS = 8_000L
        const val MAX_CONNECTIONS = 32
        const val MAX_HEADER_BYTES = 8_192
        const val MAX_BODY_BYTES = 65_536
        const val MAX_VOICE_BYTES = 2_000
        const val MAX_FRAME_BYTES = 1_048_576L
        const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        const val WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    }
}
