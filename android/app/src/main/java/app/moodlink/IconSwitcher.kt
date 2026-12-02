package app.moodlink

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.Color

/**
 * The launcher icon follows the 24h mood color. Android can't recolor an icon, so the manifest has one
 * launcher alias per color (rising wave bands in that color) and this enables the closest one.
 * Called when the app goes to the background, so the switch never happens while it's on screen.
 * Some launchers drop the home-screen shortcut when the icon changes; the app drawer always has it.
 */
object IconSwitcher {
    private val ALIASES = listOf("Neutral") + Mood.entries.map { it.name.lowercase().replaceFirstChar(Char::uppercase) }

    fun apply(context: Context) {
        val s = Session(context)
        val target = aliasFor(s.dayColorArgb.takeIf { it != 0L }?.let { Color((it.toULong() shl 32)) })
        val pm = context.packageManager
        val pkg = context.packageName
        fun cn(a: String) = ComponentName(pkg, "$pkg.Icon$a")
        if (pm.getComponentEnabledSetting(cn(target)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return
        // turn the new one on before the old one off, so there's always a launcher entry
        pm.setComponentEnabledSetting(cn(target), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        ALIASES.filter { it != target }.forEach {
            pm.setComponentEnabledSetting(cn(it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }

    /** Nearest mood color to the 24h average (plain RGB distance), or Neutral if nothing's logged. */
    private fun aliasFor(day: Color?): String {
        day ?: return "Neutral"
        val m = Mood.entries.minBy { m ->
            val c = m.color
            (c.red - day.red).let { it * it } + (c.green - day.green).let { it * it } + (c.blue - day.blue).let { it * it }
        }
        return m.name.lowercase().replaceFirstChar(Char::uppercase)
    }
}
