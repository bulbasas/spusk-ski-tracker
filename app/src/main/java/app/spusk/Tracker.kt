package app.spusk

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import app.spusk.core.Day
import app.spusk.core.DayStats
import app.spusk.core.Phase
import app.spusk.core.RunStats
import app.spusk.core.Sample
import app.spusk.core.TrackFormat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** What the recording screen shows. Written by [TrackingService], read by the UI. */
data class TrackState(
    val startedAt: Long,
    val phase: Phase = Phase.IDLE,
    val speed: Double = 0.0,
    val altitude: Double? = null,
    val lastFixAt: Long = 0,
    val current: RunStats? = null,
    val runs: List<RunStats> = emptyList(),
    val liftMs: Long = 0,
) {
    /** The run on the screen: the one going on now, otherwise the last one. */
    val shown get() = current ?: runs.lastOrNull()
    val allRuns get() = runs + listOfNotNull(current)
}

object Tracker {
    /** Null when nothing is being recorded. */
    val state = MutableStateFlow<TrackState?>(null)

    /** The recording that has just been finished, to open it once. */
    val finished = MutableStateFlow<Session?>(null)

    /** How many tracks the watch has handed over since the app started: the history is read again. */
    val imported = MutableStateFlow(0)
}

/** A finished recording. The track is in [file], the runs are cached next to it as JSON. */
class Session(
    val file: File,
    val startedAt: Long,
    val endedAt: Long,
    val liftMs: Long,
    val runs: List<RunStats>,
    val hidden: List<Long> = emptyList(), // start times of the runs that the user removed
    val rides: Int = 0,                   // rides in a car or a bus that were left out
) {
    val name get() = file.nameWithoutExtension
    val stats get() = DayStats(startedAt, runs)
}

object Sessions {
    /** Of the way the runs are counted: an older summary is counted again. 2: rides are left out. */
    private const val VERSION = 2

    private fun dir(context: Context) = File(context.filesDir, "tracks").apply { mkdirs() }

    /** Tracks are named by the time they began. */
    private fun stamp() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)

    fun newFile(context: Context): File =
        File(dir(context), stamp().format(Date()) + ".csv").apply { writeText(TrackFormat.HEADER + "\n") }

    fun read(file: File): List<Sample> =
        if (file.exists()) file.reader().use { TrackFormat.read(it).toList() } else emptyList()

    /** The finished tracks, the newest first. */
    fun files(context: Context): List<File> {
        val active = context.settings.active
        return dir(context).listFiles { f -> f.extension == "csv" && f.path != active }.orEmpty()
            .sortedByDescending { it.name }
    }

    fun list(context: Context): List<Session> = files(context).mapNotNull(::load)

    /** Counts the runs from the track and stores them. Null when the track has no GPS fixes. */
    fun summarize(file: File, hidden: List<Long> = emptyList()): Session? {
        val day = Day.of(read(file), hidden.toSet()) ?: return null
        return Session(file, day.start, day.end, day.liftMs, day.runs, hidden, day.rides).also(::store)
    }

    /** Adds tracks of this app and GPX files of other apps to the history. Returns how many were new. */
    fun add(context: Context, files: List<Uri>): Int {
        val stamp = stamp()
        val starts = files(context).mapNotNull { runCatching { stamp.parse(it.nameWithoutExtension)?.time }.getOrNull() }
            .toMutableList()
        var added = 0
        for (uri in files) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.reader().readText() }
            }.getOrNull() ?: continue
            // GPX has no file type of its own in Android, so the text itself tells what it is.
            val samples = if ("<trkpt" in text) TrackFormat.fromGpx(text) else TrackFormat.read(text.reader()).toList()
            val start = samples.firstOrNull()?.t ?: continue
            // The file is named a little before the first fix, so the same day is one that began within ten minutes.
            if (starts.any { abs(it - start) < 600_000 }) continue
            val lines = listOf(TrackFormat.HEADER) + samples.map(TrackFormat::line)
            val written = runCatching {
                File(dir(context), stamp.format(Date(start)) + ".csv").writeText(lines.joinToString("\n") + "\n")
            }
            if (written.isFailure) continue
            starts += start
            added++
        }
        return added
    }

    fun delete(session: Session) {
        session.file.delete()
        summaryFile(session.file).delete()
    }

    private fun summaryFile(track: File) = File(track.path.removeSuffix(".csv") + ".json")

    private fun load(file: File): Session? {
        val summary = summaryFile(file)
        if (!summary.exists()) return summarize(file)
        return runCatching {
            val o = JSONObject(summary.readText())
            val hidden = o.optJSONArray("hidden")?.let { a -> (0 until a.length()).map(a::getLong) }.orEmpty()
            if (o.optInt("version") != VERSION) return summarize(file, hidden)
            val runs = o.getJSONArray("runs")
            Session(
                file, o.getLong("start"), o.getLong("end"), o.getLong("liftMs"),
                (0 until runs.length()).map { i ->
                    val r = runs.getJSONObject(i)
                    RunStats(
                        number = i + 1,
                        start = r.getLong("start"),
                        end = r.getLong("end"),
                        distance = r.getDouble("distance"),
                        movingMs = r.getLong("movingMs"),
                        maxSpeed = r.getDouble("maxSpeed"),
                        vertical = r.getDouble("vertical"),
                        turns = r.getInt("turns"),
                    )
                },
                hidden, o.optInt("rides"),
            )
        }.getOrElse { summarize(file) }
    }

    private fun store(s: Session) {
        val runs = JSONArray()
        for (r in s.runs) runs.put(
            JSONObject().put("start", r.start).put("end", r.end).put("distance", r.distance)
                .put("movingMs", r.movingMs).put("maxSpeed", r.maxSpeed).put("vertical", r.vertical)
                .put("turns", r.turns)
        )
        runCatching {
            summaryFile(s.file).writeText(
                JSONObject().put("version", VERSION).put("start", s.startedAt).put("end", s.endedAt)
                    .put("liftMs", s.liftMs).put("runs", runs).put("hidden", JSONArray(s.hidden)).put("rides", s.rides)
                    .toString()
            )
        }
    }
}

class Settings(private val prefs: SharedPreferences) {
    var voice by Flag("voice")
    var voiceTurns by Flag("voiceTurns")

    /** Path of the track being recorded; survives a killed process, so the recording can go on. */
    var active: String?
        get() = prefs.getString("active", null)
        set(v) = prefs.edit().putString("active", v).apply()

    fun int(key: String) = prefs.getInt(key, 0)
    fun setInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()

    private class Flag(val key: String) {
        operator fun getValue(s: Settings, p: Any?) = s.prefs.getBoolean(key, false)
        operator fun setValue(s: Settings, p: Any?, v: Boolean) = s.prefs.edit().putBoolean(key, v).apply()
    }
}

val Context.settings get() = Settings(getSharedPreferences("settings", Context.MODE_PRIVATE))
