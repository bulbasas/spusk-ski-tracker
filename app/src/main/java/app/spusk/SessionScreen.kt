package app.spusk

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.spusk.core.ProfilePoint
import app.spusk.core.RunStats
import app.spusk.core.Totals
import app.spusk.core.Track
import app.spusk.core.TrackFormat
import app.spusk.core.TrackPart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val dayViews = listOf("Спуски", "Таблица", "Карта", "График")

/** What the map and the charts draw, made from the track once. */
private class TrackData(val parts: List<TrackPart>, val profile: List<ProfilePoint>)

/** A finished recording, seen four ways: cards, a table, the map and the charts. GPX export. */
@Composable
fun SessionScreen(opened: Session, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { context.settings }
    val scope = rememberCoroutineScope()
    var s by remember(opened) { mutableStateOf(opened) }
    var view by remember { mutableIntStateOf(settings.int("dayView").coerceIn(dayViews.indices)) }
    var confirm by remember { mutableStateOf(false) }
    var track by remember { mutableStateOf<TrackData?>(null) }
    BackHandler(onBack = onBack)

    // again after a run is removed: the map colours only the runs
    LaunchedEffect(s) {
        val session = s
        track = withContext(Dispatchers.IO) {
            val samples = Sessions.read(session.file)
            TrackData(Track.parts(samples, session.runs), Track.profile(samples))
        }
    }

    /** The track stays as it is, only the summary changes, so a removed run can come back. */
    fun count(hidden: List<Long>) {
        scope.launch { withContext(Dispatchers.IO) { Sessions.summarize(s.file, hidden) }?.let { s = it } }
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.back, "Назад", tint = Color.White) }
            Spacer(Modifier.width(4.dp))
            Column {
                Text(Format.date(s.startedAt), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(Format.clock(s.startedAt) + " – " + Format.clock(s.endedAt), color = Gray, fontSize = 15.sp)
            }
        }
        Segments(dayViews, view) {
            view = it
            settings.setInt("dayView", it)
        }
        val data = track
        when (view) {
            0 -> Cards(s, ::count)
            1 -> {
                NumberTable(runsTable(s.runs))
                TableNote("Σ — всего за день, ⌀ — в среднем за спуск. Скорость в км/ч, без остановок.")
            }
            2 -> if (data != null) TrackMap(data.parts) else Loading()
            else -> if (data != null) ProfileCharts(data.profile, s.runs) else Loading()
        }
        if (s.rides > 0) TableNote("Поездка на машине или автобусе не считается спуском.")
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill(Blue, Modifier.weight(1f).height(56.dp), onClick = { scope.launch { share(context, s) } }) {
                Text("Отправить GPX", color = it, fontSize = 17.sp)
            }
            Pill(StopColor, Modifier.weight(1f).height(56.dp), onClick = { confirm = true }) {
                Text("Удалить", color = it, fontSize = 17.sp)
            }
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Удалить запись?") },
        text = { Text("Трек хранится только в этом телефоне. Вернуть его будет нельзя.") },
        confirmButton = { TextButton({ Sessions.delete(s); onBack() }) { Text("Удалить") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Отмена") } },
    )
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().height(440.dp), Alignment.Center) { CircularProgressIndicator(color = Blue) }
}

@Composable
private fun Cards(s: Session, count: (List<Long>) -> Unit) {
    val all = Totals(s.runs)
    Panel {
        Text(Format.runs(all.runs), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        StatRow(Icons.speed, SpeedColor, Format.speed(all.maxSpeed) + " км/ч", "максимальная")
        StatRow(Icons.down, VerticalColor, Format.int(all.vertical) + " м", "перепад всех спусков")
        StatRow(Icons.right, Blue, Format.km(all.distance) + " км", "длина всех спусков")
        StatRow(Icons.turns, TurnsColor, all.turns.toString(), "повороты")
        StatRow(Icons.clock, TimeColor, Format.time(all.movingMs), "на спусках")
        StatRow(Icons.clock, TimeColor, Format.time(s.liftMs), "на подъёмах")
    }
    s.runs.asReversed().forEach { run ->
        key(run.start) { RunPanel(run) { count(s.hidden + run.start) } }
    }
    if (s.hidden.isEmpty()) {
        TableNote("Лишний спуск можно убрать: нажмите на него и подержите.")
    } else {
        TextButton({ count(emptyList()) }) { Text("Вернуть убранные спуски: ${s.hidden.size}", fontSize = 16.sp) }
    }
}

/** A long press opens the menu that removes the run. */
@Composable
private fun RunPanel(r: RunStats, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Panel(modifier = Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { menu = true }) }) {
            Row {
                Text("Спуск ${r.number}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text(Format.clock(r.start), color = Gray, fontSize = 15.sp)
            }
            Text(
                "средняя ${Format.speed(r.avgSpeed)} · макс ${Format.speed(r.maxSpeed)} км/ч",
                color = SpeedColor, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            )
            val (d, unit) = Format.distance(r.distance)
            Text(
                "↓ ${Format.int(r.vertical)} м · $d $unit · ${Format.turns(r.turns)} · ${Format.time(r.movingMs)}",
                color = Gray, fontSize = 15.sp,
            )
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Не считать спуск") }, onClick = { menu = false; onRemove() })
        }
    }
}

private suspend fun share(context: Context, s: Session) {
    val gpx = withContext(Dispatchers.IO) {
        File(context.cacheDir, "gpx").apply { mkdirs() }.resolve("spusk_${s.name}.gpx").also { f ->
            f.bufferedWriter().use { out ->
                s.file.reader().use { TrackFormat.writeGpx(TrackFormat.read(it), "Спуск ${s.name}", out) }
            }
        }
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", gpx)
    val send = Intent(Intent.ACTION_SEND).setType("application/gpx+xml")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Отправить трек"))
}
