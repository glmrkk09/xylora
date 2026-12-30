package com.xylora.app.party

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.xylora.app.AppLog
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Hold-to-talk voice over the party socket: 16 kHz mono Opus at 16 kbps, three 20 ms
 * packets to a frame. Phones older than Android 10 cannot encode Opus and send mu-law.
 */
object PartyVoice {
    private const val RATE = 16_000
    private const val CHUNK_SAMPLES = 320
    private const val ID_BYTES = 36

    /** Member ids of everyone who can be heard right now, including this phone. */
    val speaking = MutableStateFlow<Set<String>>(emptySet())

    /** Friends this phone has muted, by [muteKey]. Kept until the app is closed. */
    val muted = MutableStateFlow<Set<String>>(emptySet())

    /** The user id survives leaving and rejoining; the member id may not. */
    fun muteKey(member: PartyMember): String = member.userId.ifBlank { member.memberId }

    fun toggleMute(member: PartyMember) {
        val key = muteKey(member)
        muted.update { if (key in it) it - key else it + key }
        // Cut off anything of theirs still waiting to play.
        if (key in muted.value) speakers[member.memberId]?.chunks?.clear()
    }

    private fun isMuted(memberId: String): Boolean {
        val member = PartyClient.state.value.members.firstOrNull { it.memberId == memberId }
        return (member?.let(::muteKey) ?: memberId) in muted.value
    }

    private class Speaker {
        val chunks = LinkedBlockingQueue<ByteArray>(10)
    }

    private val speakers = ConcurrentHashMap<String, Speaker>()
    @Volatile private var recording: Any? = null

    // ---------- Talking ----------

    /** The caller must already hold RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    fun startTalking() {
        val me = PartyClient.state.value.you?.memberId ?: return
        val session = Any()
        recording = session
        speaking.update { it + me }
        thread(name = "party-mic") {
            var mic: AudioRecord? = null
            var echo: AcousticEchoCanceler? = null
            var noise: NoiseSuppressor? = null
            var opus: OpusEncoder? = null
            val pending = ArrayList<ByteArray>()
            try {
                val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val input = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, CHUNK_SAMPLES * 8),
                )
                mic = input
                check(input.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
                if (AcousticEchoCanceler.isAvailable()) echo = AcousticEchoCanceler.create(input.audioSessionId)?.apply { enabled = true }
                if (NoiseSuppressor.isAvailable()) noise = NoiseSuppressor.create(input.audioSessionId)?.apply { enabled = true }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    opus = runCatching { OpusEncoder() }
                        .onFailure { AppLog.error("Voice", "No Opus encoder, sending mu-law", it) }
                        .getOrNull()
                }
                input.startRecording()
                val samples = ShortArray(CHUNK_SAMPLES)
                while (recording === session && PartyClient.state.value.live) {
                    val read = input.read(samples, 0, samples.size)
                    if (read <= 0) break
                    val encoder = opus
                    if (encoder == null) {
                        PartyClient.sendVoice(ByteArray(read + 1) { if (it == 0) VOICE_MULAW else encode(samples[it - 1].toInt()) })
                    } else {
                        pending.addAll(encoder.encode(samples, read))
                        if (pending.size >= 3) {
                            PartyClient.sendVoice(bundle(pending))
                            pending.clear()
                        }
                    }
                }
                if (pending.isNotEmpty()) PartyClient.sendVoice(bundle(pending))
            } catch (failure: Exception) {
                AppLog.error("Voice", "Could not record", failure)
            } finally {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { opus?.release() }
                runCatching { echo?.release() }
                runCatching { noise?.release() }
                runCatching { mic?.stop() }
                runCatching { mic?.release() }
                // A newer press may already be recording.
                if (recording === session || recording == null) speaking.update { it - me }
            }
        }
    }

    fun stopTalking() {
        recording = null
        PartyClient.state.value.you?.memberId?.let { me -> speaking.update { it - me } }
    }

    // ---------- Listening ----------

    /** A frame from the server: the speaker's member id, then their audio. */
    fun receive(frame: ByteArray) {
        if (frame.size <= ID_BYTES) return
        val id = String(frame, 0, ID_BYTES, Charsets.US_ASCII)
        if (isMuted(id)) return
        val audio = frame.copyOfRange(ID_BYTES, frame.size)
        synchronized(speakers) {
            val speaker = speakers[id] ?: Speaker().also {
                speakers[id] = it
                play(id, it)
            }
            // When the network bunches up, drop the oldest audio so the delay does not grow.
            if (!speaker.chunks.offer(audio)) {
                speaker.chunks.poll()
                speaker.chunks.offer(audio)
            }
        }
    }

    private fun play(id: String, speaker: Speaker) {
        speaking.update { it + id }
        thread(name = "party-voice") {
            var track: AudioTrack? = null
            var trackRate = 0
            var opus: OpusDecoder? = null

            fun output(samples: ShortArray, rate: Int) {
                if (rate != trackRate) {
                    track?.release()
                    track = newTrack(rate).also { it.play() }
                    trackRate = rate
                }
                track?.write(samples, 0, samples.size)
            }

            try {
                while (true) {
                    val audio = speaker.chunks.poll(600, TimeUnit.MILLISECONDS)
                    if (audio == null) {
                        val done = synchronized(speakers) { speaker.chunks.isEmpty() && speakers.remove(id, speaker) }
                        if (done) break else continue
                    }
                    when (audio[0]) {
                        VOICE_OPUS -> {
                            val decoder = opus ?: OpusDecoder().also { opus = it }
                            unbundle(audio).forEach { packet -> decoder.decode(packet) { output(it, decoder.sampleRate) } }
                        }
                        VOICE_MULAW -> output(ShortArray(audio.size - 1) { decode(audio[it + 1]) }, RATE)
                    }
                }
                track?.stop()
            } catch (failure: Exception) {
                AppLog.error("Voice", "Could not play", failure)
            } finally {
                runCatching { opus?.release() }
                runCatching { track?.release() }
                synchronized(speakers) {
                    speakers.remove(id, speaker)
                    if (!speakers.containsKey(id)) speaking.update { it - id }
                }
            }
        }
    }

    private fun newTrack(rate: Int): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val minimum = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(format)
            // 120 ms: enough to ride over small gaps without adding much delay.
            .setBufferSizeInBytes(maxOf(minimum, rate * 2 * 120 / 1000))
            .build()
    }

    // ---------- G.711 mu-law ----------

    private fun encode(sample: Int): Byte {
        val sign = if (sample < 0) 0x80 else 0
        val magnitude = minOf(if (sample < 0) -sample else sample, 32_635) + 0x84
        val exponent = 24 - Integer.numberOfLeadingZeros(magnitude)
        val mantissa = (magnitude shr (exponent + 3)) and 0x0F
        return (sign or (exponent shl 4) or mantissa).inv().toByte()
    }

    private fun decode(byte: Byte): Short {
        val value = byte.toInt().inv() and 0xFF
        val exponent = (value shr 4) and 0x07
        val magnitude = ((((value and 0x0F) shl 3) + 0x84) shl exponent) - 0x84
        return (if (value and 0x80 != 0) -magnitude else magnitude).toShort()
    }
}
