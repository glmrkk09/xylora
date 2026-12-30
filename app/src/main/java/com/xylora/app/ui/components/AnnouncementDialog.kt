package com.xylora.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.update.Announcement
import com.xylora.app.update.AnnouncementState
import com.xylora.app.update.AnnouncementType
import com.xylora.app.update.Announcements
import com.xylora.app.update.AppUpdater

private val AnnounceViolet = Color(0xFF6A25E8)
private val AnnounceMagenta = Color(0xFFC0268F)

@Composable
fun AnnouncementGate() {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by Announcements.state.collectAsStateWithLifecycle()

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) Announcements.refresh(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val announcement = state.current ?: return
    key(announcement.id) {
        AnnouncementCard(announcement, state, { Announcements.perform(context) }, Announcements::later)
    }
}

@Composable
private fun AnnouncementCard(
    announcement: Announcement,
    state: AnnouncementState,
    onAction: () -> Unit,
    onLater: () -> Unit
) {
    val updater by AppUpdater.state.collectAsStateWithLifecycle()
    val type = announcement.type.lowercase()
    val isApp = type == AnnouncementType.APP
    val isInfo = type !in listOf(
        AnnouncementType.APP,
        AnnouncementType.CLIENTS,
        AnnouncementType.SERVERS,
        AnnouncementType.EXTRACTOR,
        AnnouncementType.TOOLS
    )
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, spring(dampingRatio = 0.68f, stiffness = 280f)) }
    val downloading = state.working && isApp && updater.downloading
    val progress by animateFloatAsState(updater.progress / 100f, tween(200), label = "download")
    val label = when {
        downloading -> "Downloading ${updater.progress}%"
        state.working -> "Updating…"
        state.needsPermission -> "Install update"
        state.error != null -> "Try again"
        announcement.button.isNotBlank() -> announcement.button
        isInfo -> "Got it"
        isApp -> "Update app"
        else -> "Update now"
    }
    val shape = RoundedCornerShape(32.dp)
    val brand = Brush.linearGradient(listOf(AnnounceViolet, AnnounceMagenta))

    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !announcement.enforced,
            dismissOnClickOutside = false
        )
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val p = enter.value
                    alpha = p.coerceIn(0f, 1f)
                    scaleX = 0.82f + 0.18f * p
                    scaleY = 0.82f + 0.18f * p
                    translationY = (1f - p) * 80.dp.toPx()
                }
                .shadow(28.dp, shape, ambientColor = AnnounceViolet, spotColor = AnnounceMagenta)
                .clip(shape)
                .background(VPalette.Surface)
                .background(Brush.verticalGradient(listOf(AnnounceViolet.copy(alpha = 0.22f), Color.Transparent), endY = 420f))
                .border(1.dp, Brush.verticalGradient(listOf(AnnounceViolet.copy(alpha = 0.75f), VPalette.EdgeShade)), shape)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(brand), contentAlignment = Alignment.Center) {
                Icon(
                    if (isInfo) Icons.Rounded.Campaign else Icons.Rounded.SystemUpdateAlt,
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
            if (announcement.enforced) {
                Text(
                    "Required",
                    Modifier.padding(top = 14.dp).clip(CircleShape).background(VPalette.Warning.copy(alpha = 0.16f))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = VPalette.Warning
                )
            }
            Text(
                announcement.title.ifBlank { "Announcement" },
                Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.headlineMedium,
                color = VPalette.TextPrimary,
                textAlign = TextAlign.Center
            )
            if (announcement.message.isNotBlank()) {
                Text(
                    announcement.message,
                    Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = VPalette.TextSecondary,
                    textAlign = TextAlign.Center
                )
            }
            val note = state.error ?: if (state.needsPermission) "Allow installs for Xylora, then tap Install update." else null
            if (note != null) {
                Text(
                    note,
                    Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.error != null) VPalette.Live else VPalette.Warning,
                    textAlign = TextAlign.Center
                )
            }
            if (downloading) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.padding(top = 16.dp).fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = AnnounceMagenta,
                    trackColor = VPalette.SurfaceHigh
                )
            }
            Row(
                Modifier.padding(top = 20.dp).fillMaxWidth().heightIn(min = 52.dp).clip(CircleShape).background(brand)
                    .clickable(enabled = !state.working, onClick = onAction),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.working) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White)
            }
            if (!announcement.enforced && !state.working) {
                Text(
                    "Later",
                    Modifier.padding(top = 8.dp).clip(CircleShape).clickable(onClick = onLater)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = VPalette.TextSecondary
                )
            }
        }
    }
}
