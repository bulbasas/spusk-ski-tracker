package app.spusk.core

/**
 * Finds rides in a car, a bus or a train. They are not runs, however far down they go.
 *
 * A minute and a half at 50 km/h or more on a grade below 6 % is a road, not a slope: no skier keeps
 * that speed on such a flat, and no lift is that fast. The ride lasts from stop to stop, so the steep
 * part of the road before it belongs to the ride too.
 */
class VehicleDetector {

    private val _rides = mutableListOf<LongRange>()

    /** Start and end times of the rides, epoch ms. */
    val rides: List<LongRange> get() = _rides

    /** A ride is going on now. */
    var riding = false
        private set

    /** Where the ride that is going on began. */
    var origin: Sample? = null
        private set

    /** The last fix without movement. */
    var lastStop: Sample? = null
        private set

    private val recent = ArrayDeque<Sample>()

    fun add(s: Sample) {
        if (s.acc > RunDetector.MAX_ACCURACY || s.t <= (recent.lastOrNull()?.t ?: 0)) return
        recent.addLast(s)
        while (recent.size > 2 && recent[1].t <= s.t - WINDOW) recent.removeFirst()
        if (s.speed < STOP_SPEED) {
            lastStop = s
            riding = false
            origin = null
        } else if (riding) {
            _rides[_rides.lastIndex] = _rides.last().first..s.t
        } else if (isRoad()) {
            val from = lastStop ?: recent.first()
            _rides += from.t..s.t
            riding = true
            origin = from
        }
    }

    private fun isRoad(): Boolean {
        val first = recent.first()
        val last = recent.last()
        if (last.t - first.t < WINDOW) return false
        var distance = 0.0
        for (i in 1 until recent.size) distance += haversine(recent[i - 1], recent[i])
        // GPS altitude when a part of the window has no barometer: the two do not mix
        val barometer = recent.all { it.baro != null }
        val heights = recent.map { if (barometer) it.baro ?: it.alt else it.alt }
        val climb = heights.max() - heights.min()
        return distance / ((last.t - first.t) / 1000.0) >= SPEED && climb < GRADE * distance
    }

    private companion object {
        const val WINDOW = 90_000L
        const val SPEED = 14.0      // m/s, average over the window
        const val GRADE = 0.06
        const val STOP_SPEED = 1.0  // m/s
    }
}
