package com.xylora.app.ui.player

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

internal class AudioClip(val format: MediaFormat, val samples: List<Pair<ByteArray, MediaCodec.BufferInfo>>)

private const val BLOCK = 256 * 1024

/**
 * Reads through the player's own data source, so cached and offline songs work.
 * It reads in blocks and keeps recent ones: the extractor makes many small jumps,
 * and reopening the connection for each one is very slow.
 */
@OptIn(UnstableApi::class)
private class PlayerBytes(private val factory: DataSource.Factory, private val uri: Uri) : MediaDataSource() {
    private var source: DataSource? = null
    private var next = -1L
    private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > 32
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        val index = position / BLOCK
        val block = blocks[index] ?: load(index * BLOCK).also { blocks[index] = it }
        val from = (position - index * BLOCK).toInt()
        if (from >= block.size) return -1
        val count = minOf(size, block.size - from)
        System.arraycopy(block, from, buffer, offset, count)
        return count
    }

    private fun load(start: Long): ByteArray {
        if (start != next || source == null) {
            disconnect()
            val opened = factory.createDataSource()
            source = opened
            opened.open(DataSpec.Builder().setUri(uri).setPosition(start).build())
            next = start
        }
        val data = ByteArray(BLOCK)
        var filled = 0
        while (filled < BLOCK) {
            val count = source!!.read(data, filled, BLOCK - filled)
            if (count < 0) break
            filled += count
        }
        next += filled
        return if (filled == BLOCK) data else data.copyOf(filled)
    }

    override fun getSize() = -1L

    private fun disconnect() {
        runCatching { source?.close() }
        source = null
    }

    override fun close() {
        disconnect()
        blocks.clear()
    }
}

/** Cuts the sung parts (start to length, in ms) out of the song and re-encodes them as AAC. */
internal fun readClip(factory: DataSource.Factory, uri: Uri, parts: List<Pair<Long, Long>>): AudioClip {
    // Lines sung back to back become one piece, so there is no cut between them.
    val joined = mutableListOf<Pair<Long, Long>>()
    for ((start, length) in parts) {
        val last = joined.lastOrNull()
        if (last != null && last.first + last.second == start) joined[joined.lastIndex] = last.first to last.second + length
        else joined.add(start to length)
    }
    val bytes = PlayerBytes(factory, uri)
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    val pcm = ByteArrayOutputStream()
    var rate = 44_100
    var channels = 2
    try {
        extractor.setDataSource(bytes)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
        }
        extractor.selectTrack(track)
        val input = extractor.getTrackFormat(track)
        rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!).also { decoder = it }
        codec.configure(input, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        for ((startMs, lengthMs) in joined) {
            extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec.flush()
            val piece = ByteArrayOutputStream()
            var wanted = -1
            var inputDone = false
            var idle = 0
            while (wanted < 0 || piece.size() < wanted) {
                if (!inputDone) {
                    val id = codec.dequeueInputBuffer(0)
                    if (id >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(id)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(id, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(id, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val id = codec.dequeueOutputBuffer(info, 5_000)
                if (id == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (id >= 0) {
                    idle = 0
                    val step = channels * 2
                    if (wanted < 0) wanted = (lengthMs * rate / 1000).toInt() * step
                    val early = ((startMs * 1000 - info.presentationTimeUs) * rate / 1_000_000).coerceAtLeast(0) * step
                    if (early < info.size) {
                        val data = ByteArray(info.size - early.toInt())
                        codec.getOutputBuffer(id)!!.apply { position(info.offset + early.toInt()) }.get(data)
                        piece.write(data, 0, minOf(data.size, wanted - piece.size()))
                    }
                    codec.releaseOutputBuffer(id, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else {
                    check(++idle < 1000) { "Decoder stalled" }
                }
            }
            check(wanted > 0) { "No audio decoded" }
            val cut = piece.toByteArray().copyOf(wanted)
            fade(cut, channels, rate / 50)
            pcm.write(cut)
        }
    } finally {
        runCatching { decoder?.release() }
        extractor.release()
        bytes.close()
    }
    return toAac(pcm.toByteArray(), rate, channels)
}

private fun fade(data: ByteArray, channels: Int, length: Int) {
    val samples = ByteBuffer.wrap(data).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
    val frames = samples.limit() / channels
    for (i in 0 until minOf(length, frames / 2)) {
        val gain = i.toFloat() / length
        for (c in 0 until channels) {
            for (at in intArrayOf(i * channels + c, (frames - 1 - i) * channels + c)) {
                samples.put(at, (samples.get(at) * gain).toInt().toShort())
            }
        }
    }
}

private fun toAac(pcm: ByteArray, rate: Int, channels: Int): AudioClip {
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val info = MediaCodec.BufferInfo()
        val samples = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()
        var output: MediaFormat? = null
        var sent = 0
        var inputDone = false
        var idle = 0
        while (true) {
            if (!inputDone) {
                val id = codec.dequeueInputBuffer(0)
                if (id >= 0) {
                    val buffer = codec.getInputBuffer(id)!!
                    val step = channels * 2
                    val size = minOf(buffer.capacity() / step * step, pcm.size - sent)
                    buffer.put(pcm, sent, size)
                    val time = sent.toLong() / step * 1_000_000 / rate
                    sent += size
                    inputDone = size == 0
                    codec.queueInputBuffer(id, 0, size, time, if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                }
            }
            val id = codec.dequeueOutputBuffer(info, 5_000)
            if (id == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                output = codec.outputFormat
            } else if (id >= 0) {
                idle = 0
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val data = ByteArray(info.size)
                    codec.getOutputBuffer(id)!!.apply { position(info.offset) }.get(data)
                    samples.add(data to MediaCodec.BufferInfo().apply { set(0, data.size, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()) })
                }
                codec.releaseOutputBuffer(id, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else {
                check(++idle < 1000) { "Audio encoder stalled" }
            }
        }
        return AudioClip(output!!, samples)
    } finally {
        codec.release()
    }
}
