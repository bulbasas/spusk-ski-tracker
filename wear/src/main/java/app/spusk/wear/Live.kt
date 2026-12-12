package app.spusk.wear

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import app.spusk.core.Phase
import app.spusk.core.WatchPaths
import app.spusk.core.WatchState
import app.spusk.core.plural
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/** The run on the second and third pages, on the tile and in the complication. It outlives the recording. */
data class LastRun(
    val run: Int,
    val going: Boolean,
    val avg: Double,    // m/s
    val max: Double,    // m/s
    val turns: Int,
    val dayMax: Double, // m/s
)

/** What the phone has told last and when the watch heard it, by the clock of the watch. */
data class Heard(val state: WatchState, val at: Long)

/**
 * What the watch shows. Either the phone records and tells ([phone]), or the watch records alone ([own]).
 * Written by [PhoneListener] and [RecordService], read by the pages.
 */
object Live {
    private const val TAG = "Live"

    val phone = MutableStateFlow<Heard?>(null)

    /** Null when the watch itself does not record. */
    val own = MutableStateFlow<WatchState?>(null)

    val last = MutableStateFlow<LastRun?>(null)

    /** The phone is taken for silent after this, and the watch offers to record alone. */
    const val FORGET_MS = 5 * 60_000L

    private const val SILENT_MS = 10 * 60_000L // the next thing heard after this is a new recording
    private var heardAt = 0L
    private var savedAt = 0L
    private var noted: List<Any>? = null
    private var notedAt = 0L

    fun load(context: Context) {
        if (last.value == null) last.value = Store(context).last
    }

    /** A state from the phone. [live]: a message that has just come; otherwise a data item that may be old. */
    @Synchronized
    fun take(context: Context, bytes: ByteArray, live: Boolean) {
        val new = WatchState.decode(bytes) ?: return
        val old = phone.value
        if (old != null && new.at <= old.state.at) return
        val now = System.currentTimeMillis()
        val at = if (live) now else new.at
        phone.value = Heard(new, at)
        if (own.value != null) return // the watch records itself and shows its own numbers
        remember(context, new)

        val store = Store(context)
        if (!new.recording) {
            store.phoneRecording = false
            Notes.cancel(context, Notes.PHONE)
            noted = null
        } else if (now - at < 60_000) {
            if (!store.phoneRecording || now - maxOf(heardAt, store.heardAt) > SILENT_MS) {
                store.phoneRecording = true
                open(context)
            }
            // Keeps the app one touch away and on the screen with the wrist down. It goes away by itself
            // twenty minutes after the phone has fallen silent.
            val key = listOf(new.phase, new.run, new.going)
            if (key != noted || now - notedAt > 5 * 60_000) {
                noted = key
                notedAt = now
                Notes.show(context, Notes.PHONE, title(new), "Запись на телефоне", timeout = 20 * 60_000L)
            }
            heardAt = now
            if (now - store.heardAt > 30_000) store.heardAt = now
        }
    }

    /** The run of [state] goes to the pages, the tile and the complication. */
    @Synchronized
    fun remember(context: Context, state: WatchState) {
        if (state.run == 0) return
        val new = LastRun(state.run, state.going, state.avg, state.max, state.turns, state.dayMax)
        val old = last.value
        if (new == old) return
        last.value = new
        val now = System.currentTimeMillis()
        val changed = old == null || old.run != new.run || old.going != new.going
        if (changed || !new.going || now - savedAt > 20_000) {
            savedAt = now
            Store(context).last = new
            Surfaces.update(context)
        }
    }

    /** The phone has begun to record: the app comes to the screen if the system lets it. */
    private fun open(context: Context) {
        try {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            context.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) {
            Log.w(TAG, "cannot open the app", e)
        }
    }

    /** The watch is on the screen: the phone answers at once and then tells the speed every second. */
    fun ask(context: Context) {
        try {
            val app = context.applicationContext
            Wearable.getNodeClient(app).connectedNodes.addOnSuccessListener { nodes ->
                val messages = Wearable.getMessageClient(app)
                for (node in nodes) messages.sendMessage(node.id, WatchPaths.ASK, ByteArray(0))
            }
        } catch (e: Exception) {
            Log.w(TAG, "cannot ask the phone", e)
        }
    }

    /** What the phone told while the app was closed. */
    fun catchUp(context: Context) {
        try {
            val app = context.applicationContext
            Wearable.getDataClient(app).getDataItems(Uri.parse("wear://*" + WatchPaths.STATE))
                .addOnSuccessListener { items ->
                    try {
                        for (item in items) item.data?.let { take(app, it, live = false) }
                    } finally {
                        items.release()
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "cannot read what the phone told", e)
        }
    }

    fun title(s: WatchState) = when {
        s.going -> "Спуск ${s.run}"
        s.phase == Phase.LIFT -> "Подъём"
        else -> "Ожидание"
    }
}

/** What survives the process: the last run, the track being recorded, what was heard from the phone. */
class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch", Context.MODE_PRIVATE)

    var last: LastRun?
        get() = if (!prefs.contains("run")) null else LastRun(
            run = prefs.getInt("run", 0), going = prefs.getBoolean("going", false),
            avg = prefs.getFloat("avg", 0f).toDouble(), max = prefs.getFloat("max", 0f).toDouble(),
            turns = prefs.getInt("turns", 0), dayMax = prefs.getFloat("dayMax", 0f).toDouble(),
        )
        set(v) {
            if (v != null) prefs.edit().putInt("run", v.run).putBoolean("going", v.going)
                .putFloat("avg", v.avg.toFloat()).putFloat("max", v.max.toFloat()).putInt("turns", v.turns)
                .putFloat("dayMax", v.dayMax.toFloat()).apply()
        }

    /** Path of the track being recorded; survives a killed process, so the recording can go on. */
    var active: String?
        get() = prefs.getString("active", null)
        set(v) = prefs.edit().putString("active", v).apply()

    var phoneRecording: Boolean
        get() = prefs.getBoolean("phoneRecording", false)
        set(v) {
            if (v != phoneRecording) prefs.edit().putBoolean("phoneRecording", v).apply()
        }

    var heardAt: Long
        get() = prefs.getLong("heardAt", 0)
        set(v) = prefs.edit().putLong("heardAt", v).apply()

    var asked: Boolean
        get() = prefs.getBoolean("asked", false)
        set(v) = prefs.edit().putBoolean("asked", v).apply()
}

object Format {
    private val ru = Locale.forLanguageTag("ru")

    /** m/s to km/h, one decimal: 38,4. */
    fun speed(metersPerSecond: Double): String = String.format(ru, "%.1f", metersPerSecond * 3.6)

    /** m/s to km/h without decimals: 53. */
    fun round(metersPerSecond: Double): String = String.format(ru, "%.0f", metersPerSecond * 3.6)

    fun turns(n: Int) = plural(n, "поворот", "поворота", "поворотов")

    /** 40 с, 12 мин, 3 ч. */
    fun ago(ms: Long): String {
        val s = ms / 1000
        return if (s < 60) "$s с" else if (s < 3600) "${s / 60} мин" else "${s / 3600} ч"
    }
}
