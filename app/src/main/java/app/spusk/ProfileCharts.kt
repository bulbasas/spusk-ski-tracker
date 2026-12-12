package app.spusk

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spusk.core.ProfilePoint
import app.spusk.core.RunStats
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Altitude and speed over the day. The runs are the green bands. */
@Composable
fun ProfileCharts(points: List<ProfilePoint>, runs: List<RunStats>) {
    Panel {
        Text("Высота, м", color = Gray, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        Chart(points, runs, VerticalColor) { it.altitude }
        Spacer(Modifier.height(16.dp))
        Text("Скорость, км/ч", color = Gray, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        Chart(points, runs, SpeedColor) { it.speed * 3.6 }
        Spacer(Modifier.height(8.dp))
        Text("Зелёные полосы — спуски.", color = Gray, fontSize = 13.sp)
    }
}

/** One line over the time. The numbers are at the right and the clock is under the chart. */
@Composable
private fun Chart(points: List<ProfilePoint>, runs: List<RunStats>, color: Color, value: (ProfilePoint) -> Double) {
    val measurer = rememberTextMeasurer()
    val label = TextStyle(color = Gray, fontSize = with(LocalDensity.current) { 11.dp.toSp() })
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        if (points.size < 2) return@Canvas
        val values = points.map(value)
        val low = values.min()
        val high = maxOf(values.max(), low + 1)
        val margin = (high - low) * 0.05
        val bottom = low - margin
        val top = high + margin
        val from = points.first().t
        val to = maxOf(points.last().t, from + 1)
        val w = size.width - 36.dp.toPx()  // the numbers are at the right
        val h = size.height - 18.dp.toPx() // the clock is below
        fun x(t: Long) = ((t - from).toDouble() / (to - from) * w).toFloat()
        fun y(v: Double) = ((top - v) / (top - bottom) * h).toFloat()

        for (run in runs) {
            val a = x(run.start.coerceIn(from, to))
            val b = x(run.end.coerceIn(from, to))
            if (b > a) drawRect(VerticalColor.copy(alpha = 0.2f), Offset(a, 0f), Size(b - a, h))
        }

        val grid = Gray.copy(alpha = 0.25f)
        val step = niceStep((top - bottom) / 3)
        var v = ceil(bottom / step) * step
        while (v <= top) {
            val py = y(v)
            drawLine(grid, Offset(0f, py), Offset(w, py), 1.dp.toPx())
            val text = measurer.measure(Format.int(v), label)
            drawText(text, topLeft = Offset(w + 6.dp.toPx(), (py - text.size.height / 2f).coerceIn(0f, h - text.size.height)))
            v += step
        }

        // the clock of the phone: a line at every round time
        val stepMs = timeStep(to - from)
        val offset = TimeZone.getDefault().getOffset(from)
        var t = ceil((from + offset).toDouble() / stepMs).toLong() * stepMs - offset
        var free = 0f // where the next label may begin
        while (t <= to) {
            val px = x(t)
            drawLine(grid, Offset(px, 0f), Offset(px, h), 1.dp.toPx())
            val text = measurer.measure(Format.clock(t), label)
            val left = (px - text.size.width / 2f).coerceIn(0f, maxOf(0f, w - text.size.width))
            if (left >= free) {
                drawText(text, topLeft = Offset(left, h + 3.dp.toPx()))
                free = left + text.size.width + 6.dp.toPx()
            }
            t += stepMs
        }

        val path = Path()
        points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.t), y(values[i])) else path.lineTo(x(p.t), y(values[i])) }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** 1, 2 or 5 times a power of ten, not below [raw] and not below 1. */
private fun niceStep(raw: Double): Double {
    val power = 10.0.pow(floor(log10(maxOf(raw, 1.0))))
    val f = maxOf(raw, 1.0) / power
    return power * if (f <= 1) 1 else if (f <= 2) 2 else if (f <= 5) 5 else 10
}

/** A round step of time, ms, that gives at most five lines. */
private fun timeStep(duration: Long): Long {
    val minutes = listOf(1, 2, 5, 10, 15, 30, 60, 120, 180, 240, 360)
    return (minutes.firstOrNull { duration / (it * 60_000L) <= 5 } ?: 720) * 60_000L
}
