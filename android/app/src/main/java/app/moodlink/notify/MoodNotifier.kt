package app.moodlink.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.moodlink.MainActivity
import app.moodlink.Mood
import app.moodlink.R
import app.moodlink.Session
import app.moodlink.relativeTime
import app.moodlink.tagsText
import androidx.compose.ui.graphics.toArgb
import java.time.Instant
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Tracker-only, AccuBattery-style status notification:
 *  - always shows the current mood; tapping opens the app
 *  - can't be swiped away (ongoing; on Android 14+ a swipe re-posts it immediately)
 *  - after [STALE_MS] without an update it turns into a reminder, and a one-time
 *    alerting nudge is posted (outside quiet hours)
 */
object MoodNotifier {
    const val STALE_MS = 4 * 60 * 60 * 1000L
    private val QUIET_START: LocalTime = LocalTime.of(22, 0)
    private val QUIET_END: LocalTime = LocalTime.of(8, 0)

    private const val CH_STATUS = "status"
    private const val CH_REMIND = "reminders"
    private const val ID_STATUS = 1
    private const val ID_REMIND = 2
    private const val CH_NUDGE = "nudges"
    private const val ID_NUDGE = 3
    private const val WORK = "mood-status"

    /** Call on app start / login for trackers. Idempotent. */
    fun start(context: Context) {
        val s = Session(context)
        if (!s.loggedIn || s.role != "tracker") return stop(context)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<StatusWorker>(15, TimeUnit.MINUTES).build(),
        )
        refresh(context)
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        NotificationManagerCompat.from(context).cancel(ID_STATUS)
        NotificationManagerCompat.from(context).cancel(ID_REMIND)
    }

    /** Redraw the status notification and fire the stale reminder if due. */
    fun refresh(context: Context) {
        val s = Session(context)
        if (!s.loggedIn || s.role != "tracker" || !canNotify(context)) return
        ensureChannels(context)
        val nm = NotificationManagerCompat.from(context)

        val mood = Mood.of(s.myMood)
        val age = ageMs(s.myMoodAt)
        val stale = mood == null || age >= STALE_MS

        val tags = tagsText(s.myTags)
        val (title, text) = when {
            mood == null -> "How are you feeling?" to "Tap to set your mood"
            stale -> "${mood.label} · ${relativeTime(s.myMoodAt)}" to
                "Still feeling ${mood.label.lowercase()}? Tap to update"
            else -> (if (tags.isEmpty()) mood.label else "${mood.label} · $tags") to
                "Set ${relativeTime(s.myMoodAt)} · tap to change"
        }

        val status = NotificationCompat.Builder(context, CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_mood)
            .apply { mood?.let { setColor(it.color.toArgb()) } } // tints the icon with the mood color
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(context))
            .setDeleteIntent(repostIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        nm.notify(ID_STATUS, status)

        if (!stale) {
            nm.cancel(ID_REMIND)
            return
        }
        // One alerting nudge per stale mood, never during quiet hours.
        val key = s.myMoodAt.ifEmpty { "none" }
        if (s.remindedFor != key && !inQuietHours()) {
            s.remindedFor = key
            nm.notify(ID_REMIND, NotificationCompat.Builder(context, CH_REMIND)
                .setSmallIcon(R.drawable.ic_stat_mood)
                .setContentTitle("Time for a mood check-in")
                .setContentText(if (mood == null) "You haven't set a mood yet." else "It's been ${relativeTime(s.myMoodAt).removeSuffix(" ago")} since your last update.")
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build())
        }
    }

    /** Nudge text, shared by the observer's buttons and the tracker's notification. */
    val NUDGES = linkedMapOf(
        "thinking" to "💛 Thinking of you",
        "checkin" to "How are you doing?",
        "update" to "Mood update?",
    )

    /** Tracker side: an observer sent a nudge. Tapping opens the app to set a mood. */
    fun showNudge(context: Context, fromName: String, kind: String) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val who = fromName.ifBlank { "Someone" }
        val (title, text) = when (kind) {
            "checkin" -> "$who is checking in" to "How are you doing? Tap to share your mood."
            "update" -> "$who would love a mood update" to "Tap to set how you're feeling."
            else -> "$who is thinking of you 💛" to "Tap to share how you're feeling, if you want."
        }
        NotificationManagerCompat.from(context).notify(ID_NUDGE, NotificationCompat.Builder(context, CH_NUDGE)
            .setSmallIcon(R.drawable.ic_stat_mood)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build())
    }

    private fun canNotify(context: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Current mood", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Always-on notification showing your current mood"
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Check-in reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Nudge when your mood hasn't been updated in 4 hours"
        })
        nm.createNotificationChannel(NotificationChannel(CH_NUDGE, "Nudges from observers", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "When someone checking in on you sends a nudge"
        })
    }

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun repostIntent(context: Context) = PendingIntent.getBroadcast(
        context, 1,
        Intent(context, NotifReceiver::class.java).setAction(NotifReceiver.ACTION_REPOST),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun inQuietHours(): Boolean {
        val now = LocalTime.now()
        return now >= QUIET_START || now < QUIET_END
    }

    private fun ageMs(isoOrPb: String): Long {
        val t = runCatching { Instant.parse(isoOrPb.replace(' ', 'T')) }.getOrNull() ?: return Long.MAX_VALUE
        return System.currentTimeMillis() - t.toEpochMilli()
    }
}
