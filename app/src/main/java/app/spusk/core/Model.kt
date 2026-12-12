package app.spusk.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One GPS fix plus what the other sensors knew at that moment. One line of the track file. */
data class Sample(
    val t: Long,          // epoch ms
    val lat: Double,
    val lon: Double,
    val alt: Double,      // GPS altitude above sea level, m
    val baro: Double?,    // barometric altitude, m; null when the phone has no barometer
    val speed: Double,    // m/s
    val acc: Double,      // horizontal accuracy, m
    val turns: Int,       // turn counter since the start of the recording
)

enum class Phase { IDLE, RUN, LIFT }

data class RunStats(
    val number: Int,
    val start: Long,
    val end: Long,
    val distance: Double,  // m, only while moving
    val movingMs: Long,    // time without stops
    val maxSpeed: Double,  // m/s
    val vertical: Double,  // m
    val turns: Int,
) {
    /** Average speed without stops, m/s. */
    val avgSpeed get() = if (movingMs > 0) distance / (movingMs / 1000.0) else 0.0
    val turnsPerMinute get() = if (movingMs > 0) turns / (movingMs / 60_000.0) else 0.0
}

/** The sums of several runs: a day or a season. */
class Totals(runs: List<RunStats>) {
    val runs = runs.size
    val distance = runs.sumOf { it.distance }       // m
    val movingMs = runs.sumOf { it.movingMs }
    val vertical = runs.sumOf { it.vertical }       // m
    val turns = runs.sumOf { it.turns }
    val maxSpeed = runs.maxOfOrNull { it.maxSpeed } ?: 0.0 // m/s, the fastest run

    /** Average speed without stops, m/s. */
    val avgSpeed get() = if (movingMs > 0) distance / (movingMs / 1000.0) else 0.0
}

/** Barometric altitude in the standard atmosphere, m. Only differences matter to the detector. */
fun pressureToAltitude(hPa: Double) = 44330.0 * (1 - (hPa / 1013.25).pow(1 / 5.255))

fun haversine(a: Sample, b: Sample): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val x = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * 6_371_000.0 * asin(sqrt(x))
}

/** Russian plural: 1 поворот, 2 поворота, 5 поворотов. */
fun plural(n: Int, one: String, few: String, many: String) = when {
    n % 100 in 11..14 -> many
    n % 10 == 1 -> one
    n % 10 in 2..4 -> few
    else -> many
}
