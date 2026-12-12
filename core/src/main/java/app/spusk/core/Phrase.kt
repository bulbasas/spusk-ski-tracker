package app.spusk.core

import kotlin.math.roundToInt

/** What the voice says after a run. [record]: it was the fastest run of the season. */
fun runPhrase(run: RunStats, withTurns: Boolean, record: Boolean = false): String {
    val avg = (run.avgSpeed * 3.6).roundToInt()
    val max = (run.maxSpeed * 3.6).roundToInt()
    val km = plural(max, "километр", "километра", "километров")
    val turns = if (withTurns) " ${run.turns} ${plural(run.turns, "поворот", "поворота", "поворотов")}." else ""
    return "Спуск ${run.number}. Средняя скорость $avg, максимальная $max $km в час.$turns${if (record) " Рекорд сезона." else ""}"
}
