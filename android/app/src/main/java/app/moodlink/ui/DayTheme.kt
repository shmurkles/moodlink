package app.moodlink.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** The raw 24h average mood color (not darkened for text), or null when nothing is logged. */
val LocalDayColor = staticCompositionLocalOf<Color?> { null }

/** Used before anything is logged: a plain charcoal that can't be mistaken for one of the six moods. */
val NEUTRAL_ACCENT = Color(0xFF424242)

/**
 * App-wide theme whose accent is the day color: the time-weighted average mood color of the last 24 hours
 * (yours as a tracker, the person you watch as an observer). Every button, chip, toggle and link picks it up,
 * so the whole app shares one color. Surfaces are neutral greys, so nothing else adds a hue.
 */
@Composable
fun DayTheme(dayColor: Color?, content: @Composable () -> Unit) {
    val base by animateColorAsState(dayColor ?: NEUTRAL_ACCENT, tween(900), label = "dayColor")
    // light averages (amber, grey) get darkened so text and outlines in this color stay readable on white
    val primary = if (base.luminance() > 0.35f) lerp(base, Color.Black, 0.40f) else base
    val tint = lerp(Color.White, primary, 0.18f)
    val scheme = lightColorScheme(
        primary = primary,
        onPrimary = Color.White,
        primaryContainer = tint,
        onPrimaryContainer = Color(0xFF1F1F1F),
        secondary = primary,
        onSecondary = Color.White,
        secondaryContainer = tint,
        onSecondaryContainer = Color(0xFF1F1F1F),
        tertiary = primary,
        background = Color(0xFFFAFAFA),
        surface = Color(0xFFFAFAFA),
        surfaceTint = primary,
        surfaceVariant = Color(0xFFEEEEEE),
        onSurfaceVariant = Color(0xFF555555),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF7F7F7),
        surfaceContainer = Color(0xFFF3F3F3),
        surfaceContainerHigh = Color(0xFFEEEEEE),
        surfaceContainerHighest = Color(0xFFE8E8E8),
        outline = Color(0xFF8A8A8A),
        outlineVariant = Color(0xFFD6D6D6),
    )
    CompositionLocalProvider(LocalDayColor provides dayColor) { MaterialTheme(colorScheme = scheme, content = content) }
}
