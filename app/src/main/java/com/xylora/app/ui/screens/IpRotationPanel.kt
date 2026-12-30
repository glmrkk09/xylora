package com.xylora.app.ui.screens

import android.view.ViewGroup
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.network.ProxyStatus
import com.xylora.app.data.network.RotationEvent
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.theme.LocalXyloraGlass
import com.xylora.app.ui.theme.VPalette
import kotlinx.coroutines.launch

private val Violet = Color(0xFF6A25E8)
private val Magenta = Color(0xFFC0268F)
private val BrandBrush = Brush.linearGradient(listOf(Violet, Magenta))

@Composable
fun IpStatusChip(graph: AppGraph) {
    val status by graph.rotator.status.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Offset.Zero) }
    val view = LocalView.current
    val proxied = status.enabled && status.active.isNotBlank()
    val label = when {
        status.busy -> "Testing proxies"
        proxied -> "Proxy on"
        else -> "Direct IP"
    }
    val dot by animateColorAsState(
        when {
            status.busy -> VPalette.Warning
            proxied -> VPalette.Success
            else -> VPalette.TextTertiary
        },
        label = "chipDot"
    )
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "chipPress")
    Row(
        Modifier
            .onGloballyPositioned {
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                anchor = it.boundsInRoot().center + Offset(location[0].toFloat(), location[1].toFloat())
            }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .border(1.dp, VPalette.Outline, CircleShape)
            .clickable(interactionSource = press, indication = null) { shown = true }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = VPalette.TextPrimary)
    }
    if (shown) IpRotationPanel(graph, status, anchor) { shown = false }
}

@Composable
private fun IpRotationPanel(graph: AppGraph, status: ProxyStatus, anchor: Offset, onClosed: () -> Unit) {
    val events by graph.rotator.events.collectAsStateWithLifecycle()
    val time = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM) }
    val reduced = LocalXyloraGlass.current.reducedMotion
    val progress = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    val close = { leaving = true }

    LaunchedEffect(leaving) {
        if (leaving) {
            progress.animateTo(0f, tween(if (reduced) 120 else 260, easing = FastOutSlowInEasing))
            onClosed()
        } else {
            progress.animateTo(1f, if (reduced) tween(120) else spring(dampingRatio = 0.72f, stiffness = 300f))
        }
    }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let {
                it.setDimAmount(0f)
                it.setWindowAnimations(0)
                it.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
        }
        var center by remember { mutableStateOf(Offset.Zero) }
        val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.74f).dp
        val shape = RoundedCornerShape(32.dp)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }
                    .background(Color(0xB8000000))
                    .pointerInput(Unit) { detectTapGestures { close() } }
            )
            Box(
                Modifier
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .onGloballyPositioned {
                        val location = IntArray(2)
                        view.getLocationOnScreen(location)
                        center = it.boundsInRoot().center + Offset(location[0].toFloat(), location[1].toFloat())
                    }
            ) {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxHeight)
                        .graphicsLayer {
                            val p = progress.value
                            alpha = (p * 2.2f).coerceIn(0f, 1f)
                            if (!reduced && center != Offset.Zero) {
                                val s = 0.14f + 0.86f * p
                                scaleX = s
                                scaleY = s
                                translationX = (anchor.x - center.x) * (1f - p)
                                translationY = (anchor.y - center.y) * (1f - p)
                            }
                        }
                        .shadow(28.dp, shape, ambientColor = Violet, spotColor = Magenta)
                        .clip(shape)
                        .background(VPalette.Surface)
                        .border(1.dp, Brush.verticalGradient(listOf(Violet.copy(alpha = 0.75f), VPalette.EdgeShade)), shape)
                        .pointerInput(Unit) { detectTapGestures { } },
                    contentPadding = PaddingValues(20.dp)
                ) {
                    item { Reveal(progress, 0) { PanelHeader(status, close) } }
                    item { Reveal(progress, 1) { RouteHero(status) } }
                    item { Reveal(progress, 2) { StatRow(status) } }
                    item {
                        Reveal(progress, 3) {
                            Actions(
                                canRotate = status.enabled,
                                canClear = events.isNotEmpty(),
                                onRotate = { graph.rotator.rotateNow() },
                                onClear = { graph.rotator.clearEvents() }
                            )
                        }
                    }
                    if (events.isEmpty()) {
                        item {
                            Reveal(progress, 4) {
                                Text(
                                    "No rotations yet this session.",
                                    Modifier.padding(top = 16.dp).fillMaxWidth(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = VPalette.TextSecondary
                                )
                            }
                        }
                    } else {
                        items(events) { event -> LogRow(event, time.format(java.util.Date(event.time))) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Reveal(progress: Animatable<Float, *>, index: Int, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().graphicsLayer {
            val start = 0.25f + index * 0.1f
            val local = ((progress.value - start) / (1f - start)).coerceIn(0f, 1f)
            alpha = local
            translationY = (1f - local) * 22.dp.toPx()
        }
    ) { content() }
}

@Composable
private fun PanelHeader(status: ProxyStatus, onClose: () -> Unit) {
    val proxied = status.enabled && status.active.isNotBlank()
    val state = when {
        status.busy -> "Testing proxies"
        proxied -> "Active"
        status.enabled -> "Standing by"
        else -> "Off"
    }
    val tint = when {
        status.busy -> VPalette.Warning
        proxied -> VPalette.Success
        else -> VPalette.TextSecondary
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("IP rotation", style = MaterialTheme.typography.headlineMedium, color = VPalette.TextPrimary)
            Text(state, style = MaterialTheme.typography.labelLarge, color = tint)
        }
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(VPalette.SurfaceHigh).clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Close, "Close", tint = VPalette.TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun RouteHero(status: ProxyStatus) {
    val proxied = status.enabled && status.active.isNotBlank()
    val fraction by animateFloatAsState(
        if (status.total > 0) status.healthy.toFloat() / status.total else 0f,
        tween(700, easing = FastOutSlowInEasing),
        label = "health"
    )
    val motion = rememberInfiniteTransition(label = "orbit")
    val orbit by motion.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(if (status.busy) 900 else 5200, easing = LinearEasing)),
        label = "orbitAngle"
    )
    val glow by motion.animateFloat(
        0.18f, 0.42f,
        infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "orbitGlow"
    )
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 8.dp.toPx()
                val inset = stroke * 1.5f
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                val topLeft = Offset(inset, inset)
                drawCircle(Brush.radialGradient(listOf(Violet.copy(alpha = glow), Color.Transparent)))
                drawArc(VPalette.SurfaceHigh, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
                drawArc(BrandBrush, -90f, 360f * fraction, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                if (status.enabled) {
                    val angle = Math.toRadians(orbit.toDouble())
                    val radius = arcSize.width / 2f
                    drawCircle(
                        Color.White,
                        4.dp.toPx(),
                        Offset(
                            center.x + radius * kotlin.math.cos(angle).toFloat(),
                            center.y + radius * kotlin.math.sin(angle).toFloat()
                        )
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${status.healthy}/${status.total}", style = MaterialTheme.typography.displayMedium, color = VPalette.TextPrimary)
                Text("healthy", style = MaterialTheme.typography.labelMedium, color = VPalette.TextSecondary)
            }
        }
        Text(
            if (proxied) status.active else status.reason,
            Modifier.padding(top = 8.dp).clip(CircleShape).background(VPalette.SurfaceElevated)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = VPalette.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatRow(status: ProxyStatus) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Stat("Pool", status.total, VPalette.TextPrimary, Modifier.weight(1f))
        Stat("Cooling", status.banned, VPalette.Warning, Modifier.weight(1f))
        Stat("Blocks", status.bans, VPalette.Live, Modifier.weight(1f))
    }
}

@Composable
private fun Stat(label: String, value: Int, tint: Color, modifier: Modifier) {
    val shown by animateIntAsState(value, tween(500), label = label)
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(VPalette.SurfaceElevated).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("$shown", style = MaterialTheme.typography.titleLarge, color = if (value > 0) tint else VPalette.TextPrimary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = VPalette.TextSecondary)
    }
}

@Composable
private fun Actions(canRotate: Boolean, canClear: Boolean, onRotate: () -> Unit, onClear: () -> Unit) {
    val spin = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "rotatePress")
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = if (canRotate) 1f else 0.4f
                }
                .clip(CircleShape)
                .background(BrandBrush)
                .clickable(interactionSource = press, indication = null, enabled = canRotate) {
                    onRotate()
                    scope.launch { spin.animateTo(spin.targetValue + 360f, tween(600, easing = FastOutSlowInEasing)) }
                }
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.SwapHoriz, null, tint = Color.White,
                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = spin.value }
            )
            Spacer(Modifier.width(8.dp))
            Text("Rotate now", style = MaterialTheme.typography.labelLarge, color = Color.White)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "Clear log",
            Modifier.clip(CircleShape).clickable(enabled = canClear, onClick = onClear)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (canClear) VPalette.TextPrimary else VPalette.TextTertiary
        )
    }
}

@Composable
private fun LogRow(event: RotationEvent, at: String) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(BrandBrush))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(event.message, style = MaterialTheme.typography.bodyMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.Medium)
            Text(
                at + if (event.proxy.isBlank()) "" else "  ${event.proxy}",
                style = MaterialTheme.typography.bodySmall,
                color = VPalette.TextSecondary
            )
        }
    }
}
