package app.spusk.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.pager.VerticalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import app.spusk.core.Phase
import app.spusk.core.WatchState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// The colours of the phone app.
val Cyan = Color(0xFF62E3E0)   // speed
val Green = Color(0xFF9BE870)  // a run
val Blue = Color(0xFF5EB1FF)   // a lift
val Orange = Color(0xFFFF9D5C) // turns
val Red = Color(0xFFFF6B5C)    // stop
val Dim = Color(0xFF9A9EA6)

private const val LOST_MS = 5000L  // the phone is silent for longer: «нет связи»
private const val GRACE_MS = 3000L // after the screen comes on the phone gets time to answer
private const val NONE = "—"

@Composable
fun App(
    ambient: Boolean, ambientTick: Long, awakeAt: Long, message: String?, firstPage: Int,
    onStart: () -> Unit, onStop: () -> Unit,
) {
    val own by Live.own.collectAsStateWithLifecycle()
    val heard by Live.phone.collectAsStateWithLifecycle()
    val last by Live.last.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Every second with the screen on; in the dim mode the system says when a minute has passed.
    LaunchedEffect(ambient, ambientTick) {
        now = System.currentTimeMillis()
        while (!ambient) {
            delay(1000 - now % 1000)
            now = System.currentTimeMillis()
        }
    }
    val phone = heard?.takeIf { it.state.recording && now - it.at < Live.FORGET_MS }
    val state = own ?: phone?.state
    val silent = if (own != null || phone == null) 0 else now - phone.at
    val lost = silent > LOST_MS && now - awakeAt > GRACE_MS
    MaterialTheme {
        if (ambient) AmbientPage(state, last, now)
        else Pages(state, own != null, lost, silent, last, now, message, firstPage, onStart, onStop)
    }
}

/** Turned with the crown, the bezel or a swipe: the speed now, the last run, its turns. */
@Composable
private fun Pages(
    state: WatchState?, own: Boolean, lost: Boolean, silent: Long, last: LastRun?, now: Long, message: String?,
    firstPage: Int, onStart: () -> Unit, onStop: () -> Unit,
) {
    val count = if (own) 4 else 3
    val pager = rememberPagerState(initialPage = firstPage.coerceIn(0, count - 1), pageCount = { count })
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                0 -> if (state == null) IdlePage(message, onStart) else SpeedPage(state, own, lost, silent, now)
                1 -> RunPage(last, now)
                2 -> TurnsPage(last, now)
                else -> StopPage(onStop)
            }
        }
        val current = pager.currentPage
        Canvas(Modifier.fillMaxSize()) {
            val d = min(size.width, size.height)
            for (i in 0 until count) drawCircle(
                color = if (i == current) Color.White else Dim.copy(alpha = 0.45f),
                radius = d * 0.013f,
                center = Offset(center.x + d * 0.455f, center.y + (i - (count - 1) / 2f) * d * 0.05f),
            )
        }
    }
}

@Composable
private fun SpeedPage(state: WatchState, own: Boolean, lost: Boolean, silent: Long, now: Long) {
    val title = Live.title(state)
    val speed = state.speed?.let(Format::speed) ?: NONE
    val caption = when {
        lost -> "нет связи · ${Format.ago(silent)}"
        state.speed == null -> "Ищу GPS…"
        own -> "км/ч · часы"
        else -> "км/ч"
    }
    Face("$title. $speed $caption") {
        clock(now)
        line(title, y = -0.295f, size = 0.085f, color = phaseColor(state), weight = FontWeight.SemiBold)
        number(speed, y = 0f, height = 0.36f, color = if (lost || state.speed == null) Dim else Cyan)
        line(caption, y = 0.30f, size = 0.075f, color = if (lost) Orange else Dim)
    }
}

/** The run that is going on, otherwise the last one. It stays here after the recording. */
@Composable
private fun RunPage(run: LastRun?, now: Long) {
    val title = run?.let { "Спуск ${it.run}" } ?: "Спуски"
    val description = run?.let {
        "$title. Макс. ${Format.speed(it.max)}, средняя ${Format.speed(it.avg)}, за день ${Format.speed(it.dayMax)} км/ч"
    } ?: "Спусков ещё не было"
    Face(description) {
        clock(now)
        line(title, y = -0.295f, size = 0.085f, color = if (run?.going == true) Green else Color.White, weight = FontWeight.SemiBold)
        if (run == null) {
            line("Спусков ещё не было", y = 0f, size = 0.075f, color = Dim)
        } else {
            // the labels stand over the small tenths, so the numbers get the whole height
            number(Format.speed(run.max), y = -0.09f, height = 0.22f, color = Cyan, label = "макс.", labelRoom = "средняя")
            number(Format.speed(run.avg), y = 0.17f, height = 0.22f, color = Cyan, label = "средняя")
            line("за день ${Format.speed(run.dayMax)} км/ч", y = 0.375f, size = 0.06f, color = Dim)
        }
    }
}

@Composable
private fun TurnsPage(run: LastRun?, now: Long) {
    val title = run?.let { "Спуск ${it.run}" } ?: "Спуски"
    Face(run?.let { "$title. ${it.turns} ${Format.turns(it.turns)}" } ?: "Спусков ещё не было") {
        clock(now)
        line(title, y = -0.295f, size = 0.085f, color = if (run?.going == true) Green else Color.White, weight = FontWeight.SemiBold)
        if (run == null) {
            line("Спусков ещё не было", y = 0f, size = 0.075f, color = Dim)
        } else {
            number(run.turns.toString(), y = 0f, height = 0.36f, color = Orange)
            line(Format.turns(run.turns), y = 0.30f, size = 0.075f, color = Dim)
        }
    }
}

/**
 * With the wrist down: black, thin outlines, the time. The speed is not shown here, because in this mode
 * the watch hears and measures rarely. A finished run does not change, so its numbers stay.
 */
@Composable
private fun AmbientPage(state: WatchState?, run: LastRun?, now: Long) {
    val status = state?.let(Live::title) ?: run?.let { "Спуск ${it.run}" } ?: "Спуск"
    val max = run?.takeIf { !it.going }?.let { Format.speed(it.max) } ?: NONE
    val avg = run?.takeIf { !it.going }?.let { Format.speed(it.avg) } ?: NONE
    Face("$status. Макс. $max, средняя $avg", glow = false) {
        line(time(now), y = -0.345f, size = 0.12f, color = Color.White, weight = FontWeight.Normal)
        if (run != null) {
            number(max, y = -0.09f, height = 0.22f, color = Color.White, label = "макс.", labelRoom = "средняя", outline = true)
            number(avg, y = 0.17f, height = 0.22f, color = Color.White, label = "средняя", outline = true)
        }
        line(status, y = if (run != null) 0.375f else 0.05f, size = if (run != null) 0.06f else 0.085f, color = Dim)
    }
}

@Composable
private fun IdlePage(message: String?, onStart: () -> Unit) = Round { d ->
    Text(
        message ?: "Начните запись на телефоне",
        color = if (message == null) Color.White else Orange,
        fontSize = (d.value * 0.08f).sp, lineHeight = (d.value * 0.098f).sp,
        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(d * 0.06f))
    Pill("Запись на часах", Cyan, d, onStart)
}

@Composable
private fun StopPage(onStop: () -> Unit) = Round { d ->
    Text(
        "Часы пишут трек сами",
        color = Dim, fontSize = (d.value * 0.07f).sp, lineHeight = (d.value * 0.085f).sp, textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(d * 0.06f))
    Pill("Остановить", Red, d, onStop)
}

/** A column in the middle of a round screen; [content] gets the diameter. */
@Composable
private fun Round(content: @Composable (Dp) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val d = if (maxWidth < maxHeight) maxWidth else maxHeight
    Column(
        Modifier.fillMaxSize().padding(horizontal = d * 0.11f),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) { content(d) }
}

@Composable
private fun Pill(text: String, color: Color, d: Dp, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(50)).background(color).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = d * 0.07f, vertical = d * 0.06f),
    contentAlignment = Alignment.Center,
) {
    Text(text, color = Color.Black, fontSize = (d.value * 0.068f).sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
}

private fun phaseColor(s: WatchState) = when {
    s.going -> Green
    s.phase == Phase.LIFT -> Blue
    else -> Dim
}

private fun time(now: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(now))

/** A page drawn by hand, so every number is as large as the round screen allows and nothing is cut by its edge. */
@Composable
private fun Face(description: String, glow: Boolean = true, draw: Painter.() -> Unit) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
        if (glow) drawRect(
            Brush.radialGradient(listOf(Cyan.copy(alpha = 0.26f), Color.Transparent), center = Offset.Zero, radius = size.minDimension * 1.05f)
        )
        Painter(this, measurer).draw()
    }
}

/** Places text on a round screen. All sizes are parts of the diameter, `y` is counted from the centre down. */
private class Painter(private val scope: DrawScope, private val measurer: TextMeasurer) {
    private val d = min(scope.size.width, scope.size.height)
    private val cx = scope.size.width / 2
    private val cy = scope.size.height / 2

    /** How wide the screen is between two heights, with a margin. */
    private fun chord(y1: Float, y2: Float): Float {
        val y = min(max(abs(y1), abs(y2)), 0.5f)
        return 2 * sqrt(0.25f - y * y) * d - 2 * MARGIN * d
    }

    /** [px]: the font size in pixels, so the font scale of the system does not push the text over the edge. */
    private fun measure(text: String, px: Float, weight: FontWeight): TextLayoutResult = measurer.measure(
        text,
        TextStyle(fontSize = with(scope) { px.toSp() }, fontWeight = weight, fontFeatureSettings = "tnum"),
        softWrap = false, maxLines = 1,
    )

    fun clock(now: Long) = line(time(now), y = -0.415f, size = 0.058f, color = Dim)

    /** One line centred at [y]; it shrinks if the circle is narrower there. */
    fun line(text: String, y: Float, size: Float, color: Color, weight: FontWeight = FontWeight.Medium) {
        var layout = measure(text, size * d, weight)
        val room = chord(y - size * 0.6f, y + size * 0.6f)
        if (layout.size.width > room) layout = measure(text, size * d * room / layout.size.width, weight)
        scope.drawText(layout, color, Offset(cx - layout.size.width / 2f, cy + y * d - layout.size.height / 2f))
    }

    /**
     * A number with digits [height] high, centred at [y]: 47 with ,3 at half the size. [label] stands
     * over the small tenths, [labelRoom] is the label that the width is counted for. It shrinks if the circle
     * is narrower there.
     */
    fun number(
        text: String, y: Float, height: Float, color: Color, label: String? = null, labelRoom: String? = label,
        outline: Boolean = false,
    ) {
        if (text == NONE) { // no number yet: a short dash, not a bar as wide as the digits
            val w = height * d * 0.45f
            val h = d * 0.022f
            scope.drawRect(Dim, Offset(cx - w / 2, cy + y * d - h / 2), androidx.compose.ui.geometry.Size(w, h))
            return
        }
        val comma = text.indexOf(',').let { if (it < 0) text.length else it }
        val whole = text.substring(0, comma)
        val part = text.substring(comma)
        val weight = if (outline) FontWeight.Medium else FontWeight.SemiBold
        val labelSize = 0.062f * d
        val labelLayout = label?.let { measure(it, labelSize, FontWeight.Medium) }
        // two numbers one under the other keep one left edge if both leave room for the longer label
        val labelWidth = labelRoom?.let { measure(it, labelSize, FontWeight.Medium).size.width } ?: 0
        val room = chord(y - height / 2, y + height / 2)
        var size = height * d / DIGIT
        var wholeLayout = measure(whole, size, weight)
        var partLayout = measure(part, size / 2, weight)
        fun tail() = max(partLayout.size.width.toFloat(), if (labelLayout != null) labelWidth + GAP * size else 0f)
        repeat(2) {
            val width = wholeLayout.size.width + tail()
            if (width > room) {
                size *= room / width
                wholeLayout = measure(whole, size, weight)
                partLayout = measure(part, size / 2, weight)
            }
        }
        val left = cx - (wholeLayout.size.width + tail()) / 2
        val digit = size * DIGIT
        val baseline = cy + y * d + digit / 2
        val style = if (outline) Stroke(width = d * 0.006f) else null
        scope.drawText(wholeLayout, color, Offset(left, baseline - wholeLayout.firstBaseline), drawStyle = style)
        scope.drawText(
            partLayout, color, Offset(left + wholeLayout.size.width, baseline - partLayout.firstBaseline), drawStyle = style,
        )
        if (labelLayout != null) scope.drawText(
            labelLayout, Dim,
            Offset(left + wholeLayout.size.width + GAP * size, baseline - digit - (labelLayout.firstBaseline - labelSize * DIGIT)),
        )
    }

    private companion object {
        const val DIGIT = 0.72f   // digits are this part of the font size high
        const val MARGIN = 0.045f // free space at the edge of the circle
        const val GAP = 0.06f     // between the number and its label, a part of the font size
    }
}
