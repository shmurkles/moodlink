package app.moodlink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.YearMonth
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

class ApiError(val code: Int, message: String) : Exception(message)

// ---- response models -------------------------------------------------------

data class Latest(val mood: Mood?, val tags: List<String>, val note: String, val at: String)
/** One check-in. */
data class Entry(val id: String, val mood: Mood, val tags: List<String>, val note: String, val at: Instant)
data class Watched(val id: String, val name: String, val latest: Latest?)
data class DayStat(
    val date: String,
    /** minutes spent in each mood that day (for the color bands) */
    val perMood: Map<Mood, Int>,
    val loggedMinutes: Int,
    val checkins: Int,
    val dominant: Mood?,
)
data class MonthStats(
    val trackerName: String,
    val month: String,
    val totalsMinutes: Map<Mood, Int>,
    val loggedMinutes: Int,
    val unloggedMinutes: Int,
    /** tag key -> number of check-ins it was used on */
    val tagCounts: Map<String, Int>,
    /** tag key -> minutes it was on the active mood */
    val tagMinutes: Map<String, Int>,
    val days: List<DayStat>,
    val current: Latest?,
)

/** Fires when the server rejects our session (expired or revoked), so the UI can go back to login. */
object AuthEvents {
    val lost = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
}

/** Thin PocketBase client. All calls are suspend + run on IO. */
class Api(private val s: Session) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    private val json = "application/json".toMediaType()

    private suspend fun call(method: String, path: String, body: JSONObject? = null, query: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) {
            val url = (s.baseUrl + path).toHttpUrl().newBuilder().apply {
                query.forEach { (k, v) -> addQueryParameter(k, v) }
            }.build()
            val req = Request.Builder()
                .url(url)
                .method(method, body?.toString()?.toRequestBody(json))
                .apply { if (s.token.isNotEmpty()) header("Authorization", s.token) }
                .build()
            http.newCall(req).execute().use { r ->
                val txt = r.body?.string().orEmpty()
                if (r.code == 401 && s.token.isNotEmpty()) {
                    // session expired or was revoked: forget it (email and server stay filled in)
                    s.token = ""
                    AuthEvents.lost.tryEmit(Unit)
                }
                if (!r.isSuccessful) {
                    val msg = runCatching { JSONObject(txt).optString("message") }.getOrNull()
                    throw ApiError(r.code, msg?.ifBlank { null } ?: "HTTP ${r.code}")
                }
                txt
            }
        }

    // ---- auth: email one-time code ------------------------------------------

    /** Creates the account if needed and emails a login code. Returns otpId. */
    suspend fun startLogin(email: String): String {
        // PocketBase OTP only works for existing users: create one with a throwaway password.
        val pw = UUID.randomUUID().toString()
        runCatching {
            call("POST", "/api/collections/users/records", JSONObject()
                .put("email", email).put("password", pw).put("passwordConfirm", pw)
                .put("name", email.substringBefore('@')))
        } // 400 = already exists, that's fine
        val res = JSONObject(call("POST", "/api/collections/users/request-otp", JSONObject().put("email", email)))
        return res.getString("otpId")
    }

    /**
     * Swap the session token for a fresh one. PocketBase tokens expire after a while (7 days by default);
     * renewing whenever the app opens, and from the background worker, keeps her signed in indefinitely.
     */
    suspend fun refreshAuth() {
        val res = JSONObject(call("POST", "/api/collections/users/auth-refresh", JSONObject()))
        s.token = res.getString("token")
        s.authRefreshedAt = System.currentTimeMillis()
    }

    /** Renew at most every [everyMs]; network errors are ignored (a 401 still logs out). */
    suspend fun refreshAuthIfDue(everyMs: Long = 12 * 3600_000L) {
        if (!s.loggedIn || System.currentTimeMillis() - s.authRefreshedAt < everyMs) return
        runCatching { refreshAuth() }
    }

    suspend fun finishLogin(otpId: String, code: String) {
        val res = JSONObject(call("POST", "/api/collections/users/auth-with-otp",
            JSONObject().put("otpId", otpId).put("password", code.trim())))
        val rec = res.getJSONObject("record")
        s.token = res.getString("token")
        s.authRefreshedAt = System.currentTimeMillis()
        s.userId = rec.getString("id")
        s.email = rec.optString("email")
        s.role = rec.optString("role")
    }

    suspend fun setRole(role: String) {
        call("PATCH", "/api/collections/users/records/${s.userId}",
            JSONObject().put("role", role).put("tz_offset", tzOffsetMinutes()))
        s.role = role
    }

    suspend fun syncTimezone() {
        call("PATCH", "/api/collections/users/records/${s.userId}", JSONObject().put("tz_offset", tzOffsetMinutes()))
    }

    private fun tzOffsetMinutes() = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000

    // ---- tracker -------------------------------------------------------------

    /** One tap: set the mood. Tags/note can be added afterwards with [updateDetails]. */
    suspend fun logMood(mood: Mood) {
        val rec = JSONObject(call("POST", "/api/collections/mood_entries/records",
            JSONObject().put("user", s.userId).put("mood", mood.key)))
        s.myEntryId = rec.optString("id")
        s.myMood = mood.key
        s.myMoodAt = Instant.now().toString()
        s.myTags = ""
        s.myNote = ""
    }

    /** Set the tags/note on the current mood entry (mood and time can't be changed). */
    suspend fun updateDetails(tags: List<String>, note: String) {
        if (s.myEntryId.isEmpty()) return
        call("PATCH", "/api/collections/mood_entries/records/${s.myEntryId}",
            JSONObject().put("tags", JSONArray(tags)).put("note", note.take(280)))
        s.myTags = tags.joinToString(",")
        s.myNote = note.take(280)
    }

    /** Pull the tracker's latest mood from the server (covers reinstalls / logging from another device). */
    suspend fun refreshMyMood() {
        val res = JSONObject(call("GET", "/api/collections/mood_entries/records", query = mapOf(
            "filter" to "user = '${s.userId}'", "sort" to "-created", "perPage" to "1", "skipTotal" to "1",
        )))
        val item = res.optJSONArray("items")?.optJSONObject(0) ?: return
        s.myEntryId = item.optString("id")
        s.myMood = item.optString("mood")
        s.myMoodAt = item.optString("created")
        s.myTags = item.optJSONArray("tags").toStringList().joinToString(",")
        s.myNote = item.optString("note")
    }

    suspend fun createInvite(): String =
        JSONObject(call("POST", "/api/mood/invite", JSONObject())).getString("code")

    // ---- observer ------------------------------------------------------------

    suspend fun redeem(code: String): Watched {
        val o = JSONObject(call("POST", "/api/mood/redeem", JSONObject().put("code", code)))
        return Watched(o.getString("id"), o.getString("name"), null)
    }

    suspend fun watching(): List<Watched> {
        val arr = JSONArray(call("GET", "/api/mood/watching"))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Watched(o.getString("id"), o.getString("name"), parseLatest(o.optJSONObject("latest")))
        }
    }

    /** Observer -> tracker gentle push. kind: "thinking" | "checkin" | "update". */
    suspend fun nudge(trackerId: String, kind: String) {
        call("POST", "/api/mood/nudge", JSONObject().put("tracker", trackerId).put("kind", kind))
    }

    /** Refresh the cached "who I'm watching" values used by the observer widget. */
    suspend fun refreshWatchCache() = cacheWatched(watching())

    /** Store the watched person's latest check-in so the widget and the app can show it instantly. */
    fun cacheWatched(list: List<Watched>) {
        val w = list.firstOrNull { it.id == s.watchId } ?: list.firstOrNull() ?: return
        s.watchId = w.id
        s.watchName = w.name
        s.watchMood = w.latest?.mood?.key.orEmpty()
        s.watchTags = w.latest?.tags.orEmpty().joinToString(",")
        s.watchNote = w.latest?.note.orEmpty()
        s.watchAt = w.latest?.at.orEmpty()
    }

    /** The last-known watched person from the cache (null if none), shown before the network answers. */
    fun cachedWatched(): Watched? {
        if (s.watchId.isEmpty()) return null
        val mood = Mood.of(s.watchMood)
        return Watched(s.watchId, s.watchName,
            if (mood == null) null else Latest(mood, s.watchTags.split(',').filter { it.isNotBlank() }, s.watchNote, s.watchAt))
    }

    // ---- shared --------------------------------------------------------------

    suspend fun stats(trackerId: String, month: YearMonth): MonthStats {
        val o = JSONObject(call("GET", "/api/mood/stats/$trackerId", query = mapOf("month" to month.toString())))
        val totals = o.getJSONObject("totalsMinutes")
        val days = o.getJSONArray("days")
        val tags = o.optJSONObject("tagCounts") ?: JSONObject()
        val tagMins = o.optJSONObject("tagMinutes") ?: JSONObject()
        return MonthStats(
            trackerName = o.getJSONObject("tracker").optString("name"),
            month = o.getString("month"),
            totalsMinutes = Mood.entries.associateWith { totals.optInt(it.key, 0) },
            loggedMinutes = o.optInt("loggedMinutes"),
            unloggedMinutes = o.optInt("unloggedMinutes"),
            tagCounts = tags.keys().asSequence().associateWith { tags.optInt(it) },
            tagMinutes = tagMins.keys().asSequence().associateWith { tagMins.optInt(it) },
            days = (0 until days.length()).map { i ->
                val d = days.getJSONObject(i)
                val pm = d.optJSONObject("perMoodMinutes") ?: JSONObject()
                DayStat(
                    date = d.getString("date"),
                    perMood = Mood.entries.associateWith { pm.optInt(it.key, 0) }.filterValues { it > 0 },
                    loggedMinutes = d.optInt("loggedMinutes"),
                    checkins = d.optInt("checkins"),
                    dominant = Mood.of(d.optString("dominant")),
                )
            },
            current = parseLatest(o.optJSONObject("current")),
        )
    }

    /**
     * Check-ins in [from, to), plus the last one before [from] (the mood already in effect when the range starts).
     * Works for the tracker and their observers (server list rule).
     */
    suspend fun entries(trackerId: String, from: Instant, to: Instant): List<Entry> {
        val f = pbTime(from)
        val t = pbTime(to)
        val before = listEntries("user = '$trackerId' && created < '$f'", "-created", 1)
        val inRange = listEntries("user = '$trackerId' && created >= '$f' && created < '$t'", "created", 1000)
        return before + inRange
    }

    /** Display name of a tracker (yourself, or someone you observe). */
    suspend fun trackerName(id: String): String {
        val o = JSONObject(call("GET", "/api/collections/users/records/$id"))
        return o.optString("name").ifBlank { o.optString("email") }
    }

    private suspend fun listEntries(filter: String, sort: String, perPage: Int): List<Entry> {
        val res = JSONObject(call("GET", "/api/collections/mood_entries/records", query = mapOf(
            "filter" to filter, "sort" to sort, "perPage" to perPage.toString(), "skipTotal" to "1",
        )))
        val items = res.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val o = items.getJSONObject(i)
            val mood = Mood.of(o.optString("mood")) ?: return@mapNotNull null
            val at = runCatching { Instant.parse(o.optString("created").replace(' ', 'T')) }.getOrNull() ?: return@mapNotNull null
            Entry(o.optString("id"), mood, o.optJSONArray("tags").toStringList(), o.optString("note"), at)
        }
    }

    /** PocketBase stores "2026-12-01 06:00:00.000Z"; filters compare as text, so match the format exactly. */
    private fun pbTime(i: Instant): String =
        java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC).format(i)

    suspend fun registerDevice(fcmToken: String) {
        call("POST", "/api/mood/device", JSONObject().put("token", fcmToken))
    }

    private fun parseLatest(o: JSONObject?): Latest? =
        o?.let { Latest(Mood.of(it.optString("mood")), it.optJSONArray("tags").toStringList(), it.optString("note"), it.optString("at")) }
}

fun JSONArray?.toStringList(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { getString(it) }

/** "giddy,cramps" -> "giddy · cramps" */
fun tagsText(csvOrList: List<String>): String = csvOrList.filter { it.isNotBlank() }.joinToString(" · ") { tagLabel(it) }
fun tagsText(csv: String): String = tagsText(csv.split(','))
/** Sub-moods only (how she feels), without body symptoms. */
fun moodTagsText(tags: List<String>): String = tagsText(tags.filter { it.isNotBlank() && it !in BODY_KEYS })
/** Body symptoms only. */
fun bodyTagsText(tags: List<String>): String = tagsText(tags.filter { it in BODY_KEYS })

/** "2026-12-01 14:03:00.000Z" or ISO -> "3h ago" */
fun relativeTime(pbOrIso: String): String {
    if (pbOrIso.isBlank()) return ""
    val t = runCatching { Instant.parse(pbOrIso.replace(' ', 'T')) }.getOrNull() ?: return ""
    val mins = (System.currentTimeMillis() - t.toEpochMilli()) / 60000
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "${mins}m ago"
        mins < 60 * 24 -> "${mins / 60}h ago"
        else -> "${mins / (60 * 24)}d ago"
    }
}
