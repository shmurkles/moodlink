package app.moodlink.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Ripples seen from above: soft bands of the mood's color that travel up the screen from [anchorY]
 * (the Submit button), as if the mood is being sent out. Below the anchor is a steady glow.
 * [burst] is a one-shot 0..1 progress: while it runs, a set of brighter bands launches upward.
 */
@Composable
fun MoodWaves(color: Color?, burst: Float, anchorY: Float? = null, modifier: Modifier = Modifier) {
    val c by animateColorAsState(color ?: Color(0xFFB0BEC5), tween(900), label = "waveColor")
    val t by rememberInfiniteTransition(label = "waves")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart), label = "t")

    Canvas(modifier) {
        val h = size.height
        val anchor = anchorY ?: (h * 0.7f)

        // the source: a glow from the anchor down to the bottom
        drawRect(
            Brush.verticalGradient(listOf(c.copy(alpha = 0f), c.copy(alpha = 0.30f), c.copy(alpha = 0.45f)), startY = anchor - h * 0.08f, endY = h),
            topLeft = Offset(0f, anchor - h * 0.08f), size = Size(size.width, h - anchor + h * 0.08f),
        )

        // idle: three faint bands always drifting up
        val n = 3
        for (k in 0 until n) {
            val p = (t + k.toFloat() / n) % 1f
            band(c, anchor - p * anchor, h * 0.10f, 0.22f * (1f - p))
        }

        // submit: a stronger set, staggered, faster
        if (burst > 0f && burst < 1f) {
            for (k in 0 until 3) {
                val p = ((burst * 1.4f) - k * 0.2f).coerceIn(0f, 1f)
                if (p <= 0f || p >= 1f) continue
                band(c, anchor - p * (anchor + h * 0.1f), h * (0.12f + 0.06f * p), 0.55f * (1f - p))
            }
        }
    }
}

/** One soft horizontal band centred at [y]: transparent → color → transparent. */
private fun DrawScope.band(c: Color, y: Float, thick: Float, alpha: Float) {
    if (alpha <= 0f) return
    drawRect(
        Brush.verticalGradient(listOf(c.copy(alpha = 0f), c.copy(alpha = alpha), c.copy(alpha = 0f)), startY = y - thick, endY = y + thick),
        topLeft = Offset(0f, y - thick), size = Size(size.width, thick * 2),
    )
}
