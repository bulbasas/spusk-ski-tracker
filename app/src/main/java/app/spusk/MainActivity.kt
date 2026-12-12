package app.spusk

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.spusk.core.RunStats
import app.spusk.core.Season
import app.spusk.core.runPhrase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.provider.Settings as SystemSettings

val Blue = Color(0xFF5EB1FF)
private val Yellow = TimeColor

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) // light icons: the app is always dark
        enableEdgeToEdge(bars, bars)
        setContent {
            MaterialTheme(darkColorScheme(primary = Blue, surface = Color.Black, background = Color.Black)) { App() }
        }
    }

    override fun onStart() {
        super.onStart()
        // The system killed the recording: go on with the same track.
        if (settings.active != null && Tracker.state.value == null && hasGpsPermission()) TrackingService.start(this)
    }

    private fun hasGpsPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
}

@Composable
private fun App() {
    val state by Tracker.state.collectAsStateWithLifecycle()
    val finished by Tracker.finished.collectAsStateWithLifecycle()
    var session by remember { mutableStateOf<Session?>(null) }
    var season by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000 - now % 1000)
        }
    }
    LaunchedEffect(finished) {
        finished?.let {
            session = it
            Tracker.finished.value = null
        }
    }
    val recording = state
    val opened = session
    when {
        recording != null -> RecordScreen(recording, maxOf(now, recording.lastFixAt))
        opened != null -> SessionScreen(opened) { session = null }
        season -> SeasonScreen { season = false }
        else -> StartScreen(onOpen = { session = it }, onSeason = { season = true })
    }
}

@SuppressLint("BatteryLife") // not a Play Store app; without this some phones stop the recording
@Composable
private fun StartScreen(onOpen: (Session) -> Unit, onSeason: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { context.settings }
    var voice by remember { mutableStateOf(settings.voice) }
    var voiceTurns by remember { mutableStateOf(settings.voiceTurns) }
    var sessions by remember { mutableStateOf(emptyList<Session>()) }
    var message by remember { mutableStateOf<Pair<String, Intent>?>(null) }
    var unrestricted by remember { mutableStateOf(true) }
    var imported by remember { mutableStateOf<Int?>(null) }
    val appUri = remember { Uri.parse("package:" + context.packageName) }

    val fromWatch by Tracker.imported.collectAsStateWithLifecycle()
    LaunchedEffect(fromWatch) { sessions = withContext(Dispatchers.IO) { Sessions.list(context) } }
    LifecycleResumeEffect(Unit) {
        unrestricted = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }

    // The system window to pick files. GPX has no type of its own in Android, so any file may be picked.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.isNotEmpty()) scope.launch {
            val (added, all) = withContext(Dispatchers.IO) { Sessions.add(context, picked) to Sessions.list(context) }
            sessions = all
            imported = added
        }
    }

    fun start() {
        val gpsOn = context.getSystemService(LocationManager::class.java)
            .isProviderEnabled(LocationManager.GPS_PROVIDER)
        if (gpsOn) TrackingService.start(context)
        else message = "Включите геолокацию: без GPS скорость не измерить." to
            Intent(SystemSettings.ACTION_LOCATION_SOURCE_SETTINGS)
    }

    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) start()
        else message = "Нужен доступ к точной геолокации. Разрешите его в настройках приложения." to
            Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri)
    }

    LazyColumn(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Спуск", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(20.dp))
                Pill(Blue, Modifier.fillMaxWidth().height(96.dp), onClick = {
                    permissions.launch(
                        listOfNotNull(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
                        ).toTypedArray()
                    )
                }) { Text("Начать запись", color = it, fontSize = 28.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        item {
            Panel {
                Check("Говорить скорость после спуска", "Средняя и максимальная, когда начался подъём", voice) {
                    voice = it
                    settings.voice = it
                }
                if (voice) {
                    Spacer(Modifier.height(12.dp))
                    Check("И число поворотов", null, voiceTurns) {
                        voiceTurns = it
                        settings.voiceTurns = it
                    }
                    VoiceTest(voiceTurns)
                }
            }
        }
        if (!unrestricted) item {
            Panel(onClick = {
                context.startActivity(Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, appUri))
            }) {
                Text("Не останавливать запись в кармане", color = Yellow, fontSize = 17.sp)
                Text("Нажмите и разрешите работу без ограничений батареи", color = Gray, fontSize = 14.sp)
            }
        }
        item { MissingSensors() }
        Season.all(sessions.map { it.stats }).firstOrNull()?.let { season ->
            item {
                Panel(onClick = onSeason) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Сезон ${season.name}", color = Blue, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.chevron, null, Modifier.size(18.dp), tint = Gray)
                    }
                    Text(
                        Format.days(season.days) + " · " + Format.int(season.totals.vertical) + " м · макс " +
                            Format.speed(season.totals.maxSpeed) + " км/ч",
                        color = Gray, fontSize = 15.sp,
                    )
                }
            }
        }
        items(sessions, key = { it.name }) { s ->
            Panel(onClick = { onOpen(s) }) {
                Text(Format.date(s.startedAt), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(
                    Format.runs(s.runs.size) + " · " + Format.int(s.runs.sumOf { it.vertical }) + " м · макс " +
                        Format.speed(s.runs.maxOfOrNull { it.maxSpeed } ?: 0.0) + " км/ч",
                    color = Gray, fontSize = 15.sp,
                )
            }
        }
        // There is no cloud, so the history moves to another phone by hand.
        item {
            Panel {
                Text(
                    "Треки хранятся только в этом телефоне. Сохраните их перед сменой телефона. " +
                        "Импорт принимает их обратно, а ещё GPX из других приложений.",
                    color = Gray, fontSize = 15.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val color = if (sessions.isEmpty()) Gray else Blue
                    Pill(color, Modifier.weight(1f).height(48.dp), onClick = { shareAll(context, sessions) }) {
                        Text("Сохранить все", color = it, fontSize = 17.sp)
                    }
                    Pill(Blue, Modifier.weight(1f).height(48.dp), onClick = { picker.launch(arrayOf("*/*")) }) {
                        Text("Импорт", color = it, fontSize = 17.sp)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }

    imported?.let { n ->
        AlertDialog(
            onDismissRequest = { imported = null },
            title = { Text(if (n > 0) "Добавлено записей: $n" else "Новых записей нет") },
            text = {
                Text(
                    if (n > 0) "Спуски посчитаны заново по треку."
                    else "В файлах нет трека со временем, или эти дни уже есть в истории."
                )
            },
            confirmButton = { TextButton({ imported = null }) { Text("Хорошо") } },
        )
    }

    message?.let { (text, intent) ->
        AlertDialog(
            onDismissRequest = { message = null },
            text = { Text(text) },
            confirmButton = {
                TextButton({ message = null; context.startActivity(intent) }) { Text("Открыть настройки") }
            },
            dismissButton = { TextButton({ message = null }) { Text("Отмена") } },
        )
    }
}

/** Gives all the tracks to another app: the files, the cloud of the user, a messenger. */
private fun shareAll(context: Context, sessions: List<Session>) {
    if (sessions.isEmpty()) return
    val files = ArrayList(sessions.map { FileProvider.getUriForFile(context, context.packageName + ".files", it.file) })
    val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("text/csv")
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, files)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Сохранить треки"))
}

/** A rounded card. */
@Composable
fun Panel(onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val base = modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(PanelColor)
    Column((if (onClick != null) base.clickable(onClick = onClick) else base).padding(16.dp), content = content)
}

@Composable
private fun Check(title: String, note: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Color.White, fontSize = 17.sp)
            if (note != null) Text(note, color = Gray, fontSize = 14.sp)
        }
        Switch(on, onChange)
    }
}

@Composable
private fun VoiceTest(withTurns: Boolean) {
    val context: Context = LocalContext.current
    val announcer = remember { Announcer(context) }
    DisposableEffect(Unit) { onDispose { announcer.close() } }
    val status by announcer.status.collectAsStateWithLifecycle()
    if (status == Announcer.Status.NO_VOICE) {
        Text(
            "В телефоне нет русского голоса. Нажмите, чтобы скачать его в настройках синтеза речи.",
            Modifier.fillMaxWidth().clickable {
                runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            }.padding(top = 12.dp),
            color = Yellow, fontSize = 15.sp,
        )
    } else {
        val sample = RunStats(3, 0, 0, 1280.0, 120_000, 17.0, 240.0, 42)
        TextButton({ announcer.say(runPhrase(sample, withTurns)) }) { Text("Проверить голос", fontSize = 16.sp) }
    }
}

@Composable
private fun MissingSensors() {
    val context = LocalContext.current
    val text = remember {
        val sensors = context.getSystemService(SensorManager::class.java)
        listOfNotNull(
            if (sensors.getDefaultSensor(Sensor.TYPE_PRESSURE) != null) null
            else "Нет барометра: высота по GPS, конец спуска определяется позже.",
            if (sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null) null
            else "Нет гироскопа: повороты по GPS, короткие не считаются.",
        ).joinToString("\n")
    }
    if (text.isNotEmpty()) Text(text, Modifier.padding(horizontal = 16.dp), color = Gray, fontSize = 14.sp)
}
