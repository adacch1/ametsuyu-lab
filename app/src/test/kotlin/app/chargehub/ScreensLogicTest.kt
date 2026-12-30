package app.chargehub

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.chargehub.ui.Crop
import app.chargehub.ui.barOf
import app.chargehub.ui.chosen
import app.chargehub.ui.drops
import app.chargehub.ui.flowing
import app.chargehub.ui.liquid
import app.chargehub.ui.paragraphs
import app.chargehub.ui.rainy
import app.chargehub.ui.status
import app.chargehub.ui.tints
import dev.akhilnarang.cuktech.CloudDevice
import org.json.JSONObject
import app.chargehub.miot.BrickState
import app.chargehub.miot.brickView
import dev.akhilnarang.cuktech.proto.PortTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class ScreensLogicTest {
    init {
        Locale.setDefault(Locale.US)
    }

    @Test
    fun formatsTime() {
        assertEquals("45 s", duration(45))
        assertEquals("1 min", duration(60))
        assertEquals("1 min 5 s", duration(65))
        assertEquals("12 min", duration(12 * 60 + 40))
        assertEquals("2 h", duration(7_200))
        assertEquals("2 h 5 min", duration(7_500))
        assertEquals("24 h", duration(86_400))
    }

    @Test
    fun keepsUnitsWithTheirNumbers() {
        assertEquals("20.00\u00A0V · 3\u00A0A", "20.00 V · 3 A".glued())
        assertEquals("80\u00A0% · 1\u00A0h 5\u00A0min left · AI mode · 34\u00A0°C", "80 % · 1 h 5 min left · AI mode · 34 °C".glued())
        assertEquals("240\u00A0W cable, 2 Volts", "240 W cable, 2 Volts".glued())
        assertEquals("66.0\u00A0W\u00A0in, 60.0\u00A0W\u00A0out", "66.0 W in, 60.0 W out".glued())
    }

    @Test
    fun licensesFitAPhone() {
        val text = "# A title\n\nA text that\ngoes on.\n\nA list:\n  - one\n    part\n  - another one\n"
        assertEquals(listOf("# A title", "A text that goes on.", "A list:\n  - one part\n  - another one"), paragraphs(text))
    }

    @Test
    fun saysWhatADeviceDoes() {
        val ports = listOf(Port("C1", 20.0, 3.0, 60.0), Port("C2", 0.0, 0.0, 0.0), Port("C3", 5.0, 0.0, 0.0, on = false))
        val charger = DeviceUi("a", "Charger", Kind.ANKER, Model.CHARGER_160, Link.LIVE, ports = ports)
        assertEquals("1 of 3 ports in use", charger.status())
        assertEquals("Nothing connected", charger.copy(ports = ports.drop(1)).status())
        // A full laptop takes no power, but it is still there.
        assertEquals("All ports idle", charger.copy(ports = listOf(ports[1], Port("C1", 20.0, 0.0, 0.0))).status())
        assertEquals("Too hot", charger.copy(fault = "Too hot").status())
        assertEquals("Not connected", charger.copy(link = Link.WAITING).status())
        // Nobody can plug a device into the input of the cable.
        val cable = listOf(Port("Out 1", 9.0, 2.0, 18.0), Port("Out 2", 0.0, 0.0, 0.0), Port(INPUT, 20.0, 1.0, 19.0, output = false))
        assertEquals("1 of 2 ports in use", charger.copy(model = Model.CUK_CABLE, ports = cable).status())
        val bank = charger.copy(model = Model.BANK_26K, battery = Battery(67, minutesLeft = 95, inWatts = 66.0))
        assertEquals("1 h 35 min until full".glued(), bank.status())
        assertEquals("1 h 35 min left".glued(), bank.copy(battery = Battery(67, minutesLeft = 95, inWatts = 0.0)).status())
        assertEquals("Full", bank.copy(battery = Battery(100, minutesLeft = 95, inWatts = 20.0)).status())
        // Without power, a battery reports a time that means nothing.
        val idle = bank.copy(ports = listOf(Port("C1", 0.0, 0.0, 0.0)), battery = Battery(64, minutesLeft = 5985, inWatts = 0.0))
        assertEquals("Nothing connected", idle.status())
        // A power bank can charge and deliver at the same time, and the total counts what it delivers.
        assertEquals("66.0 W in, 60.0 W out", bank.flowing)
        assertEquals("60.0 W out", bank.copy(battery = Battery(67, inWatts = 0.0)).flowing)
        assertNull(charger.flowing)
    }

    @Test
    fun morePowerBringsMoreDrops() {
        assertEquals(listOf(1, 1, 2, 3, 4), listOf(0.0, 14.9, 15.0, 45.0, 100.0).map { drops(it) })
        // A power that swings around a limit must not change the cable every second.
        assertEquals(listOf(2, 3), listOf(2, 3).map { drops(46.0, last = it) })
        assertEquals(listOf(3, 2), listOf(drops(50.0, last = 2), drops(40.0, last = 3)))
    }

    @Test
    fun formatsCosts() {
        assertNull(cost(1000.0, 0f, "KRW"))
        assertEquals("2,500 KRW", cost(1000.0, 2500f, "KRW"))
        assertEquals("0.13 USD", cost(500.0, 0.25f, "USD"))
    }

    @Test
    fun choosesRoundGridLines() {
        for (max in listOf(0.0, 0.03, 0.7, 4.9, 20.1, 65.0, 99.9, 160.0, 5_000.0)) {
            val step = gridStep(max)
            val top = gridTop(max)
            assertTrue("$max: top $top", top >= max * 0.99)
            assertTrue("$max: ${top / step} lines", top / step in 0.99..5.01)
        }
        assertEquals(80.0, gridTop(65.0), 1e-9)
        assertEquals(20.0, gridStep(65.0), 1e-9)
    }

    @Test
    fun splitsPeriods() {
        val sunday = LocalDate.of(2026, 12, 27)
        val week = Period(Span.WEEK, 0, sunday)
        assertEquals(LocalDate.of(2026, 12, 21), week.first)
        assertEquals(7, week.columns)
        assertEquals("Sun", week.label(6))
        // A week that starts on Sunday puts the same day first.
        assertEquals(sunday, Period(Span.WEEK, 0, sunday, java.time.DayOfWeek.SUNDAY).first)
        val february = Period(Span.MONTH, -10, sunday)
        assertEquals("February 2026", february.title)
        assertEquals(28, february.columns)
        assertEquals("Yesterday", Period(Span.DAY, -1, sunday).title)
    }

    @Test
    fun addsUpHoursInLocalTime() {
        val zone = ZoneId.of("Asia/Bangkok")
        val day = Period(Span.DAY, 0, LocalDate.of(2026, 12, 27))
        val (from, to) = day.minutes(zone)
        assertEquals(24 * 60 - 1L, to - from)
        fun slice(minute: Long, wh: Double) = Slice("a", "C1", minute, wh, 1.0, false)
        val sums = day.sum(listOf(slice(from, 1.0), slice(from + 59, 2.0), slice(from + 60, 4.0), slice(to, 8.0)), zone)
        assertEquals(3.0, sums[0], 1e-9)
        assertEquals(4.0, sums[1], 1e-9)
        assertEquals(8.0, sums[23], 1e-9)
        // The clock change gives this day 25 hours. Every minute still lands in one of the 24 columns.
        val berlin = ZoneId.of("Europe/Berlin")
        val long = Period(Span.DAY, 0, LocalDate.of(2026, 10, 25))
        val (first, last) = long.minutes(berlin)
        assertEquals(25 * 60 - 1L, last - first)
        assertEquals(1500.0, long.sum((first..last).map { slice(it, 1.0) }, berlin).sum(), 1e-9)
    }

    @Test
    fun countsTheCableOnce() {
        fun device(model: Model, watts: Double) = DeviceUi(model.name, model.title, model.kind, model, Link.LIVE, ports = listOf(Port("1", 20.0, 1.0, watts), Port("In", 20.0, 1.0, 99.0, output = false)))
        val charger = device(Model.CHARGER_160, 60.0)
        val cable = device(Model.CUK_CABLE, 58.0)
        assertEquals(60.0, listOf(charger, cable).delivered(), 1e-9)
        assertEquals(58.0, listOf(cable).delivered(), 1e-9)
        // The charger is idle, so another one feeds the cable.
        assertEquals(58.0, listOf(device(Model.CHARGER_160, 0.0), cable).delivered(), 1e-9)
        assertEquals(0.0, listOf(charger.copy(link = Link.FAILED)).delivered(), 1e-9)
    }

    @Test
    fun readsTheXiaomiDeviceList() {
        val token = "0123456789abcdef01234567"
        val list = supported(
            listOf(
                // In this list, `pid` is the type of the connection. The product number exists only in the advertisement.
                CloudDevice("1", 6, "njcuk.fitting.c2c615", "My cable", "aa:bb:cc:dd:ee:ff", token.uppercase() + "00000000"),
                CloudDevice("2", 6, "njcuk.fitting.ad1204", null, "AA:BB:CC:DD:EE:01", token),
                CloudDevice("3", 6, "yeelink.light.nl1", "Lamp", "AA:BB:CC:DD:EE:02", token),
                CloudDevice("4", 6, "njcuk.fitting.1204e", "No token", "AA:BB:CC:DD:EE:03", null),
                CloudDevice("5", 6, "njcuk.fitting.1204e", "Bad address", "tab\there", token),
            ),
            "cn",
        )
        assertEquals(listOf("AA:BB:CC:DD:EE:FF", "AA:BB:CC:DD:EE:01"), list.map { it.found.address })
        assertEquals(listOf(Model.CUK_CABLE, Model.CUK_BRICK), list.map { it.found.model })
        assertEquals(token, list[0].token)
        assertEquals(Model.CUK_BRICK.title, list[1].found.name)
    }

    @Test
    fun storesCables() {
        val cables = listOf(
            SavedCable("Desk \"1\"", 5, 60.0, 0.12, 140.0, Grade.GOOD),
            SavedCable("Bag", 6, 20.0, 0.4, null, Grade.POOR),
        )
        assertEquals(cables, savedCables(cables.toJson()))
    }

    @Test
    fun keepsTheCropInsideThePicture() {
        val crop = Crop(0.2f, -3f, 9f).inside(400, 200)
        assertEquals(1f, crop.zoom, 0f)
        assertEquals(200f, crop.side(400, 200), 0.01f)
        assertEquals(0.25f, crop.centerX, 0.001f)
        assertEquals(0.5f, crop.centerY, 0.001f)
    }

    @Test
    fun networkPageOnlyReads() {
        fun ask(head: String) = String(lanReply(head, "192.168.1.5:8765", "page".toByteArray()) { "{}" }).split("\r\n\r\n").let { it[0].lines().first() to it[1] }
        val host = "Host: 192.168.1.5:8765\r\n\r\n"
        assertEquals("HTTP/1.1 200 OK" to "page", ask("GET / HTTP/1.1\r\n$host"))
        assertEquals("HTTP/1.1 200 OK" to "{}", ask("GET /data HTTP/1.1\r\n$host"))
        assertEquals("HTTP/1.1 405 Method Not Allowed", ask("POST /data HTTP/1.1\r\n$host").first)
        assertEquals("HTTP/1.1 404 Not Found", ask("GET /../hub.xml HTTP/1.1\r\n$host").first)
        // Another name for this address is a sign of DNS rebinding.
        assertEquals("HTTP/1.1 403 Forbidden", ask("GET /data HTTP/1.1\r\nHost: evil.example\r\n\r\n").first)
        assertEquals("HTTP/1.1 403 Forbidden", ask("").first)
    }

    @Test
    fun aSlowClientCannotKeepAWorker() {
        val slow = object : java.io.InputStream() {
            override fun read() = 'x'.code.also { Thread.sleep(20) }
        }
        val start = System.nanoTime()
        assertTrue(slow.readHead(8_192, millis = 200).length < 20)
        assertTrue(System.nanoTime() - start < 2_000_000_000)
        assertEquals("GET / HTTP/1.1\r\n\r\n", "GET / HTTP/1.1\r\n\r\nbody".byteInputStream().readHead(8_192))
    }

    @Test
    fun anIncompletePortListStaysHidden() {
        // The first message after a connection can hold one port only. As the first entry, C2 would pass for C1.
        val c2 = PortTelemetry.decode(1, 0x01000000L)
        assertTrue(brickView(BrickState(ports = listOf(null, c2, null, null))).ports.isEmpty())
        assertEquals(listOf("C1", "C2", "C3", "A"), brickView(BrickState(ports = List(4) { PortTelemetry.decode(it, 0x01000000L) })).ports.map { it.label })
    }

    @Test
    fun networkPageHidesIdentifiers() {
        val device = DeviceUi(
            "AA:BB:CC:DD:EE:FF", "<b>Desk</b>", Kind.ANKER, Model.CHARGER_160, Link.LIVE,
            ports = listOf(Port("C1", 20.0, 3.0, 60.0, on = false)), serial = "SECRET-SERIAL",
        )
        val text = readings(listOf(device))
        assertFalse(text.contains("AA:BB") || text.contains("SECRET-SERIAL"))
        val o = JSONObject(text)
        assertEquals("60.0 W", o.getString("total"))
        assertTrue(o.getJSONArray("devices").getJSONObject(0).getJSONArray("ports").getJSONObject(0).getBoolean("off"))
    }

    @Test
    fun everyLiquidIsReadable() {
        fun contrast(a: Color, b: Color) = listOf(a.luminance() + 0.05f, b.luminance() + 0.05f).let { it.max() / it.min() }
        for (dark in listOf(false, true)) for ((i, tint) in tints(rainy(dark), dark).withIndex()) {
            val name = "Liquid $i, dark: $dark"
            // Text needs 4.5, and a line, a cable, or a tube needs 3.
            for (box in listOf(tint.track, tint.fill)) assertTrue(name, contrast(tint.ink, box) >= 4.5f)
            for (box in listOf(rainy(dark).surfaceContainer, rainy(dark).surfaceBright)) assertTrue(name, contrast(tint.mark, box) >= 3f)
            if (dark) assertTrue(name, contrast(rainy(true).onPrimary, tint.mark) >= 4.5f)
            tint.chosen(dark).let { (pill, text) -> assertTrue(name, contrast(text, pill) >= 4.5f) }
        }
        for (dark in listOf(false, true)) barOf(rainy(dark), dark).let { (bar, text) -> assertTrue("Bar, dark: $dark", contrast(text, bar) >= 4.5f) }
    }

    @Test
    fun portsOfADeviceHaveDifferentLiquids() {
        val names = mapOf(Model.CHARGER_160 to "C1 C2 C3", Model.BANK_26K to "C1 C2 A", Model.CUK_BRICK to "C1 C2 C3 A", Model.CUK_CABLE to "Out_1 Out_2 $INPUT")
        for (model in Model.entries) names.getValue(model).split(' ').map { it.replace('_', ' ') }.let { ports ->
            assertEquals(model.name, ports.size, ports.map(model::liquid).toSet().size)
            // The history shows a device that is not connected in the same colors.
            val device = DeviceUi("", "", model.kind, model, ports = ports.map { Port(it, 5.0, 1.0, 5.0) })
            assertEquals(ports.map(model::liquid), ports.indices.map(device::liquid))
        }
        // USB-A has one color on every device, and the CUKTECH charger has the colors of its own screen.
        assertEquals(Model.BANK_26K.liquid("A"), Model.CUK_BRICK.liquid("A"))
        assertEquals(Model.CHARGER_160.liquid("C2"), Model.CUK_BRICK.liquid("C1"))
    }
}
