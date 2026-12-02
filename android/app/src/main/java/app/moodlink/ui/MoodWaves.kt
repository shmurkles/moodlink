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
import androidx.compose.ui.graphics.TileMode
import kotlin.math.PI
import kotlin.math.sin

/**
 * Ripples seen from above: an endless pattern of soft bands in the mood's color drifting up the whole screen.
 * There's no spawn point. The pattern repeats, and how stretched and offset it is changes smoothly from left to
 * right and slowly over time, so the bands bend and breathe instead of moving as flat stripes.
 * [burst] is a one-shot 0..1 progress: while it runs the bands brighten, then settle.
 */
@Composable
fun MoodWaves(color: Color?, burst: Float, modifier: Modifier = Modifier) {
    val c by animateColorAsState(color ?: Color(0xFFB0BEC5), tween(1000), label = "waveColor")
    val tr = rememberInfiniteTransition(label = "waves")
    // phase of the upward drift: one band spacing per cycle, so the loop is seamless
    val drift by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(5000, easing = LinearEasing), RepeatMode.Restart), label = "drift")
    // slow wobble of the left-to-right stretch
    val wobble by tr.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(17000, easing = LinearEasing), RepeatMode.Restart), label = "wobble")

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val pulse = sin(PI.toFloat() * burst.coerceIn(0f, 1f))
        val peak = (0.20f + 0.25f * pulse)

        // even base tint so nothing looks like a hard edge
        drawRect(c.copy(alpha = 0.10f + 0.06f * pulse))

        val strips = 180
        for (i in 0 until strips) {
            // whole-pixel columns that touch exactly: no overlap (darker seams) and no gaps
            val x0 = (w * i / strips).toInt().toFloat()
            val x1 = (w * (i + 1) / strips).toInt().toFloat()
            val u = (i + 0.5f) / strips                       // 0..1 across the screen
            // band spacing stretches and squeezes across x, and slowly over time
            val period = h * (0.28f + 0.06f * sin(u * 1.6f * PI.toFloat() + wobble))
            // the bands also bow: each column is offset a little vertically
            val shift = h * 0.05f * sin(u * 1.2f * PI.toFloat() - wobble)
            val start = -(drift * period) + shift
            drawRect(
                Brush.verticalGradient(
                    0f to c.copy(alpha = 0f),
                    0.5f to c.copy(alpha = peak),
                    1f to c.copy(alpha = 0f),
                    startY = start, endY = start + period, tileMode = TileMode.Repeated,
                ),
                topLeft = Offset(x0, 0f),
                size = Size(x1 - x0, h),
            )
        }
    }
}
