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
import app.moodlink.Entry
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * Month view for the tracker and observers. No scores.
 * Moods / Details / Body switch every chart on the page:
 *  - a timeline + summary for the month (by day), a tapped week (by day) or a tapped day (by hour)
 *  - one small donut per week (Mon–Sun); tap one to look at that week
 *  - calendar: each day drawn 12am (top) to midnight (bottom) in time order; tap a day to look at it
 */
@Composable
fun StatsScreen(api: Api, trackerId: String, onBack: () -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var entries by remember { mutableStateOf<List<Entry>?>(null) }
    var title by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(StatMode.MOODS) }
    // null = whole month; tapping a calendar day switches the one chart at the top to that day
    var selectedDay by remember { mutableStateOf<LocalDate?>(null) }
    // a tapped week (first, last day); only one of day / week is set at a time
    var selectedWeek by remember { mutableStateOf<Pair<LocalDate, LocalDate>?>(null) }

    LaunchedEffect(month) {
        entries = null; error = ""
        selectedDay = null; selectedWeek = null
        try {
            entries = api.entries(trackerId, month.atDay(1).atStartOfDay(zone).toInstant(),
                month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
            if (title.isEmpty()) title = runCatching { api.trackerName(trackerId) }.getOrDefault("")
        } catch (e: Exception) { error = e.message ?: "Failed to load" }
    }

    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { month = month.minusMonths(1) }) { Text("◀") }
            Text("${month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${month.year}", fontSize = 18.sp)
            TextButton(enabled = month < YearMonth.now(), onClick = { month = month.plusMonths(1) }) { Text("▶") }
        }
        if (title.isNotEmpty()) Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatMode.entries.forEach { m -> FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) }) }
        }

        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        val list = entries ?: run { if (error.isEmpty()) CircularProgressIndicator(); return@Column }

        val now = Instant.now()
        val monthStart = month.atDay(1).atStartOfDay(zone).toInstant()
        val monthEnd = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
        val monthSpans = remember(list, month) { spans(list, monthStart, monthEnd, now) }

        // ---- The one chart: the month, a tapped week, or a tapped day -----------------
        val loc = Locale.getDefault()
        val day = selectedDay
        val week = selectedWeek
        val first: LocalDate; val last: LocalDate; val heading: String
        when {
            day != null -> { first = day; last = day
                heading = "${day.dayOfWeek.getDisplayName(TextStyle.FULL, loc)}, ${day.month.getDisplayName(TextStyle.SHORT, loc)} ${day.dayOfMonth}" }
            week != null -> { first = week.first; last = week.second
                heading = "${first.month.getDisplayName(TextStyle.SHORT, loc)} ${first.dayOfMonth}–${last.dayOfMonth}" }
            else -> { first = month.atDay(1); last = month.atEndOfMonth()
                heading = "${month.month.getDisplayName(TextStyle.FULL, loc)} overall" }
        }
        val from = first.atStartOfDay(zone).toInstant()
        val to = last.plusDays(1).atStartOfDay(zone).toInstant()
        val nDays = (last.toEpochDay() - first.toEpochDay() + 1).toInt()
        val periodSpans = monthSpans.clip(from, to)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(heading, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            if (day != null || week != null) TextButton(onClick = { selectedDay = null; selectedWeek = null }) {
                Text("Back to ${month.month.getDisplayName(TextStyle.FULL, loc)}")
            }
        }
        // by hour for a day, by day for a week or the month
        val ticks: List<Float>; val labels: List<Pair<Float, String>>
        if (nDays == 1) {
            ticks = listOf(0.25f, 0.5f, 0.75f)
            labels = listOf(0f to "12a", 0.25f to "6a", 0.5f to "12p", 0.75f to "6p", 1f to "12a")
        } else if (week != null) {
            ticks = (1 until nDays).map { it / nDays.toFloat() }
            labels = (0 until nDays).map { (it + 0.5f) / nDays to first.plusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, loc) }
        } else {
            ticks = (1 until nDays).filter { first.plusDays(it.toLong()).dayOfWeek == DayOfWeek.MONDAY }.map { it / nDays.toFloat() }
            labels = (0 until nDays).filter { it % 7 == 0 || it == nDays - 1 }.map { (it + 0.5f) / nDays to "${it + 1}" }
        }
        Timeline(periodSpans, from, to, mode, ticks, Modifier.fillMaxWidth().height(22.dp))
        TimeAxis(labels, Modifier.fillMaxWidth())
        Summary(mode, periodSpans, 150.dp)

        // ---- Weeks ------------------------------------------------------------------
        HorizontalDivider()
        Text("Week by week", fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            weeksOf(month).forEach { (label, wFrom, wTo) ->
                val ws = monthSpans.clip(wFrom.atStartOfDay(zone).toInstant(), wTo.plusDays(1).atStartOfDay(zone).toInstant())
                val slices = aggregate(ws, mode)
                val isSel = week?.first == wFrom
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        selectedDay = null
                        selectedWeek = if (isSel) null else wFrom to wTo
                    }.padding(2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (slices.isEmpty()) Box(Modifier.size(48.dp).clip(CircleShape).background(EMPTY))
                    else Donut(slices, 48.dp)
                    Text(label, fontSize = 10.sp,
                        color = if (isSel) Color(0xFF1F1F1F) else Color.Gray,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }

        // ---- Calendar ---------------------------------------------------------------
        HorizontalDivider()
        Text("Day by day", fontWeight = FontWeight.SemiBold)
        Calendar(month, zone, monthSpans, mode, selectedDay) { selectedWeek = null; selectedDay = if (selectedDay == it) null else it }

    }
}

/** Monday-first month grid; each day runs 12am (top) to midnight (bottom), colored in time order by the chosen view. */
@Composable
private fun Calendar(month: YearMonth, zone: ZoneId, monthSpans: List<Span>, mode: StatMode, selected: LocalDate?, onPick: (LocalDate) -> Unit) {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val today = LocalDate.now()
    val days = (1..month.lengthOfMonth()).map { month.atDay(it) }
    val cells: List<LocalDate?> = List(offset) { null } + days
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
                            val future = d.isAfter(today)
                            val isSel = d == selected
                            val ds = monthSpans.clip(d.atStartOfDay(zone).toInstant(), d.plusDays(1).atStartOfDay(zone).toInstant())
                            val dayStart = d.atStartOfDay(zone).toInstant()
                            val dayLen = (d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - dayStart.toEpochMilli()).toFloat()
                            Box(
                                Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
                                    .background(if (future) FUTURE else EMPTY)
                                    .then(if (!future) Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null, onClick = { onPick(d) },
                                    ) else Modifier),
                            ) {
                                if (ds.isNotEmpty()) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        // a vertical clock: 12am at the top, midnight at the bottom, in the order it happened.
                                        // Several sub-moods / symptoms at once sit side by side.
                                        ds.forEach { sp ->
                                            val ps = pieces(sp, mode)
                                            if (ps.isEmpty()) return@forEach
                                            val y0 = size.height * (sp.start.toEpochMilli() - dayStart.toEpochMilli()) / dayLen
                                            val y1 = size.height * (sp.end.toEpochMilli() - dayStart.toEpochMilli()) / dayLen
                                            val w = size.width / ps.size
                                            ps.forEachIndexed { i, p ->
                                                drawRect(p.color, topLeft = Offset(w * i, y0), size = Size(w, (y1 - y0).coerceAtLeast(1f)))
                                            }
                                        }
                                    }
                                }
                                Text(
                                    d.dayOfMonth.toString(),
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

/** Mon–Sun weeks touching this month, clipped to the month: (label, first day, last day). */
private fun weeksOf(month: YearMonth): List<Triple<String, LocalDate, LocalDate>> {
    var start = month.atDay(1).with(DayOfWeek.MONDAY)
    val out = mutableListOf<Triple<String, LocalDate, LocalDate>>()
    while (!start.isAfter(month.atEndOfMonth())) {
        val inMonth = (0L..6L).map { start.plusDays(it) }.filter { YearMonth.from(it) == month }
        out += Triple("${inMonth.first().dayOfMonth}–${inMonth.last().dayOfMonth}", inMonth.first(), inMonth.last())
        start = start.plusWeeks(1)
    }
    return out
}
