package com.xylora.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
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
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The Room tab: join or start a listening room, then see who is in it. */
@Composable
fun PartyScreen(graph: AppGraph, onBack: (() -> Unit)?) {
    val browsing = rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val party by PartyClient.state.collectAsStateWithLifecycle()
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    var server by remember { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var showServer by rememberSaveable { mutableStateOf(false) }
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

    Box(Modifier.fillMaxSize()) {
    CompositionLocalProvider(LocalRoomBrowsing provides browsing) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        ScreenHeader(title = "Room", subtitle = "Listen to the same song at the same moment", onBack = onBack)

        party.error?.let {
            Text(it, color = VPalette.Warning, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }

        val partyCode = party.code
        if (partyCode == null) {
            Card {
                Text("Join a friend", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary)
                Text("Enter their 6-character room code.", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                Spacer(Modifier.height(14.dp))
                CodeField(code, onChange = { code = it })
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { enter(code) },
                    enabled = !party.busy && code.length == 6 && server.isNotBlank(),
                    shape = VShapes.Pill,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) {
                    Text(if (party.busy) "Connecting…" else "Join room")
                }
            }
            Card {
                Text("Start your own", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary)
                Text(
                    if (cloud.isBlank()) "Friends join over your Wi-Fi or hotspot."
                    else "Friends can join from any network.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        if (cloud.isBlank()) hostOnPhone()
                        else scope.launch { PartyClient.create(cloud, graph.prefs.partyUserId(), settings.profileName) }
                    },
                    enabled = !party.busy, shape = VShapes.Pill, modifier = Modifier.fillMaxWidth().height(50.dp),
                ) {
                    Text("Start a room")
                }
                if (cloud.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { hostOnPhone() }, enabled = !party.busy, shape = VShapes.Pill, modifier = Modifier.fillMaxWidth()) {
                        Text("Host on this phone (same Wi-Fi)")
                    }
                }
            }
            // Only people running their own server need this, so it stays folded away.
            TextButton(onClick = { showServer = !showServer }, modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(if (showServer) "Hide server settings" else "Server settings")
            }
            if (showServer || cloud.isBlank()) {
                Card {
                    OutlinedTextField(
                        value = server,
                        onValueChange = { server = it },
                        label = { Text("Room server address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Everyone in the room needs the same address.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VPalette.TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { enter(null) },
                        enabled = !party.busy && server.isNotBlank(),
                        shape = VShapes.Pill,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Start on this server")
                    }
                }
            }
        } else {
            PartyRoom(party = party, partyCode = partyCode, hostPort = hostPort)
        }
        // Room to scroll the last item above the mini player.
        Spacer(Modifier.height(140.dp))
    }
    }
    AnimatedVisibility(visible = browsing.value && party.inParty, enter = fadeIn(tween(220)), exit = fadeOut(tween(160))) {
        RoomBrowse(graph = graph, party = party, onClose = { browsing.value = false })
    }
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

/** Six slots, one per character, backed by a single text field so typing and delete behave normally. */
@Composable
private fun CodeField(code: String, onChange: (String) -> Unit) {
    BasicTextField(
        value = code,
        onValueChange = { typed -> onChange(typed.filter { it.isLetterOrDigit() }.uppercase().take(6)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        ),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Room code" },
        decorationBox = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(6) { i ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(54.dp)
                            .clip(VShapes.Small)
                            .background(VPalette.SurfaceHigh)
                            .border(
                                1.dp,
                                if (i == code.length) LocalXyloraAccent.current.primary else VPalette.OutlineSoft,
                                VShapes.Small,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(code.getOrNull(i)?.toString().orEmpty(), style = MaterialTheme.typography.headlineMedium, color = VPalette.TextPrimary)
                    }
                }
            }
        },
    )
}
