package app.spusk.core

/**
 * Runs and lifts of a whole day. A ride in a car or a bus cuts the track in two: it ends the run
 * before it at the last stop and is not counted at all, and the detection starts anew after it.
 */
class DayDetector(private val onRunFinished: (RunStats) -> Unit = {}) {

    val vehicle = VehicleDetector()

    private val done = mutableListOf<RunStats>() // runs of the parts that are over
    private var doneLiftMs = 0L
    private var live = RunDetector()             // sees every fix of this part at once

    // A ride is noticed a minute and a half after it began, so this one sees the fixes only at the
    // next stop, when it is clear that they were not a ride.
    private var settled = RunDetector()
    private val pending = mutableListOf<Sample>() // seen by `live` only
    private var reported = 0                      // runs of this part that `onRunFinished` knows

    val runs: List<RunStats> get() = (done + live.runs).numbered()
    val phase: Phase get() = if (vehicle.riding) Phase.IDLE else live.phase
    val liftMs: Long get() = doneLiftMs + live.liftMs

    /** The run that is going on now, or null. */
    val current: RunStats? get() = live.current?.let { it.copy(number = it.number + done.size) }

    fun add(s: Sample) {
        val wasRiding = vehicle.riding
        vehicle.add(s)
        if (vehicle.riding) {
            if (!wasRiding) endPart(settled)
            return
        }
        live.add(s)
        report(live.runs)
        pending += s
        if (vehicle.lastStop?.t == s.t) {
            pending.forEach(settled::add)
            pending.clear()
        }
    }

    /** Call when the recording stops: closes the run that is still going on. */
    fun finish() {
        reported = Int.MAX_VALUE // nobody waits for the news any more
        endPart(live)
    }

    private fun endPart(detector: RunDetector) {
        detector.finish()
        report(detector.runs)
        done += detector.runs.toList()
        doneLiftMs += detector.liftMs
        live = RunDetector()
        settled = RunDetector()
        pending.clear()
        reported = 0
    }

    private fun report(finished: List<RunStats>) {
        for (i in reported until finished.size) onRunFinished(finished[i].copy(number = done.size + i + 1))
        reported = maxOf(reported, finished.size)
    }
}

internal fun List<RunStats>.numbered() = mapIndexed { i, run -> run.copy(number = i + 1) }

/** A finished recording, counted from its track. */
data class Day(
    val start: Long,
    val end: Long,
    val liftMs: Long,
    val runs: List<RunStats>,
    val rides: Int, // rides in a car or a bus that were left out
) {
    companion object {
        /** Null when the track is empty. [hidden] holds the start times of the runs that the user removed. */
        fun of(samples: List<Sample>, hidden: Set<Long> = emptySet()): Day? {
            val first = samples.firstOrNull() ?: return null
            val last = samples.last()
            val detector = DayDetector()
            samples.forEach(detector::add)
            detector.finish()
            val rides = detector.vehicle.rides
            val all = detector.runs
            // The road to the mountain and the road home are not a part of the day.
            val road = all.firstOrNull()?.let { run -> rides.lastOrNull { it.last <= run.start } }
            val lastEnd = all.lastOrNull()?.end ?: Long.MIN_VALUE
            val home = rides.firstOrNull { it.first >= lastEnd }
            return Day(
                start = road?.last ?: first.t,
                end = home?.first ?: last.t,
                liftMs = detector.liftMs,
                runs = all.filter { it.start !in hidden }.numbered(),
                rides = rides.size,
            )
        }
    }
}
