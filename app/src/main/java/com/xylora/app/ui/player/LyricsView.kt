package com.xylora.app.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.xylora.app.data.lyrics.LyricAlignment
import com.xylora.app.data.lyrics.LyricLine
import com.xylora.app.data.lyrics.Lyrics
import com.xylora.app.data.lyrics.LyricsRomanization
import com.xylora.app.ui.components.Haptic
import com.xylora.app.ui.components.pressScale
import com.xylora.app.ui.components.rememberHaptics

private const val DIM = 0.32f

/** Kept for the whole session, so it stays on from one song to the next. */
private var showReadings by mutableStateOf(true)

private var showTranslation by mutableStateOf(false)

/**
 * Large left-aligned lyrics: the current line is lit (word by word where the
 * provider timed words), the rest soften with distance, and a tap seeks.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LyricsView(state: NowPlayingState, player: Player, onSeek: (Long) -> Unit) {
    val lyrics = state.lyrics
    if (state.lyricsLoading || lyrics == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                state.lyricsLoading -> CircularProgressIndicator(color = Color.White)
                !state.lyricsEnabled -> Text("Lyrics are turned off in Settings", color = Color.White.copy(alpha = 0.7f))
                else -> Text("No lyrics found for this song", color = Color.White.copy(alpha = 0.7f))
            }
        }
        return
    }

    val romaji = rememberReadings(lyrics)
    val readings = romaji.lines
    val translation = rememberTranslation(lyrics)
    val translated = translation.lines

    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    val synced = lyrics.synced
    var picked by remember(lyrics) { mutableStateOf(emptySet<Int>()) }
    val picking = picked.isNotEmpty()
    val haptics = LocalHapticFeedback.current
    BackHandler(enabled = picking) { picked = emptySet() }
    fun toggle(index: Int) {
        picked = if (index in picked) picked - index else if (picked.size < 10) picked + index else picked
    }

    LaunchedEffect(state.lineIndex, lyrics, dragged, picking) {
        if (synced && !dragged && !picking && state.lineIndex >= 0) {
            runCatching { list.animateScrollToItem((state.lineIndex - 1).coerceAtLeast(0)) }
        }
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        state = list,
        // Lines fade out at the top and bottom instead of being cut off.
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        (24.dp.toPx() / size.height).coerceAtMost(0.2f) to Color.Black,
                        (1f - 96.dp.toPx() / size.height).coerceAtLeast(0.5f) to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
        contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 24.dp, bottom = 220.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            val active = synced && index == state.lineIndex
            val distance = if (synced) kotlin.math.abs(index - state.lineIndex) else 0
            val zoom by animateFloatAsState(if (!synced || active) 1f else 0.93f, spring(dampingRatio = 0.65f, stiffness = 260f), label = "zoom")
            val soften by animateDpAsState(if (!synced || active || dragged || picking) 0.dp else minOf(distance, 4).dp, tween(320), label = "soften")
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        transformOrigin = TransformOrigin(if (line.alignment == LyricAlignment.End) 1f else 0f, 0.5f)
                    }
                    .blur(soften)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (index in picked) Color.White.copy(alpha = 0.18f) else Color.Transparent)
                    .combinedClickable(
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (index !in picked) toggle(index)
                        },
                    ) { if (picking) toggle(index) else if (synced) onSeek(line.timeMs) }
                    .padding(vertical = 4.dp)
            ) {
                val reading = readings?.getOrNull(index)
                val shown = translated?.getOrNull(index) ?: line
                Line(shown, active, synced, player, big = true)
                reading?.takeIf { it.text != line.text }?.let { Reading(it, line, active || !synced) }
                line.background?.let { background ->
                    Line(shown.background ?: background, active, synced, player, big = false)
                    reading?.background?.takeIf { it.text != background.text }
                        ?.let { Reading(it, background, active || !synced) }
                }
            }
        }
        item {
            Text(
                "Lyrics from ${lyrics.source.label}" + if (synced) "" else " · not timed",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.45f),
            )
        }
    }
        if (picking) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
                    .background(Color(0xE61C1C1E), RoundedCornerShape(24.dp))
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(onClick = { picked = emptySet() }) { Text("Cancel", color = Color.White) }
                Button(
                    onClick = {
                        val chosen = picked.sorted()
                        LyricShare.request = ShareRequest(
                            lines = chosen.map { i ->
                                val original = lyrics.lines[i].text.ifBlank { "♪" }
                                ShareLine(
                                    text = original,
                                    reading = readings?.getOrNull(i)?.text?.takeIf { it != original },
                                    // Included while the English toggle is on.
                                    english = translated?.getOrNull(i)?.text?.takeIf { !it.trim().equals(original.trim(), ignoreCase = true) },
                                )
                            },
                            // Each line stays as long as it is sung, within sensible limits.
                            durations = chosen.map { i ->
                                val next = lyrics.lines.getOrNull(i + 1)
                                if (synced && next != null) (next.timeMs - lyrics.lines[i].timeMs).coerceIn(1800L, 10_000L) else 3000L
                            },
                            // Untimed lyrics take the sound from where the song is now.
                            starts = if (synced) chosen.map { lyrics.lines[it].timeMs }
                            else List(chosen.size) { player.currentPosition + it * 3000L },
                            mediaId = player.currentMediaItem?.mediaId.orEmpty(),
                            mediaUri = player.currentMediaItem?.localConfiguration?.uri,
                            title = state.title, artist = state.artist, artwork = state.artwork,
                        )
                        picked = emptySet()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                ) { Text("Share") }
            }
        }
        if (!picking) Column(
            Modifier.align(Alignment.BottomEnd).padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (translation.available) {
                val unchanged = translated != null &&
                    translated.map { it.text.lowercase() } == lyrics.lines.map { it.text.trim().lowercase() }
                Toggle(
                    label = when {
                        !showTranslation -> "English off"
                        translation.failed -> "Translation unavailable"
                        translated == null -> "Translating…"
                        unchanged -> "Already in English"
                        else -> "English on"
                    },
                    on = showTranslation,
                ) { showTranslation = !showTranslation }
            }
            if (romaji.available) {
                Toggle(
                    label = when {
                        !showReadings -> "Romaji off"
                        romaji.failed -> "Romanization unavailable"
                        readings == null -> "Romanizing…"
                        else -> "Romaji on"
                    },
                    on = showReadings,
                ) { showReadings = !showReadings }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, onToggle: () -> Unit) {
    val haptics = rememberHaptics()
    val press = remember { MutableInteractionSource() }
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (on) Color.Black else Color.White,
        modifier = Modifier
            .pressScale(press, 0.9f)
            .glass(CircleShape, 0.16f)
            .background(if (on) Color.White.copy(alpha = 0.85f) else Color.Transparent)
            .clickable(press, indication = null) {
                haptics.play(if (on) Haptic.ToggleOff else Haptic.ToggleOn)
                onToggle()
            }
            .padding(horizontal = 18.dp, vertical = 12.dp),
    )
}

internal class Romaji(val available: Boolean, val lines: List<LyricLine>?, val failed: Boolean)

internal class Translation(val available: Boolean, val lines: List<LyricLine>?, val failed: Boolean)

/** The readings of [lyrics] while the toggle is on, fetched on first need. */
@Composable
internal fun rememberReadings(lyrics: Lyrics?): Romaji {
    val available = remember(lyrics) { lyrics != null && LyricsRomanization.isNeeded(lyrics.lines) }
    var readings by remember(lyrics) { mutableStateOf<List<LyricLine>?>(null) }
    var failed by remember(lyrics) { mutableStateOf(false) }
    LaunchedEffect(lyrics, showReadings) {
        if (showReadings && available && readings == null) {
            failed = false
            readings = LyricsRomanization.romanize(lyrics!!.lines)
            failed = readings == null
        }
    }
    return Romaji(available, readings?.takeIf { showReadings }, failed)
}

@Composable
internal fun rememberTranslation(lyrics: Lyrics?): Translation {
    val available = remember(lyrics) { lyrics != null && LyricsRomanization.canTranslate(lyrics.lines) }
    var translated by remember(lyrics) { mutableStateOf<List<LyricLine>?>(null) }
    var failed by remember(lyrics) { mutableStateOf(false) }
    LaunchedEffect(lyrics, showTranslation) {
        if (showTranslation && available && translated == null) {
            failed = false
            translated = LyricsRomanization.translate(lyrics!!.lines)
            failed = translated == null
        }
    }
    return Translation(available, translated?.takeIf { showTranslation }, failed)
}

@Composable
private fun Reading(reading: LyricLine, original: LyricLine, lit: Boolean) {
    Text(
        text = reading.text,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color.White.copy(alpha = if (lit) 0.75f else DIM),
        textAlign = if (original.alignment == LyricAlignment.End) TextAlign.End else TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Line(line: LyricLine, active: Boolean, synced: Boolean, player: Player, big: Boolean) {
    val words = active && (line.isWordSynced || line.timingSource != null)
    var position by remember(line) { mutableLongStateOf(0L) }
    // Only the line being sung is redrawn every frame.
    LaunchedEffect(words) {
        while (words) {
            withFrameMillis { }
            position = player.currentPosition
        }
    }
    val text = if (words) sweep(line, position) else AnnotatedString(line.text.ifBlank { "♪" })
    Text(
        text = text,
        fontSize = if (big) 30.sp else 20.sp,
        lineHeight = if (big) 36.sp else 26.sp,
        fontWeight = FontWeight.Bold,
        color = when {
            words -> Color.White.copy(alpha = DIM)
            active || !synced -> Color.White
            else -> Color.White.copy(alpha = DIM)
        },
        textAlign = if (line.alignment == LyricAlignment.End) TextAlign.End else TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** [line] with everything sung by [position] lit. */
private fun sweep(line: LyricLine, position: Long): AnnotatedString = buildAnnotatedString {
    append(line.text)
    var lit = if (line.timingSource != null) line.revealedChars(position).toInt().coerceIn(0, line.text.length) else 0
    line.words.forEachIndexed { index, word ->
        val span = line.wordSpans.getOrNull(index) ?: return@forEachIndexed
        val sung = word.charsSungAt(position).toInt()
        if (sung > 0) lit = maxOf(lit, minOf(span.first + sung, line.text.length))
    }
    if (lit > 0) addStyle(SpanStyle(color = Color.White), 0, lit)
}
