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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.moodlink.Api
import app.moodlink.BODY_TAGS
import app.moodlink.DayStat
import app.moodlink.Entry
import app.moodlink.Mood
import app.moodlink.MonthStats
import app.moodlink.moodOfTag
import app.moodlink.tagLabel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * Month view (tracker and observers), no scores:
 *  - Moods / Details toggle: time in each color mood, or time in each detail tag
 *  - one small donut per week (Mon–Sun)
 *  - calendar where each day is split into color bands by time spent; tap a day for its check-ins
 *  - most-used details
 */
@Composable
fun StatsScreen(api: Api, trackerId: String, onBack: () -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var stats by remember { mutableStateOf<MonthStats?>(null) }
    var error by remember { mutableStateOf("") }
    var showDetails by remember { mutableStateOf(false) }
    var selectedDay by remember { mutableStateOf<LocalDate?>(null) }
    var dayEntries by remember { mutableStateOf<List<Entry>?>(null) }

    LaunchedEffect(month) {
        stats = null; error = ""; selectedDay = null
        try { stats = api.stats(trackerId, month) } catch (e: Exception) { error = e.message ?: "Failed to load" }
    }
    LaunchedEffect(selectedDay) {
        dayEntries = null
        val d = selectedDay ?: return@LaunchedEffect
        dayEntries = runCatching {
            api.entries(trackerId, d.atStartOfDay(zone).toInstant(), d.plusDays(1).atStartOfDay(zone).toInstant())
        }.getOrNull()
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

        // ---- Month summary: Moods / Details -------------------------------------------
        if (st.loggedMinutes == 0) {
            Text("No moods logged this month.")
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !showDetails, onClick = { showDetails = false }, label = { Text("Moods") })
                FilterChip(selected = showDetails, onClick = { showDetails = true }, label = { Text("Details") })
            }
            if (!showDetails) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Donut(st.totalsMinutes, 150.dp, center = hours(st.loggedMinutes))
                    Spacer(Modifier.width(16.dp))
                    MoodLegendList(st.totalsMinutes)
                }
            } else {
                TagTimeBars(st.tagMinutes, st.loggedMinutes)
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
        Calendar(month, st.days, selectedDay) { selectedDay = LocalDate.parse(it.date) }
        Legend()

        selectedDay?.let { d ->
            val list = dayEntries
            if (list == null) CircularProgressIndicator() else DayEntries(d, list, zone)
        }

        // ---- Tags -------------------------------------------------------------------
        if (st.tagCounts.isNotEmpty()) {
            HorizontalDivider()
            Text("Most used details", fontWeight = FontWeight.SemiBold)
            TagCloud(st.tagCounts)
        }
    }
}

// ---------------------------------------------------------------------------------------

/** Time spent with each detail tag, as bars colored by the tag's mood (body tags grey). */
@Composable
private fun TagTimeBars(tagMinutes: Map<String, Int>, loggedMinutes: Int) {
    if (tagMinutes.isEmpty()) {
        Text("No details added this month. Tap a tag under your mood to add one.", color = Color.Gray, fontSize = 14.sp)
        return
    }
    val max = tagMinutes.values.max().coerceAtLeast(1)
    val bodyKeys = BODY_TAGS.map { it.key }.toSet()
    val (body, feelings) = tagMinutes.entries.sortedByDescending { it.value }.partition { it.key in bodyKeys }

    @Composable
    fun bar(key: String, mins: Int) {
        val c = moodOfTag(key)?.color ?: Color(0xFF78909C)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tagLabel(key), Modifier.width(120.dp), fontSize = 14.sp)
            Box(Modifier.weight(1f).height(14.dp)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(mins.toFloat() / max).clip(RoundedCornerShape(4.dp)).background(c))
            }
            Text("${hours(mins)} · ${pct(mins, loggedMinutes)}", Modifier.width(92.dp), fontSize = 12.sp,
                color = Color.Gray, textAlign = TextAlign.End)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        feelings.forEach { (k, v) -> bar(k, v) }
        if (body.isNotEmpty()) {
            Text("Body", fontSize = 13.sp, color = Color.Gray, modifier = Modifier.padding(top = 6.dp))
            body.forEach { (k, v) -> bar(k, v) }
        }
        Text("% = share of logged time that detail was on", fontSize = 11.sp, color = Color.Gray)
    }
}

/** Monday-first month grid. Each day is split top-to-bottom into bands sized by time in each mood. */
@Composable
private fun Calendar(month: YearMonth, days: List<DayStat>, selected: LocalDate?, onPick: (DayStat) -> Unit) {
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
                            val date = LocalDate.parse(d.date)
                            val future = date.isAfter(today)
                            val isSel = date == selected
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
                                    date.dayOfMonth.toString(),
                                    Modifier.align(Alignment.TopStart).padding(3.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (isSel) Color(0xFF1F1F1F) else Color.White.copy(alpha = 0.75f))
                                        .padding(horizontal = 3.dp),
                                    fontSize = 10.sp, color = if (isSel) Color.White else Color(0xFF424242),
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
