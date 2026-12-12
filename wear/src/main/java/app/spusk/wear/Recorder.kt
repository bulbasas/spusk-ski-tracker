package app.spusk.wear

import app.spusk.core.DayDetector
import app.spusk.core.RunDetector
import app.spusk.core.RunStats
import app.spusk.core.Sample
import app.spusk.core.TurnCounter
import app.spusk.core.WatchState
import app.spusk.core.haversine
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The recording on the watch. The fixes go to the same detectors as on the phone, so a day counted
 * here and the same track opened on the phone give the same runs.
 *
 * Turns come from the GPS course, not from the gyroscope: on the wrist the gyroscope turns with every
 * push of the pole and every look at the watch, while the course follows the skier. The price is that
 * short quick turns are lost, as on a phone without a gyroscope.
 */
class Recorder {
    private val detector = DayDetector()
    private val turns = TurnCounter()
    private var turnsBefore = 0 // counted before the recording was interrupted

    var last: Sample? = null
        private set

    val runs: List<RunStats> get() = detector.runs

    /** A track that was interrupted: the recording goes on from its end. */
    fun restore(samples: Sequence<Sample>) {
        for (s in samples) {
            detector.add(s)
            turnsBefore = s.turns
            last = s
        }
    }

    /**
     * One GPS fix. [speed] and [bearing] are null when the receiver gave none: then they come from the
     * way since the previous fix. Returns the line for the track file, null for a fix out of order.
     */
    fun fix(
        t: Long, lat: Double, lon: Double, alt: Double, baro: Double?, speed: Double?, acc: Double, bearing: Double?,
    ): Sample? {
        val before = last
        if (before != null && t <= before.t) return null
        val here = Sample(t, lat, lon, alt, baro, 0.0, acc, 0)
        val seconds = if (before != null) (t - before.t) / 1000.0 else 0.0
        val way = if (before != null) haversine(before, here) else 0.0
        val v = speed ?: if (before != null && seconds <= 5) way / seconds else 0.0
        val course = bearing ?: if (before != null && seconds <= 5 && way >= MIN_WAY) course(before, here) else null
        if (v >= TURN_SPEED && course != null && acc <= RunDetector.MAX_ACCURACY) turns.addBearing(course) else turns.idle()
        val sample = here.copy(speed = v, turns = turnsBefore + turns.count)
        detector.add(sample)
        last = sample
        return sample
    }

    /** [fresh]: a fix has come in the last seconds, so its speed is the speed now. */
    fun state(now: Long, fresh: Boolean): WatchState = WatchState.of(
        recording = true, at = now, phase = detector.phase, speed = if (fresh) last?.speed else null,
        current = detector.current, runs = detector.runs,
    )

    /** The recording is over: the run that is going on is closed. */
    fun finish(now: Long): WatchState {
        detector.finish()
        return WatchState.of(false, now, detector.phase, null, current = null, runs = detector.runs)
    }

    private fun course(a: Sample, b: Sample): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    companion object {
        const val TURN_SPEED = 2.0   // m/s, as on the phone
        private const val MIN_WAY = 3.0 // m: a shorter step has no direction
    }
}
