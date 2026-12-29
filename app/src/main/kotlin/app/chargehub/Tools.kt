package app.chargehub

import org.json.JSONArray
import org.json.JSONObject

/** One second of a recording. */
class Point(val second: Int, val watts: Double, val volts: Double, val amps: Double, val celsius: Int? = null)

/** The result of a benchmark. [dropAt] is the second at which the power fell and stayed low, or null. */
class Benchmark(
    val seconds: Int,
    val wattHours: Double,
    val average: Double,
    val peak: Double,
    /** The best average over [WINDOW] seconds, or null without so many seconds in a row. A device can hold this power. */
    val sustained: Double?,
    val dropAt: Int?,
    val afterDrop: Double?,
    val hottest: Int?,
) {
    companion object {
        const val WINDOW = 30

        /** A fall below this share of the sustained power counts as a drop. */
        private const val DROP = 0.75

        /** The app asks a quiet device every 15 s. Nobody knows the power during a longer pause. */
        private const val PAUSE = 20

        /** Returns null when [points] are too short to judge. */
        fun of(points: List<Point>): Benchmark? {
            // What was measured up to each point, in watt-seconds and in seconds, and the first point after the last pause.
            val energy = DoubleArray(points.size)
            val time = IntArray(points.size)
            val start = IntArray(points.size)
            for (i in 1..points.lastIndex) {
                val (a, b) = points[i - 1] to points[i]
                val step = b.second - a.second
                val known = step <= PAUSE
                energy[i] = energy[i - 1] + if (known) (a.watts + b.watts) / 2 * step else 0.0
                time[i] = time[i - 1] + if (known) step else 0
                start[i] = if (known) start[i - 1] else i
            }
            if (points.isEmpty() || time.last() <= 0) return null
            // The average of each window, with the index of its first point.
            var from = 0
            val windows = buildList {
                for (i in points.indices) {
                    while (from < i && points[i].second - points[from + 1].second >= WINDOW) from++
                    val length = points[i].second - points[from].second
                    if (length >= WINDOW && from >= start[i]) add(from to (energy[i] - energy[from]) / length)
                }
            }
            val best = windows.maxOfOrNull { it.second }
            // A drop is lasting: every later window stays low.
            val low = windows.drop(windows.indexOfLast { it.second >= best!! * DROP } + 1)
            return Benchmark(
                seconds = points.last().second - points.first().second,
                wattHours = energy.last() / 3600,
                average = energy.last() / time.last(),
                peak = points.maxOf { it.watts },
                sustained = best,
                dropAt = low.firstOrNull()?.let { points[it.first].second - points.first().second },
                afterDrop = low.map { it.second }.average().takeIf { low.isNotEmpty() },
                hottest = points.mapNotNull { it.celsius }.maxOrNull(),
            )
        }
    }
}

enum class Grade { GOOD, FAIR, POOR }

/**
 * The result of a cable check.
 *
 * @property ripple the difference between the highest and the lowest voltage, in volts.
 * @property milliohms the resistance of the cable, or null when nothing measures the far end.
 */
class CableCheck(val watts: Double, val volts: Double, val amps: Double, val ripple: Double, val milliohms: Double?, val grade: Grade) {
    companion object {
        /**
         * Judges a cable from at least five seconds of readings.
         *
         * @param farEnd the voltage at the other end of the cable. The CUKTECH cable measures it.
         * @return null when the load is too small to stress the cable.
         */
        fun of(points: List<Point>, farEnd: Double? = null): CableCheck? {
            if (points.size < 5) return null
            val volts = points.map { it.volts }.average()
            val amps = points.map { it.amps }.average()
            if (amps < 0.5 || volts < 4) return null
            val ripple = points.maxOf { it.volts } - points.minOf { it.volts }
            val drop = farEnd?.let { maxOf(0.0, volts - it) }
            val ohms = drop?.let { it / amps * 1000 }
            val share = ripple / volts
            val grade = when {
                share > 0.05 || (ohms ?: 0.0) > 250 -> Grade.POOR
                share > 0.02 || (ohms ?: 0.0) > 150 -> Grade.FAIR
                else -> Grade.GOOD
            }
            return CableCheck(points.map { it.watts }.average(), volts, amps, ripple, ohms, grade)
        }
    }
}

/** A likely reason for a slow charge, and what to do. */
class Finding(val reason: String, val advice: String)

/** Lists the likely reasons for a slow charge on port [index], the strongest first. */
fun slowCharge(device: DeviceUi, index: Int): List<Finding> {
    val port = device.ports.getOrNull(index) ?: return emptyList()
    if (port.on == false) return listOf(Finding("${port.label} is off.", "Turn the port on."))
    if (port.watts < 0.5) {
        return listOf(Finding("Nothing draws power from ${port.label}.", "Plug the device in again, and check both ends of the cable."))
    }
    val found = mutableListOf<Finding>()
    device.fault?.let { found += Finding(it, "Let the device cool down, or unplug the affected port.") }
    if (port.volts < 6 && port.watts < 16) {
        found += Finding(
            "${port.label} runs at %.0f V, the slowest level.".format(port.volts),
            "The device and the port did not agree on a faster protocol. Try another cable, and then another port.",
        )
    }
    if (port.cable?.contains("60 W") == true && port.watts > 45) {
        found += Finding("The cable carries 60 W at most.", "Use a cable that is marked 5 A, 100 W, or 240 W.")
    }
    val custom = device.control("mode").let { it is Control.Choice && it.options.any { o -> o.first == it.value && o.second == "Custom" } }
    val limit = device.limits?.limits?.filter { !it.input }?.getOrNull(index)
    if (custom && limit != null && port.watts > limit.watts * 0.8) {
        found += Finding("The custom mode limits ${port.label} to ${limit.watts} W.", "Raise the limit, or select the AI mode.")
    }
    val others = device.ports.filterIndexed { i, p -> i != index && p.output }.sumOf { it.watts }
    val total = device.limits?.totalOut
    if (total != null && others + port.watts > total * 0.85) {
        found += Finding("The other ports use %.0f W of %d W.".format(others, total), "Unplug a device, or give ${port.label} priority.")
    }
    device.celsius?.takeIf { it >= 45 }?.let { found += Finding("The device is at $it °C and can slow down.", "Move it to a cooler place.") }
    port.batteryPercent?.takeIf { it >= 80 }?.let {
        found += Finding("The battery is at $it %.", "Batteries charge slowly above 80 %. This is normal.")
    }
    return found.ifEmpty {
        listOf(Finding("Nothing limits this charge.", "The connected device sets this power itself."))
    }
}

/** Estimates the full energy of a battery from a partial charge or discharge. Returns null below a 10 % change. */
fun fullEnergy(fromPercent: Int, toPercent: Int, wattHours: Double): Double? {
    val change = Math.abs(toPercent - fromPercent)
    return if (change < 10 || wattHours <= 0) null else wattHours * 100 / change
}

/** A stored result of a cable check. [at] is the wall-clock time in milliseconds. */
data class SavedCable(val name: String, val at: Long, val watts: Double, val ripple: Double, val milliohms: Double?, val grade: Grade)

fun List<SavedCable>.toJson(): String = JSONArray(
    map {
        JSONObject().put("n", it.name).put("t", it.at).put("w", it.watts).put("r", it.ripple).put("o", it.milliohms).put("g", it.grade.name)
    },
).toString()

fun savedCables(json: String): List<SavedCable> = JSONArray(json).let { a ->
    List(a.length()) {
        val o = a.getJSONObject(it)
        SavedCable(
            o.getString("n"), o.getLong("t"), o.getDouble("w"), o.getDouble("r"),
            if (o.isNull("o")) null else o.getDouble("o"), Grade.valueOf(o.getString("g")),
        )
    }
}

/** The part of the power that arrives if one of two ports feeds the other one, or null if that is impossible. */
fun efficiency(a: Pair<DeviceUi, Port>, b: Pair<DeviceUi, Port>): Double? {
    if (a.second.output == b.second.output) return null
    val (taker, giver) = if (a.second.output) b to a else a to b
    // The input of a cable feeds its own outputs. A power bank has a battery between its ports.
    val same = taker.first.address == giver.first.address
    if (same && taker.first.model != Model.CUK_CABLE) return null
    val (from, to) = if (same) taker.second.watts to giver.second.watts else giver.second.watts to taker.second.watts
    return (to / from).takeIf { from > 1 && it <= 1 }
}

/**
 * The voltage at the other end of a cable that starts at the device with this [address], if the CUKTECH cable measures it there.
 * Then the same current flows into the CUKTECH cable, and the voltage is a little lower.
 */
fun farEnd(devices: List<DeviceUi>, address: String, points: List<Point>): Double? {
    val input = devices.find { it.live && it.model == Model.CUK_CABLE && it.address != address }?.ports?.find { !it.output } ?: return null
    val (volts, amps) = points.map { it.volts }.average() to points.map { it.amps }.average()
    return input.volts.takeIf { input.amps > 0.3 && Math.abs(input.amps - amps) < amps * 0.15 && volts - it in -0.2..1.5 }
}
