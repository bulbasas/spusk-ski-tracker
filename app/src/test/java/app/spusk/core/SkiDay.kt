package app.spusk.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A made-up ski day, 1 fix per second, with noise like that of a real phone. */
class SkiDay(
    private val barometer: Boolean = true,
    seed: Long = 1,
    private val gpsAltNoise: Double = 3.0,
) {
    val samples = mutableListOf<Sample>()
    private val random = Random(seed)
    private val counter = TurnCounter()
    private var t = 1_765_000_000_000L
    private var y = 0.0
    private var alt = 1500.0
    private var altWander = 0.0

    private fun step(speed: Double, climb: Double, yaw: (Double) -> Double = { 0.0 }) {
        for (i in 0 until 50) {
            if (speed >= 2) counter.addRate(yaw(i / 50.0) + random.nextGaussian() * 0.3, 0.02) else counter.idle()
        }
        t += 1000
        y += speed
        alt += climb
        altWander = altWander * 0.98 + random.nextGaussian() * gpsAltNoise * 0.2
        samples += Sample(
            t = t,
            lat = 46.5 + y / 111_195.0,
            lon = 11.8,
            alt = alt + altWander + random.nextGaussian() * gpsAltNoise * 0.3,
            baro = if (barometer) alt + 37 + random.nextGaussian() * 0.4 else null,
            speed = maxOf(0.0, speed + random.nextGaussian() * 0.25),
            acc = 5.0,
            turns = counter.count,
        )
    }

    fun stand(seconds: Int, drift: Double = 0.0) = apply { repeat(seconds) { step(0.0, drift) } }

    fun lift(vertical: Double, speed: Double = 5.0, climb: Double = 1.5) = apply {
        repeat((vertical / climb).toInt()) { step(speed, climb) }
    }

    fun walk(seconds: Int, climb: Double) = apply { repeat(seconds) { step(1.3, climb) } }

    /** A car or a bus. */
    fun drive(seconds: Int, speed: Double, climb: Double = 0.0) = apply { repeat(seconds) { step(speed, climb) } }

    /** [turns] full left or right arcs of +-[swing] degrees, evenly over the run. */
    fun run(vertical: Double, seconds: Int, speed: Double, turns: Int = 0, swing: Double = 45.0) = apply {
        val w = PI * turns / seconds
        repeat(seconds) { s ->
            // heading = swing * cos(w t): each half period is one turn
            step(speed, -vertical / seconds) { f -> Math.toRadians(swing) * -w * sin(w * (s + f)) }
        }
    }

    fun spike(speed: Double) = apply { samples += samples.removeLast().copy(speed = speed) }

    fun detect() = RunDetector().also { d -> samples.forEach(d::add); d.finish() }
}
