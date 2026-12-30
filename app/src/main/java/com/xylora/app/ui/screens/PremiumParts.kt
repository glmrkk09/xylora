package com.xylora.app.ui.screens

import com.xylora.app.ui.components.sharedSearchBar
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.theme.VPalette

@Composable
fun SearchPill(onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.sharedSearchBar().fillMaxWidth().clip(shape).background(VPalette.SurfaceElevated)
            .border(1.dp, VPalette.Outline, shape).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Search, null, tint = VPalette.TextSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text("Songs, artists, albums", style = MaterialTheme.typography.bodyLarge, color = VPalette.TextSecondary)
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
