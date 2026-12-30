package com.xylora.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xylora.app.CrashReport
import com.xylora.app.ui.theme.LocalVitreoAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import java.text.DateFormat
import java.util.Date

@Composable
fun CrashCard(report: CrashReport, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val accent = LocalVitreoAccent.current
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        // A stray tap outside shouldn't throw the report away.
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .glass(VShapes.XLarge)
                // A faint accent glow along the top edge marks this as a warning.
                .background(Brush.verticalGradient(listOf(accent.soft, Color.Transparent), endY = 360f))
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Box(
                modifier = Modifier.size(52.dp).glass(VShapes.Medium, VPalette.SurfaceHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = accent.primary, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text("Xylora closed unexpectedly", style = MaterialTheme.typography.headlineMedium, color = VPalette.TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(report.explanation, style = MaterialTheme.typography.bodyLarge, color = VPalette.TextSecondary)

            Spacer(Modifier.height(18.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glass(VShapes.Medium, VPalette.Surface)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Fact("Error", report.errorType)
                if (report.errorMessage.isNotBlank()) Fact("Message", report.errorMessage)
                report.location?.let { Fact("Where", it) }
                if (report.timeMillis > 0) {
                    Fact("When", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(report.timeMillis)))
                }
                if (report.appVersion.isNotBlank()) Fact("Version", report.appVersion)
                if (report.device.isNotBlank()) Fact("Device", "${report.device}, Android ${report.androidVersion}")
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(VShapes.Small)
                    .clickable { showDetails = !showDetails }
                    .padding(horizontal = 4.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (showDetails) "Hide technical details" else "Show technical details",
                    style = MaterialTheme.typography.labelLarge,
                    color = VPalette.TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    if (showDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = VPalette.TextSecondary
                )
            }
            AnimatedVisibility(visible = showDetails) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(VShapes.Medium)
                        .background(VPalette.Bg)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    SelectionContainer {
                        Text(
                            report.trace,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = VPalette.TextSecondary,
                            softWrap = false
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Xylora crash report", report.toText()))
                    copied = true
                },
                shape = VShapes.Pill,
                colors = ButtonDefaults.buttonColors(containerColor = accent.primary, contentColor = accent.onPrimary),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
            ) {
                Icon(if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (copied) "Report copied" else "Copy report")
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, report.toText())
                        runCatching { context.startActivity(Intent.createChooser(send, "Share report")) }
                    },
                    shape = VShapes.Pill,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp), tint = VPalette.TextPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Share", color = VPalette.TextPrimary)
                }
                TextButton(onClick = onDismiss, shape = VShapes.Pill, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text("Dismiss", color = VPalette.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = VPalette.TextTertiary, modifier = Modifier.width(76.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = VPalette.TextPrimary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
