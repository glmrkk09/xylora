package com.xylora.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.xylora.app.AppLog
import com.xylora.app.data.local.LIKED_ID
import com.xylora.app.data.local.PlaylistEntity
import com.xylora.app.data.local.PlaylistVideoEntity
import com.xylora.app.data.local.WatchLaterEntity
import com.xylora.app.data.local.toggleLiked
import com.xylora.app.data.lyrics.LyricsService
import com.xylora.app.data.lyrics.Lyrics
import com.xylora.app.data.lyrics.indexAt
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.data.local.DeviceMusic
import com.xylora.app.ui.player.NowPlaying
import com.xylora.app.ui.player.NowPlayingActions
import com.xylora.app.ui.player.NowPlayingState
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.VideoItem
import com.xylora.app.download.DownloadScheduler
import com.xylora.app.download.MediaStoreWriter
import com.xylora.app.playback.ExoBuilder
import com.xylora.app.playback.LinkRecovery
import com.xylora.app.playback.PlayQueue
import com.xylora.app.playback.PlaybackControls
import com.xylora.app.playback.PlaybackService
import com.xylora.app.playback.ProgressTracker
import com.xylora.app.ui.components.GlassMotion
import com.xylora.app.ui.components.MiniPlayerState
import com.xylora.app.ui.theme.LocalVitreoAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val OFFLINE_SOURCE = "Downloaded"

/** Which player screen owns the shared ExoPlayer right now. */
private object MusicPlayerOwner {
    var current: Any? = null
}

/**
 * Music-only now-playing screen. Audio-only ExoPlayer stream (progressive audio
 * preferred), blurred artwork backdrop, transport controls, synced lyrics from
 * LRCLIB with a lock-screen subtitle line, and the usual download/library actions.
 */
@Composable
fun PlayerScreen(
    graph: AppGraph,
    videoId: String,
    onBack: () -> Unit,
    onOpenVideo: (String) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenParty: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val player = remember { ExoBuilder.player(context).apply { volume = 1f } }
    val owner = remember { Any().also { MusicPlayerOwner.current = it } }

    // Already playing because the service switched to it: show it straight away.
    val handoff = remember { PlaybackControls.current?.takeIf { it.videoId == videoId && player.hasLoaded(videoId) } }
    var info by remember { mutableStateOf(handoff) }
    var loading by remember { mutableStateOf(handoff == null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var currentVideoId by remember { mutableStateOf(videoId) }
    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var related by remember { mutableStateOf(handoff?.related.orEmpty().filter { it.id != videoId && !it.isShort }) }
    var downloadBusy by remember { mutableStateOf(false) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    
    
    var showMore by remember(videoId) { mutableStateOf(false) }
    var repeatOne by remember { mutableStateOf(settings.loopVideo) }
    var shuffle by remember { mutableStateOf(PlaybackControls.shuffle) }

    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableLongStateOf(-1L) }

    var lyrics by remember(videoId) { mutableStateOf<Lyrics?>(null) }
    var lyricsLoading by remember(videoId) { mutableStateOf(false) }
    var lyricsLineIndex by remember(videoId) { mutableIntStateOf(-1) }
    var lyricsTick by remember(videoId) { mutableIntStateOf(0) }

    val likedRows by remember { graph.db.libraryDao().observePlaylistVideos(LIKED_ID) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val isLiked = likedRows.any { it.videoId == (info?.videoId ?: videoId) }
    val watchLaterRows by graph.db.libraryDao().observeWatchLater().collectAsStateWithLifecycle(initialValue = emptyList())
    val savedWatchLater = watchLaterRows.any { it.videoId == videoId }

    val tracker = remember { ProgressTracker(graph.repo, scope) }

    fun pickPrevious(): String? =
        if (player.currentPosition < 5_000L) PlaybackControls.history.removeLastOrNull() else null

    LaunchedEffect(videoId) {
        if (videoId !in PlayQueue) PlayQueue.items = emptyList()
    }
    LaunchedEffect(videoId, related, info?.title) {
        currentVideoId = videoId
    }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
            delay(250)
        }
    }

    // ---------- Resolve and play (audio-only) ----------
    LaunchedEffect(videoId, reloadKey) {
        MiniPlayerState.videoId = null
        // Picking the track that is already queued starts it without reloading.
        val following = player.currentMediaItemIndex + 1
        if (following < player.mediaItemCount && player.getMediaItemAt(following).mediaId == videoId) {
            player.seekToNextMediaItem()
        }
        if (!player.hasLoaded(videoId)) {
            player.stop()
            player.clearMediaItems()
        }
        val known = PlaybackControls.current?.takeIf { it.videoId == videoId && player.hasLoaded(videoId) }
        if (known != null && known.source != OFFLINE_SOURCE) {
            info = known
            related = known.related.filter { it.id != videoId && !it.isShort }
            loading = false
            player.playWhenReady = true
            return@LaunchedEffect
        }
        loading = true
        error = null
        playerError = null
        ended = false
        info = null
        related = emptyList()
        lyrics = null
        lyricsLineIndex = -1

        val offline = withContext(Dispatchers.IO) {
            (graph.db.downloadDao().findCompleted(videoId) ?: DeviceMusic.find(context, videoId))
                ?.takeIf { MediaStoreWriter.isReadable(context, it.path) }
        }
        if (offline != null) {
            val local = StreamInfo(
                videoId = videoId,
                title = offline.title,
                channelName = offline.channelName,
                durationSec = offline.durationSec,
                thumbnailUrl = offline.thumbnailUrl,
                source = OFFLINE_SOURCE
            )
            graph.repo.remember(
                VideoItem(
                    id = videoId,
                    title = offline.title,
                    channelName = offline.channelName,
                    thumbnailUrl = offline.thumbnailUrl,
                    durationSec = offline.durationSec
                )
            )
            val saved = runCatching { graph.repo.progress(videoId) }.getOrNull()
            ensureActive()
            val startMs = resumePosition(saved)
            info = local
            if (!player.hasLoaded(videoId)) {
                player.setMediaItem(offlineItem(local, offline.path), startMs)
                player.prepare()
            }
            player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            player.playWhenReady = true
            PlaybackService.start(context)
            loading = false
            if (DeviceMusic.isLocal(videoId)) return@LaunchedEffect
            val online = runCatching { graph.repo.resolve(videoId) }.getOrNull()
            ensureActive()
            if (online != null) {
                related = online.related.filter { it.id != videoId && !it.isShort }
                info = online.copy(
                    videoStreams = emptyList(),
                    audioStreams = emptyList(),
                    muxedStreams = emptyList(),
                    subtitles = emptyList(),
                    source = OFFLINE_SOURCE
                )
            }
            return@LaunchedEffect
        }

        val resolved = runCatching { graph.repo.resolve(videoId) }
            .onFailure { AppLog.error("Player", "Could not load track $videoId", it) }
            .getOrNull()
        ensureActive()
        if (resolved != null) {
            info = resolved
            related = resolved.related.filter { it.id != videoId && !it.isShort }
            val saved = runCatching { graph.repo.progress(videoId) }.getOrNull()
            ensureActive()
            val startMs = resumePosition(saved)
            if (!player.hasLoaded(videoId)) {
                applyAudioSource(context, graph, player, resolved, startMs)
            }
            player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            player.playWhenReady = true
            PlaybackService.start(context)
        } else {
            AppLog.error("Player", "No source could play track $videoId")
            error = "Couldn't resolve this track right now. Xylora already tried every source.\n${com.xylora.app.data.network.LastError.message}"
        }
        loading = false
    }

    // Rebuild audio source on link refresh.
    LaunchedEffect(Unit) {
        LinkRecovery.refreshed.collect { fresh ->
            if (info?.videoId == fresh.videoId) {
                info = fresh
                playerError = null
                if (fresh.source != OFFLINE_SOURCE) {
                    val pos = player.currentPosition
                    val wasPlaying = player.playWhenReady
                    applyAudioSource(context, graph, player, fresh, pos)
                    player.playWhenReady = wasPlaying
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        LinkRecovery.gaveUp.collect { reason ->
            buffering = false
            playerError = reason
        }
    }

    LaunchedEffect(repeatOne) {
        player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }
    LaunchedEffect(shuffle) {
        PlaybackControls.shuffle = shuffle
        PlaybackControls.replan?.invoke()
    }

    // ---------- Previous / next for lock screen and in-app buttons ----------
    DisposableEffect(player, related, info?.title) {
        PlaybackControls.previous = {
            val last = pickPrevious()
            if (last != null) onOpenVideo(last) else player.seekTo(0L)
        }
        onDispose { }
    }

    // ---------- Listener + progress ----------
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId ?: return
                if (id != videoId && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                    PlaybackControls.uiVisible && MusicPlayerOwner.current === owner
                ) onOpenVideo(id)
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) ended = false
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) {
                    ended = true
                    val dur = player.duration.coerceAtLeast(0L)
                    val id = currentVideoId
                    GlobalScope.launch(Dispatchers.IO) {
                        runCatching { graph.repo.markCompleted(id, if (dur > 0) dur else 0L) }
                        runCatching {
                            if (graph.prefs.current().autoDeleteWatched) {
                                graph.db.watchProgressDao().delete(id)
                            }
                        }
                    }
                }
            }

            override fun onPlayerError(e: PlaybackException) {
                AppLog.error("Playback", "${e.errorCodeName} on track $currentVideoId", e)
                if (LinkRecovery.handling) {
                    buffering = true
                } else {
                    playerError = e.errorCodeName + (e.message?.let { ": $it" } ?: "")
                    buffering = false
                }
            }
        }
        player.addListener(listener)
        isPlaying = player.isPlaying
        buffering = player.playbackState == Player.STATE_BUFFERING
        tracker.start(player) { player.currentMediaItem?.mediaId }
        onDispose {
            player.removeListener(listener)
            tracker.stop()
            val pos = player.currentPosition
            val dur = player.duration
            val id = currentVideoId
            if (pos > 0 && player.currentMediaItem?.mediaId == id) {
                GlobalScope.launch(Dispatchers.IO) {
                    runCatching { graph.repo.saveProgress(id, pos, if (dur > 0) dur else 0L) }
                }
            }
            if (MusicPlayerOwner.current === owner) {
                MusicPlayerOwner.current = null
                PlaybackControls.previous = { player.seekTo(0L) }
                PlaybackControls.related = related
                PlaybackControls.history.clear()
                val now = player.currentMediaItem?.mediaId ?: id
                if (player.hasLoaded(now) && player.playbackState != Player.STATE_ENDED) {
                    MiniPlayerState.videoId = now
                } else {
                    player.stop()
                    player.clearMediaItems()
                    PlaybackService.stop(context)
                }
            }
        }
    }

    // ---------- Hand over to the service when off screen, and catch up on return ----------
    LaunchedEffect(related) {
        if (related.isNotEmpty()) {
            PlaybackControls.related = related
            PlaybackControls.replan?.invoke()
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, videoId) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) {
                PlaybackControls.uiVisible = true
                val playing = player.currentMediaItem?.mediaId
                // Only after this screen had loaded its own track, never while opening a new one.
                if (playing != null && info?.videoId == videoId && playing != videoId) onOpenVideo(playing)
            } else if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && MusicPlayerOwner.current === owner) {
                PlaybackControls.uiVisible = false
                PlaybackControls.replan?.invoke()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (MusicPlayerOwner.current === owner) PlaybackControls.uiVisible = false
        }
    }

    // ---------- Lyrics lookup ----------
    LaunchedEffect(info?.videoId, reloadKey, settings.subtitleEnabled) {
        val target = info ?: return@LaunchedEffect
        if (!settings.subtitleEnabled) {
            lyrics = null
            lyricsLoading = false
            player.playlistMetadata = player.mediaMetadata.buildUpon().setSubtitle(target.channelName).build()
            return@LaunchedEffect
        }
        lyricsLoading = true
        lyrics = fetchLyrics(graph, target)
        lyricsLoading = false
    }

    // Ticker: current lyric line for the UI and lock-screen subtitle.
    LaunchedEffect(info?.videoId, lyrics, player, settings.subtitleEnabled, isPlaying) {
        val target = info ?: return@LaunchedEffect
        val lines = lyrics?.lines
        while (true) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            if (lines != null && lyrics?.synced == true) {
                val idx = lines.indexAt(pos)
                if (idx != lyricsLineIndex) lyricsLineIndex = idx
                val current = lines.getOrNull(idx)
                val subtitle = if (current != null && !current.isGap) "♪ ${current.text}" else target.channelName
                if (lyricsTick != pos.toInt() / 500) {
                    lyricsTick = pos.toInt() / 500
                    val meta = player.mediaMetadata
                    if (meta.subtitle?.toString() != subtitle) {
                        player.playlistMetadata = meta.buildUpon().setSubtitle(subtitle).build()
                    }
                }
            } else {
                val meta = player.mediaMetadata
                if (meta.subtitle?.toString() != target.channelName) {
                    player.playlistMetadata = meta.buildUpon().setSubtitle(target.channelName).build()
                }
            }
            delay(300)
        }
    }

    // ---------- Actions ----------
    val toggleLike: () -> Unit = {
        info?.let { v ->
            scope.launch {
                runCatching {
                    graph.db.libraryDao().toggleLiked(v.videoId, v.title, v.channelName, v.thumbnailUrl, v.durationSec)
                }
            }
        }
    }
    val toggleWatchLater: () -> Unit = {
        info?.let { v ->
            scope.launch {
                val dao = graph.db.libraryDao()
                if (savedWatchLater) {
                    dao.deleteWatchLater(v.videoId)
                    graph.messages.emit("Removed from Watch later")
                } else {
                    dao.upsertWatchLater(
                        WatchLaterEntity(
                            videoId = v.videoId,
                            title = v.title,
                            channelName = v.channelName,
                            thumbnailUrl = v.thumbnailUrl,
                            durationSec = v.durationSec,
                            position = dao.maxWatchLaterPosition() + 1,
                            addedAt = System.currentTimeMillis()
                        )
                    )
                    graph.messages.emit("Added to Watch later")
                }
            }
        }
    }
    val startDownload: () -> Unit = {
        val current = info
        if (current != null && !downloadBusy && !DeviceMusic.isLocal(current.videoId)) {
            downloadBusy = true
            scope.launch {
                val q = settings.downloadQuality.ifBlank { "1080" }
                val id = runCatching { DownloadScheduler.enqueue(context, current, q) }
                    .onFailure { AppLog.error("Download", "Could not queue ${current.title}", it) }
                    .getOrNull()
                downloadBusy = false
                if (id != null) graph.messages.emit("Downloading ${current.title}")
                else graph.messages.emit("Couldn't queue this download")
            }
        }
    }
    val share: () -> Unit = {
        val current = info
        if (current != null && !DeviceMusic.isLocal(current.videoId)) {
            runCatching {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, current.title)
                    putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=${current.videoId}")
                }
                context.startActivity(Intent.createChooser(send, "Share track"))
            }
        }
    }

    // ---------- UI ----------
    val title = info?.title.orEmpty()
    val artist = info?.channelName.orEmpty()
    val artwork = info?.thumbnailUrl.orEmpty()
    val totalMs = durationMs.takeIf { it > 0 } ?: (info?.durationSec?.times(1000L) ?: 0L)

    val upNext = buildList {
        val queue = PlayQueue.items
        val index = queue.indexOfFirst { it.id == currentVideoId }
        if (index >= 0) addAll(queue.drop(index + 1))
        addAll(related.filter { it.id != currentVideoId && !it.isShort })
    }.distinctBy { it.id }

    NowPlaying(
        state = NowPlayingState(
            title = title,
            artist = artist,
            artwork = artwork,
            source = if (currentVideoId in PlayQueue) "your playlist" else artist,
            quality = info?.source.orEmpty(),
            loading = loading,
            error = error.takeIf { info == null },
            playbackError = playerError,
            playing = isPlaying,
            buffering = buffering,
            liked = isLiked,
            shuffle = shuffle,
            repeatOne = repeatOne,
            autoplay = settings.autoplayNext,
            positionMs = if (scrubMs >= 0) scrubMs else positionMs,
            durationMs = totalMs,
            lyrics = lyrics,
            lyricsLoading = lyricsLoading,
            lyricsEnabled = settings.subtitleEnabled,
            lineIndex = lyricsLineIndex,
            upNext = upNext,
        ),
        player = player,
        actions = NowPlayingActions(
            back = onBack,
            openArtist = {
                val id = info?.channelId.orEmpty()
                if (id.isNotBlank()) onOpenChannel(id)
            },
            like = toggleLike,
            more = { showMore = true },
            playPause = {
                GlassMotion.nav.moved()
                if (player.isPlaying) player.pause() else {
                    if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                    player.play()
                }
            },
            previous = {
                val last = pickPrevious()
                if (last != null) onOpenVideo(last) else player.seekTo(0L)
            },
            next = { PlaybackControls.background?.invoke() },
            scrub = { scrubMs = it },
            scrubDone = {
                if (scrubMs >= 0) player.seekTo(scrubMs)
                scrubMs = -1L
            },
            seek = { player.seekTo(it) },
            shuffle = { shuffle = !shuffle },
            repeat = { repeatOne = !repeatOne },
            autoplay = { scope.launch { graph.prefs.setAutoplayNext(!settings.autoplayNext) } },
            pick = { id ->
                PlaybackControls.history.add(currentVideoId)
                onOpenVideo(id)
            },
            party = onOpenParty,
            retry = {
                playerError = null
                reloadKey++
            },
        ),
    )

    if (showPlaylistDialog) {
        AddToPlaylistDialog(
            graph = graph,
            info = info,
            onDismiss = { showPlaylistDialog = false },
            onDone = { name ->
                showPlaylistDialog = false
                scope.launch { graph.messages.emit("Added to $name") }
            }
        )
    }

    if (showMore) {
        MoreDialog(
            savedWatchLater = savedWatchLater,
            downloadFolder = settings.downloadFolder,
            onDismiss = { showMore = false },
            onWatchLater = {
                showMore = false
                toggleWatchLater()
            },
            onDownload = {
                showMore = false
                startDownload()
            },
            onAddToPlaylist = {
                showMore = false
                showPlaylistDialog = true
            },
            onShare = {
                showMore = false
                share()
            }
        )
    }
}

private suspend fun fetchLyrics(graph: AppGraph, target: StreamInfo): Lyrics? =
    try {
        LyricsService.forTrack(target.videoId, target.title, target.channelName, target.durationSec)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        AppLog.error("Lyrics", "Lookup failed for ${target.title}", e)
        null
    }

private fun resumePosition(saved: com.xylora.app.data.local.WatchProgressEntity?): Long =
    if (saved != null && saved.durationMs > 0 && saved.positionMs < saved.durationMs * 0.95) saved.positionMs else 0L

private fun Player.hasLoaded(videoId: String) =
    currentMediaItem?.mediaId == videoId && (playbackState != Player.STATE_IDLE || LinkRecovery.handling)

private fun offlineItem(info: StreamInfo, path: String): MediaItem =
    MediaItem.fromUri(path).buildUpon()
        .setMediaId(info.videoId)
        .setMediaMetadata(ExoBuilder.metadata(info))
        .build()

private fun alignArtworkTitle(title: String): String? = title.takeIf { it.isNotBlank() }?.let { "Artwork for $it" }

@OptIn(UnstableApi::class)
private suspend fun applyAudioSource(
    context: Context,
    graph: AppGraph,
    player: ExoPlayer,
    info: StreamInfo,
    startMs: Long
) {
    val cap = 1080
    val source = ExoBuilder.buildMediaSource(
        context = context,
        http = graph.http,
        info = info,
        qualityHeight = cap,
        subtitles = emptyList(),
        audioOnly = true
    )
    if (source != null) {
        LinkRecovery.remember(info, cap, emptyList())
        player.setMediaSource(source, startMs.coerceAtLeast(0L))
        player.prepare()
    } else {
        val uri = info.audioStreams.maxByOrNull { it.qualityScore }?.url
            ?: info.muxedStreams.firstOrNull()?.url
            ?: info.videoStreams.firstOrNull()?.url
            ?: info.hlsUrl
        if (uri.isBlank()) return
        player.setMediaItem(
            MediaItem.Builder()
                .setUri(uri)
                .setMediaId(info.videoId)
                .setMediaMetadata(ExoBuilder.metadata(info))
                .build(),
            startMs.coerceAtLeast(0L)
        )
        player.prepare()
    }
}

@Composable
private fun MoreDialog(
    savedWatchLater: Boolean,
    downloadFolder: String,
    onDismiss: () -> Unit,
    onWatchLater: () -> Unit,
    onDownload: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onShare: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VPalette.SurfaceElevated,
        titleContentColor = VPalette.TextPrimary,
        textContentColor = VPalette.TextSecondary,
        title = { Text("More") },
        text = {
            Column {
                if (downloadFolder.isNotBlank()) {
                    Text("Downloads save to the folder chosen in Settings.", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                    Spacer(Modifier.height(8.dp))
                }
                listOf("Download" to onDownload, "Add to playlist" to onAddToPlaylist).forEach { (label, action) ->
                    Text(
                        label,
                        color = VPalette.TextPrimary,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clip(VShapes.Medium).clickable(onClick = action).padding(vertical = 10.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clip(VShapes.Medium).clickable(onClick = onWatchLater).padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, tint = VPalette.TextPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(if (savedWatchLater) "Remove from Watch later" else "Add to Watch later", color = VPalette.TextPrimary, style = MaterialTheme.typography.bodyLarge)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clip(VShapes.Medium).clickable(onClick = onShare).padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = VPalette.TextPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Share track", color = VPalette.TextPrimary, style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = LocalVitreoAccent.current.primary) } }
    )
}

@Composable
private fun AddToPlaylistDialog(
    graph: AppGraph,
    info: StreamInfo?,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit
) {
    val accent = LocalVitreoAccent.current
    val scope = rememberCoroutineScope()
    var newName by remember { mutableStateOf("") }
    val playlists = remember { mutableStateListOf<PlaylistEntity>() }

    LaunchedEffect(Unit) {
        val loaded = runCatching { graph.db.libraryDao().observePlaylists().first() }.getOrDefault(emptyList())
        playlists.clear()
        playlists.addAll(loaded)
        if (loaded.none { it.id == LIKED_ID }) {
            playlists.add(0, PlaylistEntity(LIKED_ID, "Liked tracks", System.currentTimeMillis()))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VPalette.SurfaceElevated,
        titleContentColor = VPalette.TextPrimary,
        textContentColor = VPalette.TextSecondary,
        title = { Text("Add to playlist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                playlists.forEach { pl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(VShapes.Medium)
                            .clickable {
                                val current = info ?: return@clickable
                                scope.launch {
                                    runCatching {
                                        val dao = graph.db.libraryDao()
                                        dao.upsertPlaylist(pl)
                                        dao.upsertPlaylistVideo(
                                            PlaylistVideoEntity(
                                                playlistId = pl.id,
                                                videoId = current.videoId,
                                                title = current.title,
                                                channelName = current.channelName,
                                                thumbnailUrl = current.thumbnailUrl,
                                                durationSec = current.durationSec,
                                                position = dao.maxPlaylistPosition(pl.id) + 1,
                                                addedAt = System.currentTimeMillis()
                                            )
                                        )
                                    }
                                    onDone(pl.title)
                                }
                            }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, tint = accent.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(pl.title, color = VPalette.TextPrimary, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(40) },
                    placeholder = { Text("New playlist name", color = VPalette.TextTertiary) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val name = newName.trim()
                    val current = info
                    if (name.isBlank() || current == null) return@TextButton
                    val id = "local:" + name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') + "-" + (System.currentTimeMillis() % 10_000)
                    scope.launch {
                        runCatching {
                            val dao = graph.db.libraryDao()
                            dao.upsertPlaylist(PlaylistEntity(id, name, System.currentTimeMillis()))
                            dao.upsertPlaylistVideo(
                                PlaylistVideoEntity(
                                    playlistId = id,
                                    videoId = current.videoId,
                                    title = current.title,
                                    channelName = current.channelName,
                                    thumbnailUrl = current.thumbnailUrl,
                                    durationSec = current.durationSec,
                                    position = 0,
                                    addedAt = System.currentTimeMillis()
                                )
                            )
                        }
                        onDone(name)
                    }
                }
            ) { Text("Create & add", color = accent.primary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = VPalette.TextSecondary) }
        }
    )
}
