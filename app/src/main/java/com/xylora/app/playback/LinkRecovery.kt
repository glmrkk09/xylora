package com.xylora.app.playback

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.xylora.app.AppLog
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.SubtitleTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/**
 * When a stream link stops working, quietly fetches a new one and carries on from the same
 * position at the same quality. Attached to the player itself, so it also covers the mini
 * player and background playback. The error card only appears once every attempt has failed.
 */
@OptIn(UnstableApi::class)
object LinkRecovery : Player.Listener {

    private const val MAX_ATTEMPTS = 6
    private const val HEALTHY_MS = 15_000L
    private val WAITS_MS = longArrayOf(0L, 500L, 1_500L, 3_000L, 6_000L, 10_000L)

    private class Request(val info: StreamInfo, val cap: Int, val subtitles: List<SubtitleTrack>)

    /** New links for the video now playing. */
    val refreshed = MutableSharedFlow<StreamInfo>(extraBufferCapacity = 4)

    /** Error text, sent only when recovery has run out of attempts. */
    val gaveUp = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** True while a failed stream is being replaced. */
    var handling = false
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var request: Request? = null
    private var job: Job? = null
    private var attempts = 0
    private var readyAt = 0L

    fun attach(context: Context, exo: ExoPlayer) {
        appContext = context.applicationContext
        player = exo
        exo.addListener(this)
    }

    /** Called every time a stream is loaded, so there is something to rebuild from. */
    fun remember(info: StreamInfo, cap: Int, subtitles: List<SubtitleTrack>) {
        job?.cancel()
        handling = false
        attempts = 0
        readyAt = 0L
        request = Request(info, cap, subtitles)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) {
            handling = false
            readyAt = SystemClock.elapsedRealtime()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        // A stream that played well for a while earns a fresh set of attempts.
        if (readyAt > 0 && SystemClock.elapsedRealtime() - readyAt > HEALTHY_MS) attempts = 0
        readyAt = 0L
        val current = request
        handling = current != null && isLinkError(error) && isStillPlaying(current) && attempts < MAX_ATTEMPTS
        if (handling && current != null) {
            val ctx = appContext ?: return
            val graph = AppGraph.from(ctx)
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
                // A refused link is usually that client's fault, not the IP's: bench the
                // client and keep the connection instead of switching to a public proxy.
                graph.resolver.onRefused(current.info)
            } else if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) {
                graph.rotator.onTransportFailure()
            }
            if (error.errorCode != PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || !graph.rotator.reroutes()) {
                graph.rotator.alert("Playback error", "", "Retrying the stream…")
            }
            recover(current, error.errorCodeName)
        }
    }

    private fun isLinkError(error: PlaybackException) = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> true
        else -> false
    }

    private fun isStillPlaying(current: Request) =
        player?.currentMediaItem?.mediaId == current.info.videoId

    private fun recover(current: Request, reason: String) {
        job?.cancel()
        job = scope.launch {
            val context = appContext ?: return@launch
            val graph = AppGraph.from(context)
            val videoId = current.info.videoId
            while (attempts < MAX_ATTEMPTS) {
                delay(WAITS_MS[attempts])
                val turn = attempts++
                // Playback is audio only, so any answer with something to hear will do.
                val fresh = graph.resolver.resolveFresh(videoId, turn) {
                    it.audioStreams.isNotEmpty() || it.muxedStreams.isNotEmpty() || it.hlsUrl.isNotBlank()
                }
                val exo = player ?: return@launch
                if (!isStillPlaying(current)) {
                    handling = false
                    return@launch
                }
                if (fresh == null) continue

                // The caption file is already saved on the phone.
                val tracks = current.subtitles
                // Keep the title and artwork already on screen; only the links are replaced.
                val merged = current.info.copy(
                    videoStreams = fresh.videoStreams,
                    audioStreams = fresh.audioStreams,
                    muxedStreams = fresh.muxedStreams,
                    subtitles = fresh.subtitles,
                    hlsUrl = fresh.hlsUrl,
                    dashUrl = fresh.dashUrl,
                    headers = fresh.headers,
                    source = fresh.source
                )
                val source = ExoBuilder.buildMediaSource(context, graph.http, merged, current.cap, tracks)
                    ?: continue
                request = Request(merged, current.cap, tracks)
                exo.setMediaSource(source, exo.currentPosition.coerceAtLeast(0L))
                exo.prepare()
                refreshed.tryEmit(merged)
                return@launch
            }
            handling = false
            AppLog.error("Playback", "Gave up on video $videoId after $MAX_ATTEMPTS new links")
            gaveUp.tryEmit(reason)
        }
    }
}
