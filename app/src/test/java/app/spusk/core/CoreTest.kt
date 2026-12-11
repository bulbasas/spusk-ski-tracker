package app.spusk.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class CoreTest {

    private fun near(expected: Double, actual: Double, tolerance: Double) =
        assertEquals(expected, actual, tolerance)

    @Test fun `day with barometer`() {
        val d = SkiDay().stand(60)
            .lift(300.0).stand(40).run(300.0, 120, 12.0, turns = 40).stand(90)
            .lift(300.0).stand(10).run(300.0, 60, 22.0, turns = 12).stand(30)
            .detect()
        assertEquals(2, d.runs.size)
        val (a, b) = d.runs
        near(300.0, a.vertical, 8.0)
        near(12.0, a.avgSpeed, 0.5)
        near(120.0, a.movingMs / 1000.0, 6.0)
        near(1440.0, a.distance, 60.0)
        near(40.0, a.turns.toDouble(), 2.0)
        near(22.0, b.avgSpeed, 0.8)
        near(22.5, b.maxSpeed, 0.6)
        near(12.0, b.turns.toDouble(), 1.0)
    }

    @Test fun `day without barometer, any noise`() {
        for (seed in 1L..40) {
            val d = SkiDay(barometer = false, seed = seed).stand(120)
                .lift(250.0).stand(60).run(250.0, 100, 13.0).stand(120)
                .lift(250.0).stand(60).run(250.0, 80, 16.0).stand(60)
                .detect()
            assertEquals("seed $seed", 2, d.runs.size)
            near(250.0, d.runs[0].vertical, 25.0)
            near(13.0, d.runs[0].avgSpeed, 1.0)
        }
    }

    @Test fun `small Lithuanian hill with a tow`() {
        val day = SkiDay()
        repeat(10) { day.lift(45.0, speed = 2.5, climb = 0.6).stand(8).run(45.0, 35, 8.0, turns = 10).stand(45) }
        val d = day.detect()
        assertEquals(10, d.runs.size)
        d.runs.forEach {
            near(45.0, it.vertical, 4.0)
            near(8.0, it.avgSpeed, 0.6)
            near(10.0, it.turns.toDouble(), 2.0)
        }
    }

    @Test fun `run is announced soon after the lift starts`() {
        var finished: RunStats? = null
        val d = RunDetector { finished = it }
        SkiDay().lift(200.0).run(200.0, 100, 12.0).stand(120).samples.forEach(d::add)
        assertNull(finished)
        val lift = SkiDay().apply { lift(200.0).run(200.0, 100, 12.0).stand(120).lift(20.0) }
        val d2 = RunDetector { finished = it }
        lift.samples.forEach(d2::add)
        assertNotNull(finished)
        near(12.0, finished!!.avgSpeed, 0.5)
        assertEquals(Phase.LIFT, d2.phase)
    }

    @Test fun `a rest and a small climb do not cut the run`() {
        val d = SkiDay().lift(300.0).run(150.0, 60, 12.0).stand(400).run(-6.0, 8, 4.0).run(150.0, 60, 12.0).detect()
        assertEquals(1, d.runs.size)
        near(294.0, d.runs[0].vertical, 10.0)
        near(11.5, d.runs[0].avgSpeed, 0.7) // the rest is not counted
    }

    @Test fun `weather, walking and one bad speed do not count`() {
        val d = SkiDay()
            .stand(3600, drift = -0.006)   // pressure rises for an hour in a cafe
            .walk(120, -0.15)              // 18 m down on foot
            .lift(200.0).run(200.0, 60, 15.0).spike(60.0).run(50.0, 20, 15.0)
            .stand(3600, drift = 0.006)
            .detect()
        assertEquals(1, d.runs.size)
        near(15.5, d.runs[0].maxSpeed, 0.6)
    }

    @Test fun `fixes with bad accuracy are ignored`() {
        val d = RunDetector()
        SkiDay().lift(200.0).run(200.0, 60, 15.0).samples.forEach { d.add(it.copy(acc = 80.0)) }
        d.finish()
        assertEquals(0, d.runs.size)
    }

    @Test fun `lift time`() {
        // the queue at the bottom is trimmed from the run and belongs to the lift
        val d = SkiDay().lift(150.0).run(150.0, 60, 12.0).stand(60).lift(300.0).run(300.0, 100, 12.0).detect()
        near(260.0, d.liftMs / 1000.0, 12.0)
    }

    @Test fun `turns by gyroscope`() {
        val c = TurnCounter()
        fun swing(degrees: Double) = repeat(50) { c.addRate(Math.toRadians(degrees) / 1.0, 0.02) }
        swing(40.0); swing(-80.0); swing(80.0)
        assertEquals(3, c.count)
        repeat(20) { swing(8.0); swing(-8.0) } // body sway
        assertEquals(3, c.count)
        repeat(3000) { c.addRate(0.001, 0.02) } // gyro drift for a minute
        assertEquals(3, c.count)
    }

    @Test fun `turns by GPS course cross north`() {
        val c = TurnCounter()
        listOf(340, 350, 5, 20, 5, 350, 335, 350, 10).forEach { c.addBearing(it.toDouble()) }
        assertEquals(3, c.count)
    }

    @Test fun `rotation is measured around the vertical in any pocket position`() {
        val g = 9.81f
        near(0.5, verticalRate(floatArrayOf(0f, 0f, 0.5f), floatArrayOf(0f, 0f, g)), 1e-6)
        near(0.5, verticalRate(floatArrayOf(0f, -0.5f, 0f), floatArrayOf(0f, -g, 0f)), 1e-6)
        near(0.0, verticalRate(floatArrayOf(0.5f, 0f, 0f), floatArrayOf(0f, 0f, g)), 1e-6)
    }

    @Test fun `track file gives the same runs after a restart`() {
        val day = SkiDay().lift(200.0).run(200.0, 60, 15.0, turns = 20).stand(60).lift(100.0)
        val text = TrackFormat.HEADER + "\n" + day.samples.joinToString("\n", transform = TrackFormat::line) + "\n17650"
        val d = RunDetector()
        TrackFormat.read(StringReader(text)).forEach(d::add)
        d.finish()
        val direct = day.detect()
        assertEquals(direct.runs.size, d.runs.size)
        near(direct.runs[0].avgSpeed, d.runs[0].avgSpeed, 0.01)
        assertEquals(direct.runs[0].turns, d.runs[0].turns)
    }

    @Test fun plurals() {
        fun p(n: Int) = plural(n, "поворот", "поворота", "поворотов")
        assertEquals("поворот", p(21))
        assertEquals("поворота", p(42))
        assertEquals("поворотов", p(11))
        assertEquals("поворотов", p(0))
        assertEquals("поворотов", p(112))
    }

    @Test fun gpx() {
        val out = StringBuilder()
        TrackFormat.writeGpx(SkiDay().stand(2).samples.asSequence(), "Test", out)
        assertTrue(out.contains("<trkpt lat=\"46.5\" lon=\"11.8\"><ele>"))
        assertTrue(out.contains("<time>2025-12-06T05:46:41Z</time>"))
    }
}
