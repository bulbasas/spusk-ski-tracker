package app.spusk.core

data class Place(val lat: Double, val lon: Double)

/** A piece of the track that the map draws in one colour. */
data class TrackPart(
    val band: Int?, // the speed band inside a run, null on lifts and on foot
    val places: List<Place>,
)

/** One point of the altitude and speed charts. */
data class ProfilePoint(
    val t: Long,
    val altitude: Double, // m above sea level
    val speed: Double,    // m/s
)

object Track {
    /** The borders of the speed bands, m/s: 30, 50 and 70 km/h. */
    val bands = listOf(30 / 3.6, 50 / 3.6, 70 / 3.6)

    /** Cuts the track where the colour changes and leaves one point per 10 m. */
    fun parts(samples: List<Sample>, runs: List<RunStats>): List<TrackPart> {
        val parts = mutableListOf<Pair<Int?, MutableList<Place>>>()
        var next = 0 // the first run that is not over yet
        var kept: Sample? = null
        var speed = 0.0
        for (s in samples) {
            if (s.acc > RunDetector.MAX_ACCURACY) continue
            while (next < runs.size && runs[next].end < s.t) next++
            speed += 0.3 * (s.speed - speed) // or the colour would flicker at a border
            val inRun = next < runs.size && runs[next].start <= s.t
            val band = if (inRun) bands.count { speed >= it } else null
            val place = Place(s.lat, s.lon)
            val last = kept
            if (parts.isEmpty() || parts.last().first != band) {
                // starts where the previous part ended, so the line has no gaps
                val joint = parts.lastOrNull()?.second?.lastOrNull()
                parts += band to mutableListOf<Place>().apply { joint?.let(::add); add(place) }
                kept = s
            } else if (last != null && haversine(last, s) >= 10) {
                parts.last().second += place
                kept = s
            }
        }
        return parts.map { (band, places) -> TrackPart(band, places) }
    }

    /** The day in at most [count] points: the mean altitude and the top speed of each slice of time. */
    fun profile(samples: List<Sample>, count: Int = 240): List<ProfilePoint> {
        val good = samples.filter { it.acc <= RunDetector.MAX_ACCURACY }
        val first = good.firstOrNull() ?: return emptyList()
        val last = good.last()
        // The barometer is smooth but knows only differences: it is put at the mean GPS altitude.
        val both = good.filter { it.baro != null }
        val shift = both.fold(0.0) { sum, s -> sum + s.alt - (s.baro ?: 0.0) } / maxOf(both.size, 1)
        val slice = maxOf(1000L, (last.t - first.t) / count + 1)
        val out = mutableListOf<ProfilePoint>()
        var n = 0.0
        for (s in good) {
            val t = first.t + (s.t - first.t) / slice * slice
            val h = s.baro?.let { it + shift } ?: s.alt
            val point = out.lastOrNull()
            if (point == null || point.t != t) {
                out += ProfilePoint(t, h, s.speed)
                n = 1.0
            } else {
                n += 1
                out[out.lastIndex] = ProfilePoint(t, point.altitude + (h - point.altitude) / n, maxOf(point.speed, s.speed))
            }
        }
        return out
    }
}
