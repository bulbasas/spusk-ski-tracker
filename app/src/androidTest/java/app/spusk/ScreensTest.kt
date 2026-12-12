package app.spusk

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.spusk.core.Sample
import app.spusk.core.TrackFormat
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Opens the app with four made-up ski days in its history and takes a picture of every screen that
 * shows a finished day: the table, the map with and without the internet, the charts, the season,
 * the start screen with the import and the export.
 */
@RunWith(AndroidJUnit4::class)
class ScreensTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun screens() {
        waitFor("Сезон 2026/27")
        shot("01-start")
        list().performScrollToNode(hasText("Сохранить все"))
        shot("02-start-import-export")

        list().performScrollToNode(hasText("12 декабря 2026", substring = true))
        rule.onNode(hasText("12 декабря 2026", substring = true)).performClick()
        waitFor("Отправить GPX")
        rule.onNodeWithText("Спуски").performClick()
        waitFor("4 спуска")
        waitFor("Поездка на машине")
        shot("03-day-runs")

        rule.onNodeWithText("Таблица").performClick()
        waitFor("Σ")
        waitFor("время")
        shot("04-day-table")

        // without the internet: the track alone
        mapBackground = false
        rule.onNodeWithText("Карта").performClick()
        waitFor("подъём")
        Thread.sleep(4000)
        shot("05-day-map-offline")

        rule.onNodeWithText("График").performClick()
        waitFor("Высота, м")
        waitFor("Скорость, км/ч")
        shot("06-day-chart")

        mapBackground = true
        rule.onNodeWithText("Карта").performClick()
        waitFor("подъём")
        Thread.sleep(15_000) // the map loads
        shot("07-day-map")

        // a run that should not count goes away and comes back
        rule.onNodeWithText("Спуски").performClick()
        rule.onNodeWithText("Спуск 4").performScrollTo().performTouchInput { longClick() }
        waitFor("Не считать спуск")
        shot("08-day-run-menu")
        rule.onNodeWithText("Не считать спуск").performClick()
        waitFor("3 спуска")
        rule.onNodeWithText("Вернуть убранные спуски: 1").performScrollTo()
        shot("09-day-run-removed")
        rule.onNodeWithText("Вернуть убранные спуски: 1").performClick()
        waitFor("4 спуска")
        rule.onNodeWithContentDescription("Назад").performClick()

        waitFor("Начать запись")
        list().performScrollToNode(hasText("Сезон 2026/27", substring = true))
        rule.onNode(hasText("Сезон 2026/27", substring = true)).performClick()
        waitFor("Рекорды")
        waitFor("3 дня")
        shot("10-season")
        rule.onNodeWithText("⌀").performScrollTo()
        shot("11-season-table")
        rule.onNodeWithText("2025/26").performScrollTo().performClick()
        waitFor("Сезон 2025/26")
        waitFor("1 день")
        shot("12-season-before")
        rule.onNodeWithContentDescription("Назад").performClick()

        // Android shows its own windows to send the files and to pick them
        waitFor("Начать запись")
        list().performScrollToNode(hasText("Сохранить все"))
        rule.onNodeWithText("Сохранить все").performClick()
        Thread.sleep(4000)
        shot("13-export")
        back()
        rule.onNodeWithText("Импорт").performClick()
        Thread.sleep(4000)
        shot("14-import")
        back()
    }

    private fun list() = rule.onNode(hasScrollAction())

    private fun waitFor(text: String) = rule.waitUntil(20_000) {
        rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun back() {
        instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        Thread.sleep(2000)
    }

    /** The whole screen as the user sees it, the map included. */
    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(700)
        val picture = instrumentation.uiAutomation.takeScreenshot()
        File(screens, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

        /** Gradle copies this folder from the emulator after the test. */
        private val screens: File by lazy {
            val asked = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            (asked?.let(::File) ?: File(instrumentation.targetContext.getExternalFilesDir(null), "screens")).apply { mkdirs() }
        }

        /** The history is written before the app starts. */
        @BeforeClass
        @JvmStatic
        fun history() {
            val context = instrumentation.targetContext
            val tracks = File(context.filesDir, "tracks").apply { deleteRecursively(); mkdirs() }
            fun write(time: String, day: Hill) = File(tracks, time.replace(' ', '_').replace(':', '-') + "-00.csv")
                .writeText((listOf(TrackFormat.HEADER) + day.samples.map(TrackFormat::line)).joinToString("\n") + "\n")

            // the road to the mountain, four runs from two lifts, the road home
            write(
                "2026-12-12 09:30",
                Hill("2026-12-12 09:30").at(-7000.0, -4200.0, 1250.0).go(0.0, 0.0, 17.0, 310.0).stand(120)
                    .go(900.0, 1300.0, 5.0, 420.0).stand(20).ski(0.0, 0.0, 12.0, -420.0, wave = 120.0).stand(60)
                    .go(-1100.0, 1000.0, 5.0, 380.0).stand(15).ski(0.0, 0.0, 16.0, -380.0, wave = 90.0).stand(45)
                    .go(900.0, 1300.0, 5.0, 420.0).stand(30).ski(0.0, 0.0, 9.0, -420.0, wave = 200.0).stand(600)
                    .go(-1100.0, 1000.0, 5.0, 380.0).stand(15).ski(0.0, 0.0, 14.0, -380.0, wave = 60.0).stand(90)
                    .go(-7000.0, -4200.0, 17.0, -310.0).stand(30),
            )
            write(
                "2026-12-05 10:05",
                Hill("2026-12-05 10:05").stand(60)
                    .go(900.0, 1300.0, 5.0, 420.0).stand(20).ski(0.0, 0.0, 11.0, -420.0, wave = 150.0).stand(60)
                    .go(900.0, 1300.0, 5.0, 420.0).stand(20).ski(0.0, 0.0, 13.0, -420.0, wave = 100.0).stand(60)
                    .go(-1100.0, 1000.0, 5.0, 380.0).stand(15).ski(0.0, 0.0, 15.0, -380.0, wave = 80.0).stand(60),
            )
            write(
                "2026-03-07 11:20",
                Hill("2026-03-07 11:20").stand(60)
                    .go(-1100.0, 1000.0, 5.0, 380.0).stand(15).ski(0.0, 0.0, 18.0, -380.0, wave = 70.0).stand(60)
                    .go(900.0, 1300.0, 5.0, 420.0).stand(20).ski(0.0, 0.0, 10.0, -420.0, wave = 140.0).stand(60),
            )

            // a day of another app comes through the import: no barometer and no turns there
            val other = Hill("2026-11-28 12:00", barometer = false).stand(60)
                .go(900.0, 1300.0, 5.0, 420.0).stand(20).ski(0.0, 0.0, 12.0, -420.0, wave = 110.0).stand(60)
                .go(900.0, 1300.0, 5.0, 420.0).stand(20).ski(0.0, 0.0, 14.0, -420.0, wave = 90.0).stand(60)
            val gpx = File(context.cacheDir, "other.gpx")
            gpx.bufferedWriter().use { TrackFormat.writeGpx(other.samples.asSequence(), "Other", it) }
            assertEquals(1, Sessions.add(context, listOf(Uri.fromFile(gpx))))
            assertEquals("the same day is not added twice", 0, Sessions.add(context, listOf(Uri.fromFile(gpx))))
            assertEquals(listOf(4, 3, 2, 2), Sessions.list(context).map { it.runs.size })
        }
    }
}

/** A made-up day on a hill with two lifts above Corvara. Distances are metres east and north of the base. */
private class Hill(start: String, private val barometer: Boolean = true) {
    val samples = mutableListOf<Sample>()
    private var t = checkNotNull(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(start)).time
    private var x = 0.0
    private var y = 0.0
    private var alt = 1560.0
    private var turns = 0

    fun at(x: Double, y: Double, alt: Double) = apply {
        this.x = x
        this.y = y
        this.alt = alt
    }

    private fun fix(speed: Double) {
        t += 1000
        samples += Sample(
            t = t,
            lat = LAT + y / 111_195.0,
            lon = LON + x / (111_195.0 * cos(Math.toRadians(LAT))),
            alt = alt,
            baro = if (barometer) alt + 37 else null,
            speed = speed,
            acc = 5.0,
            turns = turns,
        )
    }

    fun stand(seconds: Int) = apply { repeat(seconds) { fix(0.0) } }

    /** Straight to a point at an even speed: a lift or a road. [climb] is the whole change of the altitude. */
    fun go(toX: Double, toY: Double, speed: Double, climb: Double) = move(toX, toY, climb, 0.0) { speed }

    /** Down in arcs, [wave] metres to each side, slow at the ends and fast in the middle. */
    fun ski(toX: Double, toY: Double, speed: Double, climb: Double, wave: Double) =
        move(toX, toY, climb, wave) { f -> speed * (0.45 + 0.85 * sin(PI * f)) }

    private fun move(toX: Double, toY: Double, climb: Double, wave: Double, speed: (Double) -> Double) = apply {
        val fromX = x
        val fromY = y
        val fromAlt = alt
        val length = hypot(toX - fromX, toY - fromY)
        var done = 0.0
        while (done < length) {
            val v = speed(done / length)
            done = min(length, done + v)
            val f = done / length
            val side = wave * sin(f * PI * 5) * sin(f * PI)
            x = fromX + (toX - fromX) * f - side * (toY - fromY) / length
            y = fromY + (toY - fromY) * f + side * (toX - fromX) / length
            alt = fromAlt + climb * f
            if (wave > 0 && samples.size % 5 == 0) turns++
            fix(v)
        }
    }

    private companion object {
        const val LAT = 46.5405
        const val LON = 11.8725
    }
}
