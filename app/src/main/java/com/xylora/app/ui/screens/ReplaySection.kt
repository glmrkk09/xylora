package com.xylora.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.xylora.app.ui.theme.LocalXyloraAccent
import kotlin.math.absoluteValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.xylora.app.data.local.ListenEntity
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.components.liquidGlassRim
import com.xylora.app.domain.VideoItem
import com.xylora.app.playback.PlayQueue
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PERIODS = listOf("Weekly" to 7L, "Monthly" to 30L, "Yearly" to 365L, "Lifetime" to 0L)

private class Top(val event: ListenEntity, val plays: Int, val ms: Long)

private fun List<ListenEntity>.top(key: (ListenEntity) -> String) =
    groupBy(key).values
        .map { rows -> Top(rows.last(), rows.size, rows.sumOf { it.listenedMs }) }
        .sortedWith(compareByDescending<Top> { it.plays }.thenByDescending { it.ms })

@Composable
fun ReplaySection(graph: AppGraph, onOpenVideo: (String) -> Unit) {
    val accent = LocalXyloraAccent.current
    val haptics = LocalHapticFeedback.current
    val all by graph.db.listenDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    var period by rememberSaveable { mutableIntStateOf(3) }
    val (label, days) = PERIODS[period]
    val events = remember(all, period) {
        val from = if (days == 0L) 0L else System.currentTimeMillis() - days * 86_400_000L
        // Quick skips are logged for recommendations but aren't counted as plays.
        all.filter { it.startedAt >= from && it.listenedMs >= 10_000L }
    }
    val songs = remember(events) { events.top { it.videoId } }
    val artist = remember(events) { events.filter { it.artist.isNotBlank() }.top { it.artist }.firstOrNull() }
    val since = all.firstOrNull()?.let { SimpleDateFormat("MM / yy", Locale.US).format(Date(it.startedAt)) } ?: "—"
    val footer = "${events.size} plays · ${if (days == 0L) "All time" else "Last $days days"}"

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Replay", style = MaterialTheme.typography.titleLarge, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold)
        BoxWithConstraints(Modifier.fillMaxWidth().glass(VShapes.Pill).liquidGlassRim(VShapes.Pill).padding(4.dp)) {
            val width = maxWidth / PERIODS.size
            val x by animateDpAsState(width * period, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow), label = "period")
            Box(Modifier.offset(x = x).width(width).height(34.dp).glass(VShapes.Pill, accent.primary.copy(alpha = 0.28f)).liquidGlassRim(VShapes.Pill))
            Row {
                PERIODS.forEachIndexed { index, item ->
                    Box(
                        Modifier.width(width).height(34.dp).clip(VShapes.Pill).clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            period = index
                        },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(item.first, style = MaterialTheme.typography.labelMedium, color = if (index == period) VPalette.TextPrimary else VPalette.TextSecondary)
                    }
                }
            }
        }
        val minutes by animateIntAsState((events.sumOf { it.listenedMs } / 60_000).toInt(), tween(900, easing = FastOutSlowInEasing), label = "minutes")
        val cards = buildList {
            add(Triple("$minutes", "MINUTES LISTENED", footer))
            songs.firstOrNull()?.let { add(Triple(it.event.title, "TOP SONG", it.event.artist)) }
            artist?.let { add(Triple(it.event.artist, "TOP ARTIST", "${it.plays} plays · $label")) }
        }
        val pager = rememberPagerState(pageCount = { cards.size })
        HorizontalPager(pager, contentPadding = PaddingValues(end = 36.dp), pageSpacing = 10.dp) { page ->
            val card = cards.getOrNull(page) ?: return@HorizontalPager
            ReplayCard(card.first, card.second, card.third, since, Modifier.graphicsLayer {
                val away = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                scaleX = 1f - 0.07f * away
                scaleY = scaleX
                alpha = 1f - 0.4f * away
            })
        }
        if (songs.isEmpty()) {
            Text("Play some music and your Replay shows up here.", color = VPalette.TextSecondary, style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().pressable {
                PlayQueue.items = songs.take(50).map {
                    VideoItem(id = it.event.videoId, title = it.event.title, channelName = it.event.artist, thumbnailUrl = it.event.thumbnailUrl)
                }
                onOpenVideo(songs.first().event.videoId)
            }.glass(VShapes.Large).liquidGlassRim(VShapes.Large).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VPalette.TextPrimary)
            Spacer(Modifier.width(10.dp))
            Text("Play your Replay", color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
        }
        Text("Top songs", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold)
        AnimatedContent(
            targetState = period to songs.take(5),
            contentKey = { it.first },
            transitionSpec = { (fadeIn(tween(300)) + slideInVertically { it / 12 }) togetherWith fadeOut(tween(120)) },
            label = "songs"
        ) { (_, list) ->
            Column(
                Modifier.fillMaxWidth().glass(VShapes.Large).liquidGlassRim(VShapes.Large).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
        list.forEachIndexed { index, song ->
            Row(Modifier.fillMaxWidth().enter(index).pressable { onOpenVideo(song.event.videoId) }, verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}", Modifier.width(28.dp), color = VPalette.TextSecondary, fontWeight = FontWeight.Bold)
                AsyncImage(song.event.thumbnailUrl, null, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.event.title, color = VPalette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${song.event.artist} · ${song.ms / 60_000} min", color = VPalette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                Text("${song.plays}", color = VPalette.TextTertiary)
            }
        }
            }
        }
    }
}

/** Shrinks a little while held, then springs back. */
@Composable
private fun Modifier.pressable(onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(dampingRatio = 0.6f), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = source, indication = null, onClick = onClick)
}

/** Rows rise into place one after another. */
@Composable
private fun Modifier.enter(index: Int): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(350, delayMillis = index * 60, easing = FastOutSlowInEasing)) }
    return graphicsLayer { alpha = progress.value; translationY = (1f - progress.value) * 24.dp.toPx() }
}

@Composable
private fun ReplayCard(value: String, label: String, footer: String, since: String, modifier: Modifier) {
    val accent = LocalXyloraAccent.current
    val glow by rememberInfiniteTransition(label = "glow").animateFloat(
        0f, 1f, infiniteRepeatable(tween(6000), RepeatMode.Reverse), label = "drift"
    )
    Column(
        modifier.fillMaxWidth().height(190.dp).glass(VShapes.Large).liquidGlassRim(VShapes.Large)
            .drawBehind {
                val center = androidx.compose.ui.geometry.Offset(size.width * (0.15f + 0.7f * glow), 0f)
                drawRect(Brush.radialGradient(listOf(accent.primary.copy(alpha = 0.3f), Color.Transparent), center, size.width * 0.8f))
            }
            .padding(18.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text("YOUR LISTENING EXPERIENCE", color = VPalette.TextSecondary, style = MaterialTheme.typography.labelMedium)
        Column {
            Text(value, color = VPalette.TextPrimary, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(label, color = VPalette.TextSecondary, style = MaterialTheme.typography.labelMedium)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(footer, Modifier.weight(1f), color = VPalette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("SINCE $since", color = VPalette.TextSecondary, style = MaterialTheme.typography.labelSmall)
        }
    }
}
