package com.xylora.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.update.ToolsUpdater
import kotlinx.coroutines.launch

@Composable
fun ToolsUpdatePrompt(graph: AppGraph, allowed: Boolean) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val flow = remember { ToolsUpdater.pending(context) }
    val tools by flow.collectAsStateWithLifecycle(initialValue = emptyList())
    var dismissed by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                dismissed = false
                scope.launch { runCatching { ToolsUpdater.checkIfStale(context) } }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    if (!allowed || dismissed || tools.isEmpty()) return

    AlertDialog(
        onDismissRequest = { if (!updating) dismissed = true },
        containerColor = VPalette.SurfaceElevated,
        titleContentColor = VPalette.TextPrimary,
        textContentColor = VPalette.TextSecondary,
        title = { Text("Update tools") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tools.forEach { tool ->
                    Column(modifier = Modifier) {
                        Text(tool.name, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text("${tool.current} → ${tool.latest}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !updating,
                onClick = {
                    updating = true
                    scope.launch {
                        val message = runCatching { ToolsUpdater.apply(context) }
                            .getOrDefault("Tool update failed")
                        graph.messages.emit(message)
                        updating = false
                        dismissed = true
                    }
                }
            ) { Text(if (updating) "Updating…" else "Update") }
        },
        dismissButton = {
            TextButton(enabled = !updating, onClick = { dismissed = true }) { Text("Later") }
        }
    )
}
