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

data class Latest(val mood: Mood?, val note: String, val at: String)
data class Watched(val id: String, val name: String, val latest: Latest?)
data class DayStat(val date: String, val score: Double?, val bad: Boolean, val checkins: Int, val dominant: Mood?)
data class MonthStats(
    val trackerName: String,
    val month: String,
    val totalsMinutes: Map<Mood, Int>,
    val loggedMinutes: Int,
    val unloggedMinutes: Int,
    val badDays: Int,
    val days: List<DayStat>,
    val current: Latest?,
)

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

    suspend fun finishLogin(otpId: String, code: String) {
        val res = JSONObject(call("POST", "/api/collections/users/auth-with-otp",
            JSONObject().put("otpId", otpId).put("password", code.trim())))
        val rec = res.getJSONObject("record")
        s.token = res.getString("token")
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

    suspend fun logMood(mood: Mood, note: String = "") {
        call("POST", "/api/collections/mood_entries/records",
            JSONObject().put("user", s.userId).put("mood", mood.key).put("note", note.take(280)))
        s.myMood = mood.key
        s.myMoodAt = Instant.now().toString()
    }

    /** Pull the tracker's latest mood from the server (covers reinstalls / logging from another device). */
    suspend fun refreshMyMood() {
        val res = JSONObject(call("GET", "/api/collections/mood_entries/records", query = mapOf(
            "filter" to "user = '${s.userId}'", "sort" to "-created", "perPage" to "1", "skipTotal" to "1",
        )))
        val item = res.optJSONArray("items")?.optJSONObject(0) ?: return
        s.myMood = item.optString("mood")
        s.myMoodAt = item.optString("created")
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

    /** Refresh the cached "who I'm watching" values used by the observer widget. */
    suspend fun refreshWatchCache() {
        val list = watching()
        val w = list.firstOrNull { it.id == s.watchId } ?: list.firstOrNull() ?: return
        s.watchId = w.id
        s.watchName = w.name
        s.watchMood = w.latest?.mood?.key.orEmpty()
        s.watchNote = w.latest?.note.orEmpty()
        s.watchAt = w.latest?.at.orEmpty()
    }

    // ---- shared --------------------------------------------------------------

    suspend fun stats(trackerId: String, month: YearMonth): MonthStats {
        val o = JSONObject(call("GET", "/api/mood/stats/$trackerId", query = mapOf("month" to month.toString())))
        val totals = o.getJSONObject("totalsMinutes")
        val days = o.getJSONArray("days")
        return MonthStats(
            trackerName = o.getJSONObject("tracker").optString("name"),
            month = o.getString("month"),
            totalsMinutes = Mood.entries.associateWith { totals.optInt(it.key, 0) },
            loggedMinutes = o.optInt("loggedMinutes"),
            unloggedMinutes = o.optInt("unloggedMinutes"),
            badDays = o.optInt("badDays"),
            days = (0 until days.length()).map { i ->
                val d = days.getJSONObject(i)
                DayStat(
                    date = d.getString("date"),
                    score = if (d.isNull("score")) null else d.getDouble("score"),
                    bad = d.optBoolean("bad"),
                    checkins = d.optInt("checkins"),
                    dominant = Mood.of(d.optString("dominant")),
                )
            },
            current = parseLatest(o.optJSONObject("current")),
        )
    }

    suspend fun registerDevice(fcmToken: String) {
        call("POST", "/api/mood/device", JSONObject().put("token", fcmToken))
    }

    private fun parseLatest(o: JSONObject?): Latest? =
        o?.let { Latest(Mood.of(it.optString("mood")), it.optString("note"), it.optString("at")) }
}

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
