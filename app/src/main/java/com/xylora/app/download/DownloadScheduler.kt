package com.xylora.app.download

import com.xylora.app.AppLog
import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.xylora.app.data.local.DownloadEntity
import com.xylora.app.data.network.JsonCodec
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Queue manager: persists a download row, then starts up to settings.parallelDownloads
 * workers at a time; each finished worker calls dispatch() to pull the next queued row.
 */
object DownloadScheduler {

    /** Creates a DownloadEntity from a resolved StreamInfo and queues it immediately. */
    suspend fun enqueue(
        context: Context,
        info: StreamInfo,
        qualityPref: String = "1080"
    ): String = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        val maxH = qualityPref.filter { it.isDigit() }.toIntOrNull() ?: 1080
        // The player's info is audio only; fetch the picture before picking streams.
        @Suppress("NAME_SHADOWING")
        val info = if (info.videoStreams.isNotEmpty() || info.muxedStreams.isNotEmpty()) info else {
            graph.repo.resolveForDownload(info.videoId, maxH)?.let { found ->
                found.copy(
                    title = info.title.ifBlank { found.title },
                    channelName = info.channelName.ifBlank { found.channelName },
                    thumbnailUrl = info.thumbnailUrl.ifBlank { found.thumbnailUrl }
                )
            } ?: info
        }
        val (video, audio) = info.bestDownloadPair(maxH)
        val headers = LinkedHashMap<String, String>()
        headers.putAll(info.headers)
        video?.headers?.let { headers.putAll(it) }
        audio?.headers?.let { headers.putAll(it) }
        val chosenHeight = video?.height ?: 0
        val qualityLabel = if (chosenHeight > 0) "${chosenHeight}p" else qualityPref
        val id = UUID.randomUUID().toString()
        val effectiveVideoUrl = video?.url ?: info.hlsUrl
        val entity = DownloadEntity(
            id = id,
            videoId = info.videoId,
            title = info.title.ifBlank { info.videoId },
            quality = qualityLabel,
            state = if (video == null && info.hlsUrl.isBlank()) DownloadEntity.FAILED else DownloadEntity.QUEUED,
            bytesTotal = (video?.contentLength ?: 0L) + (audio?.contentLength ?: 0L),
            createdAt = System.currentTimeMillis(),
            error = if (video == null && info.hlsUrl.isBlank()) "No downloadable stream found" else null,
            channelName = info.channelName,
            thumbnailUrl = info.thumbnailUrl,
            durationSec = info.durationSec,
            videoUrl = effectiveVideoUrl,
            audioUrl = audio?.url ?: "",
            videoMime = video?.mimeType ?: "video/mp4",
            audioMime = audio?.mimeType ?: "audio/mp4",
            headersJson = JsonCodec.encodeHeaders(headers),
            updatedAt = System.currentTimeMillis()
        )
        graph.db.downloadDao().upsert(entity)
        entity.error?.let { AppLog.error("Download", "$it: ${entity.title}") }
        if (entity.state == DownloadEntity.QUEUED) {
            dispatch(context)
        }
        id
    }

    /** Queues [videos] from a playlist, skipping ones already downloaded or waiting. */
    suspend fun enqueuePlaylist(
        context: Context,
        playlistName: String,
        videos: List<VideoItem>,
        qualityPref: String
    ): Int = withContext(Dispatchers.IO) {
        val dao = AppGraph.from(context).db.downloadDao()
        val have = dao.videoIdsInUse().toHashSet()
        val height = qualityPref.filter { it.isDigit() }.toIntOrNull() ?: 1080
        val start = System.currentTimeMillis()
        val rows = videos.filter { have.add(it.id) }.mapIndexed { index, video ->
            DownloadEntity(
                id = UUID.randomUUID().toString(),
                videoId = video.id,
                title = video.title.ifBlank { video.id },
                quality = "${height}p",
                createdAt = start + index,
                channelName = video.channelName,
                thumbnailUrl = video.thumbnailUrl,
                durationSec = video.durationSec,
                updatedAt = start,
                playlistName = playlistName
            )
        }
        if (rows.isNotEmpty()) {
            dao.upsertAll(rows)
            dispatch(context)
        }
        rows.size
    }

    /** Starts queued downloads up to the configured parallelism limit. */
    suspend fun dispatch(context: Context) = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        val dao = graph.db.downloadDao()
        val settings = graph.prefs.current()
        val active = dao.queuedOrActive().count { it.state == DownloadEntity.ACTIVE }
        val slots = (settings.parallelDownloads.coerceIn(1, 5) - active).coerceAtLeast(0)
        if (slots == 0) return@withContext
        val next = dao.nextQueued(slots)
        val network = if (settings.wifiOnlyDownloads) NetworkType.UNMETERED else NetworkType.CONNECTED
        val constraints = Constraints.Builder().setRequiredNetworkType(network).build()
        for (item in next) {
            dao.setState(item.id, DownloadEntity.ACTIVE, null)
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(Data.Builder().putString(DownloadWorker.KEY_ID, item.id).build())
                .setConstraints(constraints)
                .addTag("vitreo_download")
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                DownloadWorker.WORK_PREFIX + item.id,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
        if (next.isNotEmpty()) {
            DownloadService.startTracking(context.applicationContext, next.first().title)
        }
    }

    suspend fun hideExisting(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val dao = AppGraph.from(app).db.downloadDao()
        dao.completed().forEach { row ->
            val hidden = MediaStoreWriter.hideExisting(app, row.id, row.path) ?: return@forEach
            dao.setPath(row.id, hidden)
            MediaStoreWriter.delete(app, row.path)
        }
    }

    suspend fun pause(context: Context, id: String) = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        graph.db.downloadDao().setState(id, DownloadEntity.PAUSED, null)
        dispatch(context)
    }

    suspend fun resume(context: Context, id: String) = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        graph.db.downloadDao().setState(id, DownloadEntity.QUEUED, null)
        dispatch(context)
    }

    suspend fun cancel(context: Context, id: String) = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(DownloadWorker.WORK_PREFIX + id)
        graph.db.downloadDao().get(id)?.let { MediaStoreWriter.delete(context.applicationContext, it.path) }
        graph.db.downloadDao().delete(id)
        DownloadWorker.deleteWorkFiles(context.applicationContext, id)
        dispatch(context)
    }

    suspend fun retry(context: Context, id: String) = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        graph.db.downloadDao().setState(id, DownloadEntity.QUEUED, null)
        dispatch(context)
    }

    suspend fun cancelAll(context: Context) = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        val all = graph.db.downloadDao().queuedOrActive()
        all.forEach { row ->
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(DownloadWorker.WORK_PREFIX + row.id)
            graph.db.downloadDao().delete(row.id)
            DownloadWorker.deleteWorkFiles(context.applicationContext, row.id)
        }
        DownloadService.stop(context.applicationContext)
    }

    suspend fun clearCompleted(context: Context) = withContext(Dispatchers.IO) {
        val dao = AppGraph.from(context).db.downloadDao()
        dao.completed().forEach { MediaStoreWriter.delete(context.applicationContext, it.path) }
        dao.deleteCompleted()
    }
}
