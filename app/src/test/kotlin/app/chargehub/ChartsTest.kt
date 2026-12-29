package app.chargehub

import app.chargehub.ui.guide
import app.chargehub.ui.spread
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ChartsTest {
    init {
        Locale.setDefault(Locale.US)
    }

    @Test
    fun keepsNamesNextToTheirLines() {
        // Three lines in one place get their names around it, and the first name does not leave the chart.
        assertEquals(listOf(0f, 91f, 109f, 127f), spread(listOf(2f, 118f, 118f, 118f), 18f, 190f))
        // The foot of the chart moves both names up.
        assertEquals(listOf(154f, 172f), spread(listOf(180f, 189f), 18f, 190f))
        // The group of the second and the third name reaches the first one, so all three stand together.
        assertEquals(listOf(76f, 94f, 112f), spread(listOf(90f, 105f, 114f), 18f, 190f))
        assertEquals(emptyList<Float>(), spread(emptyList(), 18f, 190f))
    }

    @Test
    fun labelsGuidesWithTheirDecimals() {
        assertEquals(listOf("20 Wh", "2.5 Wh", "0.4 kWh", "0.25 kWh"), listOf(guide(20.0, 20.0, "Wh"), guide(2.5, 2.5, "Wh"), guide(0.4, 0.2, "kWh"), guide(0.25, 0.25, "kWh")))
    }

    @Test
    fun addsUpThePowerIntoBatteries() {
        val now = 1_000_000_000L
        fun bank(address: String) = DeviceUi(address, address, Kind.ANKER, Model.BANK_26K, Link.LIVE)
        fun points(watts: Double) = List(60) { LivePoint(now - it * 1000L, listOf(Port("C1", 15.0, 1.0, 15.0), Port("C2", 20.0, watts / 20, watts, output = false))) }.reversed()
        val readings = mapOf("a" to points(60.0), "b" to points(40.0))
        assertEquals(100.0, chargeLine(listOf(bank("a"), bank("b")), now) { readings.getValue(it) }.last()!!, 1e-9)
    }
}
