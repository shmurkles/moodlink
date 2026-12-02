package app.moodlink.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.widget.RemoteViews
import app.moodlink.R
import kotlin.math.PI
import kotlin.math.sin

/**
 * The app's rising wave bands, for the widget. Widgets can't animate on their own, so this renders one seamless
 * loop of small frames (the bands are soft, so they scale up cleanly) and a ViewFlipper crossfades through them.
 * The flipper only runs while the home screen is showing.
 */
object WidgetWaves {
    private const val FRAMES = 24
    private const val W = 90
    private const val H = 100
    private const val BG = 0xFFFAFAFA.toInt()

    fun remoteViews(context: Context, argb: Int): RemoteViews {
        val flipper = RemoteViews(context.packageName, R.layout.widget_waves)
        frames(argb).forEach { bmp ->
            flipper.addView(R.id.waves, RemoteViews(context.packageName, R.layout.widget_wave_frame).apply {
                setImageViewBitmap(R.id.frame, bmp)
            })
        }
        return flipper
    }

    private fun withAlpha(c: Int, a: Float) = (((a * 255).toInt().coerceIn(0, 255)) shl 24) or (c and 0xFFFFFF)

    private fun frames(c: Int): List<Bitmap> = (0 until FRAMES).map { f ->
        val t = f / FRAMES.toFloat()
        // Only the upward drift moves: each loop shifts the pattern up by exactly one band, so frame N+1 is frame 0
        // and there's nothing that visibly resets. (A sway that goes back and forth reads as a loop on a widget.)
        val drift = t
        val wobble = 1.1f
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(BG)
        cv.drawColor(withAlpha(c, 0.12f))
        val p = Paint()
        for (x in 0 until W) {
            val u = (x + 0.5f) / W
            // same shape as the app: spacing stretches across x, and the bands bow
            val period = H * (0.55f + 0.10f * sin(u * 1.6f * PI.toFloat() + wobble))
            val shift = H * 0.08f * sin(u * 1.2f * PI.toFloat() - wobble)
            val start = -(drift * period) + shift
            p.shader = LinearGradient(0f, start, 0f, start + period,
                intArrayOf(withAlpha(c, 0f), withAlpha(c, 0.30f), withAlpha(c, 0f)), floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.REPEAT)
            cv.drawRect(x.toFloat(), 0f, x + 1f, H.toFloat(), p)
        }
        bmp
    }
}
