package app.spusk.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import java.time.LocalDateTime
import java.time.ZoneOffset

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

    @Test fun phrase() {
        val run = RunStats(3, 0, 0, 1280.0, 120_000, 17.0, 240.0, 42)
        assertEquals("Спуск 3. Средняя скорость 38, максимальная 61 километр в час.", runPhrase(run, withTurns = false))
        assertEquals(
            "Спуск 3. Средняя скорость 38, максимальная 61 километр в час. 42 поворота.",
            runPhrase(run, withTurns = true),
        )
        assertTrue(runPhrase(run, withTurns = false, record = true).endsWith("в час. Рекорд сезона."))
    }

    // Rides

    @Test fun `the road to the mountain and home is not counted`() {
        val said = mutableListOf<Int>()
        val live = DayDetector { said += it.number }
        val samples = SkiDay().drive(600, speed = 20.0).stand(60)
            .lift(300.0).stand(40).run(300.0, 120, 12.0).stand(90)
            .lift(300.0).stand(10).run(300.0, 60, 22.0).stand(120)
            .drive(60, speed = 12.0, climb = -1.0) // a steep road: it would be a run
            .drive(600, speed = 22.0).stand(30)
            .samples
        samples.forEach(live::add)
        assertEquals(listOf(1, 2), said)
        assertEquals(2, live.runs.size)

        val day = Day.of(samples)!!
        assertEquals(2, day.rides)
        assertEquals(listOf(1, 2), day.runs.map { it.number })
        near(300.0, day.runs[1].vertical, 8.0)
        near(22.5, day.runs[1].maxSpeed, 0.6)
        near(900.0, (day.end - day.start) / 1000.0, 3.0)
        near(300.0, day.liftMs / 1000.0, 15.0)
    }

    @Test fun `a bus between two lifts ends the run`() {
        val day = Day.of(
            SkiDay().lift(300.0).stand(20).run(300.0, 120, 12.0).stand(30)
                .drive(300, speed = 18.0, climb = -0.3).stand(30)
                .lift(300.0).stand(10).run(300.0, 60, 22.0).stand(60)
                .samples
        )!!
        assertEquals(1, day.rides)
        assertEquals(2, day.runs.size)
        near(300.0, day.runs.first().vertical, 8.0)
        near(1440.0, day.runs.first().distance, 60.0)
    }

    @Test fun `fast skiing is not a ride`() {
        val day = SkiDay().lift(600.0).stand(10).run(300.0, 60, 22.0).run(300.0, 40, 30.0).stand(20).lift(100.0)
        val vehicle = VehicleDetector()
        day.samples.forEach(vehicle::add)
        assertEquals(emptyList<LongRange>(), vehicle.rides)
        // the same answer as without the search for rides
        assertEquals(day.detect().runs.toList(), Day.of(day.samples)?.runs)
    }

    @Test fun `removed run`() {
        val samples = SkiDay().lift(200.0).run(200.0, 60, 15.0).stand(60).lift(200.0).run(200.0, 50, 18.0).stand(60)
            .lift(50.0).samples
        val all = Day.of(samples)!!.runs
        assertEquals(2, all.size)
        val left = Day.of(samples, hidden = setOf(all[0].start))!!.runs
        assertEquals(1, left.size)
        assertEquals(1, left[0].number)
        assertEquals(all[1].start, left[0].start)
    }

    // Totals and the season

    private fun ski(day: Int, month: Int = 12, year: Int = 2026, vertical: Double, maxSpeed: Double) = RunStats(
        number = 1, start = LocalDateTime.of(year, month, day, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), end = 0,
        distance = 1000.0, movingMs = 100_000, maxSpeed = maxSpeed, vertical = vertical, turns = 10,
    )

    @Test fun totals() {
        val t = Totals(listOf(ski(1, vertical = 300.0, maxSpeed = 15.0), ski(1, vertical = 200.0, maxSpeed = 20.0)))
        assertEquals(2, t.runs)
        near(500.0, t.vertical, 1e-6)
        near(2000.0, t.distance, 1e-6)
        near(10.0, t.avgSpeed, 1e-6)
        near(20.0, t.maxSpeed, 1e-6)
        assertEquals(20, t.turns)
        near(0.0, Totals(emptyList()).avgSpeed, 0.0)
    }

    @Test fun `seasons run from July to June`() {
        fun recording(vararg runs: RunStats) = DayStats(runs[0].start, runs.toList())
        val seasons = Season.all(
            listOf(
                recording(ski(20, vertical = 300.0, maxSpeed = 15.0), ski(20, vertical = 300.0, maxSpeed = 21.0)),
                recording(ski(20, vertical = 100.0, maxSpeed = 12.0)), // the same day after the lunch
                recording(ski(5, month = 3, year = 2027, vertical = 500.0, maxSpeed = 18.0)),
                recording(ski(5, month = 3, year = 2026, vertical = 400.0, maxSpeed = 25.0)),
            ),
            ZoneOffset.UTC,
        )
        assertEquals(listOf("2026/27", "2025/26"), seasons.map { it.name })
        val s = seasons.first()
        assertEquals(2, s.days)
        assertEquals(3, s.recordings.size)
        assertEquals(ski(5, month = 3, year = 2027, vertical = 0.0, maxSpeed = 0.0).start, s.recordings[0].start)
        assertEquals(4, s.totals.runs)
        near(21.0, s.fastest!!.value, 1e-6)
        near(700.0, s.biggestDay!!.value, 1e-6)
        near(3.0, s.mostRuns!!.value, 1e-6)
        assertEquals(2026, Season.year(ski(30, month = 6, year = 2027, vertical = 0.0, maxSpeed = 0.0).start, ZoneOffset.UTC))
        assertEquals(2027, Season.year(ski(1, month = 7, year = 2027, vertical = 0.0, maxSpeed = 0.0).start, ZoneOffset.UTC))
    }

    // The map, the charts, the import

    @Test fun `track is cut by runs and speed`() {
        val day = SkiDay().lift(300.0).stand(20).run(300.0, 100, 12.0).stand(60).lift(60.0)
        val parts = Track.parts(day.samples, day.detect().runs)
        assertNull(parts.first().band) // the lift
        assertNull(parts.last().band)
        assertEquals(1, parts.mapNotNull { it.band }.max()) // 43 km/h
        parts.zipWithNext { a, b -> assertEquals(a.places.last(), b.places.first()) }
        assertTrue(parts[0].places.size < 120) // 220 fixes, a point per 10 m
        val fast = parts.first { it.band == 1 }
        assertTrue(fast.places.size > 85)      // 12 m between the fixes: all are kept
        assertTrue(fast.places.size < 105)
    }

    @Test fun profile() {
        val day = SkiDay().stand(30).lift(300.0).stand(20).run(300.0, 100, 12.0).stand(60)
        val profile = Track.profile(day.samples, count = 50)
        assertTrue(profile.size <= 50)
        assertTrue(profile.size > 40)
        near(1500.0, profile.first().altitude, 6.0) // the barometer says 1537
        near(1800.0, profile.maxOf { it.altitude }, 6.0)
        near(12.5, profile.maxOf { it.speed }, 1.0)
        assertEquals(emptyList<ProfilePoint>(), Track.profile(emptyList()))
    }

    @Test fun `GPX of another app`() {
        val day = SkiDay(barometer = false).stand(120)
            .lift(250.0).stand(60).run(250.0, 100, 13.0).stand(120)
            .lift(250.0).stand(60).run(250.0, 80, 16.0).stand(60)
        val gpx = StringBuilder().also { TrackFormat.writeGpx(day.samples.asSequence(), "Test", it) }.toString()
        val samples = TrackFormat.fromGpx(gpx)
        assertEquals(day.samples.size, samples.size)
        val runs = Day.of(samples)!!.runs
        assertEquals(2, runs.size)
        near(13.0, runs.first().avgSpeed, 1.0)
        near(250.0, runs.first().vertical, 25.0)

        val other = TrackFormat.fromGpx(
            """
            <trkpt lon='11.8' lat='46.5'><ele> 1500.5 </ele><time>2026-12-12T09:30:00.250Z</time></trkpt>
            <trkpt lat="46.5001" lon="11.8"><time>2026-12-12T09:30:02Z</time></trkpt>
            <trkpt lat="46.5002" lon="11.8"></trkpt>
            """
        )
        assertEquals(2, other.size)
        assertEquals(1_797_067_800_250, other[0].t)
        near(1500.5, other[0].alt, 1e-6)
        near(6.35, other[1].speed, 0.05) // 11.1 m in 1.75 s
    }

    @Test fun `watch state survives the way to the watch`() {
        val state = WatchState(
            recording = true, at = 1_797_000_123_456, phase = Phase.RUN, speed = 47.3 / 3.6, run = 3, going = true,
            avg = 38.1 / 3.6, max = 52.6 / 3.6, turns = 24, dayMax = 61.0 / 3.6,
        )
        assertEquals(state, WatchState.decode(state.encode()))
        val searching = state.copy(recording = false, phase = Phase.LIFT, speed = null, going = false)
        assertEquals(searching, WatchState.decode(searching.encode()))
        assertEquals(WatchState(recording = false, at = 5), WatchState.decode(WatchState(false, 5).encode()))
    }

    @Test fun `watch state of another version is not read`() {
        val bytes = WatchState(recording = true, at = 1).encode()
        assertNull(WatchState.decode(bytes.copyOf(bytes.size - 1)))
        assertNull(WatchState.decode(byteArrayOf()))
        assertNull(WatchState.decode(bytes.also { it[0] = 2 }))
        assertNull(WatchState.decode(WatchState(recording = true, at = 1).encode().also { it[2] = 9 }))
    }

    @Test fun `watch state shows the run that is going on, otherwise the last one`() {
        val d = SkiDay().stand(60)
            .lift(300.0).stand(40).run(300.0, 120, 12.0, turns = 40).stand(90)
            .lift(300.0).stand(10).run(300.0, 60, 22.0, turns = 12).stand(30)
            .detect()
        val (a, b) = d.runs
        val before = WatchState.of(true, 7, Phase.LIFT, null, current = null, runs = emptyList())
        assertEquals(WatchState(recording = true, at = 7, phase = Phase.LIFT), before)
        val going = WatchState.of(true, 7, Phase.RUN, 20.0, current = b, runs = listOf(a))
        assertEquals(2, going.run)
        assertTrue(going.going)
        near(b.avgSpeed, going.avg, 1e-9)
        near(b.maxSpeed, going.max, 1e-9)
        assertEquals(b.turns, going.turns)
        near(b.maxSpeed, going.dayMax, 1e-9)
        val after = WatchState.of(false, 7, Phase.IDLE, null, current = null, runs = listOf(a, b))
        assertEquals(2, after.run)
        assertTrue(!after.going)
        assertEquals(b.turns, after.turns)
        near(maxOf(a.maxSpeed, b.maxSpeed), after.dayMax, 1e-9)
    }
}
