package app.spusk.wear

import app.spusk.core.Day
import app.spusk.core.Phase
import app.spusk.core.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** A made-up morning on the wrist: a lift, a run with wide turns, a lift again. */
class RecorderTest {
    private val recorder = Recorder()
    private val track = mutableListOf<Sample>()
    private var t = 1_797_000_000_000L
    private var x = 0.0 // m to the east
    private var y = 0.0 // m to the north
    private var alt = 1500.0

    private fun step(speed: Double, course: Double, climb: Double, bearing: Double? = course, withSpeed: Boolean = true) {
        t += 1000
        x += speed * sin(Math.toRadians(course))
        y += speed * cos(Math.toRadians(course))
        alt += climb
        val lat = 46.0 + y / 111_320.0
        val lon = 7.0 + x / (111_320.0 * cos(Math.toRadians(46.0)))
        recorder.fix(t, lat, lon, alt, baro = alt, speed = speed.takeIf { withSpeed }, acc = 4.0, bearing = bearing)
            ?.let { track += it }
    }

    private fun stand(seconds: Int) = repeat(seconds) { step(0.0, 0.0, 0.0, bearing = null) }
    private fun lift(seconds: Int) = repeat(seconds) { step(4.0, 0.0, 1.5) }

    /** Down the hill to the south, swinging 35 degrees to each side: [turns] turns. */
    private fun ski(turns: Int, each: Int = 6, given: Boolean = true) = repeat(turns) { turn ->
        val side = if (turn % 2 == 0) 35.0 else -35.0
        repeat(each) { step(12.0, 180.0 + side, -2.5, bearing = (180.0 + side).takeIf { given }, withSpeed = given) }
    }

    @Test fun `a run on the wrist is counted as on the phone`() {
        stand(30)
        lift(200)
        stand(20)
        ski(turns = 20)
        val going = recorder.state(t, fresh = true)
        assertEquals(Phase.RUN, going.phase)
        assertTrue(going.going)
        assertEquals(1, going.run)
        assertEquals(12.0, going.speed!!, 1e-9)
        assertNull(recorder.state(t, fresh = false).speed)
        stand(40)
        lift(60)
        val state = recorder.state(t, fresh = true)
        assertEquals(Phase.LIFT, state.phase)
        assertEquals(1, state.run)
        assertTrue(!state.going)
        assertEquals(12.0, state.avg, 0.5)
        assertEquals(12.0, state.max, 0.5)
        assertEquals(20.0, state.turns.toDouble(), 2.0)
        assertEquals(state.max, state.dayMax, 1e-9)

        // the track that goes to the phone gives the same run there
        val day = Day.of(track)!!
        val end = recorder.finish(t)
        assertTrue(!end.recording)
        assertEquals(1, day.runs.size)
        assertEquals(end.turns, day.runs[0].turns)
        assertEquals(end.max, day.runs[0].maxSpeed, 1e-9)
        assertEquals(end.avg, day.runs[0].avgSpeed, 1e-9)
    }

    @Test fun `without speed and course from the receiver they come from the way`() {
        stand(30)
        lift(200)
        stand(20)
        ski(turns = 20, given = false)
        stand(40)
        lift(60)
        val state = recorder.state(t, fresh = true)
        assertEquals(1, state.run)
        assertEquals(12.0, state.avg, 0.6)
        assertEquals(20.0, state.turns.toDouble(), 2.0)
    }

    @Test fun `an interrupted track goes on`() {
        stand(30)
        lift(200)
        stand(20)
        ski(turns = 10)
        val again = Recorder()
        again.restore(track.asSequence())
        assertNotNull(again.last)
        assertEquals(recorder.state(t, true), again.state(t, true))
        assertNull(again.fix(t, 46.0, 7.0, alt, alt, 1.0, 4.0, null)) // a fix out of order
    }
}
