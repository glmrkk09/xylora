package com.xylora.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.party.PartyTunnel
import com.xylora.app.ui.components.IosSwitch
import com.xylora.app.ui.theme.VPalette

/** Lets the hosting phone invite friends who are on other networks. */
@Composable
fun OnlineCard(port: Int) {
    val context = LocalContext.current
    val available = remember { PartyTunnel.available(context) }
    val address by PartyTunnel.address.collectAsStateWithLifecycle()
    val error by PartyTunnel.error.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Play online", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary)
            Text(
                when {
                    !available || address == null -> "Off. Friends need your Wi-Fi or hotspot."
                    address == "" -> "Waiting for Cloudflare. This can take several minutes."
                    else -> "On. Friends can join from any network."
                },
                style = MaterialTheme.typography.bodySmall,
                color = VPalette.TextSecondary,
            )
        }
        if (available) {
            IosSwitch(checked = address != null, onCheckedChange = { if (it) PartyTunnel.start(context, port) else PartyTunnel.stop() })
        }
    }
    address?.takeIf { it.isNotEmpty() }?.let { url ->
        Row(
            Modifier.fillMaxWidth().clickable {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Party link", url))
                Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
            }.padding(top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(url.removePrefix("https://"), style = MaterialTheme.typography.bodySmall, color = VPalette.TextPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 12.dp))
            Text("Copy", style = MaterialTheme.typography.labelLarge, color = VPalette.TextPrimary)
        }
    }
    error?.let { Text(it, color = VPalette.Warning, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
}
