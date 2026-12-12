package app.spusk.core

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** One recording as the season sees it. */
data class DayStats(val start: Long, val runs: List<RunStats>)

data class Record(val value: Double, val at: Long)

/** A winter: July to June, so that it is not cut in two at the New Year. */
class Season private constructor(
    val year: Int, // 2026 is the winter 2026/27
    recordings: List<DayStats>,
    zone: ZoneId,
) {
    /** The newest first. */
    val recordings: List<DayStats> = recordings.sortedByDescending { it.start }

    /** Calendar days with at least one run. */
    val days: Int
    val totals: Totals
    val fastest: Record?    // m/s, one run
    val longestRun: Record? // m
    val biggestDay: Record? // m of vertical in one calendar day
    val mostRuns: Record?   // runs in one calendar day

    val name: String get() = "$year/" + String.format(Locale.US, "%02d", (year + 1) % 100)

    init {
        val runs = recordings.flatMap { it.runs }
        val byDay = runs.groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }
        fun best(value: (RunStats) -> Double) = runs.maxByOrNull(value)?.let { Record(value(it), it.start) }
        fun bestDay(value: (List<RunStats>) -> Double) =
            byDay.values.maxByOrNull(value)?.let { Record(value(it), it[0].start) }
        days = byDay.size
        totals = Totals(runs)
        fastest = best { it.maxSpeed }
        longestRun = best { it.distance }
        biggestDay = bestDay { Totals(it).vertical }
        mostRuns = bestDay { it.size.toDouble() }
    }

    companion object {
        /** The seasons of all the recordings, the newest first. */
        fun all(recordings: List<DayStats>, zone: ZoneId = ZoneId.systemDefault()): List<Season> =
            recordings.groupBy { year(it.start, zone) }
                .map { (year, list) -> Season(year, list, zone) }
                .sortedByDescending { it.year }

        fun year(t: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
            val date = Instant.ofEpochMilli(t).atZone(zone)
            return date.year - if (date.monthValue < 7) 1 else 0
        }
    }
}
