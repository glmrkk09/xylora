package com.xylora.app.download

import com.xylora.app.AppLog
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.xylora.app.data.local.DownloadEntity
import com.xylora.app.data.network.JsonCodec
import com.xylora.app.di.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Executes one queued download row from Room with pause/resume/cancel support. */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val graph = AppGraph.from(applicationContext)
        val dao = graph.db.downloadDao()
        val entity = dao.get(id) ?: return Result.success()
        if (entity.state == DownloadEntity.DONE || entity.state == DownloadEntity.PAUSED) return Result.success()

        var current = entity
        try {
            // Resolve stream URLs on demand if the enqueue step didn't have them yet.
            if (current.videoUrl.isBlank() && current.audioUrl.isBlank()) {
                val maxH = current.quality.filter { it.isDigit() }.toIntOrNull() ?: 1080
                val info = graph.repo.resolveForDownload(current.videoId, maxH) ?: error("Could not resolve stream")
                val (video, audio) = info.bestDownloadPair(maxH)
                val headers = LinkedHashMap<String, String>()
                headers.putAll(info.headers)
                video?.headers?.let { headers.putAll(it) }
                audio?.headers?.let { headers.putAll(it) }
                val chosen = video
                current = current.copy(
                    videoUrl = chosen?.url ?: info.hlsUrl,
                    audioUrl = audio?.url ?: "",
                    videoMime = chosen?.mimeType ?: "video/mp4",
                    audioMime = audio?.mimeType ?: "audio/mp4",
                    headersJson = JsonCodec.encodeHeaders(headers),
                    quality = chosen?.height?.let { "${it}p" } ?: current.quality,
                    bytesTotal = (chosen?.contentLength ?: 0L) + (audio?.contentLength ?: 0L)
                )
                dao.upsert(current)
            }

            dao.setState(id, DownloadEntity.ACTIVE, null)
            DownloadService.startTracking(applicationContext, current.title)

            val dir = File(applicationContext.filesDir, "downloads").apply { mkdirs() }
            val partFile = File(dir, "$id.part")
            val mergedFile = File(dir, "$id.mp4")
            val control = DownloadControl()
            var headers = JsonCodec.decodeHeaders(current.headersJson)

            var cancelledLocally = false
            val cancelJob = kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) {
                while (true) {
                    delay(400)
                    val row = dao.get(id)
                    if (row == null) {
                        control.cancelled.set(true)
                        cancelledLocally = true
                        break
                    }
                    if (row.state == DownloadEntity.PAUSED) control.paused.set(true)
                    if (row.state == DownloadEntity.QUEUED && current.state == DownloadEntity.ACTIVE) control.paused.set(true)
                }
            }

            var lastDbUpdate = 0L
            val progressHandler: (DownloadProgress) -> Unit = { p ->
                val now = System.currentTimeMillis()
                if (now - lastDbUpdate >= 500L) {
                    lastDbUpdate = now
                    kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) {
                        val existing = dao.get(id)
                        if (existing != null && existing.state == DownloadEntity.ACTIVE) {
                            dao.updateProgress(id, p.doneBytes, if (p.totalBytes > 0) p.totalBytes else existing.bytesTotal, p.speedBps)
                        }
                    }
                    DownloadService.update(applicationContext, current.title, p.doneBytes, p.totalBytes, p.speedBps)
                }
            }

            val videoFile = File(dir, "$id.video")
            val audioFile = File(dir, "$id.audio")
            try {
                var refreshes = 0
                while (true) {
                    try {
                        fetchMedia(graph, current, headers, videoFile, audioFile, partFile, mergedFile, control, progressHandler)
                        break
                    } catch (e: ExpiredLinkException) {
                        // Same picture height from a new link; finished pieces are kept.
                        current = newLinks(graph, current, refreshes++) ?: throw e
                        headers = JsonCodec.decodeHeaders(current.headersJson)
                        dao.upsert(current.copy(state = DownloadEntity.ACTIVE))
                    }
                }
            } finally {
                cancelJob.cancel()
            }

            // Check for pause/cancel that raced with completion.
            val latest = dao.get(id)
            if (control.paused.get() || latest?.state == DownloadEntity.PAUSED) {
                dao.setState(id, DownloadEntity.PAUSED, null)
                DownloadService.stop(applicationContext)
                return Result.success()
            }
            if (control.cancelled.get() || cancelledLocally || latest == null) {
                deleteWorkFiles(applicationContext, id)
                DownloadService.stop(applicationContext)
                return Result.success()
            }

            val size = mergedFile.length()
            dao.updateProgress(id, size, size, 0L)
            val settings = graph.prefs.current()
            val displayName = MediaStoreWriter.sanitizeFileName("${current.title} - ${current.quality}")
            val savedLocation = withContext(Dispatchers.IO) {
                MediaStoreWriter.exportCompleted(
                    applicationContext,
                    id,
                    settings.downloadFolder.takeIf { it.isNotBlank() },
                    mergedFile,
                    displayName,
                    current.playlistName
                )
            }
            deleteWorkFiles(applicationContext, id)
            dao.setPath(id, savedLocation)
            dao.setState(id, DownloadEntity.DONE, null)
            DownloadService.stop(applicationContext)
            DownloadScheduler.dispatch(applicationContext)
            return Result.success()
        } catch (e: DownloadPausedException) {
            dao.setState(id, DownloadEntity.PAUSED, null)
            DownloadService.stop(applicationContext)
            return Result.success()
        } catch (e: DownloadCancelledException) {
            dao.delete(id)
            deleteWorkFiles(applicationContext, id)
            DownloadService.stop(applicationContext)
            DownloadScheduler.dispatch(applicationContext)
            return Result.success()
        } catch (e: Throwable) {
            val message = e.message ?: "Download failed"
            AppLog.error("Download", "Failed: ${current.title}", e)
            dao.setState(id, DownloadEntity.FAILED, message)
            DownloadService.stop(applicationContext)
            DownloadScheduler.dispatch(applicationContext)
            return Result.failure()
        }
    }

    private suspend fun fetchMedia(
        graph: AppGraph,
        current: DownloadEntity,
        headers: Map<String, String>,
        videoFile: File,
        audioFile: File,
        partFile: File,
        mergedFile: File,
        control: DownloadControl,
        onProgress: (DownloadProgress) -> Unit
    ) {
        val parallel = ParallelDownloader(graph.http)
        val single = HlsDownloader(applicationContext, graph.http)
        if (current.audioUrl.isNotBlank()) {
            val video = ParallelDownloader.Part(current.videoUrl, videoFile)
            val audio = ParallelDownloader.Part(current.audioUrl, audioFile)
            try {
                parallel.download(listOf(video, audio), headers, control, onProgress)
            } catch (e: NoRangeException) {
                single.transformToMp4(
                    videoUrl = current.videoUrl,
                    audioUrl = current.audioUrl,
                    videoMime = current.videoMime,
                    audioMime = current.audioMime,
                    headers = headers,
                    outputFile = mergedFile,
                    control = control,
                    onProgress = onProgress
                )
                return
            }
            try {
                withContext(Dispatchers.IO) { Mp4Remuxer.merge(videoFile, audioFile, mergedFile, control) }
            } catch (e: DownloadPausedException) {
                throw e
            } catch (e: DownloadCancelledException) {
                throw e
            } catch (e: Exception) {
                // Formats MP4 can't hold as they are (some WebM) still need converting.
                AppLog.error("Download", "Quick merge failed, converting instead: ${current.title}", e)
                single.transformToMp4(
                    videoUrl = android.net.Uri.fromFile(videoFile).toString(),
                    audioUrl = android.net.Uri.fromFile(audioFile).toString(),
                    videoMime = current.videoMime,
                    audioMime = current.audioMime,
                    headers = headers,
                    outputFile = mergedFile,
                    control = control,
                    onProgress = {}
                )
            }
        } else {
            val finished = try {
                parallel.download(listOf(ParallelDownloader.Part(current.videoUrl, videoFile)), headers, control, onProgress)
                videoFile
            } catch (e: NoRangeException) {
                single.downloadSingle(current.videoUrl, headers, partFile, control, onProgress)
                partFile
            }
            mergedFile.delete()
            if (!finished.renameTo(mergedFile)) {
                finished.copyTo(mergedFile, overwrite = true)
                finished.delete()
            }
        }
    }

    private suspend fun newLinks(graph: AppGraph, current: DownloadEntity, turn: Int): DownloadEntity? {
        if (turn >= 3) return null
        val height = current.quality.filter { it.isDigit() }.toIntOrNull() ?: 1080
        val info = graph.resolver.resolveFresh(current.videoId, turn, height) {
            (it.bestDownloadPair(height).first?.height ?: 0) >= height
        } ?: return null
        val (video, audio) = info.bestDownloadPair(height)
        if (video == null) return null
        val headers = LinkedHashMap<String, String>()
        headers.putAll(info.headers)
        headers.putAll(video.headers)
        audio?.headers?.let { headers.putAll(it) }
        return current.copy(
            videoUrl = video.url,
            audioUrl = audio?.url ?: "",
            videoMime = video.mimeType,
            audioMime = audio?.mimeType ?: "audio/mp4",
            headersJson = JsonCodec.encodeHeaders(headers)
        )
    }

    companion object {
        fun deleteWorkFiles(context: Context, id: String) {
            File(context.filesDir, "downloads").listFiles()
                ?.filter { it.name.startsWith("$id.") }
                ?.forEach { it.delete() }
        }

        const val KEY_ID = "download_id"
        const val WORK_PREFIX = "vitreo_download_"
    }
}
