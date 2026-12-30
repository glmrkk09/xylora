package com.xylora.app.playback

import androidx.media3.common.Player
import com.xylora.app.data.repo.VideoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Persists playback position to Room every 5 seconds while playing, and once more on
 * pause/completion. Playback resumes later when progress is under 95%.
 */
class ProgressTracker(
    private val repo: VideoRepository,
    private val scope: CoroutineScope
) {
    private var job: Job? = null

    @Volatile
    private var lastSavedAt = 0L

    fun start(player: Player, videoIdProvider: () -> String?) {
        stop()
        job = scope.launch(Dispatchers.Main) { // ExoPlayer must be read on the main thread
            while (isActive) {
                delay(500L)
                if (player.isPlaying) {
                    val duration = player.duration
                    val position = player.currentPosition
                    val now = System.currentTimeMillis()
                    if (position > 0 && now - lastSavedAt >= 5_000L) {
                        lastSavedAt = now
                        videoIdProvider()?.let { id ->
                            withContext(Dispatchers.IO) { repo.saveProgress(id, position, if (duration > 0) duration else 0L) }
                        }
                    }
                }
            }
        }
    }

    suspend fun saveNow(player: Player, videoId: String?) {
        if (videoId.isNullOrBlank()) return
        val position = player.currentPosition
        val duration = player.duration
        if (position <= 0) return
        repo.saveProgress(videoId, position, if (duration > 0) duration else 0L)
        lastSavedAt = System.currentTimeMillis()
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
