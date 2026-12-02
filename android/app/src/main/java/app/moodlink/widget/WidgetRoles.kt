package app.moodlink.widget

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Only the widget that fits your role shows up in the home-screen widget picker:
 * trackers get the mood-tile widget, observers get the "how is she" widget, and
 * nobody gets either before choosing (or after logging out).
 */
object WidgetRoles {
    fun apply(context: Context, role: String) {
        set(context, TrackerWidgetReceiver::class.java, role == "tracker")
        set(context, ObserverWidgetReceiver::class.java, role == "observer")
    }

    private fun set(context: Context, cls: Class<*>, on: Boolean) {
        val pm = context.packageManager
        val name = ComponentName(context, cls)
        val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        if (pm.getComponentEnabledSetting(name) != want) {
            pm.setComponentEnabledSetting(name, want, PackageManager.DONT_KILL_APP)
        }
    }
}
