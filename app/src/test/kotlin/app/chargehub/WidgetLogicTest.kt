package app.chargehub

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Locale

private const val NOW = 1_800_000_000_000L

/** Preferences that hold [values]. */
private fun prefs(vararg values: Pair<String, Any?>): SharedPreferences {
    val map = mapOf(*values)
    return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
        if (method.name == "contains") map[args[0]] != null else map[args[0]] ?: args[1]
    } as SharedPreferences
}

private fun device(model: Model, watts: Double = 10.0, link: Link = Link.LIVE, name: String = model.short) =
    DeviceUi(model.name, name, model.kind, model, link, ports = listOf(Port("C1", 20.0, watts / 20, watts)))

/** One reading of [watts] for each second from [from] to [to], both in seconds before [NOW]. */
private fun readings(from: Int, to: Int, watts: Double) =
    (from downTo to).map { LivePoint(NOW - it * 1000L, listOf(Port("C1", 20.0, watts / 20, watts))) }

/** The value of a line from [seconds] before its end. */
private fun List<Double?>.at(seconds: Int) = this[lastIndex - seconds / 2]

class WidgetLogicTest {
    init {
        Locale.setDefault(Locale.US)
    }

    @Test
    fun lightsAStepForEachVoltageLevel() {
        val steps = mapOf(0.0 to 0, 4.1 to 0, 4.3 to 1, 5.1 to 1, 8.4 to 2, 9.02 to 2, 12.0 to 3, 15.0 to 4, 20.07 to 5, 27.5 to 6, 48.0 to 6)
        for ((volts, lit) in steps) assertEquals("$volts V", lit, voltSteps(volts))
    }

    @Test
    fun namesTheLevelInsteadOfTheRipple() {
        val texts = mapOf(20.07 to "20 V", 8.72 to "9 V", 5.3 to "5 V", 8.4 to "8.4 V", 20.4 to "20.4 V", 48.0 to "48.0 V")
        for ((volts, text) in texts) assertEquals(text, voltText(volts))
        assertEquals("3.2 A", ampText(3.17))
    }

    @Test
    fun aLineStartsWithTheFirstReading() {
        val line = powerLine(readings(100, 0, 60.0), NOW) { it.watts }
        assertEquals(LINE_STEPS, line.size)
        assertNull(line.at(104))
        assertEquals(60.0, line.at(98)!!, 1e-9)
        assertEquals(60.0, line.last()!!, 1e-9)
        assertTrue(powerLine(emptyList(), NOW) { it.watts }.all { it == null })
    }

    @Test
    fun aLongGapBreaksALine() {
        val line = powerLine(readings(100, 50, 60.0) + readings(20, 0, 30.0), NOW) { it.watts }
        assertEquals(60.0, line.at(52)!!, 1e-9)
        // A short gap in the radio link keeps the last value.
        assertEquals(60.0, line.at(42)!!, 1e-9)
        assertNull(line.at(28))
        assertEquals(30.0, line.at(16)!!, 1e-9)
        assertNull(powerLine(readings(100, 50, 60.0), NOW) { it.watts }.last())
    }

    @Test
    fun aSlowReportKeepsTheLine() {
        // The app asks the CUKTECH charger every 15 s, so its readings can be that far apart.
        val points = (304 downTo 0 step 16).map { LivePoint(NOW - it * 1000L, listOf(Port("C1", 20.0, 3.0, 60.0))) }
        assertEquals(LINE_STEPS, powerLine(points, NOW) { it.watts }.count { it == 60.0 })
    }

    @Test
    fun aLineMovesInWholeSteps() {
        // The power changes every second, so another choice of readings would change the shape.
        val points = (0..600).map { LivePoint(NOW - 400_000 + it * 1000L, listOf(Port("C1", 20.0, 1.0, it.toDouble()))) }
        val line = powerLine(points, NOW) { it.watts }
        assertEquals(line, powerLine(points, NOW + 1_000) { it.watts })
        assertEquals(line.drop(1), powerLine(points, NOW + 2_000) { it.watts }.dropLast(1))
    }

    @Test
    fun aLineEndsWithTheNewestReading() {
        // The newest reading lies between two steps.
        val points = readings(10, 0, 60.0) + LivePoint(NOW + 1_000, listOf(Port("C1", 20.0, 4.5, 90.0)))
        assertEquals(90.0, powerLine(points, NOW + 1_000) { it.watts }.last()!!, 1e-9)
    }

    @Test
    fun theTotalLineCountsTheCableOnce() {
        val charger = device(Model.CHARGER_160)
        val cable = device(Model.CUK_CABLE)
        val points = mapOf(charger.address to readings(60, 0, 50.0), cable.address to readings(200, 0, 48.0))
        val total = totalLine(listOf(charger, cable), NOW) { points.getValue(it) }
        assertEquals(50.0, total.last()!!, 1e-9)
        // Before the charger connected, only the cable measured the power.
        assertEquals(48.0, total.at(150)!!, 1e-9)
        assertNull(total.first())
    }

    @Test
    fun aChargingBankShowsItsInput() {
        val ports = listOf(Port("C1", 20.0, 3.0, 60.0, output = false), Port("A", 5.0, 1.0, 5.0))
        val bank = device(Model.BANK_26K).copy(ports = ports, battery = Battery(67, inWatts = 60.0, outWatts = 5.0))
        assertTrue(bank.charging)
        assertEquals(60.0, bank.flow, 1e-9)
        assertEquals(60.0, LivePoint(NOW, ports).flow(charging = true), 1e-9)
        assertEquals("67 %", bank.value)
        val idle = bank.copy(battery = Battery(67, inWatts = 0.0, outWatts = 5.0))
        assertFalse(idle.charging)
        assertEquals(5.0, idle.flow, 1e-9)
        assertEquals(5.0, LivePoint(NOW, ports).flow(charging = false), 1e-9)
        // The input of a cable only measures the power that its outputs deliver.
        val cable = device(Model.CUK_CABLE).copy(ports = listOf(Port("Out 1", 9.0, 2.0, 18.0), Port(INPUT, 20.0, 1.0, 19.0, output = false)))
        assertFalse(cable.ports.last().charges)
        assertEquals("18.0 W", cable.value)
    }

    @Test
    fun showsTheNameOfTheOwner() {
        fun name(nick: String?) = prefs("devices" to setOf("BB\tANKER\tAnker_1\tBANK_26K"), "nick:BB" to nick).savedDevices().single().name
        assertEquals("Power bank", name(null))
        assertEquals("Power bank", name(""))
        assertEquals("Travel", name("Travel"))
        // The owner can choose the full name of the product, too.
        assertEquals("Anker Prime Power Bank 26K", name("Anker Prime Power Bank 26K"))
        assertTrue(Model.entries.all { it.short.length <= 15 })
    }

    @Test
    fun aLineIsAsWideAsItsPlaceFromTheFirstReading() {
        fun line(seconds: Int, watts: Double) = powerLine(readings(seconds, 0, watts), NOW) { it.watts }.filled()
        // A few seconds after the start, a short piece alone would not look like a line.
        assertEquals(List<Double?>(15) { 60.0 }, line(6, 60.0))
        assertTrue(line(200, 60.0).size > 90)
        assertTrue(line(200, 60.0).none { it == null })
        // A gap between two readings stays a gap, and a line without readings stays empty.
        assertTrue(null in powerLine(readings(200, 150, 60.0) + readings(20, 0, 60.0), NOW) { it.watts }.filled())
        assertTrue(powerLine(emptyList(), NOW) { it.watts }.filled().all { it == null })
        // At 0 W, nobody draws a line. A load of the last 5 minutes still shows.
        assertFalse(line(200, 0.0).flowed)
        assertTrue(powerLine(readings(200, 150, 60.0) + readings(149, 0, 0.0), NOW) { it.watts }.filled().flowed)
    }

    @Test
    fun theStrongestDevicesStayWithoutRoomForAll() {
        val away = device(Model.CHARGER_160, link = Link.FAILED)
        val bank = device(Model.BANK_26K, 27.0)
        val brick = device(Model.CUK_BRICK, 132.0)
        val cable = device(Model.CUK_CABLE, 24.0)
        val all = listOf(away, bank, cable, brick)
        assertEquals(all, all.rank(4))
        assertEquals(listOf(bank, cable, brick), all.rank(3))
        // About the same power must not make two devices change places, so the first one stays.
        assertEquals(listOf(bank, brick), all.rank(2))
        assertEquals(listOf(brick), all.rank(1))
        // A fault is more important than power.
        assertEquals(listOf(cable.copy(fault = "Hot")), listOf(brick, cable.copy(fault = "Hot")).rank(1))
    }

    @Test
    fun readsTheSavedDevicesWithoutAConnection() {
        val devices = prefs(
            "devices" to setOf("BB\tANKER\tAnker_1\tBANK_26K", "AA\tXIAOMI\tnjcuk.cable", "CC\tXIAOMI\tnjcuk.fitting\tCUK_BRICK", "DD\tANKER\tAnker_2", "broken"),
            "nick:BB" to "Travel", "nick:DD" to "", "sealed:CC" to "x",
        ).savedDevices()
        assertEquals(listOf("AA", "BB", "CC", "DD"), devices.map { it.address })
        // Version 0.1 saved no model, and its only Xiaomi device was the cable.
        assertEquals(listOf("CUKTECH cable", "Travel", "CUKTECH charger", "Anker_2"), devices.map { it.name })
        assertEquals(listOf(Link.NEEDS_TOKEN, Link.WAITING, Link.WAITING, Link.WAITING), devices.map { it.link })
    }

    @Test
    fun drawsTheSizesThatTheLauncherReports() {
        // A pixel of a picture is a pixel of the screen only if the size keeps its decimals.
        val exact = listOf(182.67f to 215.33f, 400f to 100f)
        val default = 382f to 215f
        assertEquals(exact, sizesOf(exact, 180, 400, 90, 210, default))
        // An older launcher reports the narrow and the wide side of both orientations.
        assertEquals(listOf(180f to 210f, 400f to 90f), sizesOf(emptyList(), 180, 400, 90, 210, default))
        assertEquals(listOf(default), sizesOf(emptyList(), 0, 0, 0, 0, default))
        assertEquals(listOf(180f to 210f), sizesOf(emptyList(), 180, 0, 0, 210, default))
        assertEquals(listOf(default), sizesOf(listOf(0f to 0f), 0, 0, 0, 0, default))
    }

    @Test
    fun theNotificationPutsNumbersFirst() {
        val charger = device(Model.CHARGER_160, 61.4)
        val bank = device(Model.BANK_26K, 0.0, name = "Anker Prime Power Bank 26K").copy(battery = Battery(64))
        val hot = device(Model.CUK_BRICK, 0.0).copy(fault = "Too hot")
        assertEquals("61.4 W" to listOf("64 % • Power bank", "61.4 W • Anker charger"), headline(listOf(charger, bank)))
        assertEquals("61.4 W" to listOf("Fault • CUKTECH charger", "61.4 W • Anker charger"), headline(listOf(charger, hot)))
        assertEquals("61.4 W" to listOf("C1\u00A061\u00A0W"), headline(listOf(charger, bank.copy(link = Link.FAILED))))
        assertEquals("64 %" to listOf("All ports idle"), headline(listOf(bank.copy(battery = Battery(64, minutesLeft = 5985)))))
        assertEquals("64 %" to listOf("40 min until full, 66.0 W in".glued()), headline(listOf(bank.copy(battery = Battery(64, minutesLeft = 40, inWatts = 66.0)))))
        val cable = DeviceUi("cable", "Cable", Kind.XIAOMI, Model.CUK_CABLE, Link.LIVE, ports = listOf(Port("Out 1", 0.0, 0.0, 0.0), Port(INPUT, 5.0, 0.1, 0.5, output = false)))
        assertEquals("0.0 W" to listOf("Nothing connected"), headline(listOf(cable)))
        assertEquals("Looking for your devices" to listOf("Anker charger, Power bank"), headline(listOf(charger, bank).map { it.copy(link = Link.FAILED, battery = null) }))
    }
}
