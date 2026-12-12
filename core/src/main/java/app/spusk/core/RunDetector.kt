package app.spusk.core

import kotlin.math.exp

/**
 * Splits a track into runs and lifts.
 *
 * The altitude is followed as a zigzag. A run begins after a drop of [startDrop] from the last
 * high point, a lift begins after a rise of [liftRise] from the last low point. The borders are then
 * moved back to the real high and low points, so the run does not include the first metres of the
 * lift or the queue at the bottom. Short climbs inside a run are below the threshold and do not cut it.
 *
 * With a barometer the thresholds are small. GPS altitude alone is noisy, so they are doubled.
 */
class RunDetector(private val onRunFinished: (RunStats) -> Unit = {}) {

    private class Point(val s: Sample, val h: Double)

    private val _runs = mutableListOf<RunStats>()
    val runs: List<RunStats> get() = _runs

    var phase = Phase.IDLE
        private set

    private var liftMsDone = 0L
    private var liftStart = 0L
    private var lastT = 0L

    /** Time spent on lifts, ms, including the lift that is going on now. */
    val liftMs get() = liftMsDone + if (phase == Phase.LIFT) lastT - liftStart else 0

    /** The run that is going on now, or null. */
    val current: RunStats?
        get() = if (phase == Phase.RUN) stats(buf.lastIndex) else null

    // Run: points since its start. Otherwise: points since about the last high point.
    private val buf = ArrayList<Point>()
    private var h = Double.NaN        // smoothed altitude
    private var baroMode = false
    private var extreme = 0.0         // highest point while not in a run, lowest point in a run
    private var extremeIdx = 0        // last point within 1 m of it
    private var stillSince = 0L

    private val startDrop get() = if (baroMode) 8.0 else 15.0
    private val liftRise get() = if (baroMode) 10.0 else 20.0

    fun add(s: Sample) {
        if (s.acc > MAX_ACCURACY || s.t <= lastT) return
        val dt = (s.t - lastT) / 1000.0
        lastT = s.t

        val raw = s.baro ?: s.alt
        if (h.isNaN() || (s.baro != null) != baroMode) {
            // first point, or the altitude source changed: the old heights mean nothing now
            baroMode = s.baro != null
            h = raw
            if (phase == Phase.LIFT) liftMsDone += s.t - liftStart
            phase = Phase.IDLE
            buf.clear()
            buf += Point(s, h)
            anchor()
            stillSince = s.t
            return
        }
        h += (1 - exp(-dt / if (baroMode) 2.0 else 5.0)) * (raw - h)
        buf += Point(s, h)
        if (s.speed >= STILL_SPEED) stillSince = s.t

        if (phase == Phase.RUN) inRun(s) else outsideRun(s)
    }

    private fun outsideRun(s: Sample) {
        if (h >= extreme - 1) {
            if (h > extreme) extreme = h
            extremeIdx = buf.lastIndex
        }
        // Standing still: pressure drifts with the weather, so forget the old high point.
        if (s.t - stillSince > 30_000) anchor()

        if (extreme - h >= startDrop) {
            if (maxSpeed(extremeIdx, buf.lastIndex) >= RUN_SPEED) startRun() else anchor() // walking down
        }
        if (extremeIdx > 600) {
            buf.subList(0, extremeIdx).clear()
            extremeIdx = 0
        }
    }

    private fun startRun() {
        var start = extremeIdx
        while (start < buf.lastIndex && buf[start].s.speed < MOVING_SPEED) start++
        if (phase == Phase.LIFT) liftMsDone += buf[start].s.t - liftStart
        buf.subList(0, start).clear()
        phase = Phase.RUN
        anchor()
    }

    private fun inRun(s: Sample) {
        if (h <= extreme + 1) {
            if (h < extreme) extreme = h
            extremeIdx = buf.lastIndex
        }
        val rise = h - extreme
        if (rise >= liftRise) {
            val seconds = (s.t - buf[extremeIdx].s.t) / 1000.0
            if (rise / seconds >= 0.04) finishRun() else anchor() // slower than any lift: weather
        }
    }

    private fun finishRun() {
        val end = trimmedEnd()
        val run = stats(end)
        liftStart = buf[end].s.t
        phase = Phase.LIFT
        buf.subList(0, extremeIdx).clear()
        anchor()
        if (run.vertical >= 8 && run.distance >= 50) {
            _runs += run
            onRunFinished(run)
        }
    }

    /** Call when the recording stops: closes the run that is still going on. */
    fun finish() {
        if (phase == Phase.RUN) finishRun() else liftMsDone = liftMs
        phase = Phase.IDLE
    }

    /** The run ends at the first stop at the bottom, or where the climb begins if there was none. */
    private fun trimmedEnd(): Int {
        var i = buf.indexOfFirst { it.h <= extreme + 2 }
        while (i < extremeIdx) {
            var j = i
            while (j <= extremeIdx && buf[j].s.speed < MOVING_SPEED) j++
            if (j > i && buf[minOf(j, extremeIdx)].s.t - buf[i].s.t >= 3000) return i
            i = maxOf(j, i + 1)
        }
        return extremeIdx
    }

    private fun anchor() {
        extreme = h
        extremeIdx = buf.lastIndex
    }

    private fun stats(to: Int): RunStats {
        var distance = 0.0
        var moving = 0L
        for (i in 1..to) {
            val a = buf[i - 1].s
            val b = buf[i].s
            val ms = b.t - a.t
            val d = if (ms > 5000) haversine(a, b) else (a.speed + b.speed) / 2 * ms / 1000.0
            if (d / (ms / 1000.0) >= MOVING_SPEED) {
                distance += d
                moving += ms
            }
        }
        val first = buf.first()
        val last = buf[to]
        return RunStats(
            number = _runs.size + 1,
            start = first.s.t,
            end = last.s.t,
            distance = distance,
            movingMs = moving,
            maxSpeed = maxSpeed(0, to),
            vertical = maxOf(0.0, first.h - last.h),
            turns = last.s.turns - first.s.turns,
        )
    }

    /** Median of three neighbours, so one wrong GPS speed cannot become the record. */
    private fun maxSpeed(from: Int, to: Int): Double {
        var max = 0.0
        for (i in from + 1 until to) {
            val a = buf[i - 1].s.speed
            val b = buf[i].s.speed
            val c = buf[i + 1].s.speed
            max = maxOf(max, maxOf(minOf(a, b), minOf(maxOf(a, b), c)))
        }
        return max
    }

    companion object {
        const val MAX_ACCURACY = 35.0   // m, worse fixes are ignored
        const val MOVING_SPEED = 1.0    // m/s, slower is a stop
        private const val STILL_SPEED = 0.7
        private const val RUN_SPEED = 2.2 // m/s, faster than walking in ski boots
    }
}
