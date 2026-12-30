package com.xylora.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xylora.app.ui.theme.VPalette
import java.util.Calendar

private val FlowColors = listOf(Color(0xFF8B5CF6), Color(0xFFE040D0), Color(0xFFFF7AA8), Color(0xFF60A5FA))

@Composable
fun GreetingHeader(name: String?, modifier: Modifier = Modifier) {
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
    val daytime = hour in 5..17
    val loop = rememberInfiniteTransition(label = "greeting")
    val flow = loop.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4_000, easing = LinearEasing)),
        label = "flow",
    )
    val sway = loop.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "sway",
    )

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        val pulse = 0.9f + 0.1f * sway.value
                        scaleX = pulse
                        scaleY = pulse
                    }
                    .background(Brush.radialGradient(listOf(Color(0x66E040D0), Color(0x228B5CF6), Color.Transparent)), CircleShape)
            )
            Icon(
                if (daytime) Icons.Rounded.WbSunny else Icons.Rounded.Bedtime,
                contentDescription = null,
                tint = if (daytime) Color(0xFFFFD166) else Color(0xFFD8C7FF),
                modifier = Modifier
                    .size(26.dp)
                    .graphicsLayer {
                        rotationZ = 12f * sway.value
                        translationY = 2.dp.toPx() * sway.value
                    },
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (name != null) {
                Text("$greeting,", style = MaterialTheme.typography.bodyLarge, color = VPalette.TextSecondary)
            }
            Text(
                name ?: greeting,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        val span = 180.dp.toPx()
                        val shift = flow.value * span * 2f
                        drawRect(
                            Brush.linearGradient(
                                FlowColors,
                                start = Offset(shift, 0f),
                                end = Offset(shift + span, 0f),
                                tileMode = TileMode.Mirror,
                            ),
                            blendMode = BlendMode.SrcIn,
                        )
                    },
            )
        }
    }
}
