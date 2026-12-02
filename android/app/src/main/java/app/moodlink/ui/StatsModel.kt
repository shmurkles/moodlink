package app.moodlink.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.moodlink.BODY_KEYS
import app.moodlink.BODY_TAGS
import app.moodlink.Entry
import app.moodlink.Mood
import app.moodlink.moodOfTag
import app.moodlink.tagColor
import app.moodlink.tagLabel
import java.time.Duration
import java.time.Instant

/** What the stats screen is broken down by. */
enum class StatMode(val label: String) { MOODS("Moods"), DETAILS("Details"), BODY("Body") }

/** One colored share of time (a mood, a sub-mood, or a mood during symptoms). */
data class Slice(val key: String, val label: String, val color: Color, val minutes: Double)

/** A stretch of time during which one check-in was in effect. */
data class Span(val start: Instant, val end: Instant, val entry: Entry) {
    val minutes: Double get() = Duration.between(start, end).toMillis() / 60000.0
}

/** Moods last until the next check-in (capped at now), clipped to [from, to). */
fun spans(entries: List<Entry>, from: Instant, to: Instant, now: Instant): List<Span> {
    val sorted = entries.sortedBy { it.at }
    return sorted.mapIndexedNotNull { i, e ->
        val s = maxOf(e.at, from)
        val end = minOf(sorted.getOrNull(i + 1)?.at ?: now, to, now)
        if (s < end) Span(s, end, e) else null
    }
}

fun List<Span>.clip(from: Instant, to: Instant): List<Span> = mapNotNull { sp ->
    val s = maxOf(sp.start, from)
    val e = minOf(sp.end, to)
    if (s < e) Span(s, e, sp.entry) else null
}

private fun feelingTags(e: Entry) = e.tags.filter { it !in BODY_KEYS && moodOfTag(it) == e.mood }
private fun bodyTags(e: Entry) = e.tags.filter { it in BODY_KEYS }

/** The colored pieces one span contributes in a given mode (Details splits time evenly across its tags). */
fun pieces(sp: Span, mode: StatMode): List<Slice> {
    val m = sp.entry.mood
    return when (mode) {
        StatMode.MOODS -> listOf(Slice(m.key, m.label, m.color, sp.minutes))
        StatMode.DETAILS -> {
            val tags = feelingTags(sp.entry)
            // all check-ins without a sub-mood share one grey slice; the Moods view already splits them by mood
            if (tags.isEmpty()) listOf(Slice(NO_DETAIL, "No detail", NO_DETAIL_COLOR, sp.minutes))
            else tags.map { Slice(it, tagLabel(it), tagColor(it), sp.minutes / tags.size) }
        }
        // Body view: each symptom inside the mood it came with, as a shade of that mood (like sub-moods)
        StatMode.BODY -> bodyTags(sp.entry).let { tags ->
            tags.map { b -> Slice("$b@${m.key}", "${m.label} · ${tagLabel(b)}", bodyShade(m, b), sp.minutes / tags.size) }
        }
    }
}

const val NO_DETAIL = "plain"
val NO_DETAIL_COLOR = Color(0xFFCFCFCF)

/** Symptom shade within a mood: spread darker -> lighter across the symptom list, the same way sub-moods are. */
fun bodyShade(m: Mood, body: String): Color {
    val n = BODY_TAGS.size
    val i = BODY_TAGS.indexOfFirst { it.key == body }.coerceAtLeast(0)
    val f = -0.5f + 1f * i / (n - 1)
    return if (f < 0) lerp(m.color, Color.Black, -f * 0.7f) else lerp(m.color, Color.White, f * 0.75f)
}

/** Stable order: by mood, then that mood's sub-moods (or symptoms) in list order, "no detail" last. */
private fun orderOf(key: String): Int {
    Mood.of(key)?.let { return it.ordinal * 100 }
    if (key == NO_DETAIL) return 9_999
    if ('@' in key) {
        val (b, mk) = key.split('@', limit = 2)
        return (Mood.of(mk)?.ordinal ?: 9) * 100 + 50 + BODY_TAGS.indexOfFirst { it.key == b }
    }
    moodOfTag(key)?.let { m -> return m.ordinal * 100 + 1 + m.tags.indexOfFirst { it.key == key } }
    return 10_000
}

fun aggregate(spans: List<Span>, mode: StatMode): List<Slice> =
    spans.flatMap { pieces(it, mode) }
        .groupBy { it.key }
        .map { (k, ps) -> ps.first().copy(minutes = ps.sumOf { it.minutes }) }
        .filter { it.minutes >= 0.5 }
        .sortedBy { orderOf(it.key) }

fun totalMinutes(spans: List<Span>) = spans.sumOf { it.minutes }

/** Time-weighted average of the mood colors over these spans, or null if nothing is logged. */
fun averageColor(spans: List<Span>): Color? {
    val total = totalMinutes(spans)
    if (total <= 0) return null
    var r = 0.0; var g = 0.0; var b = 0.0
    spans.forEach { sp ->
        val w = sp.minutes / total
        val c = sp.entry.mood.color
        r += c.red * w; g += c.green * w; b += c.blue * w
    }
    return Color(r.toFloat(), g.toFloat(), b.toFloat())
}
