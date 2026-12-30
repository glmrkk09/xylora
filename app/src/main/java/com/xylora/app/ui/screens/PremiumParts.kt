package com.xylora.app.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.theme.VPalette

@Composable
fun SearchPill(onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(VPalette.SurfaceElevated)
            .border(1.dp, VPalette.Outline, shape).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Search, null, tint = VPalette.TextSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text("Songs, artists, albums", style = MaterialTheme.typography.bodyLarge, color = VPalette.TextSecondary)
    }
}

/** Live rotator state; tap for details and the rotation log. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IpStatusChip(graph: AppGraph) {
    val status by graph.rotator.status.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val label = when {
        status.busy -> "Testing proxies"
        status.enabled && status.active.isNotBlank() -> "Proxy on"
        else -> "Direct IP"
    }
    val dot = if (status.enabled && status.active.isNotBlank()) VPalette.Success else VPalette.TextTertiary
    Row(
        Modifier.clip(CircleShape).border(1.dp, VPalette.Outline, CircleShape)
            .clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = VPalette.TextPrimary)
    }
    if (!open) return

    val events by graph.rotator.events.collectAsStateWithLifecycle()
    val time = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM) }
    ModalBottomSheet(onDismissRequest = { open = false }) {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            item {
                Text("IP rotation", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(if (status.enabled && status.active.isNotBlank()) status.active else status.reason,
                    style = MaterialTheme.typography.bodyLarge)
                Text("${status.healthy} of ${status.total} healthy, ${status.banned} cooling down, ${status.bans} blocks",
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(vertical = 8.dp)) {
                    Button(onClick = { graph.rotator.rotateNow() }, enabled = status.enabled) { Text("Rotate now") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { graph.rotator.clearEvents() }, enabled = events.isNotEmpty()) { Text("Clear log") }
                }
                if (events.isEmpty()) Text("No rotations yet this session.", style = MaterialTheme.typography.bodyMedium)
            }
            items(events) { e ->
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text(e.message, style = MaterialTheme.typography.bodyMedium)
                    Text(time.format(java.util.Date(e.time)) + if (e.proxy.isBlank()) "" else "  ${e.proxy}",
                        style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                }
            }
        }
    }
}

@Composable
fun BrowseTiles(onPick: (String) -> Unit) {
    val tints = listOf(0xFF7B2FF7, 0xFFB62BE8, 0xFF4B3BD6, 0xFFC0268F)
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Browse", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = VPalette.TextPrimary)
        AppGraphCategories.categories.withIndex().chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (i, name) ->
                    Box(
                        Modifier.weight(1f).height(92.dp).clip(RoundedCornerShape(20.dp))
                            .background(Brush.linearGradient(listOf(Color(tints[i % 4]), Color(0xFF1C1030))))
                            .clickable { onPick(name) }.padding(14.dp),
                        contentAlignment = Alignment.BottomStart
                    ) { Text(name, style = MaterialTheme.typography.titleMedium, color = Color.White) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
