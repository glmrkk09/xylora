package com.xylora.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.party.PartyClient
import com.xylora.app.party.PartyHost
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Play together: start or join a party and see who is in it. */
@Composable
fun PartyScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val party by PartyClient.state.collectAsStateWithLifecycle()
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    var server by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val hostPort by PartyHost.port.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        val saved = graph.prefs.settings.first().partyServer
        if (server.isEmpty()) server = saved.takeUnless { it.isBlank() || it.endsWith(".trycloudflare.com") }
            ?: com.xylora.app.BuildConfig.PARTY_SERVER
    }

    val cloud = com.xylora.app.BuildConfig.PARTY_SERVER

    fun hostOnPhone() {
        scope.launch {
            val port = PartyHost.start(context) ?: return@launch
            PartyClient.create("http://127.0.0.1:$port", graph.prefs.partyUserId(), settings.profileName)
            if (!PartyClient.state.value.inParty) PartyHost.stop(context)
        }
    }

    fun enter(joinCode: String?) {
        scope.launch {
            val address = PartyClient.normalizeServer(server)
            if (!address.startsWith("http://")) graph.prefs.setPartyServer(address)
            val id = graph.prefs.partyUserId()
            if (joinCode == null) PartyClient.create(address, id, settings.profileName)
            else PartyClient.join(address, joinCode, id, settings.profileName)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        ScreenHeader(title = "Play together", subtitle = "Listen to the same song at the same moment", onBack = onBack)

        party.error?.let {
            Text(it, color = VPalette.Warning, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }

        val partyCode = party.code
        if (partyCode == null) {
            Card {
                Text(if (cloud.isBlank()) "Host on this phone" else "Host a party", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary)
                Text(
                    if (cloud.isBlank()) "No server needed. Friends join over your Wi-Fi or hotspot."
                    else "Friends can join from any network.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        if (cloud.isBlank()) hostOnPhone()
                        else scope.launch { PartyClient.create(cloud, graph.prefs.partyUserId(), settings.profileName) }
                    },
                    enabled = !party.busy, shape = VShapes.Pill, modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (party.busy) "Connecting…" else "Host a party")
                }
                if (cloud.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { hostOnPhone() }, enabled = !party.busy, shape = VShapes.Pill, modifier = Modifier.fillMaxWidth()) {
                        Text("Host on this phone (same Wi-Fi)")
                    }
                }
            }
            Card {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = { Text("Party server address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "For friends on other networks. Everyone needs the same server address.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { enter(null) }, enabled = !party.busy, shape = VShapes.Pill, modifier = Modifier.fillMaxWidth()) {
                    Text("Start on this server")
                }
            }
            Card {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase().take(6) },
                    label = { Text("Party code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { enter(code) }, enabled = !party.busy && code.length == 6, shape = VShapes.Pill, modifier = Modifier.fillMaxWidth()) {
                    Text("Join")
                }
            }
        } else {
            PartyRoom(party = party, partyCode = partyCode, hostPort = hostPort)
        }
        // Room to scroll the last item above the mini player.
        Spacer(Modifier.height(140.dp))
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .glass(VShapes.Large)
            .padding(16.dp)
    ) { content() }
}
