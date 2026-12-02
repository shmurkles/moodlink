package app.moodlink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.moodlink.Entry
import app.moodlink.Mood
import app.moodlink.moodOfTag
import app.moodlink.tagLabel
import app.moodlink.tagsText
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

internal val EMPTY = Color(0xFFE6E6E6)
internal val FUTURE = Color(0xFFF5F5F5)

// ---- time math ---------------------------------------------------------------------------

/** A stretch of time in one mood, as fractions (0..1) of a day. */
internal data class Seg(val start: Float, val end: Float, val mood: Mood)

/** Split check-ins into the parts that fall on [day] (local time). Moods last until the next check-in, capped at now. */
internal fun segmentsFor(entries: List<Entry>, day: LocalDate, zone: ZoneId, now: Instant): List<Seg> {
    val dayStart = day.atStartOfDay(zone).toInstant()
    val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
    val len = Duration.between(dayStart, dayEnd).toMillis().toFloat()
    val out = mutableListOf<Seg>()
    entries.forEachIndexed { i, e ->
        val next = entries.getOrNull(i + 1)?.at ?: now
        val s = maxOf(e.at, dayStart)
        val end = minOf(next, dayEnd, now)
        if (s < end) {
            out += Seg(
                Duration.between(dayStart, s).toMillis() / len,
                Duration.between(dayStart, end).toMillis() / len,
                e.mood,
            )
        }
    }
    return out
}

/** Minutes per mood for a set of segments that are fractions of a day. */
internal fun minutesByMood(segs: List<Seg>): Map<Mood, Int> =
    segs.groupBy { it.mood }.mapValues { (_, ss) -> ss.sumOf { ((it.end - it.start) * 1440).toDouble() }.toInt() }
        .filterValues { it > 0 }

internal fun hours(mins: Int) = if (mins < 60) "${mins}m" else "%.1fh".format(mins / 60.0)
internal fun pct(part: Int, total: Int) = if (total == 0) "0%" else "%.0f%%".format(100.0 * part / total)

// ---- building blocks ---------------------------------------------------------------------

@Composable
internal fun Donut(values: Map<Mood, Int>, size: Dp, center: String? = null) {
    val total = values.values.sum().coerceAtLeast(1)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = this.size.minDimension * 0.22f
            val arc = Size(this.size.minDimension - stroke, this.size.minDimension - stroke)
            val tl = Offset(stroke / 2, stroke / 2)
            var start = -90f
            Mood.entries.forEach { m ->
                val v = values[m] ?: 0
                if (v == 0) return@forEach
                val sweep = 360f * v / total
                drawArc(m.color, start, sweep, useCenter = false, topLeft = tl, size = arc, style = Stroke(stroke))
                start += sweep
            }
        }
        if (center != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(center, fontWeight = FontWeight.Bold)
                Text("logged", fontSize = 11.sp, color = Color.Gray)
            }
        }
    }
}

@Composable
internal fun MoodLegendList(values: Map<Mood, Int>) {
    val total = values.values.sum()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Mood.entries.filter { (values[it] ?: 0) > 0 }.sortedByDescending { values[it] }.forEach { m ->
            val mins = values[m] ?: 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(m.color))
                Spacer(Modifier.width(8.dp))
                Text("${m.label}  ${pct(mins, total)} · ${hours(mins)}", fontSize = 14.sp)
            }
        }
    }
}

/** A 24-hour strip, midnight to midnight, colored by mood. Faint lines at 6am / noon / 6pm. */
@Composable
internal fun Timeline(segs: List<Seg>, modifier: Modifier, future: Boolean = false) {
    Canvas(modifier.clip(RoundedCornerShape(6.dp))) {
        drawRect(if (future) FUTURE else EMPTY)
        segs.forEach { s ->
            drawRect(s.mood.color, topLeft = Offset(size.width * s.start, 0f), size = Size(size.width * (s.end - s.start), size.height))
        }
        listOf(0.25f, 0.5f, 0.75f).forEach { f ->
            drawRect(Color.White.copy(alpha = 0.6f), topLeft = Offset(size.width * f - 0.5f, 0f), size = Size(1f, size.height))
        }
    }
}

@Composable
internal fun HourAxis(modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("12a", "6a", "12p", "6p", "12a").forEach { Text(it, fontSize = 10.sp, color = Color.Gray) }
    }
}

private val TIME = DateTimeFormatter.ofPattern("h:mm a")

/** A day's timeline plus every check-in on it (time, mood, tags, note). */
@Composable
internal fun DayEntries(day: LocalDate, entries: List<Entry>, zone: ZoneId) {
    val now = Instant.now()
    val dayStart = day.atStartOfDay(zone).toInstant()
    val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
    val segs = segmentsFor(entries, day, zone, now)
    val onDay = entries.filter { it.at >= dayStart && it.at < dayEnd }
    val carried = entries.lastOrNull { it.at < dayStart }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}, " +
                "${day.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${day.dayOfMonth}",
                fontWeight = FontWeight.SemiBold)
            Timeline(segs, Modifier.fillMaxWidth().height(22.dp))
            HourAxis(Modifier.fillMaxWidth())
            val mins = minutesByMood(segs)
            if (mins.isNotEmpty()) MoodLegendList(mins)

            HorizontalDivider()
            if (carried != null && segs.isNotEmpty() && segs.first().start == 0f) {
                EntryRow("from before", carried, dim = true)
            }
            if (onDay.isEmpty()) Text("No check-ins this day", color = Color.Gray, fontSize = 14.sp)
            onDay.forEach { e -> EntryRow(TIME.format(e.at.atZone(zone)), e) }
        }
    }
}

@Composable
private fun EntryRow(time: String, e: Entry, dim: Boolean = false) {
    Row(verticalAlignment = Alignment.Top) {
        Text(time, Modifier.width(78.dp), fontSize = 13.sp, color = Color.Gray)
        Box(Modifier.padding(top = 4.dp).size(10.dp).clip(CircleShape).background(e.mood.color.copy(alpha = if (dim) 0.5f else 1f)))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(e.mood.label, fontWeight = FontWeight.Medium, color = if (dim) Color.Gray else Color.Unspecified)
            val t = tagsText(e.tags)
            if (t.isNotEmpty()) Text(t, fontSize = 13.sp)
            if (e.note.isNotBlank()) Text("“${e.note}”", fontSize = 13.sp, color = Color.DarkGray)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagCloud(counts: Map<String, Int>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        counts.entries.sortedByDescending { it.value }.take(15).forEach { (k, n) ->
            val c = moodOfTag(k)?.color ?: Color(0xFF78909C)
            Text(
                "${tagLabel(k)} ×$n",
                Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.22f)).padding(horizontal = 10.dp, vertical = 5.dp),
                fontSize = 13.sp,
            )
        }
    }
}

