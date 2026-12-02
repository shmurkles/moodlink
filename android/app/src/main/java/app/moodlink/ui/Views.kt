package app.moodlink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import java.time.Duration
import java.time.Instant

internal val EMPTY = Color(0xFFE6E6E6)
internal val FUTURE = Color(0xFFF5F5F5)

internal fun hours(mins: Double) = if (mins < 59.5) "${mins.toInt().coerceAtLeast(if (mins > 0) 1 else 0)}m" else "%.1fh".format(mins / 60.0)
internal fun pct(part: Double, total: Double) = if (total <= 0) "0%" else "%.0f%%".format(100.0 * part / total)

@Composable
internal fun Donut(slices: List<Slice>, size: Dp, center: String? = null, centerSub: String = "logged") {
    val total = slices.sumOf { it.minutes }.coerceAtLeast(0.001)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = this.size.minDimension * 0.22f
            val arc = Size(this.size.minDimension - stroke, this.size.minDimension - stroke)
            val tl = Offset(stroke / 2, stroke / 2)
            if (slices.isEmpty()) {
                drawArc(EMPTY, 0f, 360f, useCenter = false, topLeft = tl, size = arc, style = Stroke(stroke))
                return@Canvas
            }
            var start = -90f
            slices.forEach { s ->
                val sweep = (360.0 * s.minutes / total).toFloat()
                drawArc(s.color, start, sweep, useCenter = false, topLeft = tl, size = arc, style = Stroke(stroke))
                start += sweep
            }
        }
        if (center != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(center, fontWeight = FontWeight.Bold)
                Text(centerSub, fontSize = 11.sp, color = Color.Gray)
            }
        }
    }
}

@Composable
internal fun SliceLegend(slices: List<Slice>) {
    val total = slices.sumOf { it.minutes }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        slices.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(s.color))
                Spacer(Modifier.width(8.dp))
                Text("${s.label}  ${pct(s.minutes, total)} · ${hours(s.minutes)}", fontSize = 14.sp)
            }
        }
    }
}

/** Body view: one bar per symptom, split by the mood she was in while it was on. */
@Composable
internal fun SymptomBars(spans: List<Span>) {
    val rows = symptomBreakdown(spans)
    if (rows.isEmpty()) {
        Text("No body symptoms logged here.", color = Color.Gray, fontSize = 14.sp)
        return
    }
    val max = rows.maxOf { (_, s) -> s.sumOf { it.minutes } }.coerceAtLeast(0.001)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (tag, slices) ->
            val total = slices.sumOf { it.minutes }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tag.label, Modifier.width(96.dp), fontSize = 14.sp)
                Box(Modifier.weight(1f).height(16.dp)) {
                    Row(Modifier.fillMaxHeight().fillMaxWidth((total / max).toFloat()).clip(RoundedCornerShape(4.dp))) {
                        slices.forEach { s ->
                            Box(Modifier.fillMaxHeight().weight(s.minutes.toFloat().coerceAtLeast(0.01f)).background(s.color))
                        }
                    }
                }
                Text(hours(total), Modifier.width(52.dp), fontSize = 12.sp, color = Color.Gray, textAlign = TextAlign.End)
            }
        }
        Text("Bar colors = mood at the time", fontSize = 11.sp, color = Color.Gray)
    }
}

/** The breakdown for a set of spans in the chosen view (used for the month, and for a tapped day). */
@Composable
internal fun Summary(mode: StatMode, spans: List<Span>, donutSize: Dp) {
    if (mode == StatMode.BODY) {
        SymptomBars(spans)
        return
    }
    val slices = aggregate(spans, mode)
    if (slices.isEmpty()) {
        Text("Nothing logged.", color = Color.Gray, fontSize = 14.sp)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Donut(slices, donutSize, center = hours(totalMinutes(spans)))
        Spacer(Modifier.width(16.dp))
        SliceLegend(slices)
    }
}

/** A 24-hour strip for [dayStart, dayEnd), colored by the chosen view. Faint lines at 6am / noon / 6pm. */
@Composable
internal fun Timeline(spans: List<Span>, dayStart: Instant, dayEnd: Instant, mode: StatMode, modifier: Modifier) {
    val len = Duration.between(dayStart, dayEnd).toMillis().toFloat()
    Canvas(modifier.clip(RoundedCornerShape(6.dp))) {
        drawRect(EMPTY)
        spans.forEach { sp ->
            val ps = pieces(sp, mode)
            if (ps.isEmpty()) return@forEach
            val x0 = size.width * Duration.between(dayStart, sp.start).toMillis() / len
            val x1 = size.width * Duration.between(dayStart, sp.end).toMillis() / len
            // several sub-moods at once -> stacked stripes
            val h = size.height / ps.size
            ps.forEachIndexed { i, p ->
                drawRect(p.color, topLeft = Offset(x0, h * i), size = Size((x1 - x0).coerceAtLeast(1f), h))
            }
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
