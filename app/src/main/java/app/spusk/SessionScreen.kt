package app.spusk

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.spusk.core.RunStats
import app.spusk.core.TrackFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A finished recording: totals, the list of runs, GPX export. */
@Composable
fun SessionScreen(s: Session, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    LazyColumn(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.back, "Назад", tint = Color.White) }
                Spacer(Modifier.width(4.dp))
                Column {
                    Text(Format.date(s.startedAt), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(Format.clock(s.startedAt) + " – " + Format.clock(s.endedAt), color = Gray, fontSize = 15.sp)
                }
            }
        }
        item { Totals(s) }
        items(s.runs.asReversed(), key = { it.number }) { RunPanel(it) }
        item {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill(Blue, Modifier.weight(1f).height(56.dp), onClick = { scope.launch { share(context, s) } }) {
                    Text("Отправить GPX", color = it, fontSize = 17.sp)
                }
                Pill(Color(0xFFFF6B5C), Modifier.weight(1f).height(56.dp), onClick = { confirm = true }) {
                    Text("Удалить", color = it, fontSize = 17.sp)
                }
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
private fun Totals(s: Session) {
    val (km, kmUnit) = Format.distance(s.runs.sumOf { it.distance })
    val rows = listOf(
        Triple("speed", Format.speed(s.runs.maxOfOrNull { it.maxSpeed } ?: 0.0) + " км/ч", "максимальная"),
        Triple("vertical", Format.int(s.runs.sumOf { it.vertical }) + " м", "перепад всех спусков"),
        Triple("distance", "$km $kmUnit", "длина всех спусков"),
        Triple("turns", s.runs.sumOf { it.turns }.toString(), "повороты"),
        Triple("time", Format.time(s.runs.sumOf { it.movingMs }), "на спусках"),
        Triple("time", Format.time(s.liftMs), "на подъёмах"),
    )
    val style = remember { metrics(TrackState(0), 0).associateBy { it.id } }
    Panel {
        Text(Format.runs(s.runs.size), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        rows.forEach { (id, text, label) ->
            val m = style.getValue(id)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(m.icon, null, Modifier.size(22.dp), tint = m.color)
                Spacer(Modifier.width(12.dp))
                Text(text, color = m.color, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text("  $label", color = Gray, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun RunPanel(r: RunStats) = Panel {
    Row {
        Text("Спуск ${r.number}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        Text(Format.clock(r.start), color = Gray, fontSize = 15.sp)
    }
    Text(
        "средняя ${Format.speed(r.avgSpeed)} · макс ${Format.speed(r.maxSpeed)} км/ч",
        color = Color(0xFF62E3E0), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
    )
    val (d, unit) = Format.distance(r.distance)
    Text(
        "↓ ${Format.int(r.vertical)} м · $d $unit · ${Format.turns(r.turns)} · ${Format.time(r.movingMs)}",
        color = Gray, fontSize = 15.sp,
    )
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
