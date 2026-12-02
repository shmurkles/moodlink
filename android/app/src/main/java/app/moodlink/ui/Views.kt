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
import androidx.compose.ui.layout.Layout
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

/** The breakdown for a set of spans in the chosen view (used for the month, a week, or a tapped day). */
@Composable
internal fun Summary(mode: StatMode, spans: List<Span>, donutSize: Dp) {
    val slices = aggregate(spans, mode)
    if (slices.isEmpty()) {
        Text(if (mode == StatMode.BODY) "No body symptoms logged here." else "Nothing logged.", color = Color.Gray, fontSize = 14.sp)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Donut(slices, donutSize, center = hours(slices.sumOf { it.minutes }),
            centerSub = if (mode == StatMode.BODY) "with symptoms" else "logged")
        Spacer(Modifier.width(16.dp))
        SliceLegend(slices)
    }
}

/** A strip for [from, to), left to right in time, colored by the chosen view. Faint lines at [ticks] (0..1). */
@Composable
internal fun Timeline(spans: List<Span>, from: Instant, to: Instant, mode: StatMode, ticks: List<Float>, modifier: Modifier) {
    val len = Duration.between(from, to).toMillis().toFloat()
    Canvas(modifier.clip(RoundedCornerShape(6.dp))) {
        drawRect(EMPTY)
        spans.forEach { sp ->
            val ps = pieces(sp, mode)
            if (ps.isEmpty()) return@forEach
            val x0 = size.width * Duration.between(from, sp.start).toMillis() / len
            val x1 = size.width * Duration.between(from, sp.end).toMillis() / len
            // several sub-moods at once -> stacked stripes
            val h = size.height / ps.size
            ps.forEachIndexed { i, p ->
                drawRect(p.color, topLeft = Offset(x0, h * i), size = Size((x1 - x0).coerceAtLeast(1f), h))
            }
        }
        ticks.forEach { f ->
            drawRect(Color.White.copy(alpha = 0.6f), topLeft = Offset(size.width * f - 0.5f, 0f), size = Size(1f, size.height))
        }
    }
}

/** Labels under a [Timeline], each centered on its position (0..1) and kept inside the edges. */
@Composable
internal fun TimeAxis(labels: List<Pair<Float, String>>, modifier: Modifier) {
    Layout(content = { labels.forEach { (_, s) -> Text(s, fontSize = 10.sp, color = Color.Gray) } }, modifier = modifier) { ms, c ->
        val ps = ms.map { it.measure(c.copy(minWidth = 0)) }
        val h = ps.maxOfOrNull { it.height } ?: 0
        layout(c.maxWidth, h) {
            ps.forEachIndexed { i, p ->
                val x = (labels[i].first * c.maxWidth - p.width / 2f).toInt().coerceIn(0, (c.maxWidth - p.width).coerceAtLeast(0))
                p.place(x, 0)
            }
        }
    }
}
