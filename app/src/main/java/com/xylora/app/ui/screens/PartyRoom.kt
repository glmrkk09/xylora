package com.xylora.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.xylora.app.ui.components.IosSwitch
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass

/** The screen once you are in a party. */
@Composable
fun PartyRoom(party: PartyClient.State, partyCode: String, hostPort: Int?) {
    val context = LocalContext.current
    val tunnel by PartyTunnel.address.collectAsStateWithLifecycle()
    var confirmExit by remember { mutableStateOf(false) }
    var allowPranks by remember { mutableStateOf(true) }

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

    // Song and room code.
    RoomSection {
        party.playback.track?.let { track ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(VShapes.Medium).background(VPalette.SurfaceHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = VPalette.TextTertiary)
                    AsyncImage(model = track.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = VPalette.TextSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (party.live) VPalette.Success else VPalette.Warning))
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
        PartyStage(party.members, party.you?.memberId, party.you?.isHost == true, allowPranks)
    }

    // All the switches in one place.
    RoomSection {
        hostPort?.let {
            OnlineCard(it)
            RoomLine()
        }
        if (party.you?.isHost == true) {
            RoomSetting("Only I control the music", party.hostOnlyControl) { PartyClient.setHostOnly(it) }
            RoomLine()
        }
        RoomSetting("Let others prank me", allowPranks) { allowPranks = it }
    }

    TextButton(onClick = { confirmExit = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(if (party.you?.isHost == true) "End party" else "Leave party", color = VPalette.Live)
    }
    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text(if (party.you?.isHost == true) "End the party for everyone?" else "Leave the party?") },
            confirmButton = {
                TextButton(onClick = { confirmExit = false; PartyClient.leave() }) {
                    Text(if (party.you?.isHost == true) "End party" else "Leave")
                }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Stay") } }
        )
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
