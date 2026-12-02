package app.moodlink.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Re-posts the status notification if swiped away (Android 14+), and restores it after reboot/app update. */
class NotifReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REPOST -> MoodNotifier.refresh(context)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> MoodNotifier.start(context)
        }
    }

    companion object {
        const val ACTION_REPOST = "app.moodlink.REPOST_STATUS"
    }
}
