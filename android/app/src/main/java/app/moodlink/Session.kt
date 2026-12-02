package app.moodlink

import android.content.Context
import android.content.SharedPreferences

/** Small persisted state shared by the app, widgets and push service. */
class Session(context: Context) {
    private val p: SharedPreferences =
        context.applicationContext.getSharedPreferences("moodlink", Context.MODE_PRIVATE)

    private fun str(key: String, def: String = "") = p.getString(key, def) ?: def
    private fun put(key: String, value: String?) = p.edit().putString(key, value).apply()

    var baseUrl: String
        get() = str("baseUrl", BuildConfig.DEFAULT_SERVER)
        set(v) = put("baseUrl", v.trim().trimEnd('/'))
    var token: String get() = str("token"); set(v) = put("token", v)
    var userId: String get() = str("userId"); set(v) = put("userId", v)
    var email: String get() = str("email"); set(v) = put("email", v)
    /** "tracker", "observer", or "" if not chosen yet */
    var role: String get() = str("role"); set(v) = put("role", v)

    // Tracker's own last mood (for the tracker widget)
    var myMood: String get() = str("myMood"); set(v) = put("myMood", v)
    var myMoodAt: String get() = str("myMoodAt"); set(v) = put("myMoodAt", v)
    /** id of the current mood entry, so tags/note can be added to it */
    var myEntryId: String get() = str("myEntryId"); set(v) = put("myEntryId", v)
    /** comma-separated tag keys on the current entry */
    var myTags: String get() = str("myTags"); set(v) = put("myTags", v)
    var myNote: String get() = str("myNote"); set(v) = put("myNote", v)
    /** myMoodAt value we already sent a stale-mood reminder for (one nudge per stale mood) */
    var remindedFor: String get() = str("remindedFor"); set(v) = put("remindedFor", v)

    // Observer: the person being watched (first one if several)
    var watchId: String get() = str("watchId"); set(v) = put("watchId", v)
    var watchName: String get() = str("watchName"); set(v) = put("watchName", v)
    var watchMood: String get() = str("watchMood"); set(v) = put("watchMood", v)
    var watchNote: String get() = str("watchNote"); set(v) = put("watchNote", v)
    var watchTags: String get() = str("watchTags"); set(v) = put("watchTags", v)
    var watchAt: String get() = str("watchAt"); set(v) = put("watchAt", v)

    /** epoch millis of the last successful session renewal */
    var authRefreshedAt: Long get() = str("authRefreshedAt").toLongOrNull() ?: 0L; set(v) = put("authRefreshedAt", v.toString())

    /** Last 24h day color as ARGB (0 = none yet), so the theme is right from the first frame. */
    var dayColorArgb: Long get() = str("dayColorArgb").toLongOrNull() ?: 0L; set(v) = put("dayColorArgb", v.toString())

    /** Tracker widget feedback after a tap: "saving:<mood>", "ok:<mood>:<epoch ms>", "err:<mood>:<epoch ms>", or "" (normal grid). */
    var widgetPrompt: String get() = str("widgetPrompt"); set(v) = put("widgetPrompt", v)

    val loggedIn get() = token.isNotEmpty()

    fun clear() {
        val url = baseUrl
        p.edit().clear().apply()
        baseUrl = url
    }
}
