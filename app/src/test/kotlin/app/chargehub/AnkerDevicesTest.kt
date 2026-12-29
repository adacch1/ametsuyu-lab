package app.chargehub

import app.chargehub.anker.AnkerCommand
import app.chargehub.anker.AnkerState
import app.chargehub.anker.Bank26k
import app.chargehub.anker.Charger160
import app.chargehub.anker.Tlv
import app.chargehub.anker.ankerDevice
import app.chargehub.anker.ankerModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parses text such as `a5=0401 a6=02` into message parameters. */
private fun params(text: String) =
    text.split(' ').associate { it.substringBefore('=').toInt(16) to it.substringAfter('=').unhex() }

private fun AnkerCommand.text() =
    "%03x ".format(message) + params.joinToString(" ") { "%02x=%s".format(it.first, it.second.hex()) } +
        if (typedTime) " typed" else ""

class AnkerDevicesTest {
    // Recorded from a real A2687 with three loads.
    private val loaded = params("a4=0100 a5=0401784d2505250a a6=0401d04d7503d806 a7=0401d81302017f00 a8=0100")

    // Recorded from a real, idle A110A. The first message is live data, and the second is the settings reply.
    private val bankLive = params(
        "a2=045800 a3=04000000 a4=0101 a5=04000000 a6=04000000 a7=0400000000000000 " +
            "a8=0400000000000000ff00ffffffff00 a9=0400000000000000ff00ffffffff00 ac=040000000000000000 " +
            "af=0121 b0=011e b1=020400",
    )
    private val ai = AnkerState(settings = params("af=0100"))
    private val bankSettings = params("a6=045800 a9=0164 aa=0164 ab=0180 af=0100 be=020400")

    @Test
    fun recognizesADeviceBeforeTheConnection() {
        // The layout of two real devices: a version, the address, a flag, the type, and then the code of the product.
        fun record(version: Int, type: String, code: String) = bytes(version) + ByteArray(7) + type.unhex() + code.toByteArray() + bytes(4)
        assertEquals(Model.CHARGER_160, ankerModel(record(2, "b405", "DJW6"), ""))
        assertEquals(Model.BANK_26K, ankerModel(record(1, "b404", "5YU"), ""))
        // The advertised name is the serial number. It has to do when the record is missing.
        assertEquals(Model.CHARGER_160, ankerModel(null, "ASHDJW00A00000000"))
        assertEquals(Model.BANK_26K, ankerModel(null, "AFYDKP00A00000000"))
        // The Prime Charger 250W is a different product, and the app does not know it.
        assertNull(ankerModel(record(2, "b402", "B405"), "A2345_1234"))
        assertNull(ankerModel(bytes(2, 0xB4, 0x05), ""))
    }

    @Test
    fun chargerReadsPortsFromVoltsTimesAmps() {
        val ports = Charger160.view(AnkerState(live = loaded)).ports
        assertEquals(listOf("C1", "C2", "C3"), ports.map { it.label })
        assertEquals(19.832, ports[0].volts, 1e-9)
        assertEquals(1.317, ports[0].amps, 1e-9)
        assertEquals(26.12, ports[0].watts, 0.01)
    }

    @Test
    fun aMissingPortKeepsThePlacesOfTheOthers() {
        // Commands and rules count the places, so C2 must never stand first.
        val ports = Charger160.view(AnkerState(live = loaded - 0xA5)).ports
        assertEquals(listOf("C1", "C2", "C3"), ports.map { it.label })
        assertEquals(0.0, ports[0].watts, 1e-9)
        assertEquals(19.92 * 0.885, ports[1].watts, 1e-6)
        assertEquals(listOf("C1", "C2", "A"), Bank26k.view(AnkerState(live = bankLive - 0xA8)).ports.map { it.label })
        // A message without any port has no readings.
        assertTrue(Charger160.view(AnkerState(live = loaded - setOf(0xA5, 0xA6, 0xA7))).ports.isEmpty())
    }

    @Test
    fun chargerPowerFieldCanHoldTheNegotiatedRating() {
        // qzz0518/Charker issue 4: the device reported 100 W next to 9.61 V and 2.51 A.
        val ports = Charger160.view(AnkerState(live = mapOf(0xA5 to "04018a25ce091027".unhex()))).ports
        assertEquals(9.61 * 2.51, ports.first().watts, 1e-6)
    }

    @Test
    fun missingSampleShowsNoPower() {
        // djui/ankered testTelemetryParserIgnoresPowerSentinelAndHistoryArrays.
        val missing = Charger160.view(AnkerState(live = mapOf(0xA5 to "0401ffffffffffff".unhex()))).ports.first()
        assertEquals(0.0, missing.watts, 1e-9)
        assertEquals(0.0, missing.volts, 1e-9)
        val derived = Charger160.view(AnkerState(live = mapOf(0xA5 to "0401844eca0dffff".unhex()))).ports.first()
        assertEquals(20.1 * 3.53, derived.watts, 1e-6)
    }

    @Test
    fun chargerNamesCableProtocolAndDevice() {
        val ports = Charger160.view(
            AnkerState(
                live = loaded + params(
                    "ac=0401002c0100002c0100000201 ad=0401002c0100002c0100000006 ae=0400002c0100002c0100000300 " +
                        "b4=04ac051973fafffbff00000000",
                ),
            ),
        ).ports
        assertEquals("240 W cable", ports[0].cable)
        assertEquals("Apple PD", ports[0].protocol)
        assertEquals("MacBook Pro", ports[0].device)
        assertEquals("60 W cable", ports[1].cable)
        assertEquals("Xiaomi HyperCharge", ports[1].protocol)
        assertNull(ports[1].device)
        assertNull(ports[2].cable)
        assertEquals(listOf(true, true, false), ports.map { it.on })
    }

    @Test
    fun chargerShowsARunningTimerOnly() {
        // Status 1, 3600 s in total, 3599 s left.
        val running = params("ac=040101100e00000f0e00000300")
        val port = Charger160.view(AnkerState(live = loaded + running)).ports[0]
        assertEquals(3599, port.timerSeconds)
        val idle = params("ac=0401002c0100002c0100000300")
        assertNull(Charger160.view(AnkerState(live = loaded + idle)).ports[0].timerSeconds)
    }

    @Test
    fun chargerScreenTimeoutIsNotAFault() {
        // Field A8 is the screen timeout. Firmware 0.0.5.2 confirms it with a write and a reconnect.
        val view = Charger160.view(AnkerState(settings = params("a8=0101 a9=0150 aa=0100 af=0102 b2=0101")))
        val values = view.groups.flatMap { it.controls }.associateBy { it.id }
        assertEquals(1, (values.getValue("timeout") as Control.Choice).value)
        assertEquals(80, (values.getValue("brightness") as Control.Level).value)
        assertEquals(0, (values.getValue("mode") as Control.Choice).value)
        assertEquals(2, (values.getValue("orientation") as Control.Choice).value)
        assertEquals(true, (values.getValue("rotate") as Control.Toggle).on)
    }

    @Test
    fun aConfirmedWriteReplacesTheReportedValue() {
        // The charger does not update its settings reply within one session.
        val state = AnkerState(settings = params("a9=0150"), written = mapOf("brightness" to 40))
        val level = Charger160.view(state).groups.flatMap { it.controls }.first { it.id == "brightness" } as Control.Level
        assertEquals(40, level.value)
    }

    @Test
    fun chargerCommandsMatchTheReferenceLayouts() {
        // djui/ankered testPortControlTLVLayout and testChargingModeAndDisplayTLVLayouts.
        assertEquals("207 a1=21 a2=0100 a3=0100", Charger160.commands("port0", 0).single().text())
        assertEquals("207 a1=21 a2=0102 a3=0101", Charger160.commands("port2", 1).single().text())
        assertEquals("209 a1=21 a2=0100 a3=04100e0000", Charger160.commands("timer0", 3600).single().text())
        assertEquals("209 a1=21 a2=0101 a3=0400000000", Charger160.commands("timer1", 0).single().text())
        assertEquals("204 a1=21 a2=0150", Charger160.commands("brightness", 80).single().text())
        assertEquals("203 a1=21 a2=0102", Charger160.commands("timeout", 2).single().text())
        assertEquals("202 a1=21 a2=0100", Charger160.commands("language", 0).single().text())
        assertEquals("20b a1=21 a2=0101", Charger160.commands("orientation", 1).single().text())
        assertEquals("20d a1=21 a2=0101", Charger160.commands("rotate", 1).single().text())
        assertEquals("206 a1=21 a2=0100", Charger160.commands("mode", 0).single().text())
        assertThrows(IllegalArgumentException::class.java) { Charger160.commands("port3", 1) }
        assertThrows(IllegalArgumentException::class.java) { Charger160.commands("brightness", 101) }
        assertThrows(IllegalArgumentException::class.java) { Charger160.commands("unknown", 1) }
    }

    @Test
    fun chargerStandardModesSendTheAllocationToo() {
        // qzz0518/Charker FixedAllocation: 0 is C1 priority, and 1 is dual laptop.
        assertEquals(listOf("206 a1=21 a2=0101", "205 a1=21 a2=0100"), Charger160.commands("mode", 1).map { it.text() })
        assertEquals(listOf("206 a1=21 a2=0101", "205 a1=21 a2=0101"), Charger160.commands("mode", 2).map { it.text() })
    }

    @Test
    fun chargerDoesNotGuessWhichStandardModeIsActive() {
        fun mode(state: AnkerState) = Charger160.view(state).groups.flatMap { it.controls }.first { it.id == "mode" } as Control.Choice
        assertNull(mode(AnkerState(settings = params("aa=0101"))).value)
        assertEquals(2, mode(AnkerState(settings = params("aa=0101"), written = mapOf("mode" to 2))).value)
        assertEquals(3, mode(AnkerState(settings = params("aa=0102"))).value)
        assertEquals(3, mode(AnkerState(settings = params("aa=0104"))).value)
    }

    @Test
    fun chargerEventsUpdateTheReportedSettings() {
        // djui/ankered testParseSettingsFaultsAndDisplayReports: the device pushes these after a change on its own screen.
        assertEquals("timeout" to 2, Charger160.event(0x304, params("a2=0102")))
        assertEquals("brightness" to 75, Charger160.event(0x302, params("a2=014b")))
        assertEquals("language" to 0, Charger160.event(0x30B, params("a2=0100")))
        assertNull(Charger160.event(0x399, params("a2=0100")))
        assertEquals("Over-temperature protection is active.", Charger160.fault(0x301, params("a2=0101")))
        assertNull(Charger160.fault(0x301, params("a2=0100")))
        assertNull(Charger160.fault(0x300, params("a8=0101")))
    }

    @Test
    fun chargerLimitsHaveAFallbackForOlderFirmware() {
        val ways = Charger160.limitCommands(listOf(80, 60, 20))
        assertEquals("206 a1=21 a2=0102 a3=040100503c14", ways[0].text())
        assertEquals("206 a1=21 a2=0104 a3=040100503c14 a4=043b00003b00003b0000", ways[1].text())
        assertThrows(IllegalArgumentException::class.java) { Charger160.limitCommands(listOf(10, 0, 0)) }
        assertThrows(IllegalArgumentException::class.java) { Charger160.limitCommands(listOf(140, 20, 20)) }
    }

    @Test
    fun bankReadsBatteryHealthAndCycles() {
        val view = Bank26k.view(AnkerState(live = bankLive, settings = bankSettings))
        assertEquals(88, view.battery!!.percent)
        assertEquals(100, view.battery!!.health)
        assertEquals(4, view.battery!!.cycles)
        assertNull(view.battery!!.minutesLeft)
        assertEquals(33, view.celsius)
        assertEquals(listOf("C1", "C2", "A"), view.ports.map { it.label })
        val values = view.groups.flatMap { it.controls }.associateBy { it.id }
        assertEquals(100, (values.getValue("brightness") as Control.Level).value)
        assertEquals(0, (values.getValue("timeout") as Control.Choice).value)
        assertEquals(true, (values.getValue("alwaysOn") as Control.Toggle).on)
        assertEquals(0, (values.getValue("mode") as Control.Choice).value)
    }

    @Test
    fun bankReadsLoadInTenthsAndTimeLeft() {
        // Not recorded: C1 charges the bank with 20.0 V, 3.0 A, and 60.0 W. C2 delivers 9.0 V, 2.0 A, and 18.0 W.
        val live = bankLive + params("a3=04010219 a5=04015802 a6=0401b400 a8=0402c8001e005802 a9=04015a001400b400")
        val view = Bank26k.view(AnkerState(live = live))
        assertEquals(2 * 60 + 25, view.battery!!.minutesLeft)
        assertEquals(60.0, view.battery!!.inWatts!!, 1e-9)
        assertEquals(18.0, view.battery!!.outWatts!!, 1e-9)
        assertEquals(false, view.ports[0].output)
        assertEquals(60.0, view.ports[0].watts, 1e-9)
        assertEquals(true, view.ports[1].output)
        assertEquals(18.0, view.ports[1].watts, 1e-9)
    }

    @Test
    fun bankCommandsUseTheirOwnMessageNumbers() {
        assertEquals("205 a1=21 a2=0102", Bank26k.commands("mode", 2).single().text())
        assertEquals("204 a1=21 a2=0150", Bank26k.commands("brightness", 80).single().text())
        assertEquals("203 a1=21 a2=0103", Bank26k.commands("timeout", 3).single().text())
        assertEquals("203 a1=21 a3=0101", Bank26k.commands("alwaysOn", 1).single().text())
        assertEquals("207 a1=21 a2=0101", Bank26k.commands("saver", 1).single().text())
        // Bit 0 is SCP and bit 1 is UFCS. Turning UFCS off on C1 leaves the other three on.
        assertEquals("21d a1=21 a2=0401000300 typed", Bank26k.commands("proto1", 0).single().text())
        val scpOff = AnkerState(written = mapOf("proto2" to 0))
        assertEquals("21d a1=21 a2=0401000200 typed", Bank26k.commands("proto1", 0, scpOff).single().text())
        assertThrows(IllegalArgumentException::class.java) { Bank26k.commands("timer0", 60) }
        assertThrows(IllegalArgumentException::class.java) { Bank26k.commands("port2", 0) }
    }

    @Test
    fun bankTurnsAPortOffWithALimit() {
        // On the bank, 0x207 switches the screensaver, so a port must not use the port command of the charger.
        assertEquals("205 a1=21 a2=0103 a7=040100008c8c6e12", Bank26k.commands("port0", 0, ai).single().text())
        val off = AnkerState(live = bankLive, settings = bankSettings, written = Bank26k.written("port0", 0, ai))
        assertEquals(listOf(false, true, null), Bank26k.view(off).ports.map { it.on })
        // Both ports back on means no custom limit, so the bank returns to its AI mode.
        assertEquals("205 a1=21 a2=0100", Bank26k.commands("port0", 1, off).single().text())
        val on = AnkerState(live = bankLive, written = Bank26k.written("port0", 1, off))
        assertEquals(listOf(true, true, null), Bank26k.view(on).ports.map { it.on })
        // A port that is on already needs no command. Without the mode, the app could not go back to it later.
        assertTrue(Bank26k.commands("port0", 1, ai).isEmpty())
        assertThrows(IllegalStateException::class.java) { Bank26k.commands("port0", 0) }
    }

    @Test
    fun bankStopsChargingWithZeroInputLimits() {
        assertEquals("205 a1=21 a2=0103 a7=0401008c008c0012", Bank26k.commands("charge", 0, ai).single().text())
        val off = AnkerState(live = bankLive, written = Bank26k.written("charge", 0, ai))
        val toggle = Bank26k.view(off).groups.flatMap { it.controls }.first { it.id == "charge" } as Control.Toggle
        assertEquals(false, toggle.on)
        assertEquals(listOf(true, true, null), Bank26k.view(off).ports.map { it.on })
        assertEquals("205 a1=21 a2=0100", Bank26k.commands("charge", 1, off).single().text())
    }

    @Test
    fun bankKeepsTheOwnersLimitsWhenAPortTurnsBackOn() {
        val custom = AnkerState(written = Bank26k.writtenLimits(listOf(45, 45, 45, 45, 18), AnkerState()))
        val off = AnkerState(written = Bank26k.written("port1", 0, custom))
        assertEquals(listOf(45, 45, 0, 45, 18), Bank26k.view(off).limits!!.limits.map { it.watts })
        // The limits stay while the bank reports the custom mode, and go when it reports another mode.
        assertTrue("limit0" in Bank26k.keepWritten(off.written, params("af=0103")))
        assertTrue("limit0" !in Bank26k.keepWritten(off.written, params("af=0100")))
    }

    /** The state after a new connection: only the stored values and a new settings reply. */
    private fun reconnected(state: AnkerState, mode: Int): AnkerState {
        val settings = params("af=010$mode")
        return AnkerState(bankLive, settings, Bank26k.keepWritten(Bank26k.unreported(state.written), settings))
    }

    @Test
    fun bankRemembersItsLimitsAfterAReconnect() {
        // The owner allows no input on C1. The charge limit stops the rest, and then the link drops.
        val custom = AnkerState(bankLive, written = Bank26k.writtenLimits(listOf(45, 0, 60, 45, 18), ai))
        val stopped = reconnected(AnkerState(bankLive, written = Bank26k.written("charge", 0, custom)), 3)
        assertEquals("205 a1=21 a2=0103 a7=04010000003c0012", Bank26k.commands("port0", 0, stopped).single().text())
        val portOff = reconnected(AnkerState(bankLive, written = Bank26k.written("port0", 0, stopped)), 3)
        assertEquals("205 a1=21 a2=0103 a7=04010000003c2d12", Bank26k.commands("charge", 1, portOff).single().text())
        val charging = reconnected(AnkerState(bankLive, written = Bank26k.written("charge", 1, portOff)), 3)
        assertEquals("205 a1=21 a2=0103 a7=0401002d003c2d12", Bank26k.commands("port0", 1, charging).single().text())
    }

    @Test
    fun bankGoesBackToItsEarlierMode() {
        val longevity = AnkerState(bankLive, params("af=0102"))
        val stopped = reconnected(AnkerState(bankLive, written = Bank26k.written("charge", 0, longevity)), 3)
        val portOff = reconnected(AnkerState(bankLive, written = Bank26k.written("port1", 0, stopped)), 3)
        val charging = reconnected(AnkerState(bankLive, written = Bank26k.written("charge", 1, portOff)), 3)
        assertEquals("205 a1=21 a2=0102", Bank26k.commands("port1", 1, charging).single().text())
        assertTrue(Bank26k.written("port1", 1, charging).keys.none { it.startsWith("old") || it.startsWith("limit") })
        // A mode that somebody chose on the bank itself wins.
        assertTrue(reconnected(stopped, 1).written.isEmpty())
    }

    @Test
    fun anIdlePortDeliversNothing() {
        // The status byte is 0, but the power field still holds 60 W.
        val bank = Bank26k.view(AnkerState(live = bankLive + params("a8=0400c8001e005802"))).ports.first()
        assertEquals(0.0, bank.watts, 0.0)
        assertEquals(0.0, bank.volts, 0.0)
        val charger = Charger160.view(AnkerState(live = loaded + params("a5=0400784d2505250a"))).ports.first()
        assertEquals(0.0, charger.watts, 0.0)
    }

    @Test
    fun bankLimitsFollowTheRecordedLayout() {
        assertEquals("205 a1=21 a2=0103 a7=0401008c8c3c6e12", Bank26k.limitCommands(listOf(140, 140, 60, 110, 18)).single().text())
        // Zero turns a USB-C port off. The USB-A port has no off value.
        assertEquals("205 a1=21 a2=0103 a7=040100008c8c6e12", Bank26k.limitCommands(listOf(0, 140, 140, 110, 18)).single().text())
        assertThrows(IllegalArgumentException::class.java) { Bank26k.limitCommands(listOf(140, 140, 60, 110, 0)) }
        assertThrows(IllegalArgumentException::class.java) { Bank26k.limitCommands(listOf(140, 140, 140, 140, 18)) }
    }

    @Test
    fun messageShapeSelectsTheModel() {
        assertEquals(Charger160, ankerDevice(loaded))
        assertEquals(Bank26k, ankerDevice(bankLive))
        assertNull(ankerDevice(emptyMap()))
    }

    @Test
    fun acknowledgementCarriesItsStatus() {
        assertEquals(0, Tlv.parse("00a10131".unhex()).status)
        val refused = Tlv.parse("11a10131a2020a00".unhex())
        assertEquals(0x11, refused.status)
        assertEquals("0a00", refused[0xA2]!!.hex())
        assertTrue(Tlv.parse(ByteArray(0)).params.isEmpty())
    }
}
