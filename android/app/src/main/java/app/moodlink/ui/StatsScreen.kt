package app.moodlink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.moodlink.Api
import app.moodlink.DayStat
import app.moodlink.Mood
import app.moodlink.MonthStats
import app.moodlink.moodOfTag
import app.moodlink.tagLabel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

private val EMPTY = Color(0xFFE6E6E6)
private val FUTURE = Color(0xFFF5F5F5)

/**
 * Month view, no scores:
 *  - donut of time in each color mood
 *  - one small donut per week (Mon–Sun)
 *  - calendar where each day is split into color bands by time spent
 *  - most-used tags
 */
@Composable
fun StatsScreen(api: Api, trackerId: String, onBack: () -> Unit) {
    var month by remember { mutableStateOf(YearMonth.now()) }
    var stats by remember { mutableStateOf<MonthStats?>(null) }
    var error by remember { mutableStateOf("") }
    var selectedDay by remember { mutableStateOf<DayStat?>(null) }

    LaunchedEffect(month) {
        stats = null; error = ""; selectedDay = null
        try { stats = api.stats(trackerId, month) } catch (e: Exception) { error = e.message ?: "Failed to load" }
    }

    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { month = month.minusMonths(1) }) { Text("◀") }
            Text("${month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${month.year}", fontSize = 18.sp)
            TextButton(enabled = month < YearMonth.now(), onClick = { month = month.plusMonths(1) }) { Text("▶") }
        }

        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        val st = stats ?: run { if (error.isEmpty()) CircularProgressIndicator(); return@Column }

        Text(st.trackerName, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)

        // ---- Month ------------------------------------------------------------------
        if (st.loggedMinutes == 0) {
            Text("No moods logged this month.")
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Donut(st.totalsMinutes, 150.dp, center = hours(st.loggedMinutes))
                Spacer(Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Mood.entries.filter { (st.totalsMinutes[it] ?: 0) > 0 }
                        .sortedByDescending { st.totalsMinutes[it] }
                        .forEach { m ->
                            val mins = st.totalsMinutes[m] ?: 0
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(m.color))
                                Spacer(Modifier.width(8.dp))
                                Text("${m.label}  ${pct(mins, st.loggedMinutes)} · ${hours(mins)}", fontSize = 14.sp)
                            }
                        }
                }
            }
            if (st.unloggedMinutes > 0) {
                Text("Before first check-in: ${hours(st.unloggedMinutes)}", fontSize = 12.sp, color = Color.Gray)
            }
        }

        // ---- Weeks ------------------------------------------------------------------
        val weeks = weeksOf(month, st.days)
        if (weeks.any { it.total > 0 }) {
            HorizontalDivider()
            Text("Week by week", fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                weeks.forEach { w ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (w.total > 0) Donut(w.perMood, 48.dp) else Box(Modifier.size(48.dp).clip(CircleShape).background(EMPTY))
                        Text(w.label, fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }

        // ---- Calendar ---------------------------------------------------------------
        HorizontalDivider()
        Text("Day by day", fontWeight = FontWeight.SemiBold)
        Calendar(month, st.days) { selectedDay = it }
        Legend()

        selectedDay?.let { d -> DayDetail(d) }

        // ---- Tags -------------------------------------------------------------------
        if (st.tagCounts.isNotEmpty()) {
            HorizontalDivider()
            Text("Most used details", fontWeight = FontWeight.SemiBold)
            TagCloud(st.tagCounts)
        }
    }
}

// ---------------------------------------------------------------------------------------

@Composable
private fun Donut(values: Map<Mood, Int>, size: Dp, center: String? = null) {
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

/** Monday-first month grid. Each day is split top-to-bottom into bands sized by time in each mood. */
@Composable
private fun Calendar(month: YearMonth, days: List<DayStat>, onPick: (DayStat) -> Unit) {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val today = LocalDate.now()
    val cells: List<DayStat?> = List(offset) { null } + days
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(it, Modifier.weight(1f), fontSize = 11.sp, color = Color.Gray, textAlign = TextAlign.Center)
            }
        }
        cells.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0 until 7).forEach { i ->
                    val d = week.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(1f)) {
                        if (d != null) {
                            val future = LocalDate.parse(d.date).isAfter(today)
                            Box(
                                Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
                                    .background(if (future) FUTURE else EMPTY)
                                    .then(if (!future) Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null, onClick = { onPick(d) },
                                    ) else Modifier),
                            ) {
                                if (d.loggedMinutes > 0) DayBands(d)
                                Text(
                                    d.date.takeLast(2).trimStart('0'),
                                    Modifier.align(Alignment.TopStart).padding(3.dp)
                                        .clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.75f))
                                        .padding(horizontal = 3.dp),
                                    fontSize = 10.sp, color = Color(0xFF424242),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayBands(d: DayStat) {
    Canvas(Modifier.fillMaxSize()) {
        var y = 0f
        Mood.entries.forEach { m ->
            val mins = d.perMood[m] ?: 0
            if (mins == 0) return@forEach
            // share of the logged part of the day; a partly-logged day still fills the cell
            val h = size.height * mins / d.loggedMinutes
            drawRect(m.color, topLeft = Offset(0f, y), size = Size(size.width, h))
            y += h
        }
    }
}

@Composable
private fun DayDetail(d: DayStat) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val date = LocalDate.parse(d.date)
            Text("${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}, ${date.dayOfMonth}",
                fontWeight = FontWeight.SemiBold)
            if (d.loggedMinutes == 0) Text("No data")
            Mood.entries.filter { (d.perMood[it] ?: 0) > 0 }.sortedByDescending { d.perMood[it] }.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(m.color))
                    Spacer(Modifier.width(6.dp))
                    Text("${m.label} · ${hours(d.perMood[m] ?: 0)}", fontSize = 14.sp)
                }
            }
            if (d.checkins > 0) Text("${d.checkins} check-in${if (d.checkins == 1) "" else "s"}", fontSize = 12.sp, color = Color.Gray)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Mood.entries.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(m.color))
                Text(" ${m.label}", fontSize = 10.sp, color = Color.Gray)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagCloud(counts: Map<String, Int>) {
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

// ---------------------------------------------------------------------------------------

private data class WeekSum(val label: String, val perMood: Map<Mood, Int>) {
    val total get() = perMood.values.sum()
}

/** Mon–Sun weeks touching this month, clipped to the month's days. */
private fun weeksOf(month: YearMonth, days: List<DayStat>): List<WeekSum> {
    val byDate = days.associateBy { LocalDate.parse(it.date) }
    var start = month.atDay(1).with(DayOfWeek.MONDAY)
    val out = mutableListOf<WeekSum>()
    while (!start.isAfter(month.atEndOfMonth())) {
        val inMonth = (0L..6L).map { start.plusDays(it) }.filter { YearMonth.from(it) == month }
        val sums = Mood.entries.associateWith { m -> inMonth.sumOf { byDate[it]?.perMood?.get(m) ?: 0 } }.filterValues { it > 0 }
        out += WeekSum("${inMonth.first().dayOfMonth}–${inMonth.last().dayOfMonth}", sums)
        start = start.plusWeeks(1)
    }
    return out
}

private fun hours(mins: Int) = if (mins < 60) "${mins}m" else "%.1fh".format(mins / 60.0)
private fun pct(part: Int, total: Int) = if (total == 0) "0%" else "%.0f%%".format(100.0 * part / total)
