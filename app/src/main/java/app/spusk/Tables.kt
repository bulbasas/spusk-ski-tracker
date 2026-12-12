package app.spusk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spusk.core.RunStats
import app.spusk.core.Season
import app.spusk.core.Totals

// The colours of the five rows of the recording screen, used for the same things everywhere.
val SpeedColor = Color(0xFF62E3E0)
val VerticalColor = Color(0xFF9BE870)
val TurnsColor = Color(0xFFFF9D5C)
val TimeColor = Color(0xFFFFE155)
val StopColor = Color(0xFFFF6B5C)
val PanelColor = Color(0xFF15181D)

/** The numbers of a table: a header, the rows, and the sums and averages under a line. */
class TableData(val header: List<String>, val rows: List<List<String>>, val summary: List<List<String>>)

/** A day: one row per run. */
fun runsTable(runs: List<RunStats>): TableData {
    val all = Totals(runs)
    val n = maxOf(runs.size, 1)
    return TableData(
        header = listOf("№", "старт", "ср.", "макс", "↓ м", "км", "пов.", "время"),
        rows = runs.map { run ->
            listOf(
                run.number.toString(), Format.clock(run.start), Format.speed(run.avgSpeed), Format.speed(run.maxSpeed),
                Format.int(run.vertical), Format.km(run.distance), run.turns.toString(), Format.time(run.movingMs),
            )
        },
        summary = listOf(
            listOf(
                "Σ", "", "", Format.speed(all.maxSpeed), Format.int(all.vertical), Format.km(all.distance),
                all.turns.toString(), Format.time(all.movingMs),
            ),
            listOf(
                "⌀", "", Format.speed(all.avgSpeed), Format.speed(runs.sumOf { it.maxSpeed } / n),
                Format.int(all.vertical / n), Format.km(all.distance / n), Format.int(all.turns.toDouble() / n),
                Format.time(all.movingMs / n),
            ),
        ),
    )
}

/** A season: one row per recording. */
fun seasonTable(season: Season): TableData {
    val days = season.recordings.map { it.start to Totals(it.runs) }
    val all = season.totals
    val n = maxOf(days.size, 1)
    return TableData(
        header = listOf("дата", "спуски", "↓ м", "км", "макс", "время"),
        rows = days.map { (start, totals) ->
            listOf(
                Format.numeric(start), totals.runs.toString(), Format.int(totals.vertical), Format.km(totals.distance),
                Format.speed(totals.maxSpeed), Format.time(totals.movingMs),
            )
        },
        summary = listOf(
            listOf(
                "Σ", all.runs.toString(), Format.int(all.vertical), Format.km(all.distance), Format.speed(all.maxSpeed),
                Format.time(all.movingMs),
            ),
            listOf(
                "⌀", Format.one(all.runs.toDouble() / n), Format.int(all.vertical / n), Format.km(all.distance / n),
                Format.speed(days.sumOf { it.second.maxSpeed } / n), Format.time(all.movingMs / n),
            ),
        ),
    )
}

/**
 * A plain table of numbers. All columns have the same width, so eight of them fit on the narrowest
 * phone; a cell that is too long gets smaller letters.
 */
@Composable
fun NumberTable(data: TableData) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(PanelColor)
            .padding(horizontal = 8.dp, vertical = 14.dp)
    ) {
        val column = maxWidth / data.header.size
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TableRow(data.header, column, Gray, FontWeight.Normal)
            TableLine()
            data.rows.forEach { TableRow(it, column, Color.White, FontWeight.Medium) }
            TableLine()
            data.summary.forEach { TableRow(it, column, VerticalColor, FontWeight.Medium) }
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, column: Dp, color: Color, weight: FontWeight) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { i, cell ->
            Box(Modifier.weight(1f), Alignment.CenterEnd) {
                // a sign is about 0.6 of the letter height wide
                val fit = (column - 3.dp) / (maxOf(cell.length, 1) * 0.6f)
                DpText(cell, minOf(14.dp, maxOf(fit, 8.dp)), if (i == 0) Gray else color, weight = weight)
            }
        }
    }
}

@Composable
private fun TableLine() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Gray.copy(alpha = 0.5f)))
}

/** What the signs of a table mean, and other small print. */
@Composable
fun TableNote(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 8.dp), color = Gray, fontSize = 13.sp, lineHeight = 18.sp)
}

/** One line of the totals: an icon, a value and what it is. */
@Composable
fun StatRow(icon: ImageVector, color: Color, text: String, label: String) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = color)
        Spacer(Modifier.width(12.dp))
        Text(text, color = color, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text("  $label", color = Gray, fontSize = 15.sp)
    }
}

/** One of several views, like the segmented picker of iOS. */
@Composable
fun Segments(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PanelColor).padding(3.dp)) {
        options.forEachIndexed { i, option ->
            val on = i == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                    .background(if (on) Blue.copy(alpha = 0.25f) else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 9.dp),
                Alignment.Center,
            ) {
                DpText(option, 15.dp, if (on) Blue else Color.White, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** A dot and what its colour means. */
@Composable
fun Mark(color: Color, text: String, size: Dp = 12.dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(color))
        Spacer(Modifier.width(4.dp))
        DpText(text, size, Gray, weight = FontWeight.Normal)
    }
}
