package app.spusk

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spusk.core.Phase

val Gray = Color(0xFF9A9EA6)

/** Sizes are in dp, not sp: the whole screen must fit at any system font size. */
@Composable
fun DpText(
    text: String,
    size: Dp,
    color: Color,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.SemiBold,
) {
    val sp = with(LocalDensity.current) { size.toSp() }
    Text(
        text, modifier, color, maxLines = 1, softWrap = false,
        style = TextStyle(fontSize = sp, lineHeight = sp * 1.15f, fontWeight = weight, fontFeatureSettings = "tnum"),
    )
}

/**
 * The watch-like screen: coloured rows, one of them is open. Tap a row or swipe up and down to open
 * another one, tap a small value to make it the main one.
 */
@Composable
fun RecordScreen(state: TrackState, now: Long) {
    val context = LocalContext.current
    val settings = remember { context.settings }
    val metrics = metrics(state, now)
    var selected by remember { mutableIntStateOf(settings.int("selected").coerceIn(metrics.indices)) }
    val primary = remember {
        mutableStateMapOf<String, Int>().apply { metrics.forEach { put(it.id, settings.int(it.id)) } }
    }
    var voice by remember { mutableStateOf(settings.voice) }
    var confirm by remember { mutableStateOf(false) }

    fun select(i: Int) {
        selected = i.coerceIn(metrics.indices)
        settings.setInt("selected", selected)
    }
    val step by rememberUpdatedState { d: Int -> select(selected + d) }
    val open = metrics[selected]
    val tint by animateColorAsState(open.color, label = "tint")

    BackHandler { confirm = true }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .background(
                Brush.radialGradient(
                    listOf(lerp(Color.Black, tint, 0.30f), Color.Black),
                    center = Offset.Zero, radius = 1900f,
                )
            )
            .pointerInput(Unit) {
                var dragged = 0f
                detectVerticalDragGestures(onDragStart = { dragged = 0f }) { _, dy ->
                    dragged += dy
                    if (dragged > 56.dp.toPx()) { step(1); dragged = 0f }
                    if (dragged < -56.dp.toPx()) { step(-1); dragged = 0f }
                }
            }
            .safeDrawingPadding()
    ) {
        val k = (maxHeight / 760.dp).coerceIn(0.6f, 1.15f)
        Icon(
            open.icon, null, Modifier.offset((-50 * k).dp, (-20 * k).dp).size((250 * k).dp),
            tint = Color.White.copy(alpha = 0.07f),
        )
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = (10 * k).dp)) {
            Row(verticalAlignment = Alignment.Top) {
                PhaseBadge(state.phase, (62 * k).dp)
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    DpText(Format.clock(now), (36 * k).dp, Color.White, weight = FontWeight.Medium)
                    DpText(open.title, (24 * k).dp, open.color, weight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.weight(1f))
            DpText(
                if (now - state.lastFixAt > 10_000) "Ищу GPS…" else runTitle(state),
                (21 * k).dp, Gray, weight = FontWeight.Medium,
            )
            Spacer(Modifier.height((8 * k).dp))
            metrics.forEachIndexed { i, m ->
                MetricRow(
                    m, i == selected, primary.getValue(m.id).coerceIn(m.values.indices), k,
                    onOpen = { select(i) },
                    onPrimary = { v -> primary[m.id] = v; settings.setInt(m.id, v) },
                )
            }
            Spacer(Modifier.height((18 * k).dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill(
                    Color(0xFF62E3E0), Modifier.width((84 * k).dp).height((60 * k).dp),
                    onClick = { voice = !voice; settings.voice = voice },
                ) { c ->
                    Icon(
                        if (voice) Icons.voiceOn else Icons.voiceOff,
                        if (voice) "Голос включён" else "Голос выключен",
                        Modifier.size((28 * k).dp), tint = if (voice) c else Gray,
                    )
                }
                Pill(
                    Color(0xFFFF6B5C), Modifier.weight(1f).height((60 * k).dp),
                    onClick = { confirm = true },
                ) { c -> DpText("Закончить", (22 * k).dp, c) }
            }
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Закончить запись?") },
        confirmButton = {
            TextButton({ confirm = false; TrackingService.stop(context) }) { Text("Закончить") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("Продолжить") } },
    )
}

@Composable
private fun PhaseBadge(phase: Phase, size: Dp) {
    val (icon, color, text) = when (phase) {
        Phase.RUN -> Triple(Icons.down, Color(0xFF9BE870), "Спуск")
        Phase.LIFT -> Triple(Icons.up, Color(0xFF5EB1FF), "Подъём")
        Phase.IDLE -> Triple(Icons.pause, Gray, "Ожидание")
    }
    Box(Modifier.size(size).background(color.copy(alpha = 0.22f), CircleShape), Alignment.Center) {
        Icon(icon, text, Modifier.size(size * 0.55f), tint = color)
    }
}

@Composable
private fun MetricRow(m: Metric, open: Boolean, primary: Int, k: Float, onOpen: () -> Unit, onPrimary: (Int) -> Unit) {
    val main = m.values[primary]
    val iconBox = (40 * k).dp
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onOpen)
            .padding(vertical = (if (open) 4 * k else 6 * k).dp)
    ) {
        Row {
            Box(Modifier.width(iconBox).align(Alignment.CenterVertically)) {
                Icon(m.icon, m.title, Modifier.size((if (open) 34 * k else 28 * k).dp), tint = m.color)
            }
            Spacer(Modifier.width(14.dp))
            if (open) {
                DpText(main.text, (68 * k).dp, m.color)
                Spacer(Modifier.width((10 * k).dp))
                // the unit and the label share one column, or "максимальная" does not fit in the row
                Column(Modifier.align(Alignment.CenterVertically)) {
                    if (main.unit.isNotEmpty()) DpText(main.unit, (26 * k).dp, m.color)
                    DpText(main.label, (18 * k).dp, Gray, weight = FontWeight.Normal)
                }
            } else {
                DpText(main.text, (35 * k).dp, m.color, Modifier.alignByBaseline())
                if (main.unit.isNotEmpty()) DpText(" " + main.unit, (22 * k).dp, m.color, Modifier.alignByBaseline())
                DpText("  " + main.label, (18 * k).dp, Gray, Modifier.alignByBaseline(), FontWeight.Normal)
            }
        }
        if (open) Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(iconBox).fillMaxHeight().padding(vertical = 6.dp)) {
                Box(
                    Modifier.padding(start = (15 * k).dp).width(3.dp).fillMaxHeight()
                        .background(m.color.copy(alpha = 0.45f), RoundedCornerShape(2.dp))
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                m.values.forEachIndexed { i, v ->
                    if (i != primary) Row(
                        Modifier.fillMaxWidth().clickable { onPrimary(i) }.padding(vertical = (5 * k).dp)
                    ) {
                        DpText(v.text, (27 * k).dp, Color.White, Modifier.alignByBaseline())
                        if (v.unit.isNotEmpty()) {
                            DpText(" " + v.unit, (18 * k).dp, Color.White, Modifier.alignByBaseline())
                        }
                        DpText("  " + v.label, (19 * k).dp, Gray, Modifier.alignByBaseline(), FontWeight.Normal)
                    }
                }
            }
        }
    }
}

@Composable
fun Pill(color: Color, modifier: Modifier, onClick: () -> Unit, content: @Composable (Color) -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.20f)).clickable(onClick = onClick),
        Alignment.Center,
    ) { content(color) }
}
