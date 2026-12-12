package app.spusk.core

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/**
 * What the watch shows. The phone sends it while it records, and the watch builds the same thing
 * from its own detectors when it records alone, so both ways give the same pages.
 */
data class WatchState(
    val recording: Boolean,
    val at: Long,                 // the clock of the sender, epoch ms
    val phase: Phase = Phase.IDLE,
    val speed: Double? = null,    // m/s now; null without a fresh GPS fix
    val run: Int = 0,             // the run that `avg`, `max` and `turns` belong to; 0 before the first one
    val going: Boolean = false,   // that run is still going on
    val avg: Double = 0.0,        // m/s, without stops
    val max: Double = 0.0,        // m/s
    val turns: Int = 0,
    val dayMax: Double = 0.0,     // m/s
) {
    /** 56 bytes for a message of the Data Layer. */
    fun encode(): ByteArray = ByteBuffer.allocate(SIZE)
        .put(VERSION.toByte())
        .put(((if (recording) 1 else 0) or (if (going) 2 else 0) or (if (speed != null) 4 else 0)).toByte())
        .put(phase.ordinal.toByte())
        .putLong(at)
        .putInt(run)
        .putInt(turns)
        .putDouble(speed ?: 0.0)
        .putDouble(avg)
        .putDouble(max)
        .putDouble(dayMax)
        .array()

    companion object {
        const val VERSION = 1
        private const val SIZE = 3 + 8 + 4 + 4 + 4 * 8

        /** Null for a message of another version of the app. */
        fun decode(bytes: ByteArray): WatchState? = try {
            val b = ByteBuffer.wrap(bytes)
            if (b.get().toInt() != VERSION) null else {
                val flags = b.get().toInt()
                val phase = Phase.entries.getOrNull(b.get().toInt())
                val at = b.getLong()
                val run = b.getInt()
                val turns = b.getInt()
                val speed = b.getDouble()
                if (phase == null) null else WatchState(
                    recording = flags and 1 != 0, at = at, phase = phase, speed = speed.takeIf { flags and 4 != 0 },
                    run = run, going = flags and 2 != 0, avg = b.getDouble(), max = b.getDouble(), turns = turns,
                    dayMax = b.getDouble(),
                )
            }
        } catch (e: BufferUnderflowException) {
            null
        }

        /**
         * From what a detector knows. [current] is the run that is going on, [runs] are the finished ones:
         * the pages show the run that is going on now, otherwise the last one.
         */
        fun of(
            recording: Boolean, at: Long, phase: Phase, speed: Double?, current: RunStats?, runs: List<RunStats>,
        ): WatchState {
            val shown = current ?: runs.lastOrNull()
            return WatchState(
                recording = recording, at = at, phase = phase, speed = speed,
                run = shown?.number ?: 0, going = current != null,
                avg = shown?.avgSpeed ?: 0.0, max = shown?.maxSpeed ?: 0.0, turns = shown?.turns ?: 0,
                dayMax = maxOf(runs.maxOfOrNull { it.maxSpeed } ?: 0.0, current?.maxSpeed ?: 0.0),
            )
        }
    }
}

/** The paths of the Data Layer between the phone and the watch. Both apps are `app.spusk`. */
object WatchPaths {
    /** Phone to watch: a [WatchState] as a message while the watch looks, and as a data item when it changes. */
    const val STATE = "/spusk/state"

    /** Watch to phone: the watch is on the screen and wants the speed every second. Asked again every ten seconds. */
    const val ASK = "/spusk/ask"

    /** Watch to phone: a finished track as a data item `/spusk/track/<name>` with the asset [ASSET]. */
    const val TRACK = "/spusk/track"

    /** The track file, gzipped. The phone deletes the data item when it has the track. */
    const val ASSET = "track"

    /** For how long after [ASK] the phone goes on sending every second, ms. */
    const val LIVE_MS = 25_000L
}
