package app.moodlink.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.moodlink.BODY_KEYS
import app.moodlink.BODY_TAGS
import app.moodlink.Entry
import app.moodlink.Mood
import app.moodlink.Tag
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
            if (tags.isEmpty()) listOf(Slice("plain:${m.key}", "${m.label} (no detail)", lerp(m.color, Color.White, 0.6f), sp.minutes))
            else tags.map { Slice(it, tagLabel(it), tagColor(it), sp.minutes / tags.size) }
        }
        // Body view: which mood she was in while having any symptom.
        StatMode.BODY -> if (bodyTags(sp.entry).isEmpty()) emptyList() else listOf(Slice(m.key, m.label, m.color, sp.minutes))
    }
}

/** Stable order: by mood, then that mood's sub-moods in list order, "no detail" last. */
private fun orderOf(key: String): Int {
    Mood.of(key)?.let { return it.ordinal * 100 }
    if (key.startsWith("plain:")) return (Mood.of(key.removePrefix("plain:"))?.ordinal ?: 9) * 100 + 99
    moodOfTag(key)?.let { m -> return m.ordinal * 100 + 1 + m.tags.indexOfFirst { it.key == key } }
    return 10_000
}

fun aggregate(spans: List<Span>, mode: StatMode): List<Slice> =
    spans.flatMap { pieces(it, mode) }
        .groupBy { it.key }
        .map { (k, ps) -> ps.first().copy(minutes = ps.sumOf { it.minutes }) }
        .filter { it.minutes >= 0.5 }
        .sortedBy { orderOf(it.key) }

/** Body view: for each symptom, minutes spent in each mood while it was on. */
fun symptomBreakdown(spans: List<Span>): List<Pair<Tag, List<Slice>>> =
    BODY_TAGS.mapNotNull { tag ->
        val withIt = spans.filter { tag.key in it.entry.tags }
        if (withIt.isEmpty()) null else tag to aggregate(withIt, StatMode.MOODS)
    }.filter { (_, s) -> s.isNotEmpty() }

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
