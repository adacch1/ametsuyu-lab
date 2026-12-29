package app.chargehub

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The readings of all ports of one device at one moment. [at] is the wall-clock time in milliseconds. */
class LivePoint(val at: Long, val ports: List<Port>) {
    val watts get() = flow(charging = false)

    /** The power that the device delivers, or the power into its battery while it is [charging]. */
    fun flow(charging: Boolean) = ports.filter { if (charging) it.charges else it.output }.sumOf { it.watts }
}

/** The number of values in a small line, one for each [STEP_MS]. Together they cover 5 minutes. */
const val LINE_STEPS = 150
private const val STEP_MS = 2_000L

/** A longer pause between two readings breaks a line. The app asks the CUKTECH charger every 15 s. */
const val GAP_MS = 20_000L

/** Returns the [watts] of the last 5 minutes for a small line. A null value is a gap. The line of a device that is not [live] ends at its last reading. */
fun powerLine(points: List<LivePoint>, now: Long, live: Boolean = true, watts: (LivePoint) -> Double?): List<Double?> {
    // The steps stand on whole multiples, so the line keeps its shape while it moves.
    val last = now / STEP_MS + 1
    val past = points.filter { it.at <= last * STEP_MS }
    var next = 0
    return List(LINE_STEPS) { i ->
        val end = (last - LINE_STEPS + 1 + i) * STEP_MS
        while (next < past.size && past[next].at <= end) next++
        val gap = if (live || next < past.size) GAP_MS else STEP_MS
        past.getOrNull(next - 1)?.takeIf { it.at > end - gap }?.let(watts)
    }
}

/**
 * Drops the start without readings, so that the line is as wide as its place soon after the app starts. The last 30 s always
 * stay, and the line is level there until its first reading, because a short piece alone does not look like a line.
 */
fun List<Double?>.filled(): List<Double?> {
    val first = indexOfFirst { it != null }.coerceAtLeast(0)
    return mapIndexed { i, watts -> if (i < first) this[first] else watts }.drop(first.coerceAtMost((size - 15).coerceAtLeast(0)))
}

/** Whether power flowed at any time in this line. Without power, there is no line, because a flat one says nothing. */
val List<Double?>.flowed get() = any { (it ?: 0.0) >= 0.05 }

/** Calms the noise: each value becomes the average of up to [steps] values before and after it. The line still ends at the last reading. */
fun List<Double?>.smooth(steps: Int = 2) = indices.map { i ->
    val reach = (1..steps).takeWhile { getOrNull(i - it) != null && getOrNull(i + it) != null }.size
    this[i]?.let { subList(i - reach, i + reach + 1).filterNotNull().average() }
}

/** Returns the line for [delivered]. [live] gives the readings of the device at an address. */
fun totalLine(devices: List<DeviceUi>, now: Long, live: (String) -> List<LivePoint>): List<Double?> {
    val (cables, others) = devices.partition { it.model == Model.CUK_CABLE }
        .toList().map { list -> list.map { d -> powerLine(live(d.address), now, d.live) { it.watts } } }
    return List(LINE_STEPS) { i ->
        val sources = others.mapNotNull { it[i] }
        (sources + cables.mapNotNull { it[i] }.filter { !fed(it, sources) }).takeIf { it.isNotEmpty() }?.sum()
    }
}

/** Returns the line for the power into the batteries of all [devices]. */
fun chargeLine(devices: List<DeviceUi>, now: Long, live: (String) -> List<LivePoint>): List<Double?> {
    val lines = devices.map { d -> powerLine(live(d.address), now, d.live) { it.flow(charging = true) } }
    return List(LINE_STEPS) { i -> lines.mapNotNull { it[i] }.takeIf { it.isNotEmpty() }?.sum() }
}

/** The energy of one port in one minute or one day. [time] counts minutes or days since 1970. */
data class Slice(val address: String, val port: String, val time: Long, val wattHours: Double, val peak: Double, val input: Boolean)

/** Whether the CUKTECH cable measured this. It passes on the energy of a charger, so a sum with both would count it twice. */
val Slice.passes get() = port.startsWith("Out ")

/** Adds up the slices of each port. The port with the most energy comes first. */
fun List<Slice>.byPort(): List<Slice> = groupBy { it.address to it.port }.values
    .map { it.reduce { a, b -> a.copy(wattHours = a.wattHours + b.wattHours, peak = maxOf(a.peak, b.peak)) } }
    .sortedByDescending { it.wattHours }

/**
 * Puts the sums of those [days] in front of the minutes that have no minutes any more. Ametsuyu Lab keeps minutes for five
 * weeks only, and a file for a longer time has to have all the energy.
 */
fun List<Slice>.withDays(days: List<Slice>, zone: ZoneId): List<Slice> {
    fun day(minute: Slice) = Instant.ofEpochSecond(minute.time * 60).atZone(zone).toLocalDate().toEpochDay()
    val first = firstOrNull()?.let(::day) ?: Long.MAX_VALUE
    // The oldest day can have lost its first hours. Then its sum takes the place of its minutes.
    val oldest = takeWhile { day(it) == first }
    val whole = oldest.sumOf { it.wattHours } >= days.filter { it.time == first }.sumOf { it.wattHours } * 0.999
    return days.filter { it.time < first || !whole && it.time == first }.map { it.copy(time = LocalDate.ofEpochDay(it.time).atStartOfDay(zone).toEpochSecond() / 60) } +
        if (whole) this else drop(oldest.size)
}

/** Adds up the energy between readings. */
class EnergyMeter(private val maxGapMs: Long = 15_000) {
    private var at = 0L
    private var watts = 0.0
    private var started = false

    /**
     * Returns the watt-hours since the reading before this one. [now] is in milliseconds of a clock
     * that never goes back. A long gap adds nothing, because the power in between is unknown.
     */
    fun add(now: Long, watts: Double): Double {
        val gap = now - at
        val wh = if (started && gap in 1..maxGapMs) (this.watts + watts) / 2 * gap / 3_600_000 else 0.0
        at = now
        this.watts = watts
        started = true
        return wh
    }
}

/** The label of the port that only measures the power into a cable. */
const val INPUT = "Input"

private const val KEEP_MINUTES = 35L * 24 * 60

/** Stores the energy of every port: each minute for five weeks, and each day without a limit. */
class History(context: Context) {
    /** Counts up when new minutes reach the database. */
    val version = MutableStateFlow(0)

    /** Counts up with every reading. */
    val ticks = MutableStateFlow(0)

    private class Bucket(var wattHours: Double = 0.0, var peak: Double = 0.0, var input: Boolean = false)

    private val meters = HashMap<Pair<String, String>, EnergyMeter>()
    private val buckets = HashMap<Pair<String, String>, Bucket>()
    private var minute = 0L
    private val live = HashMap<String, ArrayDeque<LivePoint>>()

    private val db = object : SQLiteOpenHelper(context, "history.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            for (table in listOf("minute", "day")) {
                db.execSQL(
                    "CREATE TABLE $table (address TEXT, port TEXT, time INTEGER, wh REAL, peak REAL, input INTEGER, " +
                        "PRIMARY KEY (address, port, time)) WITHOUT ROWID",
                )
                db.execSQL("CREATE INDEX ${table}_time ON $table (time)")
            }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    /** Records one reading of [device]. [now] is a clock that never goes back, and [wall] is the time of day. */
    @Synchronized
    fun record(device: DeviceUi, now: Long, wall: Long) {
        val points = live.getOrPut(device.address, ::ArrayDeque)
        points += LivePoint(wall, device.ports)
        while (points.size > LIVE_POINTS) points.removeFirst()

        val thisMinute = wall / 60_000
        if (thisMinute != minute) {
            flush()
            minute = thisMinute
        }
        for (port in device.ports) {
            // A port of a power bank can change its direction, and each direction has its own sum.
            val key = device.address to if (port.charges) "${port.label} in" else port.label
            val bucket = buckets.getOrPut(key, ::Bucket)
            bucket.wattHours += meters.getOrPut(key) { EnergyMeter() }.add(now, port.watts)
            bucket.peak = maxOf(bucket.peak, port.watts)
            bucket.input = !port.output
        }
        ticks.update { it + 1 }
    }

    /** Writes the current minute to the database. */
    @Synchronized
    fun flush() {
        val full = buckets.filterValues { it.wattHours > 0 }
        if (full.isNotEmpty()) {
            val day = Instant.ofEpochMilli(minute * 60_000).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
            val w = db.writableDatabase
            w.beginTransaction()
            try {
                for ((key, b) in full) for ((table, time) in listOf("minute" to minute, "day" to day)) {
                    w.execSQL(
                        "INSERT INTO $table VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (address, port, time) " +
                            "DO UPDATE SET wh = wh + excluded.wh, peak = MAX(peak, excluded.peak), input = excluded.input",
                        arrayOf<Any>(key.first, key.second, time, b.wattHours, b.peak, if (b.input) 1 else 0),
                    )
                }
                w.delete("minute", "time < ?", arrayOf((minute - KEEP_MINUTES).toString()))
                w.setTransactionSuccessful()
            } finally {
                w.endTransaction()
            }
            version.update { it + 1 }
        }
        buckets.clear()
    }

    /** Returns up to 15 minutes of one-second readings. */
    @Synchronized
    fun live(address: String): List<LivePoint> = live[address]?.toList().orEmpty()

    fun minutes(from: Long, to: Long) = read("minute", from, to)

    fun days(from: Long, to: Long) = read("day", from, to)

    private fun read(table: String, from: Long, to: Long): List<Slice> =
        db.readableDatabase.rawQuery(
            "SELECT address, port, time, wh, peak, input FROM $table WHERE time BETWEEN ? AND ? ORDER BY time",
            arrayOf(from.toString(), to.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Slice(c.getString(0), c.getString(1), c.getLong(2), c.getDouble(3), c.getDouble(4), c.getInt(5) == 1))
                }
            }
        }

    @Synchronized
    fun clear() {
        buckets.clear()
        db.writableDatabase.run {
            delete("minute", null, null)
            delete("day", null, null)
        }
        version.update { it + 1 }
    }

    private companion object {
        const val LIVE_POINTS = 900
    }
}

/** Quotes a value for a CSV cell. */
private fun cell(text: String) = if (text.any { it in ",\"\n" }) "\"" + text.replace("\"", "\"\"") + "\"" else text

/** Returns one-second readings as CSV lines. */
fun liveCsv(name: String, points: List<LivePoint>): Sequence<String> = sequence {
    yield("time,device,port,volts,amps,watts,direction")
    for (point in points) for (p in point.ports) {
        val time = Instant.ofEpochMilli(point.at)
        yield("$time,${cell(name)},${p.label},%.3f,%.3f,%.2f,%s".format(java.util.Locale.ROOT, p.volts, p.amps, p.watts, if (p.output) "out" else "in"))
    }
}

/** Returns stored minutes as CSV lines. [name] gives the name of a device from its address. */
fun historyCsv(slices: List<Slice>, name: (String) -> String): Sequence<String> = sequence {
    yield("time,device,port,watt_hours,peak_watts,direction")
    for (s in slices) {
        val time = Instant.ofEpochSecond(s.time * 60)
        yield("$time,${cell(name(s.address))},${s.port},%.4f,%.2f,%s".format(java.util.Locale.ROOT, s.wattHours, s.peak, if (s.input) "in" else "out"))
    }
}
