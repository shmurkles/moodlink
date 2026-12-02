package app.moodlink.push

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import app.moodlink.Api
import app.moodlink.Session
import app.moodlink.notify.MoodNotifier
import app.moodlink.widget.ObserverWidget
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * FCM data messages: "mood" (observers: the tracker's new mood, redraws the observer widget) and
 * "nudge" (trackers: an observer asked for a mood update, shown as a notification).
 * Inert until Firebase is connected (google-services.json + plugin, see README).
 */
class PushService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        val s = Session(this)
        if (!s.loggedIn) return
        scope.launch { runCatching { Api(s).registerDevice(token) } }
    }

    override fun onMessageReceived(msg: RemoteMessage) {
        val d = msg.data
        if (d["type"] == "nudge") {
            MoodNotifier.showNudge(this, d["fromName"].orEmpty())
            return
        }
        if (d["type"] != "mood") return
        val s = Session(this)
        if (s.watchId.isEmpty() || s.watchId == d["tracker"]) {
            s.watchId = d["tracker"].orEmpty()
            s.watchName = d["trackerName"].orEmpty()
            s.watchMood = d["mood"].orEmpty()
            s.watchTags = d["tags"].orEmpty()
            s.watchNote = d["note"].orEmpty()
            s.watchAt = d["at"].orEmpty()
        }
        scope.launch { ObserverWidget().updateAll(applicationContext) }
    }

    companion object {
        /** Call after login. Safe no-op when Firebase isn't configured yet. */
        suspend fun registerIfAvailable(context: Context) {
            try {
                if (FirebaseApp.getApps(context).isEmpty()) {
                    Log.i("Moodlink", "Firebase not configured yet; skipping push registration")
                    return
                }
                val token = FirebaseMessaging.getInstance().token.await()
                Api(Session(context)).registerDevice(token)
            } catch (e: Exception) {
                Log.w("Moodlink", "push registration failed", e)
            }
        }
    }
}
