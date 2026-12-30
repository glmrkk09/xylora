package com.xylora.app.ui

import kotlinx.coroutines.flow.first
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import kotlinx.coroutines.launch
import com.xylora.app.ui.components.GLASS_EDGE_COLOR
import com.xylora.app.ui.components.GLASS_EDGE_WIDTH
import com.xylora.app.ui.components.GlassMotion
import com.xylora.app.ui.components.Haptic
import com.xylora.app.ui.components.LocalAppBackdrop
import com.xylora.app.ui.components.LocalLiquidGlassEnabled
import com.xylora.app.ui.components.MessageHost
import com.xylora.app.ui.components.MiniPlayer
import com.xylora.app.ui.components.MiniPlayerState
import com.xylora.app.ui.components.ToolsUpdatePrompt
import com.xylora.app.ui.components.backdrop.backdrops.layerBackdrop
import com.xylora.app.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.xylora.app.ui.components.liquidGlass
import com.xylora.app.ui.components.rememberHaptics
import com.xylora.app.ui.screens.AccountScreen
import com.xylora.app.ui.screens.ChannelScreen
import com.xylora.app.ui.screens.DownloadsScreen
import com.xylora.app.ui.screens.ErrorLogScreen
import com.xylora.app.ui.screens.HistoryScreen
import com.xylora.app.ui.screens.HomeScreen
import com.xylora.app.ui.screens.LibraryScreen
import com.xylora.app.ui.screens.PlaylistScreen
import com.xylora.app.ui.screens.PlayerScreen
import com.xylora.app.ui.screens.PartyScreen
import com.xylora.app.ui.screens.SearchScreen
import com.xylora.app.ui.screens.SettingsScreen
import com.xylora.app.ui.screens.SubscriptionsScreen
import com.xylora.app.ui.theme.LocalVitreoGlass
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VitreoTheme
import com.xylora.app.update.AppUpdater
import kotlin.math.abs
import kotlin.math.roundToInt

object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val HISTORY = "history"
    const val SUBSCRIPTIONS = "subscriptions"
    const val LIBRARY = "library"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val ACCOUNT = "account"
    const val ERRORS = "errors"
    const val PARTY = "party"
    const val DEVICE = "device"
    const val CHANNEL = "channel/{channelId}"
    const val PLAYLIST = "playlist/{playlistId}"
    const val PLAYER = "player/{videoId}"

    fun channel(id: String) = "channel/${android.net.Uri.encode(id)}"
    fun playlist(id: String) = "playlist/${android.net.Uri.encode(id)}"
    fun player(id: String) = "player/${android.net.Uri.encode(id)}"
}

private data class TabItem(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    TabItem(Routes.HOME, "Home", Icons.Rounded.Home),
    TabItem(Routes.ACCOUNT, "Profile", Icons.Rounded.Person),
    TabItem(Routes.LIBRARY, "Library", Icons.Rounded.LibraryMusic),
    TabItem(Routes.DOWNLOADS, "Downloads", Icons.Rounded.Download)
)

private const val PILL_INSET_DP = 4
private const val NAV_GUTTER_DP = 19
private const val NAV_LIFT_DP = 6
private const val STRETCH = 0.16f
private const val SQUASH = 0.5f

@Composable
fun AppRoot(
    graph: AppGraph,
    initialVideoId: String?,
    openDownloadsSignal: Boolean,
    initialSettings: AppSettings,
    onVideoConsumed: () -> Unit,
    onDownloadsOpened: () -> Unit
) {
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(
        initialValue = initialSettings,
        lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    )
    VitreoTheme(settings) {
        val navController = rememberNavController()
        val backStack by navController.currentBackStackEntryAsState()
        val rawRoute = backStack?.destination?.route ?: Routes.HOME
        val currentRoute = rawRoute.substringBefore("?")
        val tabs = TABS
        val selectedIndex = tabs.indexOfFirst { it.route == currentRoute }.let { if (it < 0) -1 else it }
        val showBottomBar = selectedIndex >= 0

        val windowBackground = MaterialTheme.colorScheme.background
        val paintBackdrop: androidx.compose.ui.graphics.drawscope.ContentDrawScope.() -> Unit = remember(windowBackground) {
            {
                drawRect(windowBackground)
                drawContent()
            }
        }
        val appBackdrop = rememberLayerBackdrop(onDraw = paintBackdrop)
        val liquidGlassEnabled = settings.liquidGlass

        LaunchedEffect(initialVideoId) {
            val id = initialVideoId
            if (!id.isNullOrBlank()) {
                navController.navigate(Routes.player(id))
                onVideoConsumed()
            }
        }
        LaunchedEffect(openDownloadsSignal) {
            if (openDownloadsSignal) {
                navController.navigate(Routes.DOWNLOADS) { launchSingleTop = true }
                onDownloadsOpened()
            }
        }
        val invite by com.xylora.app.party.PartyLink.pending.collectAsStateWithLifecycle()
        if (invite != null && android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { com.xylora.app.party.PartyLink.pending.value = null },
                title = { androidx.compose.material3.Text("Invites aren't supported on this phone") },
                text = { androidx.compose.material3.Text("Joining from an invite link needs Android 10 or newer.") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { com.xylora.app.party.PartyLink.pending.value = null }) {
                        androidx.compose.material3.Text("OK")
                    }
                }
            )
        } else invite?.let { found ->
            val inviteScope = androidx.compose.runtime.rememberCoroutineScope()
            val from = found.by.takeIf { it.isNotBlank() && it != "You" } ?: "a friend"
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { com.xylora.app.party.PartyLink.pending.value = null },
                title = { androidx.compose.material3.Text("You have been invited by: $from") },
                text = { androidx.compose.material3.Text("Party code ${found.code}\n${found.server}") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        navController.navigate(Routes.PARTY) { launchSingleTop = true }
                        inviteScope.launch {
                            // Clear after joining starts: clearing removes this dialog and its scope.
                            val id = graph.prefs.partyUserId()
                            val name = graph.prefs.settings.first().profileName
                            com.xylora.app.party.PartyClient.join(found.server, found.code, id, name)
                            com.xylora.app.party.PartyLink.pending.value = null
                        }
                    }) { androidx.compose.material3.Text("Join") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { com.xylora.app.party.PartyLink.pending.value = null }) {
                        androidx.compose.material3.Text("Not now")
                    }
                }
            )
        }
        // Play together keeps the shared player in step for as long as the app is open.
        val appContext = graph.appContext
        LaunchedEffect(Unit) {
            val player = com.xylora.app.playback.ExoBuilder.player(appContext)
            com.xylora.app.party.PartySync.run(
                player = player,
                describe = { partyTrack(graph, player) },
                open = { id ->
                    navController.navigate(Routes.player(id)) {
                        popUpTo(Routes.PLAYER) { inclusive = true }
                    }
                },
            )
        }
        LaunchedEffect(currentRoute) {
            GlassMotion.nav.moved()
        }

        var showPermissionDialog = !settings.installPromptShown && !AppUpdater.canInstallPackages(graph.appContext)
        LaunchedEffect(settings.installPromptShown) {
            if (settings.installPromptShown) showPermissionDialog = false
        }
        if (showPermissionDialog) {
            val context = androidx.compose.ui.platform.LocalContext.current
            AlertDialog(
                onDismissRequest = {
                    showPermissionDialog = false
                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        graph.prefs.setInstallPromptShown(true)
                    }
                },
                containerColor = VPalette.SurfaceElevated,
                titleContentColor = VPalette.TextPrimary,
                textContentColor = VPalette.TextSecondary,
                title = { Text("Enable updates") },
                text = {
                    Text("Xylora updates itself from GitHub releases without an app store. Allow “Install unknown apps” for Xylora so it can install verified updates. You can change this any time in Settings.")
                },
                confirmButton = {
                    TextButton(onClick = {
                        showPermissionDialog = false
                        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            graph.prefs.setInstallPromptShown(true)
                        }
                        AppUpdater.openInstallPermissionSettings(context)
                    }) { Text("Open settings") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showPermissionDialog = false
                        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            graph.prefs.setInstallPromptShown(true)
                        }
                    }) { Text("Later") }
                }
            )
        }

        CompositionLocalProvider(
            LocalLiquidGlassEnabled provides liquidGlassEnabled,
            LocalAppBackdrop provides appBackdrop,
        ) {
            Box(modifier = Modifier.fillMaxSize().background(windowBackground)) {
                // The content layer is what floating glass surfaces sample from.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(appBackdrop, frozen = { GlassMotion.scroll.frozen() })
                        .padding(bottom = if (showBottomBar) 96.dp else 0.dp)
                ) {
                    VitreoNavHost(
                        graph = graph,
                        navController = navController,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                ToolsUpdatePrompt(
                    graph = graph,
                    allowed = !showPermissionDialog && currentRoute != Routes.PLAYER
                )

                val mini = MiniPlayerState.videoId
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = NAV_GUTTER_DP.dp)
                        .padding(bottom = NAV_LIFT_DP.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (mini != null && currentRoute != Routes.PLAYER) {
                        MiniPlayer(
                            graph = graph,
                            videoId = mini,
                            onOpen = { navController.navigate(Routes.player(mini)) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (showBottomBar) {
                        VitreoBottomBar(
                            navController = navController,
                            tabs = tabs,
                            selectedIndex = selectedIndex
                        )
                    }
                }

                MessageHost(
                    messages = graph.messages.messages,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (showBottomBar) 120.dp else 28.dp, start = 16.dp, end = 16.dp)
                )
            }
        }
    }
}

private fun partyTrack(graph: AppGraph, player: androidx.media3.common.Player): com.xylora.app.party.PartyTrack? {
    val id = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: return null
    if (com.xylora.app.data.local.DeviceMusic.isLocal(id)) return null
    val known = graph.repo.cached(id)
    val meta = player.mediaMetadata
    return com.xylora.app.party.PartyTrack(
        videoId = id,
        title = known?.title ?: meta.title?.toString().orEmpty(),
        artist = known?.channelName ?: meta.artist?.toString().orEmpty(),
        thumbnailUrl = known?.thumbnailUrl ?: meta.artworkUri?.toString(),
        durationMs = known?.durationSec?.takeIf { it > 0 }?.times(1000L),
    )
}

@Composable
private fun VitreoBottomBar(
    navController: NavHostController,
    tabs: List<TabItem>,
    selectedIndex: Int,
) {
    val pillShape = RoundedCornerShape(percent = 50)
    val haptics = rememberHaptics()
    val density = LocalDensity.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val reducedMotion = LocalVitreoGlass.current.reducedMotion
    val spec = if (reducedMotion) androidx.compose.animation.core.snap<Float>() else spring(dampingRatio = 0.72f, stiffness = 320f)

    var rowSize by remember { mutableStateOf(IntSize.Zero) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var lastHapticTab by remember { mutableIntStateOf(selectedIndex) }
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val onTabSelected: (Int) -> Unit = { index ->
        val tab = tabs.getOrNull(index)
        if (tab != null && index != selectedIndex) {
            haptics.play(Haptic.Select)
            GlassMotion.nav.moved()
            navController.navigate(tab.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    val tabGap = 6.dp
    val gapPx = with(density) { tabGap.toPx() }
    val n = tabs.size
    val tabWidthPx = if (rowSize.width > 0 && n > 0) (rowSize.width - gapPx * (n - 1)) / n else 0f
    val tabStepPx = if (rowSize.width > 0 && n > 0) (rowSize.width + gapPx) / n else 0f
    val currentTabStepPx by rememberUpdatedState(tabStepPx)
    val currentLastIndex by rememberUpdatedState(tabs.lastIndex)
    val pillTargetPx = if (tabStepPx > 0f) selectedIndex * tabStepPx + dragOffset else 0f
    val animatedPillOffset by animateFloatAsState(pillTargetPx, spec, label = "pillOffset")
    val lag = if (tabStepPx > 0f) (abs(pillTargetPx - animatedPillOffset) / tabStepPx).coerceIn(0f, 1f) else 0f

    LaunchedEffect(selectedIndex) {
        dragOffset = 0f
        lastHapticTab = selectedIndex
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(pillShape)
            .liquidGlass(shape = pillShape)
            .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, pillShape)
            .padding(horizontal = PILL_INSET_DP.dp, vertical = PILL_INSET_DP.dp)
    ) {
        if (tabWidthPx > 0f) {
            Box(
                modifier = Modifier
                    .width(with(density) { tabWidthPx.toDp() })
                    .height(with(density) { rowSize.height.toDp() })
                    .graphicsLayer {
                        translationX = animatedPillOffset
                        scaleX = 1f + lag * STRETCH
                        scaleY = 1f - lag * STRETCH * SQUASH
                    }
                    .clip(pillShape)
                    .background(if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f))
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { rowSize = it }
                .pointerInput(Unit) {
                    var totalDrag = 0f
                    var dragStartIndex = currentSelectedIndex
                    detectHorizontalDragGestures(
                        onDragStart = {
                            totalDrag = 0f
                            dragStartIndex = currentSelectedIndex
                        },
                        onDragCancel = { dragOffset = 0f },
                        onDragEnd = {
                            val step = currentTabStepPx
                            if (step > 0f) {
                                val absolute = (dragStartIndex + totalDrag / step).coerceIn(0f, currentLastIndex.toFloat())
                                val newIndex = absolute.roundToInt()
                                if (newIndex != currentSelectedIndex) currentOnTabSelected(newIndex)
                            }
                            dragOffset = 0f
                        },
                        onHorizontalDrag = { _, delta ->
                            val step = currentTabStepPx
                            if (step <= 0f) return@detectHorizontalDragGestures
                            totalDrag += delta
                            val absolute = (dragStartIndex + totalDrag / step).coerceIn(0f, currentLastIndex.toFloat())
                            dragOffset = absolute * step - currentSelectedIndex * step
                            val approx = absolute.roundToInt()
                            if (approx != lastHapticTab) {
                                haptics.play(Haptic.Tick)
                                lastHapticTab = approx
                            }
                        }
                    )
                },
            horizontalArrangement = Arrangement.spacedBy(tabGap),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val glassTint = if (dark) Color.White else Color.Black
            tabs.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                val tint by animateColorAsState(
                    targetValue = if (selected) glassTint else glassTint.copy(alpha = 0.55f),
                    label = "tabTint"
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .selectable(selected = selected, role = Role.Tab) { currentOnTabSelected(index) }
                        .padding(vertical = 7.dp)
                ) {
                    Icon(
                        tab.icon,
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun VitreoNavHost(graph: AppGraph, navController: NavHostController, modifier: Modifier = Modifier) {
    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,
        enterTransition = { androidx.compose.animation.fadeIn(tween(180)) },
        exitTransition = { androidx.compose.animation.fadeOut(tween(140)) },
        popEnterTransition = { androidx.compose.animation.fadeIn(tween(180)) },
        popExitTransition = { androidx.compose.animation.fadeOut(tween(140)) }
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                graph = graph,
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onOpenSearch = { query ->
                    navController.navigate(Routes.SEARCH + "?q=${android.net.Uri.encode(query)}") {
                        launchSingleTop = true
                    }
                },
                onOpenChannel = { id -> if (id.isNotBlank()) navController.navigate(Routes.channel(id)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }
        composable(
            route = Routes.SEARCH + "?q={q}",
            arguments = listOf(navArgument("q") { type = NavType.StringType; nullable = true; defaultValue = null })
        ) { entry ->
            val initialQuery = entry.arguments?.getString("q").orEmpty()
            val asTab = initialQuery.isBlank()
            SearchScreen(
                graph = graph,
                initialQuery = initialQuery,
                onBack = { navController.popBackStack() },
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onOpenChannel = { id -> if (id.isNotBlank()) navController.navigate(Routes.channel(id)) },
                onOpenPlaylist = { id -> if (id.isNotBlank()) navController.navigate(Routes.playlist(id)) },
                showBack = !asTab
            )
        }
        composable(Routes.HISTORY) {
            HistoryScreen(
                graph = graph,
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.SUBSCRIPTIONS) {
            SubscriptionsScreen(
                graph = graph,
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onOpenChannel = { id -> if (id.isNotBlank()) navController.navigate(Routes.channel(id)) },
                onDiscover = { navController.navigate(Routes.SEARCH) }
            )
        }
        composable(Routes.LIBRARY) {
            LibraryScreen(
                graph = graph,
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onOpenPlaylist = { id -> navController.navigate(Routes.playlist(id)) },
                onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                onOpenDeviceMusic = { navController.navigate(Routes.DEVICE) },
                onOpenWatchHistory = { navController.navigate(Routes.HISTORY) { launchSingleTop = true } },
                onOpenHistory = {
                    navController.navigate(Routes.SEARCH + "?q=") { launchSingleTop = true }
                },
                onOpenChannel = { id -> if (id.isNotBlank()) navController.navigate(Routes.channel(id)) }
            )
        }
        composable(Routes.DOWNLOADS) {
            DownloadsScreen(
                graph = graph,
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.ACCOUNT) {
            AccountScreen(
                graph = graph,
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                onOpenLibrary = { navController.navigate(Routes.LIBRARY) },
                onOpenSubscriptions = { navController.navigate(Routes.SUBSCRIPTIONS) },
                onOpenParty = { navController.navigate(Routes.PARTY) },
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) }
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                graph = graph,
                onBack = { navController.popBackStack() },
                onOpenErrorLog = { navController.navigate(Routes.ERRORS) }
            )
        }
        composable(Routes.DEVICE) {
            com.xylora.app.ui.screens.DeviceMusicScreen(
                graph = graph,
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.PARTY) {
            PartyScreen(graph = graph, onBack = { navController.popBackStack() })
        }
        composable(Routes.ERRORS) {
            ErrorLogScreen(onBack = { navController.popBackStack() })
        }
        composable(
            route = Routes.CHANNEL,
            arguments = listOf(navArgument("channelId") { type = NavType.StringType })
        ) { entry ->
            val channelId = entry.arguments?.getString("channelId").orEmpty()
            ChannelScreen(
                graph = graph,
                channelId = channelId,
                onOpenVideo = { id -> navController.navigate(Routes.player(id)) },
                onOpenPlaylist = { id -> if (id.isNotBlank()) navController.navigate(Routes.playlist(id)) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(
            route = Routes.PLAYLIST,
            arguments = listOf(navArgument("playlistId") { type = NavType.StringType })
        ) { entry ->
            val playlistId = entry.arguments?.getString("playlistId").orEmpty()
            PlaylistScreen(
                graph = graph,
                playlistId = playlistId,
                onOpenVideo = { id, videos ->
                    com.xylora.app.playback.PlayQueue.items = videos
                    navController.navigate(Routes.player(id))
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(
            route = Routes.PLAYER,
            arguments = listOf(navArgument("videoId") { type = NavType.StringType })
        ) { entry ->
            val videoId = entry.arguments?.getString("videoId").orEmpty()
            PlayerScreen(
                graph = graph,
                videoId = videoId,
                onBack = {
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.HOME) { popUpTo(0) }
                    }
                },
                onOpenVideo = { id ->
                    navController.navigate(Routes.player(id)) {
                        popUpTo(Routes.PLAYER) { inclusive = true }
                    }
                },
                onOpenChannel = { id ->
                    if (id.isNotBlank()) navController.navigate(Routes.channel(id))
                },
                onOpenParty = { navController.navigate(Routes.PARTY) { launchSingleTop = true } }
            )
        }
    }
}
