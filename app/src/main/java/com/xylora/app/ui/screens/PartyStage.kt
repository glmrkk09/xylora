package com.xylora.app.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import com.xylora.app.party.PartyClient
import com.xylora.app.party.PartyMember
import com.xylora.app.party.PartyVoice
import com.xylora.app.ui.theme.VPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val pranks = listOf("shake" to "🫨 Shake", "buzz" to "📳 Buzz", "horn" to "📢 Horn", "flip" to "🙃 Flip")

/** Everyone in the party, with reactions. Tap someone to mute or prank them. */
@Composable
fun PartyStage(members: List<PartyMember>, youId: String?, isHost: Boolean) {
    var picked by remember { mutableStateOf<String?>(null) }
    val bubbles = remember { mutableStateMapOf<String, String>() }

    val speaking by PartyVoice.speaking.collectAsState()
    val muted by PartyVoice.muted.collectAsState()

    // Bubbles only; the prank itself is played app-wide by PrankLayer.
    LaunchedEffect(Unit) {
        PartyClient.effects.collect { fx ->
            launch {
                val label = pranks.firstOrNull { it.first == fx.kind }?.second
                val seat = if (label == null) fx.from else fx.to
                val bubble = label?.substringBefore(' ') ?: fx.kind
                bubbles[seat] = bubble
                delay(2000)
                if (bubbles[seat] == bubble) bubbles.remove(seat)
            }
        }
    }

    Column(
        Modifier.padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        members.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { m ->
                    val tint = listOf(0xFF7B2FF7, 0xFFE62BD8, 0xFF1E88E5, 0xFF00897B, 0xFFF4511E)[(m.memberId.hashCode() and 0x7FFFFFFF) % 5]
                    val isMuted = PartyVoice.muteKey(m) in muted
                    val talking = !isMuted && m.memberId in speaking
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = m.memberId != youId) { picked = m.memberId }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier.size(64.dp).border(2.dp, if (talking) VPalette.Success else Color.Transparent, CircleShape).padding(5.dp)
                                .clip(CircleShape).background(Color(tint).copy(alpha = if (m.connected) 1f else 0.35f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(bubbles[m.memberId] ?: m.displayName.take(1).uppercase(), fontSize = 22.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Text(if (m.memberId == youId) "You" else m.displayName, style = MaterialTheme.typography.labelLarge,
                            color = VPalette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                isMuted -> "🔇 Muted"
                                !m.connected -> "Away"
                                talking -> "Talking"
                                m.isHost -> "Host"
                                else -> "Listener"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (talking) VPalette.Success else VPalette.TextTertiary,
                        )
                        DropdownMenu(expanded = picked == m.memberId, onDismissRequest = { picked = null }) {
                            DropdownMenuItem(
                                text = { Text(if (isMuted) "🔊 Unmute" else "🔇 Mute") },
                                onClick = { PartyVoice.toggleMute(m); picked = null }
                            )
                            pranks.forEach { (kind, name) ->
                                DropdownMenuItem(text = { Text(name) }, onClick = { PartyClient.fx(kind, m.memberId); picked = null })
                            }
                            if (isHost) DropdownMenuItem(text = { Text("Remove") }, onClick = { PartyClient.kick(m.memberId); picked = null })
                        }
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(100.dp)).background(VPalette.SurfaceHigh).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        listOf("🔥", "😂", "❤️", "💀", "👏", "🤡").forEach { emoji ->
            Text(emoji, fontSize = 24.sp, modifier = Modifier.clip(CircleShape).clickable { PartyClient.fx(emoji) }.padding(8.dp))
        }
    }
}
