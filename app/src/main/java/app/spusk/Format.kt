package app.spusk

import app.spusk.core.Phase
import app.spusk.core.plural
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object Format {
    private val ru = Locale.forLanguageTag("ru")

    /** m/s to km/h, one decimal: 38,4. */
    fun speed(metersPerSecond: Double): String = String.format(ru, "%.1f", metersPerSecond * 3.6)
    fun int(v: Double) = v.roundToInt().toString()
    fun one(v: Double): String = String.format(ru, "%.1f", v)

    /** Value and unit: 850 м, 1,44 км. */
    fun distance(m: Double) = if (m < 1000) int(m) to "м" else String.format(ru, "%.2f", m / 1000) to "км"

    /** Kilometres without the unit: 1,44. */
    fun km(m: Double): String = String.format(ru, "%.2f", m / 1000)

    /** 4:08, 2:45:08. */
    fun time(ms: Long): String {
        val s = ms / 1000
        return if (s < 3600) String.format(ru, "%d:%02d", s / 60, s % 60)
        else String.format(ru, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    }

    fun clock(t: Long): String = SimpleDateFormat("HH:mm", ru).format(Date(t))
    fun date(t: Long): String = SimpleDateFormat("d MMMM yyyy, EEEE", ru).format(Date(t))
    /** 12 декабря. */
    fun dayMonth(t: Long): String = SimpleDateFormat("d MMMM", ru).format(Date(t))

    /** 12.12. */
    fun numeric(t: Long): String = SimpleDateFormat("dd.MM", ru).format(Date(t))
    fun turns(n: Int) = "$n ${plural(n, "поворот", "поворота", "поворотов")}"
    fun runs(n: Int) = "$n ${plural(n, "спуск", "спуска", "спусков")}"
    fun days(n: Int) = "$n ${plural(n, "день", "дня", "дней")}"
}

fun runTitle(s: TrackState) = when {
    s.current != null -> "Спуск ${s.current.number} · сейчас"
    s.runs.isNotEmpty() -> "Спуск ${s.runs.size} · последний"
    s.phase == Phase.LIFT -> "Подъём"
    else -> "Спусков ещё не было"
}
