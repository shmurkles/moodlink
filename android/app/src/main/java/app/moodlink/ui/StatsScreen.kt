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
 *  - summary for the month
 *  - one small donut per week (Mon–Sun)
 *  - calendar: each day split into color bands by time; tap a day for its own breakdown below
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

    LaunchedEffect(month) {
        entries = null; error = ""
        selectedDay = null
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

        // ---- The one chart: the month, or the tapped day ------------------------------
        val day = selectedDay
        if (day == null) {
            Text("${month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} overall", fontWeight = FontWeight.SemiBold)
            Summary(mode, monthSpans, 150.dp)
        } else {
            val ds = day.atStartOfDay(zone).toInstant()
            val de = day.plusDays(1).atStartOfDay(zone).toInstant()
            val daySpans = monthSpans.clip(ds, de)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}, " +
                    "${day.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${day.dayOfMonth}",
                    Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { selectedDay = null }) { Text("Show month") }
            }
            Timeline(daySpans, ds, de, mode, Modifier.fillMaxWidth().height(22.dp))
            HourAxis(Modifier.fillMaxWidth())
            Summary(mode, daySpans, 150.dp)
        }

        // ---- Weeks ------------------------------------------------------------------
        HorizontalDivider()
        Text("Week by week", fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            weeksOf(month).forEach { (label, from, to) ->
                val ws = monthSpans.clip(from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant())
                // Body view: which moods went with symptoms that week
                val slices = aggregate(ws, if (mode == StatMode.BODY) StatMode.BODY else mode)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (slices.isEmpty()) Box(Modifier.size(48.dp).clip(CircleShape).background(EMPTY))
                    else Donut(slices, 48.dp)
                    Text(label, fontSize = 10.sp, color = Color.Gray)
                }
            }
        }

        // ---- Calendar ---------------------------------------------------------------
        HorizontalDivider()
        Text("Day by day", fontWeight = FontWeight.SemiBold)
        Calendar(month, zone, monthSpans, mode, selectedDay) { selectedDay = if (selectedDay == it) null else it }

    }
}

/** Monday-first month grid; each day is split top-to-bottom into bands for the chosen view. */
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
                            val logged = totalMinutes(ds)
                            val slices = aggregate(ds, mode)
                            Box(
                                Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
                                    .background(if (future) FUTURE else EMPTY)
                                    .then(if (!future) Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null, onClick = { onPick(d) },
                                    ) else Modifier),
                            ) {
                                if (slices.isNotEmpty() && logged > 0) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        var y = 0f
                                        // Moods/Details fill the logged part of the day; Body fills only the symptomatic share.
                                        slices.forEach { s ->
                                            val h = (size.height * s.minutes / logged).toFloat()
                                            drawRect(s.color, topLeft = Offset(0f, y), size = Size(size.width, h))
                                            y += h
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
