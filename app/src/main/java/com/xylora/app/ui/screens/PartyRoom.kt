package com.xylora.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.xylora.app.party.PartyClient
import com.xylora.app.party.PartyLink
import com.xylora.app.party.PartyTunnel
import com.xylora.app.ui.PartyPranks
import com.xylora.app.ui.components.IosSwitch
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass

/** The screen once you are in a party: a richer "listening room" with its own header. */
@Composable
fun PartyRoom(party: PartyClient.State, partyCode: String, hostPort: Int?) {
    val context = LocalContext.current
    val accent = LocalXyloraAccent.current
    val tunnel by PartyTunnel.address.collectAsStateWithLifecycle()
    var confirmExit by remember { mutableStateOf(false) }
    var browsing by LocalRoomBrowsing.current
    val isHost = party.you?.isHost == true

    fun invite() {
        val online = tunnel
        val address = PartyLink.lanAddress()
        if (hostPort != null && online == "") {
            Toast.makeText(context, "Still getting the public link, try again in a moment", Toast.LENGTH_LONG).show()
            return
        }
        val text = when {
            hostPort == null -> "Listen with me on Xylora" +
                (if (PartyClient.serverUrl.startsWith("https://")) "\n${PartyClient.serverUrl}/j/$partyCode" else "") +
                "\nParty code: $partyCode\nNo app yet? ${PartyLink.DOWNLOAD_URL}"
            !online.isNullOrEmpty() -> "Join my Xylora party:\n$online/j/$partyCode\nParty code: $partyCode"
            address != null -> PartyLink.message("$address:$hostPort", partyCode)
            else -> null
        }
        if (text == null) {
            Toast.makeText(context, "Connect to Wi-Fi or turn on your hotspot first", Toast.LENGTH_LONG).show()
        } else {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            runCatching { context.startActivity(Intent.createChooser(send, "Invite")) }
        }
    }

    // Top of the room: live status + Leave/End, always in reach, never buried at the bottom.
    RoomHeaderBar(
        live = party.live,
        memberCount = party.members.size,
        isHost = isHost,
        accent = accent.primary,
        onLeave = { confirmExit = true },
    )

    // Song and room code.
    RoomSection {
        party.playback.track?.let { track ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlowingArt(url = track.thumbnailUrl, live = party.live, accent = accent.primary)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = VPalette.TextSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    if (party.playback.isPlaying && party.live) EqualizerBars(accent.primary) else {
                        Text(if (party.live) "Paused" else "Reconnecting…", style = MaterialTheme.typography.labelSmall, color = VPalette.TextTertiary)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        Row(
            Modifier.fillMaxWidth().clip(VShapes.Medium).background(VPalette.SurfaceHigh).clickable {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Party code", partyCode))
                Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
            }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveDot(live = party.live)
                    Text(if (party.live) "Room code" else "Reconnecting…", style = MaterialTheme.typography.labelMedium,
                        color = VPalette.TextSecondary, modifier = Modifier.padding(start = 6.dp))
                }
                Text(partyCode, fontSize = 30.sp, letterSpacing = 5.sp, fontWeight = FontWeight.Bold, color = VPalette.TextPrimary, maxLines = 1)
            }
            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy code", tint = VPalette.TextSecondary)
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { invite() }, shape = VShapes.Pill, modifier = Modifier.fillMaxWidth().height(50.dp)) {
            Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
            Text("Invite friends", modifier = Modifier.padding(start = 8.dp))
        }
    }

    TalkButton(enabled = party.live)

    RoomSection {
        Row {
            Text("In the room", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, modifier = Modifier.weight(1f))
            Text("${party.members.size}/${party.maxMembers}", style = MaterialTheme.typography.titleMedium, color = VPalette.TextTertiary)
        }
        PartyStage(party.members, party.you?.memberId, isHost)
    }

    // All the switches in one place.
    RoomSection {
        hostPort?.let {
            OnlineCard(it)
            RoomLine()
        }
        if (isHost) {
            RoomSetting("Only I control the music", party.hostOnlyControl) { PartyClient.setHostOnly(it) }
            RoomLine()
        }
        RoomSetting("Let others prank me", PartyPranks.allowed) { PartyPranks.allowed = it }
    }

    UpNext(party)

    if (!party.controlsLocked) BrowseMusicCard(accent = accent.primary, onClick = { browsing = true })

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text(if (isHost) "End the party for everyone?" else "Leave the party?") },
            confirmButton = {
                TextButton(onClick = { confirmExit = false; PartyClient.leave() }) {
                    Text(if (isHost) "End party" else "Leave")
                }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Stay") } }
        )
    }
}

@Composable
private fun UpNext(party: PartyClient.State) {
    RoomSection {
        Text("Up next", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary)
        if (party.queue.items.isEmpty()) {
            Text("Nothing lined up. Recommendations play after this song.",
                style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
        }
        party.queue.items.forEachIndexed { index, track ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = track.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(VShapes.Small).background(VPalette.SurfaceHigh))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(track.title, style = MaterialTheme.typography.bodyMedium, color = VPalette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!party.controlsLocked) {
                    IconButton(onClick = { PartyClient.updateQueue(party.queue.items.filterIndexed { i, _ -> i != index }) }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Remove ${track.title}", tint = VPalette.TextTertiary)
                    }
                }
            }
        }
    }
}

/** Sticky-feeling bar at the very top of the room: a pulsing live badge plus Leave/End, always one tap away. */
@Composable
private fun RoomHeaderBar(live: Boolean, memberCount: Int, isHost: Boolean, accent: Color, onLeave: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .glass(VShapes.Large)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiveDot(live = live)
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text("Listening Party", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = VPalette.TextPrimary)
            Text(
                if (live) "$memberCount in the room · synced" else "Reconnecting…",
                style = MaterialTheme.typography.labelMedium,
                color = if (live) VPalette.TextSecondary else accent,
            )
        }
        TextButton(onClick = onLeave, colors = ButtonDefaults.textButtonColors(contentColor = VPalette.Live)) {
            Text(if (isHost) "End" else "Leave", fontWeight = FontWeight.SemiBold)
        }
    }
}

/** A soft breathing dot: steady green while live, amber and pulsing while reconnecting. */
@Composable
private fun LiveDot(live: Boolean) {
    val infinite = rememberInfiniteTransition(label = "liveDot")
    val pulse by infinite.animateFloat(
        initialValue = if (live) 0.85f else 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (live) 1400 else 650, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    Box(
        Modifier
            .size(10.dp)
            .graphicsLayer { scaleX = if (live) 1f else pulse; scaleY = if (live) 1f else pulse; alpha = pulse }
            .clip(CircleShape)
            .background(if (live) VPalette.Success else VPalette.Warning)
    )
}

/** Tiny animated equalizer bars shown while the room's song is actually playing. */
@Composable
private fun EqualizerBars(accent: Color) {
    val infinite = rememberInfiniteTransition(label = "eq")
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.height(14.dp)) {
        repeat(4) { i ->
            val height by infinite.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    tween(380 + i * 90, easing = LinearEasing),
                    RepeatMode.Reverse,
                ),
                label = "bar$i",
            )
            Box(
                Modifier
                    .padding(end = 3.dp)
                    .width(3.dp)
                    .fillMaxHeight(height)
                    .clip(VShapes.Small)
                    .background(accent)
            )
        }
    }
}

/** Album art with a slow-breathing accent-colored glow behind it, like the room itself is alive. */
@Composable
private fun GlowingArt(url: String?, live: Boolean, accent: Color) {
    val infinite = rememberInfiniteTransition(label = "glow")
    val glow by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = if (live) 0.85f else 0.4f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glowAlpha",
    )
    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(64.dp)
                .scale(1.12f)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(accent.copy(alpha = glow * 0.55f), Color.Transparent)))
        )
        Box(Modifier.size(56.dp).clip(VShapes.Medium).background(VPalette.SurfaceHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = VPalette.TextTertiary)
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** Premium gradient call-to-action at the bottom of the room: pulls people into search to queue more music. */
@Composable
private fun BrowseMusicCard(accent: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(VShapes.Large)
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.22f), VPalette.SurfaceElevated)))
            .border(1.dp, Brush.horizontalGradient(listOf(accent.copy(alpha = 0.5f), VPalette.EdgeShade)), VShapes.Large)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = accent)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text("Add songs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = VPalette.TextPrimary)
            Text("Find songs and add them to the room's queue", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
        }
        Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = VPalette.TextTertiary)
    }
}

@Composable
private fun RoomSection(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).glass(VShapes.Large).padding(16.dp),
        content = content,
    )
}

@Composable
private fun RoomLine() = HorizontalDivider(Modifier.padding(vertical = 12.dp), color = VPalette.OutlineSoft)

@Composable
private fun RoomSetting(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, modifier = Modifier.weight(1f))
        IosSwitch(checked = checked, onCheckedChange = onChange)
    }
}
