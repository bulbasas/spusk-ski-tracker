package app.spusk

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

class Value(val text: String, val unit: String, val label: String)

/** One coloured row. The user picks which of [values] is the main one; the others open under it. */
class Metric(val id: String, val title: String, val color: Color, val icon: ImageVector, val values: List<Value>)

private const val NONE = "—"

private fun distance(m: Double?, label: String): Value {
    if (m == null) return Value(NONE, "м", label)
    val (text, unit) = Format.distance(m)
    return Value(text, unit, label)
}

fun metrics(s: TrackState, now: Long): List<Metric> {
    val run = s.shown
    val all = s.allRuns
    val fresh = now - s.lastFixAt < 5000

    return listOf(
        Metric(
            "speed", "Скорость", Color(0xFF62E3E0), Icons.speed,
            listOf(
                Value(run?.let { Format.speed(it.avgSpeed) } ?: NONE, "км/ч", "средняя"),
                Value(run?.let { Format.speed(it.maxSpeed) } ?: NONE, "км/ч", "максимальная"),
                Value(if (fresh) Format.speed(s.speed) else NONE, "км/ч", "сейчас"),
                Value(all.maxOfOrNull { it.maxSpeed }?.let(Format::speed) ?: NONE, "км/ч", "макс. за день"),
            ),
        ),
        Metric(
            "vertical", "Перепад", Color(0xFF9BE870), Icons.down,
            listOf(
                Value(run?.let { Format.int(it.vertical) } ?: NONE, "м", "спуск"),
                Value(Format.int(all.sumOf { it.vertical }), "м", "за день"),
                Value(s.altitude?.let(Format::int) ?: NONE, "м", "высота сейчас"),
            ),
        ),
        Metric(
            "distance", "Дистанция", Color(0xFF5EB1FF), Icons.right,
            listOf(
                distance(run?.distance, "спуск"),
                distance(all.sumOf { it.distance }, "за день"),
            ),
        ),
        Metric(
            "turns", "Повороты", Color(0xFFFF9D5C), Icons.turns,
            listOf(
                Value(run?.turns?.toString() ?: NONE, "", "спуск"),
                Value(run?.let { Format.one(it.turnsPerMinute) } ?: NONE, "", "в минуту"),
                Value(all.sumOf { it.turns }.toString(), "", "за день"),
            ),
        ),
        Metric(
            "time", "Время", Color(0xFFFFE155), Icons.clock,
            listOf(
                Value(run?.let { Format.time(it.movingMs) } ?: NONE, "", "спуск"),
                Value(Format.time(all.sumOf { it.movingMs }), "", "на спусках за день"),
                Value(Format.time(s.liftMs), "", "на подъёмах"),
                Value(Format.time(now - s.startedAt), "", "вся запись"),
            ),
        ),
    )
}

/** Line icons on a 24x24 grid. */
object Icons {
    val down = icon("M12 4V20M5 13L12 20L19 13")
    val up = icon("M12 20V4M5 11L12 4L19 11")
    val right = icon("M4 12H20M13 5L20 12L13 19")
    val back = icon("M20 12H4M11 5L4 12L11 19")
    val speed = icon("M4.5 18A9 9 0 1 1 19.5 18M12 14L16.5 8.5")
    val turns = icon("M8 3C20 6 20 10 12 12C4 14 4 18 16 21")
    val clock = icon("M12 3A9 9 0 1 1 12 21A9 9 0 1 1 12 3M12 7.5V12L15 14")
    val pause = icon("M8 5V19M16 5V19")
    val flag = icon("M6 21V4M6 5H18L15.5 9L18 13H6")
    val chevron = icon("M9 5L16 12L9 19")
    val voiceOn = icon("M4 9.5V14.5H7.5L12 18.5V5.5L7.5 9.5ZM15.5 9A4 4 0 0 1 15.5 15M18 6.5A8 8 0 0 1 18 17.5")
    val voiceOff = icon("M4 9.5V14.5H7.5L12 18.5V5.5L7.5 9.5ZM16 9.5L21 14.5M21 9.5L16 14.5")

    private fun icon(path: String) = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(path),
        stroke = SolidColor(Color.White),
        strokeLineWidth = 2.4f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}
