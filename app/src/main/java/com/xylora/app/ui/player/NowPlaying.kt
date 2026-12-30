package com.xylora.app.ui.player

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.ui.geometry.Rect
import com.xylora.app.ui.theme.LocalXyloraGlass
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.ui.graphics.graphicsLayer
import com.xylora.app.ui.components.artworkAt
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shadow
import coil.size.Precision
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.blur
import androidx.compose.animation.Crossfade
import coil.imageLoader
import coil.request.ImageRequest
import com.xylora.app.data.lyrics.Lyrics
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatDuration
import com.xylora.app.ui.components.Haptic
import com.xylora.app.ui.components.pressScale
import kotlinx.coroutines.delay

data class NowPlayingState(
    val title: String,
    val artist: String,
    val artwork: String,
    val source: String,
    val quality: String,
    val loading: Boolean,
    val error: String?,
    val playbackError: String?,
    val playing: Boolean,
    val buffering: Boolean,
    val liked: Boolean,
    val shuffle: Boolean,
    val repeatOne: Boolean,
    val autoplay: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val lyrics: Lyrics?,
    val lyricsLoading: Boolean,
    val lyricsEnabled: Boolean,
    val lineIndex: Int,
    val upNext: List<VideoItem>,
)

class NowPlayingActions(
    val back: () -> Unit,
    val openArtist: () -> Unit,
    val like: () -> Unit,
    val more: () -> Unit,
    val playPause: () -> Unit,
    val previous: () -> Unit,
    val next: () -> Unit,
    val scrub: (Long) -> Unit,
    val scrubDone: () -> Unit,
    val seek: (Long) -> Unit,
    val shuffle: () -> Unit,
    val repeat: () -> Unit,
    val autoplay: () -> Unit,
    val pick: (String) -> Unit,
    val party: () -> Unit,
    val retry: () -> Unit,
)

private enum class Panel { Art, Lyrics, Queue }

/**
 * The default now-playing layout: artwork running edge to edge into a
 * backdrop tinted from it, large transport controls, a volume bar, and a
 * three-button dock for lyrics, play together and the queue.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun NowPlaying(state: NowPlayingState, player: Player, actions: NowPlayingActions) {
    var panel by rememberSaveable { mutableStateOf(Panel.Art) }
    val tint by animateColorAsState(rememberArtworkColor(state.artwork), tween(600), label = "tint")
    val look = rememberArtworkLook(state.artwork)
    val ink by animateColorAsState(look.ink, tween(600), label = "ink")
    val brightness by animateFloatAsState(look.brightness, tween(600), label = "brightness")
    val artScale by animateFloatAsState(
        targetValue = if (state.playing) 1f else 0.86f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = 420f),
        label = "artScale",
    )

    BackHandler(enabled = panel != Panel.Art) { panel = Panel.Art }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(lerp(tint, Color.Black, 0.35f), lerp(tint, Color.Black, 0.7f))))
    ) {
        BlurredArtworkBackground(state.artwork, brightness)

        val wide = maxWidth > maxHeight
        val artHeight = minOf(maxWidth, maxHeight * 0.5f)
        val wideArtSize = minOf(maxHeight - 72.dp, maxWidth * 0.4f)

        if (wide) {
            Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                AsyncImage(
                    model = state.artwork.artworkAt(1080),
                    contentDescription = "Artwork",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(20.dp)
                        .size(wideArtSize)
                        .align(Alignment.CenterVertically)
                        .graphicsLayer { scaleX = artScale; scaleY = artScale }
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = actions.back),
                )
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    when (panel) {
                        Panel.Art -> Controls(state, actions, ink)
                        Panel.Lyrics -> Box(Modifier.weight(1f)) { LyricsView(state, player, actions.seek) }
                        Panel.Queue -> QueueView(state, actions, ink)
                    }
                    Dock(panel, ink, actions.party) { panel = if (panel == it) Panel.Art else it }
                }
            }
        } else {
            // The cover is one shared element: it shrinks into the thumbnail and zooms back.
            val motion: FiniteAnimationSpec<Rect> =
                if (LocalXyloraGlass.current.reducedMotion) snap() else spring(dampingRatio = 0.82f, stiffness = 320f)
            SharedTransitionLayout(Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = panel,
                    // The old screen clears before the new one appears, so their text never overlaps.
                    transitionSpec = { fadeIn(tween(230, delayMillis = 90)) togetherWith fadeOut(tween(90)) },
                    // Switching between lyrics and queue keeps the thumbnail where it is.
                    contentKey = { it == Panel.Art },
                    label = "panel",
                ) { shown ->
                    val cover = Modifier.sharedElement(
                        rememberSharedContentState("cover"),
                        this@AnimatedContent,
                        boundsTransform = { _, _ -> motion },
                    )
                    // The controls are shared too: same place on both screens, drawn once while switching.
                    val deck = Modifier.sharedElement(
                        rememberSharedContentState("deck"),
                        this@AnimatedContent,
                        boundsTransform = { _, _ -> motion },
                    )
                    if (shown == Panel.Art) {
                        Box(Modifier.fillMaxSize()) {
                            Artwork(state.artwork, artHeight, actions, cover)
                            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                                Spacer(Modifier.height(artHeight - 12.dp))
                                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.SpaceEvenly) {
                                    TrackOrError(state, actions, ink)
                                    LyricPeek(state, player, ink) { panel = Panel.Lyrics }
                                }
                                Deck(state, actions, ink, panel, deck) { panel = it }
                            }
                        }
                    } else {
                        // Scrolling on through the lyrics hides the controls; scrolling back shows them.
                        var fullLyrics by remember(shown) { mutableStateOf(false) }
                        val follow = remember(shown) {
                            object : NestedScrollConnection {
                                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                                    if (source == NestedScrollSource.UserInput) {
                                        if (available.y < -4f) fullLyrics = true
                                        else if (available.y > 4f) fullLyrics = false
                                    }
                                    return Offset.Zero
                                }
                            }
                        }
                        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                            Handle { panel = Panel.Art }
                            TrackRow(state, actions, ink, showArt = true, cover = cover) { panel = Panel.Art }
                            if (shown == Panel.Lyrics) {
                                Box(Modifier.weight(1f).nestedScroll(follow)) { LyricsView(state, player, actions.seek) }
                                AnimatedVisibility(
                                    visible = !fullLyrics,
                                    enter = expandVertically(tween(280)) + fadeIn(tween(280)),
                                    exit = shrinkVertically(tween(280)) + fadeOut(tween(180)),
                                ) {
                                    Deck(state, actions, ink, panel, deck) { panel = if (panel == it) Panel.Art else it }
                                }
                            } else {
                                QueueView(state, actions, ink)
                                MiniTransport(state, actions, ink)
                                Dock(panel, ink, actions.party) { panel = if (panel == it) Panel.Art else it }
                            }
                        }
                    }
                }
            }
        }

        // Handle and "Playing from" sit over the artwork.
        if (panel == Panel.Art) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding(),
            ) {
                Handle(actions.back)
                if (!wide && state.source.isNotBlank()) {
                    Text(
                        "Playing from ${state.source}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Handle(onDismiss: () -> Unit) {
    val dismiss by rememberUpdatedState(onDismiss)
    Box(
        modifier = Modifier
            .size(width = 96.dp, height = 28.dp)
            .clickable(onClickLabel = "Close", onClick = onDismiss)
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (total > 40f) dismiss() },
                ) { _, delta -> total += delta }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 40.dp, height = 5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.55f)))
    }
}

@Composable
private fun Artwork(url: String, height: Dp, actions: NowPlayingActions, cover: Modifier) {
    val next by rememberUpdatedState(actions.next)
    val previous by rememberUpdatedState(actions.previous)
    val back by rememberUpdatedState(actions.back)
    Box(
        cover
            .fillMaxWidth()
            .height(height + 24.dp)
            .pointerInput(Unit) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (total < -120f) next() else if (total > 120f) previous()
                    },
                ) { _, delta -> total += delta }
            }
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (total > 160f) back() },
                ) { _, delta -> total += delta }
            }
    ) {
        AsyncImage(
            model = url.artworkAt(1080),
            contentDescription = "Artwork",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                // Dissolve the bottom edge so the sharp cover melts into the blurred one.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(0.62f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
        // Keeps the status bar readable on bright covers.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.2f to Color.Transparent)))
    }
}

/** Controls beside the cover on wide screens. */
@Composable
private fun ColumnScope.Controls(state: NowPlayingState, actions: NowPlayingActions, ink: Color) {
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.SpaceEvenly) {
        TrackOrError(state, actions, ink)
        ProgressBlock(state, actions, ink)
        TransportRow(state, actions, ink)
    }
}

@Composable
private fun TrackOrError(state: NowPlayingState, actions: NowPlayingActions, ink: Color) {
    if (state.error != null) {
        Column(Modifier.padding(horizontal = 32.dp)) {
            Text("Couldn't play this track", style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text(state.error, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f), maxLines = 4, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = actions.retry) { Text("Retry", color = ink) }
        }
    } else {
        TrackRow(state, actions, ink, showArt = false)
    }
}

/** Progress, transport, volume and dock, pinned to the bottom of the cover and lyrics screens. */
@Composable
private fun Deck(
    state: NowPlayingState,
    actions: NowPlayingActions,
    ink: Color,
    panel: Panel,
    modifier: Modifier,
    onPanel: (Panel) -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ProgressBlock(state, actions, ink)
        TransportRow(state, actions, ink)
        VolumeRow(ink)
        Dock(panel, ink, actions.party, onPanel)
    }
}

@Composable
private fun ProgressBlock(state: NowPlayingState, actions: NowPlayingActions, ink: Color) {
    Column(Modifier.padding(horizontal = 32.dp)) {
        SlimBar(
            fraction = if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs else 0f,
            color = ink,
            onChange = { actions.scrub((it * state.durationMs).toLong()) },
            onDone = actions.scrubDone,
        )
        Box(Modifier.fillMaxWidth()) {
            val time = MaterialTheme.typography.labelMedium
            val timeInk = lerp(ink, Color.White, 0.75f)
            Text(formatDuration((state.positionMs / 1000).toInt()), style = time, color = timeInk, modifier = Modifier.align(Alignment.CenterStart))
            Text(
                state.playbackError?.let { "Playback error · tap to retry" }
                    ?: if (state.buffering) "Buffering…" else state.quality,
                style = time,
                color = ink.copy(alpha = 0.75f),
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center).clickable(enabled = state.playbackError != null, onClick = actions.retry),
            )
            Text(
                if (state.durationMs > 0) formatDuration((state.durationMs / 1000).toInt()) else "--:--",
                style = time,
                color = timeInk,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun TrackRow(
    state: NowPlayingState,
    actions: NowPlayingActions,
    ink: Color,
    showArt: Boolean,
    cover: Modifier = Modifier,
    onCover: () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArt) {
            AsyncImage(
                // Same picture as the big cover, so nothing reloads mid-flight.
                model = state.artwork.artworkAt(1080),
                contentDescription = "Show artwork",
                contentScale = ContentScale.Crop,
                modifier = cover.size(52.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onCover),
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                state.title.ifBlank { "Loading…" },
                style = MaterialTheme.typography.titleLarge.copy(shadow = TextShade),
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                state.artist,
                style = MaterialTheme.typography.titleMedium.copy(shadow = TextShade),
                color = ink.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(onClick = actions.openArtist),
            )
        }
        Chip(if (state.liked) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (state.liked) "Unlike" else "Like", ink, state.liked, actions.like)
        Spacer(Modifier.width(10.dp))
        Chip(Icons.Rounded.MoreHoriz, "More", ink, false, actions.more)
    }
}

/** The line being sung, filling as it goes. Tap it for the full lyrics. */
@Composable
private fun LyricPeek(state: NowPlayingState, player: Player, ink: Color, onOpen: () -> Unit) {
    val lyrics = state.lyrics?.takeIf { it.synced }
    val readings = rememberReadings(lyrics).lines
    val translated = rememberTranslation(lyrics).lines
    val line = lyrics?.lines?.getOrNull(state.lineIndex)?.takeIf { it.text.isNotBlank() }
    val shown = line?.let { translated?.getOrNull(state.lineIndex) ?: readings?.getOrNull(state.lineIndex) ?: it }

    AnimatedContent(
        targetState = shown,
        transitionSpec = {
            (slideInVertically(spring(stiffness = 380f)) { it } + fadeIn(tween(220))) togetherWith
                (slideOutVertically(tween(200)) { -it } + fadeOut(tween(160)))
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp)
            .clickable(
                enabled = shown != null,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = "Open lyrics",
                onClick = onOpen,
            ),
        label = "peek",
    ) { current ->
        var position by remember(current) { mutableLongStateOf(player.currentPosition) }
        LaunchedEffect(current) {
            while (current != null) {
                withFrameMillis { }
                position = player.currentPosition
            }
        }
        val text = current?.text.orEmpty()
        val timed = current != null && (current.isWordSynced || current.timingSource != null)
        val lit = if (timed) current!!.revealedChars(position).toInt().coerceIn(0, text.length) else text.length
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildAnnotatedString {
                    append(text.ifEmpty { " " })
                    if (lit > 0) addStyle(SpanStyle(color = ink), 0, lit)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = ink.copy(alpha = 0.4f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (current != null) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = ink.copy(alpha = 0.5f), modifier = Modifier.padding(start = 6.dp).size(20.dp))
            }
        }
    }
}

/** Rounded bar: thick, no thumb, and thicker while held. */
@Composable
private fun SlimBar(fraction: Float, color: Color, onChange: (Float) -> Unit, onDone: () -> Unit) {
    var held by remember { mutableStateOf(false) }
    val thickness by animateDpAsState(if (held) 16.dp else 8.dp, spring(dampingRatio = 0.5f), label = "bar")
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    Box(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    change((offset.x / size.width).coerceIn(0f, 1f))
                    done()
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { held = true },
                    onDragEnd = { held = false; done() },
                    onDragCancel = { held = false; done() },
                ) { input, _ -> change((input.position.x / size.width).coerceIn(0f, 1f)) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(thickness).clip(CircleShape).background(color.copy(alpha = 0.22f))) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color))
        }
    }
}

@Composable
internal fun VolumeRow(ink: Color) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max) }
    var held by remember { mutableStateOf(false) }
    // Follow the hardware buttons too.
    LaunchedEffect(Unit) {
        while (true) {
            if (!held) level = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
            delay(400)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, tint = lerp(ink, Color.White, 0.75f), modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            SlimBar(
                fraction = level,
                color = ink,
                onChange = {
                    held = true
                    level = it
                    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (it * max + 0.5f).toInt(), 0) }
                },
                onDone = { held = false },
            )
        }
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = lerp(ink, Color.White, 0.75f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Dock(panel: Panel, ink: Color, onParty: () -> Unit, onPanel: (Panel) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        Chip(Icons.Rounded.FormatQuote, "Lyrics", ink, panel == Panel.Lyrics) { onPanel(Panel.Lyrics) }
        Chip(Icons.Rounded.Cast, "Audio output", ink, false, onParty)
        Chip(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", ink, panel == Panel.Queue) { onPanel(Panel.Queue) }
    }
}

@Composable
private fun MiniTransport(state: NowPlayingState, actions: NowPlayingActions, ink: Color) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        Chip(Icons.Rounded.FastRewind, "Previous", ink, false, actions.previous)
        Chip(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play or pause", ink, false, actions.playPause)
        Chip(Icons.Rounded.FastForward, "Next", ink, false, actions.next)
        Chip(if (state.liked) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Like", ink, state.liked, actions.like)
        Chip(Icons.Rounded.MoreHoriz, "More", ink, false, actions.more)
    }
}

@Composable
private fun ColumnScope.QueueView(state: NowPlayingState, actions: NowPlayingActions, ink: Color) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Queue", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
        Chip(Icons.Rounded.Shuffle, "Shuffle", ink, state.shuffle, actions.shuffle)
        Spacer(Modifier.width(8.dp))
        Chip(if (state.repeatOne) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat", ink, state.repeatOne, actions.repeat)
        Spacer(Modifier.width(8.dp))
        Chip(Icons.Rounded.AllInclusive, "AutoPlay", ink, state.autoplay, actions.autoplay)
    }
    if (state.autoplay) {
        Text(
            "AutoPlay · similar music, selected to play next",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.6f),
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        items(state.upNext, key = { it.id }) { item ->
            val press = remember { MutableInteractionSource() }
            Row(
                Modifier.fillMaxWidth().pressScale(press, 0.96f).clickable(press, indication = null) { actions.pick(item.id) }.padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.channelName, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, label: String, ink: Color, active: Boolean, onClick: () -> Unit) {
    GlassButton(icon, label, ink, onClick, active = active)
}

/** The artwork's dominant colour, favouring saturated pixels over greys. */
/** The cover again, heavily blurred, filling the whole player behind everything. */
@Composable
private fun BlurredArtworkBackground(url: String, brightness: Float) {
    val context = LocalContext.current
    Crossfade(url, animationSpec = tween(600), label = "backdrop") { art ->
        // A tiny copy stretched full screen is already soft, which covers devices older than Android 12.
        val request = remember(art) {
            ImageRequest.Builder(context).data(art.artworkAt(60)).size(32).precision(Precision.EXACT).build()
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().blur(64.dp),
        )
    }
    // The brighter the cover, the deeper the shade, so pale text stays readable on white artwork.
    val shade = 0.15f + 0.35f * brightness
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = shade), Color.Black.copy(alpha = shade + 0.15f)))))
}

private val TextShade = Shadow(color = Color.Black.copy(alpha = 0.45f), offset = Offset(0f, 2f), blurRadius = 8f)

/** [ink] colours the player's text and controls; [brightness] is 0 for a black cover, 1 for a white one. */
internal data class ArtworkLook(val ink: Color, val brightness: Float)

/**
 * A soft shade of the cover's main colour. Hues are counted in groups rather than averaged, so a
 * red and blue cover gives one of the two and not a muddy purple. Grey covers give near white.
 */
@Composable
internal fun rememberArtworkLook(url: String): ArtworkLook {
    val context = LocalContext.current
    var look by remember { mutableStateOf(ArtworkLook(Color(0xFFF2F2F2), 0.3f)) }
    LaunchedEffect(url) {
        if (url.isBlank()) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(48).allowHardware(false).build()
        val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val weights = FloatArray(12)
        val hueX = FloatArray(12)
        val hueY = FloatArray(12)
        val saturation = FloatArray(12)
        var light = 0f
        val hsv = FloatArray(3)
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                light += Color(pixel).luminance()
                android.graphics.Color.colorToHSV(pixel, hsv)
                if (hsv[1] < 0.15f || hsv[2] < 0.2f) continue
                val group = (hsv[0] / 30f).toInt().coerceIn(0, 11)
                val weight = hsv[1] * hsv[2]
                val angle = Math.toRadians(hsv[0].toDouble())
                weights[group] += weight
                hueX[group] += kotlin.math.cos(angle).toFloat() * weight
                hueY[group] += kotlin.math.sin(angle).toFloat() * weight
                saturation[group] += hsv[1] * weight
            }
        }
        val pixels = (bitmap.width * bitmap.height).coerceAtLeast(1)
        val top = weights.indices.maxByOrNull { weights[it] } ?: 0
        val ink = if (weights[top] < pixels * 0.02f) {
            Color(0xFFF2F2F2)
        } else {
            val hue = (Math.toDegrees(kotlin.math.atan2(hueY[top], hueX[top]).toDouble()).toFloat() + 360f) % 360f
            val soft = (saturation[top] / weights[top] * 0.55f).coerceIn(0.25f, 0.6f)
            Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, soft, 0.96f)))
        }
        look = ArtworkLook(ink, light / pixels)
    }
    return look
}

@Composable
internal fun rememberArtworkColor(url: String): Color {
    val context = LocalContext.current
    var color by remember { mutableStateOf(Color(0xFF3A3A44)) }
    LaunchedEffect(url) {
        if (url.isBlank()) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(48).allowHardware(false).build()
        val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        var red = 0f
        var green = 0f
        var blue = 0f
        var total = 0f
        val hsv = FloatArray(3)
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                android.graphics.Color.colorToHSV(pixel, hsv)
                val weight = 0.05f + hsv[1] * hsv[2]
                red += android.graphics.Color.red(pixel) * weight
                green += android.graphics.Color.green(pixel) * weight
                blue += android.graphics.Color.blue(pixel) * weight
                total += weight
            }
        }
        if (total > 0f) color = Color(red / total / 255f, green / total / 255f, blue / total / 255f)
    }
    return color
}
