package com.pennywiseai.tracker.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.cos
import kotlin.math.sin

// Its own colours, not the theme's: the default theme's primary is ink, which made it a black ball.
private val Violet = Color(0xFF7C6CF2)
private val Peach = Color(0xFFFF9E80)
private val Mint = Color(0xFF6FD3B0)
private val Sky = Color(0xFF8EC5FF)
private val Lilac = Color(0xFFA99BFF)
private val Indigo = Color(0xFF4A3BC0)

/** A glassy ball of drifting colour: calm while idle, livelier as [activity] nears 1. */
@Composable
fun AgentOrb(activity: Float, modifier: Modifier = Modifier) {
    val energy by animateFloatAsState(activity.coerceIn(0f, 1f), spring(stiffness = 60f), label = "orbEnergy")
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect // "remove animations" keeps it still
        var previous = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            time += ((now - previous) / 1e9f).coerceAtMost(0.05f) * (1f + energy * 1.5f)
            previous = now
        }
    }

    Spacer(modifier.drawBehind {
        val t = time
        val r = size.minDimension / 2 * (0.93f + sin(t * 1.4f) * 0.012f + energy * 0.03f)
        fun glow(x: Float, y: Float, reach: Float, vararg stops: Pair<Float, Color>) = drawCircle(
            Brush.radialGradient(*stops, center = center + Offset(x * r, y * r), radius = reach * r), radius = r
        )
        fun blob(color: Color, x: Float, y: Float, reach: Float) =
            glow(x, y, reach, 0f to color.copy(alpha = 0.95f), 0.45f to color.copy(alpha = 0.6f), 1f to color.copy(alpha = 0f))

        val sway = 0.42f + energy * 0.12f
        glow(-0.3f, -0.35f, 1.7f, 0f to Lilac, 1f to Indigo)
        blob(Violet, sin(t * 0.55f) * sway + 0.2f, cos(t * 0.44f) * sway + 0.35f, 1f)
        blob(Peach, sin(t * 0.5f + 2.1f) * sway + 0.25f, cos(t * 0.6f + 1f) * sway - 0.35f, 0.95f)
        blob(Mint, sin(t * 0.66f + 4f) * sway - 0.4f, cos(t * 0.39f + 3f) * sway + 0.2f, 0.9f)
        blob(Sky, sin(t * 0.33f + 5.2f) * sway - 0.2f, cos(t * 0.72f + 0.5f) * sway - 0.3f, 0.75f)
        // The shine of glass, and light around the rim.
        val clear = Color.White.copy(alpha = 0f)
        glow(-0.36f, -0.46f, 0.62f, 0f to Color.White.copy(alpha = 0.75f), 0.4f to Color.White.copy(alpha = 0.25f), 1f to clear)
        glow(0f, 0f, 1f, 0f to clear, 0.8f to clear, 1f to Color.White.copy(alpha = 0.35f))
    })
}
