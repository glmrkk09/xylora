package com.xylora.app.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Joins a video file and an audio file into one MP4 by copying their samples. Nothing is
 * decoded or re-encoded, so it is quick, light on the CPU and keeps the original quality.
 */
object Mp4Remuxer {

    private class Track(val extractor: MediaExtractor, val format: MediaFormat) {
        var target = -1
    }

    fun merge(video: File, audio: File, output: File, control: DownloadControl) {
        output.delete()
        val extractors = ArrayList<MediaExtractor>()
        var muxer: MediaMuxer? = null
        var finished = false
        try {
            val tracks = listOf(video to "video/", audio to "audio/").map { (file, kind) ->
                val extractor = MediaExtractor().also { extractors.add(it) }
                extractor.setDataSource(file.absolutePath)
                val index = (0 until extractor.trackCount).first {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(kind)
                }
                extractor.selectTrack(index)
                Track(extractor, extractor.getTrackFormat(index))
            }
            val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            tracks.forEach { it.target = writer.addTrack(it.format) }
            writer.start()

            val largest = tracks.maxOf {
                if (it.format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            }
            val buffer = ByteBuffer.allocateDirect(maxOf(largest, 8 * 1024 * 1024))
            val info = MediaCodec.BufferInfo()
            while (true) {
                if (control.cancelled.get()) throw DownloadCancelledException()
                if (control.paused.get()) throw DownloadPausedException()
                // Whichever track is furthest behind goes next, keeping the two interleaved.
                val track = tracks.filter { it.extractor.sampleTrackIndex >= 0 }
                    .minByOrNull { it.extractor.sampleTime } ?: break
                val size = track.extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val flags = if (track.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                info.set(0, size, track.extractor.sampleTime.coerceAtLeast(0L), flags)
                writer.writeSampleData(track.target, buffer, info)
                track.extractor.advance()
            }
            writer.stop()
            finished = true
        } finally {
            runCatching { muxer?.release() }
            extractors.forEach { runCatching { it.release() } }
            if (!finished) output.delete()
        }
    }
}
