package com.xylora.app.party

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The first byte of a voice payload says how the rest is coded. */
internal const val VOICE_MULAW: Byte = 0
internal const val VOICE_OPUS: Byte = 1

/** 16 kHz mono PCM to Opus. Android can only encode Opus from version 10. */
@RequiresApi(Build.VERSION_CODES.Q)
internal class OpusEncoder {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()
    private var samplesIn = 0L

    init {
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 16_000, 1)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 16_000)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4_096)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (failure: Exception) {
            codec.release()
            throw failure
        }
    }

    /** Returns whatever Opus packets are ready, which may be none yet. */
    fun encode(samples: ShortArray, count: Int): List<ByteArray> {
        val index = codec.dequeueInputBuffer(10_000)
        if (index >= 0) {
            val buffer = codec.getInputBuffer(index)!!
            buffer.clear()
            buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(samples, 0, count)
            codec.queueInputBuffer(index, 0, count * 2, samplesIn * 1_000_000 / 16_000, 0)
            samplesIn += count
        }
        val packets = ArrayList<ByteArray>()
        while (true) {
            val out = codec.dequeueOutputBuffer(info, 0)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (out < 0) break
            // The stream header is rebuilt by the listener, so it is not sent.
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val buffer = codec.getOutputBuffer(out)!!
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                packets.add(ByteArray(info.size).also { buffer.get(it) })
            }
            codec.releaseOutputBuffer(out, false)
        }
        return packets
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
    }
}

/** Several packets travel together as [type][length, packet]..., to save on network overhead. */
internal fun bundle(packets: List<ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(VOICE_OPUS.toInt())
    packets.forEach {
        out.write(it.size shr 8)
        out.write(it.size and 0xFF)
        out.write(it)
    }
    return out.toByteArray()
}

internal fun unbundle(payload: ByteArray): List<ByteArray> {
    val packets = ArrayList<ByteArray>()
    var at = 1
    while (at + 2 <= payload.size) {
        val size = ((payload[at].toInt() and 0xFF) shl 8) or (payload[at + 1].toInt() and 0xFF)
        at += 2
        if (size == 0 || at + size > payload.size) break
        packets.add(payload.copyOfRange(at, at + size))
        at += size
    }
    return packets
}

internal class OpusDecoder {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()
    private var packetsIn = 0L

    /** The rate of the decoded audio; Android decides it, usually 48 kHz. */
    var sampleRate = 48_000
        private set

    init {
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48_000, 1)
            val header = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
                .put("OpusHead".toByteArray()).put(1).put(1).putShort(312).putInt(16_000).putShort(0).put(0)
            header.flip()
            format.setByteBuffer("csd-0", header)
            format.setByteBuffer("csd-1", nanos(6_500_000))
            format.setByteBuffer("csd-2", nanos(80_000_000))
            codec.configure(format, null, null, 0)
            codec.start()
        } catch (failure: Exception) {
            codec.release()
            throw failure
        }
    }

    private fun nanos(value: Long): ByteBuffer =
        ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(value).apply { flip() }

    fun decode(packet: ByteArray, play: (ShortArray) -> Unit) {
        val index = codec.dequeueInputBuffer(10_000)
        if (index >= 0) {
            val buffer = codec.getInputBuffer(index)!!
            buffer.clear()
            buffer.put(packet)
            codec.queueInputBuffer(index, 0, packet.size, packetsIn++ * 20_000, 0)
        }
        var wait = 10_000L
        while (true) {
            val out = codec.dequeueOutputBuffer(info, wait)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                sampleRate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                continue
            }
            if (out < 0) break
            if (info.size > 0) {
                val buffer = codec.getOutputBuffer(out)!!
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                val samples = ShortArray(info.size / 2)
                buffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(samples)
                play(samples)
            }
            codec.releaseOutputBuffer(out, false)
            wait = 0
        }
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
    }
}
