package app.chargehub

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

fun watts(w: Double) = (if (w >= 99.95) "%.0f W" else "%.1f W").format(w)

/** Whole watts are calmer in a list of ports, and the page of the device shows the rest. */
fun calmWatts(w: Double) = if (w >= 10) "%.0f W".format(w) else watts(w)

/** The voltage levels of USB-C. The meter has one step for each of them. */
val LEVELS = listOf(5, 9, 12, 15, 20, 28)

/** The current that fills the meter. No USB-C cable carries more. */
const val MAX_AMPS = 5.0

/** The number of steps that [volts] lights. A long cable costs some voltage, so a level counts a little early. */
fun voltSteps(volts: Double) = LEVELS.count { volts >= it - 0.8 }

/** Names the level of [volts]. Between two levels, it shows the voltage with one decimal. */
fun voltText(volts: Double) = LEVELS.find { abs(volts - it) <= 0.3 }?.let { "$it V" } ?: "%.1f V".format(volts)

fun ampText(amps: Double) = "%.1f A".format(amps)

fun energy(wattHours: Double) = when {
    wattHours >= 1000 -> "%.2f kWh".format(wattHours / 1000)
    wattHours >= 10 -> "%.0f Wh".format(wattHours)
    else -> "%.1f Wh".format(wattHours)
}

private val UNIT = Regex("(?<=\\d) (?=(?:kWh|Wh|W|V|A|h|min|s)\\b|%|°C)|(?<=\\d W) (?=(?:in|out)\\b)")

/** Keeps each number on one line with its unit, and with "in" or "out", also when the text wraps. */
fun String.glued() = replace(UNIT, "\u00A0")

/** Formats a time span with its two largest units. */
fun duration(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = seconds % 60
    return when {
        h > 0 && m > 0 -> "$h h $m min"
        h > 0 -> "$h h"
        // Seconds matter only when little time is left.
        m >= 10 || (m > 0 && s == 0) -> "$m min"
        m > 0 -> "$m min $s s"
        else -> "$s s"
    }
}

/** Formats [minute] of the day the way the phone shows the time. */
fun clock(minute: Int): String =
    LocalTime.of(minute / 60, minute % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

/** Formats [wattHours] at [price] for one kilowatt-hour, or returns null without a price. */
fun cost(wattHours: Double, price: Float, currency: String): String? {
    if (price <= 0) return null
    val amount = wattHours / 1000 * price
    // Currencies with large numbers, such as KRW, have no useful decimals.
    return (if (price >= 100) "%,.0f %s" else "%,.2f %s").format(amount, currency).trim()
}

/** Returns the distance between grid lines so that about [lines] of them cover [max]. */
fun gridStep(max: Double, lines: Int = 4): Double {
    if (max <= 0) return 1.0
    val raw = max / lines
    val power = 10.0.pow(floor(log10(raw)))
    return power * listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * power >= raw * 0.999 }
}

/** Returns the top of the axis for [max]: the next grid line. */
fun gridTop(max: Double, lines: Int = 4): Double = gridStep(max, lines).let { maxOf(ceil(max / it - 0.001), 1.0) * it }
