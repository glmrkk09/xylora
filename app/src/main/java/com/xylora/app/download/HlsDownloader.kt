package com.xylora.app.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.xylora.app.data.local.DownloadEntity
import com.xylora.app.data.network.CronetClient
import com.xylora.app.playback.ExoBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

data class DownloadProgress(val doneBytes: Long, val totalBytes: Long, val speedBps: Long)

class DownloadPausedException : IOException("Paused")
class DownloadCancelledException : IOException("Cancelled")

/** Shared control flags for an in-flight download. */
class DownloadControl {
    val paused = AtomicBoolean(false)
    val cancelled = AtomicBoolean(false)
}

/**
 * Executes a download to an app-private file and reports progress.
 * - Single URL or muxed stream: raw HTTP copy with HTTP Range resume.
 * - Separate video + audio DASH streams: Media3 Transformer muxes them into one MP4.
 * - HLS manifest: Media3 Transformer remuxes/transcodes the manifest into MP4.
 */
class HlsDownloader(
    private val context: Context,
    private val http: CronetClient
) {

    /** Downloads a single URL with Range-based resume into [partFile]. */
    suspend fun downloadSingle(
        url: String,
        headers: Map<String, String>,
        partFile: File,
        control: DownloadControl,
        onProgress: (DownloadProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        partFile.parentFile?.mkdirs()
        var existing = if (partFile.exists()) partFile.length() else 0L
        var attempts = 0
        var total = existing
        while (true) {
            if (control.cancelled.get()) throw DownloadCancelledException()
            if (control.paused.get()) throw DownloadPausedException()
            val reqHeaders = LinkedHashMap<String, String>()
            reqHeaders.putAll(headers)
            if (existing > 0) reqHeaders["Range"] = "bytes=$existing-"
            val builder = okhttp3.Request.Builder().url(url)
            reqHeaders.forEach { (k, v) -> runCatching { builder.header(k, v) } }
            val call = http.okHttpClient.newCall(builder.build())
            var response: okhttp3.Response? = null
            try {
                response = call.execute()
                val code = response.code
                if (code != 200 && code != 206) {
                    if (code in 500..599 || code == 429 || code == 408) {
                        attempts++
                        if (attempts <= 4) {
                            kotlinx.coroutines.delay(1500L * attempts)
                            continue
                        }
                    }
                    throw IOException("HTTP $code while downloading")
                }
                val append = code == 206 && existing > 0
                if (!append) {
                    // Server ignored Range: restart from zero.
                    existing = 0L
                    partFile.delete()
                }
                val bodyLen = response.body?.contentLength() ?: -1L
                total = if (bodyLen > 0) existing + bodyLen else if (total > existing) total else 0L
                val body = response.body ?: throw IOException("Empty body")
                var lastReport = 0L
                var lastBytes = existing
                var lastTime = System.currentTimeMillis()
                FileOutputStream(partFile, append).use { out ->
                    val buffer = ByteArray(128 * 1024)
                    val input = body.byteStream()
                    while (true) {
                        if (control.cancelled.get()) {
                            call.cancel()
                            throw DownloadCancelledException()
                        }
                        if (control.paused.get()) {
                            call.cancel()
                            throw DownloadPausedException()
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        existing += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 350L) {
                            val elapsed = (now - lastTime).coerceAtLeast(1L)
                            val speed = ((existing - lastBytes) * 1000L / elapsed).coerceAtLeast(0L)
                            val totalOut = if (total > 0) total else 0L
                            onProgress(DownloadProgress(existing, totalOut, speed))
                            lastReport = now
                            lastBytes = existing
                            lastTime = now
                        }
                    }
                }
                onProgress(DownloadProgress(existing, if (total > 0) total else existing, 0L))
                return@withContext
            } catch (e: CancellationException) {
                runCatching { call.cancel() }
                throw e
            } catch (e: DownloadPausedException) {
                throw e
            } catch (e: DownloadCancelledException) {
                throw e
            } catch (e: IOException) {
                attempts++
                if (control.cancelled.get()) throw DownloadCancelledException()
                if (attempts > 4) throw e
                kotlinx.coroutines.delay(1200L * attempts)
            } finally {
                runCatching { response?.close() }
            }
        }
    }

    /**
     * Muxes separate video/audio streams (or an HLS manifest) into [outputFile] using
     * Media3 Transformer. Returns when the export completes.
     */
    suspend fun transformToMp4(
        videoUrl: String?,
        audioUrl: String?,
        hlsUrl: String? = null,
        videoMime: String = "video/mp4",
        audioMime: String = "audio/mp4",
        headers: Map<String, String>,
        outputFile: File,
        control: DownloadControl,
        onProgress: (DownloadProgress) -> Unit
    ) = withContext(Dispatchers.Main) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()
        val app = context.applicationContext
        val dataSourceFactory = ExoBuilder.plainHttpFactory(http, headersForMedia(headers))
        val loaderFactory = androidx.media3.transformer.DefaultAssetLoaderFactory(
            app,
            androidx.media3.transformer.DefaultDecoderFactory(app),
            androidx.media3.common.util.Clock.DEFAULT,
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                androidx.media3.datasource.DefaultDataSource.Factory(app, dataSourceFactory)
            ),
            androidx.media3.datasource.DataSourceBitmapLoader(app)
        )

        val sequences = ArrayList<androidx.media3.transformer.EditedMediaItemSequence>()
        if (!hlsUrl.isNullOrBlank()) {
            val item = androidx.media3.common.MediaItem.Builder()
                .setUri(hlsUrl)
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                .build()
            sequences.add(androidx.media3.transformer.EditedMediaItemSequence(androidx.media3.transformer.EditedMediaItem.Builder(item).build()))
        } else {
            if (!videoUrl.isNullOrBlank()) {
                val mime = if (videoMime.contains("webm", true)) androidx.media3.common.MimeTypes.VIDEO_WEBM else androidx.media3.common.MimeTypes.VIDEO_MP4
                val item = androidx.media3.common.MediaItem.Builder().setUri(videoUrl).setMimeType(mime).build()
                val edited = androidx.media3.transformer.EditedMediaItem.Builder(item).setRemoveAudio(true).build()
                sequences.add(androidx.media3.transformer.EditedMediaItemSequence(edited))
            }
            if (!audioUrl.isNullOrBlank()) {
                val mime = if (audioMime.contains("webm", true)) androidx.media3.common.MimeTypes.AUDIO_WEBM else androidx.media3.common.MimeTypes.AUDIO_MP4
                val item = androidx.media3.common.MediaItem.Builder().setUri(audioUrl).setMimeType(mime).build()
                val edited = androidx.media3.transformer.EditedMediaItem.Builder(item).setRemoveVideo(true).build()
                sequences.add(androidx.media3.transformer.EditedMediaItemSequence(edited))
            }
        }
        if (sequences.isEmpty()) throw IOException("No streams to download")

        val composition = androidx.media3.transformer.Composition.Builder(sequences).build()
        val completion = kotlinx.coroutines.CompletableDeferred<Unit>()
        val transformer = androidx.media3.transformer.Transformer.Builder(app)
            .setAssetLoaderFactory(loaderFactory)
            .setAudioMimeType(androidx.media3.common.MimeTypes.AUDIO_AAC)
            .setVideoMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
            .addListener(object : androidx.media3.transformer.Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: androidx.media3.transformer.ExportResult) {
                    completion.complete(Unit)
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: androidx.media3.transformer.ExportResult,
                    exportException: androidx.media3.transformer.ExportException
                ) {
                    completion.completeExceptionally(IOException(exportException.message ?: "Transformation failed", exportException))
                }
            })
            .build()

        val progressHolder = androidx.media3.transformer.ProgressHolder()
        var expectedBytes = 0L
        val progressJob = kotlinx.coroutines.GlobalScope.launch(Dispatchers.Main) {
            while (completion.isActive) {
                if (control.cancelled.get()) {
                    transformer.cancel()
                    completion.completeExceptionally(DownloadCancelledException())
                    break
                }
                if (control.paused.get()) {
                    transformer.cancel()
                    outputFile.delete()
                    completion.completeExceptionally(DownloadPausedException())
                    break
                }
                val state = transformer.getProgress(progressHolder)
                if (state == androidx.media3.transformer.Transformer.PROGRESS_STATE_AVAILABLE) {
                    val pct = progressHolder.progress.coerceIn(0, 100)
                    if (expectedBytes <= 0L && outputFile.exists() && pct > 5) {
                        expectedBytes = outputFile.length() * 100L / pct
                    }
                    val sizeNow = if (outputFile.exists()) outputFile.length() else 0L
                    onProgress(DownloadProgress(sizeNow, if (expectedBytes > sizeNow) expectedBytes else sizeNow, 0L))
                }
                kotlinx.coroutines.delay(500L)
            }
        }
        try {
            transformer.start(composition, outputFile.absolutePath)
            completion.await()
            val size = outputFile.length()
            onProgress(DownloadProgress(size, size, 0L))
        } finally {
            progressJob.cancel()
        }
    }

    private fun headersForMedia(headers: Map<String, String>): Map<String, String> {
        // Media3 data sources reject restricted headers only when set through MediaItem request
        // properties; factory-level defaults accept them all.
        return headers.filterKeys { it.lowercase() in setOf("user-agent", "accept-language", "cookie", "referer", "origin") }
            .ifEmpty { mapOf("Accept-Language" to "en-US,en;q=0.9") }
    }
}

