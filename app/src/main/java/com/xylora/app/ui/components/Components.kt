package com.xylora.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xylora.app.BuildConfig
import com.xylora.app.data.local.DownloadEntity
import com.xylora.app.data.network.MessageBus
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatCount
import com.xylora.app.domain.formatDuration
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import com.xylora.app.update.AppUpdater
import kotlinx.coroutines.flow.SharedFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/** Springy press-scale feedback. Pass the same interaction source to the clickable. */
@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource, scaleDown: Float = 0.97f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 650f),
        label = "pressScale"
    )
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
fun pressScaleBox(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 650f),
        label = "pressBox"
    )
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                } else {
                    Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
                }
            )
    ) { content() }
}

@Composable
fun Thumbnail(
    url: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    cornerRadius: Dp = 12.dp
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(VPalette.SurfaceHigh)
    ) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(url.artworkAt(720))
                    .crossfade(true)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(VPalette.SurfaceHigh, VPalette.Surface, VPalette.OutlineSoft)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = VPalette.TextTertiary,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        // Drawn above the image so the edge stays visible on dark thumbnails.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(1.dp, VPalette.OutlineSoft, RoundedCornerShape(cornerRadius))
        )
    }
}

@Composable
fun DurationChip(text: String, modifier: Modifier = Modifier) {
    if (text.isBlank() || text == "0:00") return
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = Color(0xCC000000)
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = VPalette.Live
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "LIVE",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun CategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .pressScale(interaction, 0.94f)
            .clip(VShapes.Pill)
            .background(if (selected) VPalette.TextPrimary else VPalette.SurfaceElevated)
            .border(1.dp, if (selected) Color.Transparent else VPalette.Outline, VShapes.Pill)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) VPalette.Bg else VPalette.TextSecondary,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        )
    }
}

@Composable
fun PillTag(text: String, modifier: Modifier = Modifier, color: Color = VPalette.TextSecondary) {
    Surface(
        modifier = modifier,
        shape = VShapes.Pill,
        color = VPalette.SurfaceHigh
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun ChannelAvatar(url: String, name: String, size: Dp = 40.dp) {
    val accent = LocalXyloraAccent.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(accent.soft)
            .border(1.dp, VPalette.Outline, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = name.trim().take(1).uppercase().ifBlank { "?" },
                color = VPalette.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.4f).sp
            )
        }
    }
}

private fun statsLine(item: VideoItem): String = listOfNotNull(
    item.views.takeIf { it > 0 }?.let { "${formatCount(it)} views" },
    item.uploadedAt.takeIf { it.isNotBlank() }
).joinToString(" · ")

/** Large 16:9 card used in feeds and grids. */
@Composable
fun VideoCard(
    item: VideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showThumbnail: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.98f)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        if (showThumbnail) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            ) {
                Thumbnail(
                    url = item.thumbnailUrl,
                    modifier = Modifier.fillMaxSize(),
                    contentDescription = item.title,
                    cornerRadius = 20.dp
                )
                if (item.isLive) {
                    LiveBadge(Modifier.align(Alignment.BottomEnd).padding(12.dp))
                } else {
                    DurationChip(
                        formatDuration(item.durationSec),
                        Modifier.align(Alignment.BottomEnd).padding(12.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (showThumbnail) {
                ChannelAvatar(item.channelAvatarUrl, item.channelName, size = 38.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = VPalette.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.channelName.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = item.channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = VPalette.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val stats = statsLine(item)
                if (stats.isNotBlank()) {
                    Text(
                        text = stats,
                        style = MaterialTheme.typography.bodySmall,
                        color = VPalette.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Compact horizontal row used in lists, search, related videos, channel tabs. */
@Composable
fun VideoRow(
    item: VideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClickChannel: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showDuration: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(modifier = Modifier.width(152.dp).height(86.dp)) {
            Thumbnail(
                url = item.thumbnailUrl,
                modifier = Modifier.fillMaxSize(),
                contentDescription = item.title,
                cornerRadius = 14.dp
            )
            if (item.isLive) {
                LiveBadge(Modifier.align(Alignment.BottomEnd).padding(6.dp))
            } else if (showDuration) {
                DurationChip(
                    formatDuration(item.durationSec),
                    Modifier.align(Alignment.BottomEnd).padding(6.dp)
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                color = VPalette.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            if (item.channelName.isNotBlank()) {
                Text(
                    text = item.channelName,
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (onClickChannel != null) Modifier.clickable(onClick = onClickChannel) else Modifier
                )
            }
            val sub = statsLine(item)
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailing != null) {
                Spacer(Modifier.height(6.dp))
                trailing()
            }
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val accent = LocalXyloraAccent.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .glass(VShapes.XLarge),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent.primary, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = VPalette.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = VPalette.TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onAction,
                shape = VShapes.Pill,
                colors = ButtonDefaults.buttonColors(containerColor = accent.primary, contentColor = accent.onPrimary)
            ) {
                Text(actionLabel, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun LoadingRow(text: String = "Loading…", modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            color = LocalXyloraAccent.current.primary,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = VPalette.TextSecondary)
    }
}

/** Skeleton placeholder cards shown during first loads. */
@Composable
fun SkeletonFeed(modifier: Modifier = Modifier, count: Int = 4) {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
        label = "skeletonAlpha"
    )
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp).alpha(pulse)) {
        repeat(count) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(VShapes.Large)
                    .background(VPalette.SurfaceElevated)
            )
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(VPalette.SurfaceElevated)
            )
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(VPalette.SurfaceElevated)
            )
            Spacer(Modifier.height(22.dp))
        }
    }
}

/** Transient bottom-center pills for "Switching source…" / "Retrying…" messages. */
@Composable
fun MessageHost(messages: SharedFlow<String>, modifier: Modifier = Modifier) {
    var current by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(messages) {
        messages.collect { msg ->
            current = msg
            kotlinx.coroutines.delay(2200)
            if (current == msg) current = null
        }
    }
    val text = current ?: return
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            shape = VShapes.Pill,
            color = VPalette.SurfaceHigh,
            border = BorderStroke(1.dp, VPalette.Outline),
            shadowElevation = 8.dp
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                CircularProgressIndicator(
                    color = LocalXyloraAccent.current.primary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(text, style = MaterialTheme.typography.labelLarge, color = VPalette.TextPrimary)
            }
        }
    }
}

/** Global update banner shown on top-level screens when a verified update is ready. */
@Composable
fun UpdateBanner(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    val state by AppUpdater.state.collectAsState()
    val context = LocalContext.current
    val accent = LocalXyloraAccent.current
    val manifest = state.available ?: return
    val ready = state.readyPath.isNotBlank()
    Box(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).glass(VShapes.Large)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accent.soft),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, tint = accent.primary, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.downloading) "Downloading v${manifest.version}… ${state.progress}%"
                    else if (ready) "Update v${manifest.version} ready"
                    else "Update v${manifest.version} available",
                    style = MaterialTheme.typography.titleSmall,
                    color = VPalette.TextPrimary
                )
                Text(
                    text = if (state.error != null) state.error!! else "Tap to review in Settings",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.error != null) accent.primary else VPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (state.downloading) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { state.progress / 100f },
                        color = accent.primary,
                        trackColor = VPalette.SurfaceHigh,
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(VShapes.Pill)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (ready) {
                IconButton(
                    onClick = {
                        if (AppUpdater.canInstallPackages(context)) {
                            AppUpdater.install(context, java.io.File(state.readyPath))
                        } else {
                            AppUpdater.openInstallPermissionSettings(context)
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = "Install update", tint = accent.primary)
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = "Update details", tint = VPalette.TextSecondary)
            }
        }
    }
}

/** Compact download list row with progress bar and pause/resume/cancel/retry/delete actions. */
@Composable
fun DownloadCard(
    entity: DownloadEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = LocalXyloraAccent.current
    val active = entity.state == DownloadEntity.ACTIVE
    val done = entity.state == DownloadEntity.DONE
    val failed = entity.state == DownloadEntity.FAILED
    val paused = entity.state == DownloadEntity.PAUSED || entity.state == DownloadEntity.QUEUED
    val frac = if (entity.bytesTotal > 0) (entity.bytesDone.toFloat() / entity.bytesTotal).coerceIn(0f, 1f) else 0f
    Box(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).glass(VShapes.Large)
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(68.dp)
                    .clickable(enabled = done, onClick = onOpen)
            ) {
                Thumbnail(
                    url = entity.thumbnailUrl,
                    modifier = Modifier.fillMaxSize(),
                    contentDescription = entity.title,
                    cornerRadius = 10.dp
                )
                if (done) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(0x66000000)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entity.title.ifBlank { entity.videoId },
                    style = MaterialTheme.typography.titleSmall,
                    color = VPalette.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                val statusText = when (entity.state) {
                    DownloadEntity.ACTIVE -> {
                        val pct = (frac * 100).toInt()
                        "Downloading • $pct% • ${formatBytes(entity.bytesDone)}${if (entity.bytesTotal > 0) " / ${formatBytes(entity.bytesTotal)}" else ""}"
                    }
                    DownloadEntity.QUEUED -> "Queued • ${entity.quality}"
                    DownloadEntity.PAUSED -> "Paused • ${formatBytes(entity.bytesDone)}${if (entity.bytesTotal > 0) " / ${formatBytes(entity.bytesTotal)}" else ""}"
                    DownloadEntity.DONE -> "Completed • ${entity.quality} • MP4"
                    DownloadEntity.FAILED -> "Failed${if (!entity.error.isNullOrBlank()) " • ${entity.error}" else ""}"
                    else -> entity.state
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        failed -> accent.primary
                        done -> VPalette.Success
                        else -> VPalette.TextSecondary
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (active || entity.state == DownloadEntity.PAUSED) {
                    Spacer(Modifier.height(7.dp))
                    LinearProgressIndicator(
                        progress = { frac },
                        color = if (paused) VPalette.Warning else accent.primary,
                        trackColor = VPalette.SurfaceHigh,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(VShapes.Pill)
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    active -> {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Pause", tint = VPalette.TextPrimary)
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = VPalette.TextSecondary)
                        }
                    }
                    entity.state == DownloadEntity.PAUSED || entity.state == DownloadEntity.QUEUED -> {
                        IconButton(onClick = onResume) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", tint = accent.primary)
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = VPalette.TextSecondary)
                        }
                    }
                    failed -> {
                        IconButton(onClick = onRetry) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Retry", tint = accent.primary)
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Rounded.Close, contentDescription = "Delete", tint = VPalette.TextSecondary)
                        }
                    }
                    done -> {
                        IconButton(onClick = onOpen) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = accent.primary)
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Rounded.Close, contentDescription = "Delete download", tint = VPalette.TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.2f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
fun XyloraLogo(size: Dp = 28.dp, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.xylora.app.R.drawable.logo_xylora),
            contentDescription = null,
            modifier = Modifier.size(size * 1.25f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Xylora",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Black,
            color = VPalette.TextPrimary,
            letterSpacing = (-0.4).sp,
            modifier = Modifier.alignByBaseline()
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "by: mrk",
            style = MaterialTheme.typography.labelSmall,
            color = VPalette.TextTertiary,
            modifier = Modifier.alignByBaseline()
        )
    }
}

@Composable
fun ProfileAvatar(url: String, name: String, size: Dp = 32.dp, onClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(VPalette.SurfaceHigh)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(Icons.Rounded.Person, contentDescription = name, tint = VPalette.TextSecondary, modifier = Modifier.size(size * 0.62f))
        }
    }
}

@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = if (onBack != null) 4.dp else 20.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = VPalette.TextPrimary
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = if (onBack == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium,
                color = VPalette.TextPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        actions()
    }
}

@Composable
fun DividerSoft(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(1.dp).background(VPalette.OutlineSoft))
}

/** Reusable playlist row used on channel tabs and library lists. */
@Composable
fun PlaylistCardRow(
    playlist: com.xylora.app.domain.Playlist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.width(140.dp).height(80.dp)) {
            Thumbnail(playlist.thumbnailUrl, Modifier.fillMaxSize(), playlist.title, cornerRadius = 10.dp)
            Surface(
                color = VPalette.ScrimBottom,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                shape = RoundedCornerShape(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Icon(
                        Icons.Rounded.PlaylistPlay,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${playlist.videoCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.titleSmall,
                color = VPalette.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = listOfNotNull(
                    "Playlist",
                    playlist.channelName.takeIf { it.isNotBlank() }
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = VPalette.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
