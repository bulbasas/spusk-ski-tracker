package app.spusk

import android.content.Context
import android.content.SharedPreferences
import app.spusk.core.Phase
import app.spusk.core.RunDetector
import app.spusk.core.RunStats
import app.spusk.core.TrackFormat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
}

/** A finished recording. The track is in [file], the runs are cached next to it as JSON. */
class Session(val file: File, val startedAt: Long, val endedAt: Long, val liftMs: Long, val runs: List<RunStats>) {
    val name get() = file.nameWithoutExtension
}

object Sessions {
    private fun dir(context: Context) = File(context.filesDir, "tracks").apply { mkdirs() }

    fun newFile(context: Context): File {
        val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        return File(dir(context), "$name.csv").apply { writeText(TrackFormat.HEADER + "\n") }
    }

    fun list(context: Context): List<Session> {
        val active = context.settings.active
        return dir(context).listFiles { f -> f.extension == "csv" && f.path != active }.orEmpty()
            .sortedByDescending { it.name }
            .mapNotNull(::load)
    }

    /** Computes the runs from the track and stores them. Null when the track has no GPS fixes. */
    fun summarize(file: File): Session? {
        val detector = RunDetector()
        var first = 0L
        var last = 0L
        file.reader().use { r ->
            TrackFormat.read(r).forEach {
                if (first == 0L) first = it.t
                last = it.t
                detector.add(it)
            }
        }
        if (first == 0L) return null
        detector.finish()
        return Session(file, first, last, detector.liftMs, detector.runs.toList()).also(::store)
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
        summaryFile(s.file).writeText(
            JSONObject().put("start", s.startedAt).put("end", s.endedAt).put("liftMs", s.liftMs)
                .put("runs", runs).toString()
        )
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
