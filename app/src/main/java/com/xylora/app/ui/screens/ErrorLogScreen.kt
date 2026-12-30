package com.xylora.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.AppLog
import com.xylora.app.LogEntry
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import java.text.DateFormat
import java.util.Date

@Composable
fun ErrorLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val entries by AppLog.entries.collectAsStateWithLifecycle()
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM) }
    val formatTime: (Long) -> String = { format.format(Date(it)) }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenHeader(
            title = "Error log",
            subtitle = if (entries.isEmpty()) "Nothing recorded" else "${entries.size} recorded, newest first",
            onBack = onBack,
            actions = {
                if (entries.isNotEmpty()) {
                    IconButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Xylora error log", AppLog.export(entries, formatTime).take(100_000)))
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy all", tint = VPalette.TextSecondary)
                    }
                    IconButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, AppLog.export(entries, formatTime).take(100_000))
                        runCatching { context.startActivity(Intent.createChooser(send, "Share error log")) }
                    }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share", tint = VPalette.TextSecondary)
                    }
                    IconButton(onClick = { AppLog.clear() }) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear log", tint = VPalette.TextSecondary)
                    }
                }
            }
        )

        if (entries.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.CheckCircle,
                title = "No errors",
                message = "Anything that goes wrong while you use Xylora is listed here."
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(entries) { entry -> LogRow(entry, formatTime(entry.timeMillis)) }
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry, time: String) {
    var open by remember(entry) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glass(VShapes.Medium)
            .clickable { open = !open }
            .padding(14.dp)
    ) {
        Row {
            Text(
                if (entry.count > 1) "${entry.area} ×${entry.count}" else entry.area,
                style = MaterialTheme.typography.titleSmall,
                color = LocalXyloraAccent.current.primary,
                modifier = Modifier.weight(1f)
            )
            Text(time, style = MaterialTheme.typography.labelSmall, color = VPalette.TextTertiary)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            entry.message,
            style = MaterialTheme.typography.bodyMedium,
            color = VPalette.TextPrimary,
            maxLines = if (open) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis
        )
        if (open && entry.detail.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(entry.detail, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp, color = VPalette.TextSecondary)
        }
    }
}
