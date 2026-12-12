package app.spusk.core

import kotlin.math.sqrt

/**
 * Counts turns from the heading. A turn is a swing of at least [minSwing] degrees to one side;
 * the next one is counted when the heading has swung back by the same amount.
 *
 * The heading is relative: the gyroscope rate around the vertical axis is integrated. A slow gyro
 * drift does not matter, because only swings of a few seconds are compared. How the phone lies in
 * the pocket does not matter either: the rate is projected on the gravity vector.
 */
class TurnCounter(private val minSwing: Double = 20.0) {

    var count = 0
        private set

    private var heading = 0.0
    private var high = 0.0
    private var low = 0.0
    private var side = 0            // +1 left, -1 right, 0 not known yet
    private var lastBearing = Double.NaN

    /** [rate] - rotation around the vertical, rad/s; [dt] - seconds since the previous call. */
    fun addRate(rate: Double, dt: Double) = move(Math.toDegrees(rate * dt))

    /** Fallback for phones without a gyroscope: GPS course, degrees 0..360. Sees only long turns. */
    fun addBearing(bearing: Double) {
        if (!lastBearing.isNaN()) move(((bearing - lastBearing + 540) % 360) - 180)
        lastBearing = bearing
    }

    /** Call while standing or moving slowly: looking around is not a turn. */
    fun idle() {
        high = heading
        low = heading
        side = 0
        lastBearing = Double.NaN
    }

    private fun move(degrees: Double) {
        heading += degrees
        high = maxOf(high, heading)
        low = minOf(low, heading)
        if (side <= 0 && heading - low >= minSwing) {
            side = 1
            high = heading
            count++
        } else if (side >= 0 && high - heading >= minSwing) {
            side = -1
            low = heading
            count++
        }
    }
}

/** Rotation rate around the vertical, rad/s, from the gyroscope and the gravity vector. */
fun verticalRate(gyro: FloatArray, gravity: FloatArray): Double {
    val (gx, gy, gz) = gravity
    val norm = sqrt((gx * gx + gy * gy + gz * gz).toDouble())
    if (norm < 1) return 0.0
    return (gyro[0] * gx + gyro[1] * gy + gyro[2] * gz) / norm
}
