package com.xylora.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xylora.app.data.network.RotationAlert
import com.xylora.app.ui.theme.VPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest

private const val WORKING_MS = 1600L
private const val PENDING_MS = 6000L
private const val RESULT_MS = 3600L

@Composable
fun RotationAlertHost(alerts: SharedFlow<RotationAlert>, modifier: Modifier = Modifier) {
    var alert by remember { mutableStateOf<RotationAlert?>(null) }
    var working by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(alerts) {
        alerts.collectLatest { next ->
            alert = next
            working = next.progress.isNotBlank()
            visible = true
            if (working) {
                if (next.result.isBlank()) {
                    delay(PENDING_MS)
                } else {
                    delay(WORKING_MS)
                    working = false
                    delay(RESULT_MS)
                }
            } else {
                delay(RESULT_MS)
            }
            visible = false
        }
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(spring(dampingRatio = 0.68f, stiffness = 360f)) { -it * 2 } +
            scaleIn(spring(dampingRatio = 0.68f, stiffness = 360f), initialScale = 0.8f) +
            fadeIn(tween(160)),
        exit = slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { -it * 2 } +
            scaleOut(tween(260), targetScale = 0.85f) +
            fadeOut(tween(220))
    ) {
        val current = alert ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(26.dp)
        val tint = when {
            working -> VPalette.Warning
            current.success -> VPalette.Success
            else -> VPalette.Live
        }
        val base = if (isGlassSupported()) {
            Modifier.clip(shape).liquidGlass(shape)
        } else {
            Modifier.clip(shape).background(VPalette.SurfaceHigh)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .then(base)
                    .background(Brush.horizontalGradient(listOf(tint.copy(alpha = 0.18f), Color.Transparent)))
                    .border(1.dp, Brush.verticalGradient(listOf(tint.copy(alpha = 0.55f), VPalette.EdgeShade)), shape)
                    .clickable { visible = false }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (working) {
                        CircularProgressIndicator(color = tint, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
                    } else {
                        Icon(
                            if (current.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                            null,
                            tint = tint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(current.title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary)
                    AnimatedContent(
                        targetState = if (working) current.progress else current.result,
                        transitionSpec = {
                            (fadeIn(tween(220)) + slideInVertically { it / 2 }) togetherWith
                                (fadeOut(tween(140)) + slideOutVertically { -it / 2 })
                        },
                        label = "alertDetail"
                    ) { detail ->
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = VPalette.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
