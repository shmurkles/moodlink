package app.moodlink.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the stale-mood reminder check after a reboot or app update. */
class NotifReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> MoodNotifier.start(context)
        }
    }
}
