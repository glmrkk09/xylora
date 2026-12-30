package com.xylora.app.playback

import com.xylora.app.AppLog
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.xylora.app.MainActivity
import com.xylora.app.R
import com.xylora.app.data.local.LIKED_ID
import com.xylora.app.data.local.toggleLiked
import com.xylora.app.di.AppGraph
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.xylora.app.download.MediaStoreWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** What the skip buttons do. Next belongs to the service so it works with or without a screen. */
object PlaybackControls {
    var previous: (() -> Unit)? = null
    var shuffle = false
    /** Plays the next track, instantly when it is already queued. */
    var background: (() -> Unit)? = null
    /** True only while the player screen is actually on screen. */
    var uiVisible = false
    /** Call when the queue, shuffle or suggestions change. */
    var replan: (() -> Unit)? = null
    var related: List<com.xylora.app.domain.VideoItem> = emptyList()
    /** Details of the track the service switched to, so the screen can show it without loading. */
    var current: com.xylora.app.domain.StreamInfo? = null
    val history = mutableListOf<String>()
}

/** The player only ever holds one video, so next and previous are supplied here. */
@OptIn(UnstableApi::class)
private class SkipPlayer(player: Player) : ForwardingPlayer(player) {
    private val skips = intArrayOf(
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
    )

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon().addAll(*skips).build()

    override fun isCommandAvailable(command: Int) = command in skips || super.isCommandAvailable(command)

    override fun seekToNext() { skipNext() }
    override fun seekToNextMediaItem() { skipNext() }

    private fun skipNext() { PlaybackControls.background?.invoke() }
    override fun seekToPrevious() { PlaybackControls.previous?.invoke() }
    override fun seekToPreviousMediaItem() { PlaybackControls.previous?.invoke() }
}

/**
 * Foreground media session service: background playback, lock-screen and notification
 * controls, headphone disconnect handling (via ExoPlayer's becoming-noisy support).
 * The service and the UI share the single ExoPlayer in [ExoBuilder].
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val library by lazy { AppGraph.from(this).db.libraryDao() }
    private var likedIds = emptySet<String>()

    private var stopOnSwipe = true
    private var autoplay = true

    private var queueing: kotlinx.coroutines.Job? = null
    private var plannedKey: Any? = null
    private var skipWhenQueued = false
    private var pendingInfo: com.xylora.app.domain.StreamInfo? = null

    private fun partyGuest(): Boolean {
        val party = com.xylora.app.party.PartyClient.state.value
        return party.inParty && party.you?.isHost != true
    }

    /** The next song people lined up in the room, which beats playlists and recommendations. */
    private fun roomNext(id: String): com.xylora.app.domain.VideoItem? {
        val party = com.xylora.app.party.PartyClient.state.value
        if (!party.inParty) return null
        val track = party.queue.items.firstOrNull { it.videoId != id } ?: return null
        return com.xylora.app.domain.VideoItem(
            id = track.videoId,
            title = track.title,
            channelName = track.artist,
            thumbnailUrl = track.thumbnailUrl.orEmpty(),
            durationSec = ((track.durationMs ?: 0L) / 1000L).toInt(),
        )
    }

    private fun pickNext(id: String): com.xylora.app.domain.VideoItem? {
        roomNext(id)?.let { return it }
        val songs = PlaybackControls.related.filter { it.id != id && !it.isShort }
        val fresh = songs.filter { it.id !in PlaybackControls.history }.ifEmpty { songs }
        val random = PlaybackControls.shuffle
        if (id in PlayQueue) {
            val queued = if (random) PlayQueue.items.filter { it.id != id }.randomOrNull() else PlayQueue.after(id)
            if (queued != null) return queued
        }
        return if (random) fresh.randomOrNull() else fresh.firstOrNull()
    }

    private fun jump(player: androidx.media3.exoplayer.ExoPlayer) {
        skipWhenQueued = false
        player.seekToNextMediaItem()
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    /**
     * Keeps the next track resolved, cached and appended to the player, screen or not.
     * With [skip] it also moves to that track, at once if it is ready.
     */
    private fun prepareNext(skip: Boolean = false) {
        val player = ExoBuilder.playerOrNull() ?: return
        val id = player.currentMediaItem?.mediaId ?: return
        val key = listOf(
            id, PlaybackControls.shuffle,
            PlayQueue.items.map { it.id },
            roomNext(id)?.id,
            PlaybackControls.related.filter { it.id != id && !it.isShort }.map { it.id }
        )
        if (key == plannedKey) {
            if (player.hasNextMediaItem()) {
                if (skip) jump(player)
                return
            }
            if (queueing?.isActive == true) {
                if (skip) skipWhenQueued = true
                return
            }
        }
        val wanted = skip || skipWhenQueued
        queueing?.cancel()
        plannedKey = key
        skipWhenQueued = wanted
        pendingInfo = null
        val after = player.currentMediaItemIndex + 1
        if (player.mediaItemCount > after) player.removeMediaItems(after, player.mediaItemCount)
        queueing = scope.launch {
            // Never compete with the current song unless Next was pressed.
            while (!skipWhenQueued && (player.playbackState != Player.STATE_READY ||
                    player.totalBufferedDuration < minOf(10_000L, player.duration - player.currentPosition))
            ) {
                if (player.playbackState == Player.STATE_ENDED) break
                kotlinx.coroutines.delay(500L)
            }
            val graph = AppGraph.from(this@PlaybackService)
            if (!skipWhenQueued && (partyGuest() ||
                    (roomNext(id) == null && (!graph.prefs.current().autoplayNext || PlayQueue.finished(id))))
            ) return@launch
            val next = pickNext(id) ?: return@launch

            val saved = kotlinx.coroutines.withContext(Dispatchers.IO) {
                (graph.db.downloadDao().findCompleted(next.id)
                    ?: com.xylora.app.data.local.DeviceMusic.find(this@PlaybackService, next.id))
                    ?.takeIf { MediaStoreWriter.isReadable(this@PlaybackService, it.path) }
            }
            var info: com.xylora.app.domain.StreamInfo? = saved?.let {
                com.xylora.app.domain.StreamInfo(
                    videoId = next.id, title = it.title, channelName = it.channelName,
                    durationSec = it.durationSec, thumbnailUrl = it.thumbnailUrl, source = "Downloaded"
                )
            }
            var attempt = 0
            while (info == null && attempt < 3) {
                info = runCatching { graph.repo.resolve(next.id) }.getOrNull()
                if (info == null) kotlinx.coroutines.delay(++attempt * 1_000L)
            }
            val ready = info ?: return@launch
            graph.repo.remember(next)
            // The person may have picked something else while links were loading.
            if (player.currentMediaItem?.mediaId != id) return@launch
            val source = if (saved != null) {
                DefaultMediaSourceFactory(this@PlaybackService).createMediaSource(
                    MediaItem.fromUri(saved.path).buildUpon()
                        .setMediaId(next.id)
                        .setMediaMetadata(ExoBuilder.metadata(ready))
                        .build()
                )
            } else {
                ExoBuilder.buildMediaSource(
                    this@PlaybackService, graph.http, ready, 1080, emptyList(), audioOnly = true
                ) ?: return@launch
            }
            pendingInfo = ready
            player.addMediaSource(source)
            if (skipWhenQueued || player.playbackState == Player.STATE_ENDED) {
                jump(player)
            } else if (saved == null && !ready.isLive) {
                // Cache the opening, so the switch starts from disk.
                ExoBuilder.preload(this@PlaybackService, graph.http, ready, 1024L * 1024)
            }
        }
    }

    /** The thumb follows whichever video is playing. */
    private val trackListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            refreshButtons()
            val info = pendingInfo?.takeIf { it.videoId == mediaItem?.mediaId } ?: return
            val player = ExoBuilder.playerOrNull() ?: return
            if (player.currentMediaItemIndex == 0) return
            pendingInfo = null
            skipWhenQueued = false
            val previous = player.getMediaItemAt(player.currentMediaItemIndex - 1).mediaId
            if (PlaybackControls.history.lastOrNull() != previous) PlaybackControls.history.add(previous)
            player.removeMediaItems(0, player.currentMediaItemIndex)
            PlaybackControls.related = info.related
            PlaybackControls.current = info
            if (info.source != "Downloaded") LinkRecovery.remember(info, 1080, emptyList())
            if (!PlaybackControls.uiVisible) com.xylora.app.ui.components.MiniPlayerState.videoId = info.videoId
            prepareNext()
        }

        /** A track that ran out into the next one still counts as watched. */
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            val done = oldPosition.mediaItem?.mediaId ?: return
            if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION || done == newPosition.mediaItem?.mediaId) return
            val length = oldPosition.positionMs
            scope.launch {
                val graph = AppGraph.from(this@PlaybackService)
                runCatching {
                    graph.repo.markCompleted(done, length)
                    if (graph.prefs.current().autoDeleteWatched) graph.db.watchProgressDao().delete(done)
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) prepareNext()
            if (playbackState != Player.STATE_ENDED) return
            val id = ExoBuilder.playerOrNull()?.currentMediaItem?.mediaId ?: return
            if (!partyGuest() && (roomNext(id) != null || (autoplay && !PlayQueue.finished(id)))) prepareNext(skip = true)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoBuilder.player(applicationContext)

        val provider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelName(R.string.playback_channel_name)
            .build()
        provider.setSmallIcon(R.drawable.ic_stat_xylora)
        setMediaNotificationProvider(provider)

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mediaSession = MediaSession.Builder(this, SkipPlayer(player))
            .setId("vitreo_session")
            .setSessionActivity(sessionActivity)
            .setCustomLayout(buttons())
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult =
                    MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(
                            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SHUFFLE).add(LIKE).build()
                        )
                        .build()

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    if (customCommand.customAction == LIKE.customAction) {
                        toggleLike()
                    } else {
                        PlaybackControls.shuffle = !PlaybackControls.shuffle
                        refreshButtons()
                        prepareNext()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .build()
        // Without this the service never posts its lock screen player.
        mediaSession?.let { addSession(it) }

        player.addListener(trackListener)
        trackListening(player)
        // Keeps the CPU and network awake while playing with the screen off.
        player.setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
        PlaybackControls.background = { prepareNext(skip = true) }
        PlaybackControls.replan = { prepareNext() }
        scope.launch {
            AppGraph.from(this@PlaybackService).prefs.settings.collect {
                stopOnSwipe = it.stopOnSwipe
                // Without audio focus, a game starting its own sound no longer pauses the music.
                player.setAudioAttributes(player.audioAttributes, !it.mixWithOthers)
                if (autoplay != it.autoplayNext) {
                    autoplay = it.autoplayNext
                    plannedKey = null
                    prepareNext()
                }
            }
        }
        // The service can start after the player is already ready.
        prepareNext()
        scope.launch {
            library.observePlaylistVideos(LIKED_ID).collect { rows ->
                likedIds = rows.map { it.videoId }.toSet()
                refreshButtons()
            }
        }
    }

    /** Logs each play for Replay once 2 seconds of it have been heard. */
    private fun trackListening(player: Player) {
        scope.launch {
            val dao = AppGraph.from(this@PlaybackService).db.listenDao()
            var song: String? = null
            var row = 0L
            var heard = 0L
            var startedAt = 0L
            var last = android.os.SystemClock.elapsedRealtime()
            while (true) {
                kotlinx.coroutines.delay(1_000L)
                val now = android.os.SystemClock.elapsedRealtime()
                val step = now - last
                last = now
                val item = player.currentMediaItem ?: continue
                if (!player.isPlaying) continue
                if (item.mediaId != song) {
                    song = item.mediaId
                    row = 0L
                    heard = 0L
                    startedAt = System.currentTimeMillis()
                }
                heard += step.coerceAtMost(2_000L)
                // Low on purpose: a quick skip tells the recommendations something too.
                if (heard < 2_000L) continue
                if (row == 0L) {
                    val meta = item.mediaMetadata
                    row = dao.insert(
                        com.xylora.app.data.local.ListenEntity(
                            videoId = item.mediaId,
                            title = meta.title?.toString().orEmpty(),
                            artist = meta.artist?.toString().orEmpty(),
                            thumbnailUrl = meta.artworkUri?.toString().orEmpty(),
                            startedAt = startedAt,
                            listenedMs = heard
                        )
                    )
                } else {
                    dao.setListened(row, heard)
                }
            }
        }
    }

    private fun isLiked() = ExoBuilder.playerOrNull()?.currentMediaItem?.mediaId.let { it != null && it in likedIds }

    // Like sits left of the playback controls and shuffle right, as in YouTube Music.
    private fun buttons() = ImmutableList.of(likeButton(), shuffleButton())

    private fun refreshButtons() {
        mediaSession?.setCustomLayout(buttons())
    }

    private fun likeButton() = CommandButton.Builder()
        .setDisplayName(if (isLiked()) "Remove like" else "Like")
        .setIconResId(if (isLiked()) R.drawable.ic_like_on else R.drawable.ic_like)
        .setSessionCommand(LIKE)
        .build()

    /** Likes are kept on the device, in a "Liked videos" playlist in Library. */
    private fun toggleLike() {
        val player = ExoBuilder.playerOrNull() ?: return
        val item = player.currentMediaItem ?: return
        val id = item.mediaId.takeIf { it.isNotBlank() } ?: return
        val durationSec = (player.duration.coerceAtLeast(0L) / 1000L).toInt()
        scope.launch {
            runCatching {
                library.toggleLiked(
                    id,
                    item.mediaMetadata.title?.toString().orEmpty(),
                    item.mediaMetadata.artist?.toString().orEmpty(),
                    item.mediaMetadata.artworkUri?.toString().orEmpty(),
                    durationSec
                )
            }.onFailure { AppLog.error("Playback", "Could not save like", it) }
        }
    }

    private fun shuffleButton() = CommandButton.Builder()
        .setDisplayName(if (PlaybackControls.shuffle) "Shuffle on" else "Shuffle off")
        .setIconResId(if (PlaybackControls.shuffle) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle)
        .setSessionCommand(SHUFFLE)
        .build()

    /**
     * Stays in the foreground while a track is loaded, even when paused. Otherwise Android can
     * close the app behind a game, and the notification goes with it.
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val player = session.player
        val loaded = player.mediaItemCount > 0 &&
            player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED
        try {
            super.onUpdateNotification(session, startInForegroundRequired || loaded)
        } catch (e: IllegalStateException) {
            // Android 12+ refuses to start a foreground service from the background.
            AppLog.error("Playback", "Could not stay in the foreground", e)
            super.onUpdateNotification(session, startInForegroundRequired)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || stopOnSwipe || !player.playWhenReady || player.mediaItemCount == 0) {
            queueing?.cancel()
            ExoBuilder.playerOrNull()?.run {
                playWhenReady = false
                stop()
                clearMediaItems()
            }
            com.xylora.app.ui.components.MiniPlayerState.videoId = null
            stopSelf()
        }
    }

    override fun onDestroy() {
        ExoBuilder.playerOrNull()?.removeListener(trackListener)
        PlaybackControls.background = null
        PlaybackControls.replan = null
        scope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        private val LIKE = SessionCommand("com.xylora.app.LIKE", Bundle.EMPTY)
        private val SHUFFLE = SessionCommand("com.xylora.app.SHUFFLE", Bundle.EMPTY)

        /** Start (or keep alive) the media playback foreground service. */
        fun start(context: android.content.Context) {
            try {
                val intent = Intent(context, PlaybackService::class.java)
                context.startService(intent)
            } catch (e: Throwable) {
                AppLog.error("Playback", "Media service error", e)
            }
        }

        fun stop(context: android.content.Context) {
            try {
                context.stopService(Intent(context, PlaybackService::class.java))
            } catch (e: Throwable) {
                AppLog.error("Playback", "Media service error", e)
            }
        }
    }
}
