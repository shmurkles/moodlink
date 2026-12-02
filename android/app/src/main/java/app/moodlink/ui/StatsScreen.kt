package app.moodlink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.moodlink.Api
import app.moodlink.DayStat
import app.moodlink.Mood
import app.moodlink.MonthStats
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** Monthly view: donut of time-in-mood + calendar heatmap of day scores (bad days outlined). */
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

        // ---- Time in each mood ------------------------------------------------
        Text("Time spent in each mood", fontWeight = FontWeight.SemiBold)
        if (st.loggedMinutes == 0) {
            Text("No check-ins this month.")
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Donut(st, Modifier.size(170.dp))
                Spacer(Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Mood.entries.filter { (st.totalsMinutes[it] ?: 0) > 0 }
                        .sortedByDescending { st.totalsMinutes[it] }
                        .forEach { m ->
                            val mins = st.totalsMinutes[m] ?: 0
                            val pct = 100.0 * mins / st.loggedMinutes
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(m.color))
                                Spacer(Modifier.width(6.dp))
                                Text("${m.emoji} ${m.label}  ${"%.0f".format(pct)}% · ${hours(mins)}", fontSize = 13.sp)
                            }
                        }
                }
            }
            val pos = Mood.entries.filter { it.valence > 0 }.sumOf { st.totalsMinutes[it] ?: 0 }
            val neg = Mood.entries.filter { it.valence < 0 }.sumOf { st.totalsMinutes[it] ?: 0 }
            Text(
                "Positive ${pct(pos, st.loggedMinutes)} · Neutral ${pct(st.loggedMinutes - pos - neg, st.loggedMinutes)} · " +
                    "Difficult ${pct(neg, st.loggedMinutes)}",
                fontSize = 13.sp,
            )
            if (st.unloggedMinutes > 0) {
                Text("Before first check-in: ${hours(st.unloggedMinutes)}", fontSize = 12.sp, color = Color.Gray)
            }
        }

        // ---- Calendar heatmap ---------------------------------------------------
        HorizontalDivider()
        Text("Day by day", fontWeight = FontWeight.SemiBold)
        Text(
            if (st.badDays == 0) "No bad days this month" else "${st.badDays} bad day${if (st.badDays == 1) "" else "s"} this month",
            color = if (st.badDays > 0) Color(0xFFC62828) else Color(0xFF2E7D32),
        )
        CalendarHeatmap(month, st.days) { selectedDay = it }
        HeatLegend()

        selectedDay?.let { d ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(LocalDate.parse(d.date).let { "${it.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}, ${it.dayOfMonth}" },
                        fontWeight = FontWeight.SemiBold)
                    if (d.score == null) Text("No data")
                    else {
                        Text("Mostly ${d.dominant?.emoji ?: ""} ${d.dominant?.label ?: "-"}")
                        Text("Day score ${"%.2f".format(d.score)} (−2 rough … +2 great) · ${d.checkins} check-in(s)")
                        if (d.bad) Text("Bad day", color = Color(0xFFC62828))
                    }
                }
            }
        }
    }
}

@Composable
private fun Donut(st: MonthStats, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.2f
            val arcSize = Size(size.minDimension - stroke, size.minDimension - stroke)
            val topLeft = Offset(stroke / 2, stroke / 2)
            var start = -90f
            Mood.entries.forEach { m ->
                val mins = st.totalsMinutes[m] ?: 0
                if (mins == 0) return@forEach
                val sweep = 360f * mins / st.loggedMinutes
                drawArc(m.color, start, sweep - 0.8f, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(stroke))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(hours(st.loggedMinutes), fontWeight = FontWeight.Bold)
            Text("logged", fontSize = 11.sp, color = Color.Gray)
        }
    }
}

/** Month grid, Monday-first, one cell per day coloured by time-weighted mood score. */
@Composable
private fun CalendarHeatmap(month: YearMonth, days: List<DayStat>, onPick: (DayStat) -> Unit) {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val today = LocalDate.now()
    val cells: List<DayStat?> = List(offset) { null } + days
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(it, Modifier.weight(1f), fontSize = 11.sp, color = Color.Gray, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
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
                                Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp))
                                    .background(if (future) Color(0xFFF5F5F5) else heatColor(d.score))
                                    .then(if (d.bad) Modifier.border(2.dp, Color(0xFF7F0000), RoundedCornerShape(5.dp)) else Modifier)
                                    .then(if (!future) Modifier.clickableNoRipple { onPick(d) } else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(d.date.takeLast(2).trimStart('0'), fontSize = 11.sp,
                                    color = if ((d.score ?: 0.0) <= -1.25) Color.White else Color(0xFF424242))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatLegend() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Rough ", fontSize = 11.sp, color = Color.Gray)
        listOf(-2.0, -1.0, -0.5, 0.0, 0.5, 1.5).forEach {
            Box(Modifier.padding(1.dp).size(14.dp).clip(RoundedCornerShape(3.dp)).background(heatColor(it)))
        }
        Text(" Great", fontSize = 11.sp, color = Color.Gray)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFE0E0E0)))
        Text(" no data", fontSize = 11.sp, color = Color.Gray)
    }
}

private fun heatColor(score: Double?): Color = when {
    score == null -> Color(0xFFE0E0E0)
    score <= -1.25 -> Color(0xFFB71C1C)
    score <= -0.75 -> Color(0xFFE57373)
    score < -0.25 -> Color(0xFFFFCCBC)
    score < 0.25 -> Color(0xFFFFF9C4)
    score < 1.0 -> Color(0xFFA5D6A7)
    else -> Color(0xFF43A047)
}

private fun hours(mins: Int) = if (mins < 60) "${mins}m" else "%.1fh".format(mins / 60.0)
private fun pct(part: Int, total: Int) = if (total == 0) "0%" else "%.0f%%".format(100.0 * part / total)

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
        indication = null,
        onClick = onClick,
    ))
