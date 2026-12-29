package app.chargehub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

private const val CHARGER = "AA:00"
private const val BANK = "BB:00"
private const val CABLE = "CC:00"

private fun port(watts: Double, label: String = "C1", volts: Double = 20.0, percent: Int? = null, output: Boolean = true) =
    Port(label, volts, watts / volts, watts, output = output, batteryPercent = percent)

private fun charger(vararg watts: Double) = DeviceUi(
    CHARGER, "Charger", Kind.ANKER, Model.CHARGER_160, Link.LIVE, ports = watts.mapIndexed { i, w -> port(w, "C${i + 1}") },
)

class AutomationTest {
    private val automation = Automation()
    private val rules = Rules(autoOff = listOf(AutoOff(CHARGER, 0, belowWatts = 2.0, afterSeconds = 60)))
    private fun sets(actions: List<Action>) = actions.filterIsInstance<Action.Set>().map { it.control to it.value }

    @Test
    fun turnsAPortOffAfterTheChargeEnds() {
        fun at(second: Int, watts: Double) = sets(automation.onReading(charger(watts), rules, second * 1000L))
        assertTrue(at(0, 30.0).isEmpty())
        assertTrue(at(10, 1.0).isEmpty())
        assertTrue(at(69, 1.0).isEmpty())
        assertEquals(listOf("port0" to 0), at(70, 1.0))
        automation.confirmed(rules.autoOff.single())
        // It fires once.
        assertTrue(at(200, 0.5).isEmpty())
    }

    @Test
    fun anEmptyPortNeverTriggersAutoOff() {
        for (s in 0..600 step 10) assertTrue(automation.onReading(charger(0.0), rules, s * 1000L).isEmpty())
    }

    @Test
    fun aShortDipRestartsTheWait() {
        fun at(second: Int, watts: Double) = sets(automation.onReading(charger(watts), rules, second * 1000L))
        at(0, 30.0)
        at(10, 1.0)
        at(40, 3.0)
        at(50, 1.0)
        assertTrue(at(80, 1.0).isEmpty())
        assertEquals(listOf("port0" to 0), at(110, 1.0))
    }

    @Test
    fun thePowerBankStopsAndResumesAroundItsLimit() {
        val rules = Rules(chargeLimits = listOf(ChargeLimit(BANK, 0, 80)))
        fun at(percent: Int) = sets(
            automation.onReading(DeviceUi(BANK, "Bank", Kind.ANKER, battery = Battery(percent)), rules, 0),
        )
        assertTrue(at(79).isEmpty())
        assertEquals(listOf("charge" to 0), at(80))
        assertTrue(at(81).isEmpty())
        assertTrue(at(76).isEmpty())
        assertEquals(listOf("charge" to 1), at(75))
        assertTrue(at(74).isEmpty())
    }

    @Test
    fun aStoppedPowerBankAlwaysGetsItsChargeBack() {
        fun at(automation: Automation, percent: Int, vararg limits: Int) = sets(
            automation.onReading(DeviceUi(BANK, "Bank", Kind.ANKER, battery = Battery(percent)), Rules(chargeLimits = limits.map { ChargeLimit(BANK, 0, it) }), 0),
        )
        fun stopped() = Automation().also { assertEquals(listOf("charge" to 0), at(it, 80, 80)) }
        // The app ended while the bank was stopped.
        assertEquals(listOf("charge" to 1), at(Automation(stopped().stopped), 74, 80))
        // The owner deleted the limit, or raised it.
        assertEquals(listOf("charge" to 1), at(stopped(), 80))
        assertEquals(listOf("charge" to 1), at(stopped(), 80, 90))
        // The app must not start a charge that the owner stopped by hand.
        assertTrue(at(Automation(), 60).isEmpty())
        assertTrue(at(Automation(), 60, 80).isEmpty())
    }

    @Test
    fun aCommandCountsOnlyAfterTheDeviceConfirmsIt() {
        val limits = Rules(chargeLimits = listOf(ChargeLimit(BANK, 0, 80)))
        fun bank(second: Int, percent: Int) = automation.onReading(DeviceUi(BANK, "Bank", Kind.ANKER, battery = Battery(percent)), limits, second * 1000L)
        val first = bank(0, 80)
        assertTrue(bank(59, 80).isEmpty())
        // The second attempt sends no second alert.
        val stop = first.filterIsInstance<Action.Set>()
        assertEquals(stop, bank(60, 80))
        automation.confirmed(stop.single().rule)
        assertTrue(bank(200, 80).isEmpty())
        // The app must not forget that it stopped the bank until the bank charges again.
        assertEquals(listOf("charge" to 1), sets(bank(300, 75)))
        assertEquals(setOf("$BANK/0"), automation.stopped)
        assertEquals(listOf("charge" to 1), sets(bank(360, 74)))
        automation.confirmed("$BANK/0")
        assertTrue(automation.stopped.isEmpty())
        assertTrue(bank(500, 73).isEmpty())

        fun port(second: Int, watts: Double) = sets(automation.onReading(charger(watts), rules, second * 1000L))
        port(0, 30.0)
        port(10, 1.0)
        assertEquals(listOf("port0" to 0), port(70, 1.0))
        assertTrue(port(71, 1.0).isEmpty())
        assertEquals(listOf("port0" to 0), port(130, 1.0))
    }

    @Test
    fun aPhoneOnTheCableStartsOverAfterTheCableLostItsPower() {
        val rules = Rules(chargeLimits = listOf(ChargeLimit(CABLE, 1, 80, CHARGER to 2)))
        fun at(percent: Int) = automation.onReading(
            DeviceUi(CABLE, "Cable", Kind.XIAOMI, Model.CUK_CABLE, ports = listOf(port(20.0, "Out 1", percent = percent), port(0.0, "Out 2"))), rules, 0,
        )
        assertEquals(2, at(80).size)
        automation.confirmed("$CABLE/1")
        assertTrue(at(81).isEmpty())
        automation.cableConnected(CABLE, rules)
        // The next phone starts above the limit.
        assertEquals(2, at(85).size)
    }

    @Test
    fun theCableStopsThePortThatFeedsIt() {
        val rules = Rules(chargeLimits = listOf(ChargeLimit(CABLE, 1, 80, CHARGER to 2)))
        val cable = DeviceUi(CABLE, "Cable", Kind.XIAOMI, Model.CUK_CABLE, ports = listOf(port(20.0, "Out 1", percent = 80), port(0.0, "Out 2")))
        val set = automation.onReading(cable, rules, 0).filterIsInstance<Action.Set>().single()
        assertEquals(CHARGER, set.address)
        assertEquals("port2", set.control)
        assertEquals(0, set.value)
    }

    @Test
    fun aScheduleRunsOnceOnItsDays() {
        // 28 December 2026 is a Monday.
        val rules = Rules(schedules = listOf(Schedule(1, CHARGER, 1, 7 * 60, setOf(1), true), Schedule(2, null, null, 23 * 60, setOf(1, 2), false)))
        fun at(day: Int, hour: Int, minute: Int) = automation.onTime(rules, LocalDateTime.of(2026, 12, day, hour, minute))
        assertTrue(at(28, 6, 59).isEmpty())
        assertEquals(listOf("port1" to 1), sets(at(28, 7, 0)))
        // The device was away, so the schedule tries again once in each minute.
        assertTrue(at(28, 7, 0).isEmpty())
        assertEquals(listOf("port1" to 1), sets(at(28, 7, 1)))
        automation.confirmed(rules.schedules[0])
        assertTrue(at(28, 7, 2).isEmpty())
        // The phone slept through 23:00 and woke up four minutes later.
        assertEquals(listOf<Action>(Action.SwitchAll(null, false, rules.schedules[1])), at(28, 23, 4))
        automation.confirmed(rules.schedules[1])
        assertTrue(at(28, 23, 5).isEmpty())
        assertTrue(at(29, 7, 0).isEmpty())
        assertEquals(listOf<Action>(Action.SwitchAll(null, false, rules.schedules[1])), at(29, 23, 0))
        assertTrue(at(30, 23, 0).isEmpty())
        // The app gives the ID of a deleted schedule to the next one, which still has to run.
        automation.confirmed(rules.schedules[1])
        val later = Rules(schedules = listOf(rules.schedules[1].copy(minute = 23 * 60 + 30)))
        assertEquals(1, automation.onTime(later, LocalDateTime.of(2026, 12, 29, 23, 30)).size)
    }

    @Test
    fun aLateStartSkipsAnOldSchedule() {
        val rules = Rules(schedules = listOf(Schedule(1, CHARGER, 0, 7 * 60, setOf(1), true)))
        assertTrue(automation.onTime(rules, LocalDateTime.of(2026, 12, 28, 7, 30)).isEmpty())
    }

    @Test
    fun aChangedScheduleDoesNotCatchUp() {
        val eleven = LocalDateTime.of(2026, 12, 28, 23, 0)
        val schedule = Schedule(1, CHARGER, 0, 23 * 60, setOf(1), false)
        fun at(minute: Long, schedule: Schedule, automation: Automation = this.automation) =
            sets(automation.onTime(Rules(schedules = listOf(schedule)), eleven.plusMinutes(minute)))
        assertEquals(emptyList<Any>(), at(0, schedule.copy(enabled = false)))
        // Five minutes later, somebody switches it on again. The laptop keeps its power, also after a restart of the app.
        val late = schedule.changed(eleven.plusMinutes(5))
        assertEquals(emptyList<Any>(), at(5, late))
        assertEquals(emptyList<Any>(), at(6, late, Automation()))
        assertEquals(listOf("port0" to 0), at(7 * 24 * 60, late))
        // A change in time counts, also when the phone sleeps through the exact minute.
        assertEquals(listOf("port0" to 0), at(4, schedule.changed(eleven.minusMinutes(1))))
        assertEquals(listOf("port0" to 0), at(1, schedule.changed(eleven)))
    }

    @Test
    fun nightCrossesMidnight() {
        val rules = Rules(night = Night(true, 23 * 60, 7 * 60))
        fun at(hour: Int) = automation.onTime(rules, LocalDateTime.of(2026, 12, 28, hour, 0))
        assertTrue(at(22).isEmpty())
        assertEquals(listOf<Action>(Action.NightMode(true)), at(23))
        assertTrue(at(3).isEmpty())
        assertEquals(listOf<Action>(Action.NightMode(false)), at(7))
        assertTrue(at(8).isEmpty())
    }

    @Test
    fun namesTheNextEvent() {
        // 28 December 2026 is a Monday.
        val monday = LocalDateTime.of(2026, 12, 28, 12, 0)
        val evening = Schedule(1, null, null, 22 * 60, (1..5).toSet(), false)
        val rules = Rules(schedules = listOf(evening, Schedule(2, CHARGER, 0, 7 * 60, setOf(1), true)), night = Night(true, 23 * 60, 6 * 60))
        fun at(now: LocalDateTime, plan: Rules = rules) = plan.next(now)?.let { Triple(it.at, it.schedule?.id, it.dims) }
        assertEquals(Triple(monday.withHour(22), 1, false), at(monday))
        assertEquals(Triple(monday.withHour(23), null, true), at(monday.withHour(22)))
        assertEquals(Triple(monday.withHour(6).plusDays(1), null, false), at(monday.withHour(23)))
        // On Monday at 7:00, the next time of a weekly schedule is a week away.
        assertEquals(Triple(monday.withHour(7).plusDays(7), 2, false), at(monday.withHour(7), Rules(schedules = rules.schedules.drop(1))))
        assertEquals(null, at(monday, Rules(schedules = listOf(evening.copy(enabled = false)), night = Night(false))))
        // A night without a length never starts.
        assertEquals(null, at(monday, Rules(night = Night(true, 23 * 60, 23 * 60))))
    }

    @Test
    fun theNightEndsWhileTheAppIsClosed() {
        val rules = Rules(night = Night(true, 23 * 60, 7 * 60))
        val morning = LocalDateTime.of(2026, 12, 28, 8, 0)
        assertEquals(listOf<Action>(Action.NightMode(false)), Automation(dimmed = true).onTime(rules, morning))
        // The owner dimmed the screens by hand, so no rule may restore them.
        assertTrue(Automation(dimmed = true).onTime(Rules(), morning).isEmpty())
    }

    @Test
    fun alertsOnceForHeatAndForAFault() {
        fun at(celsius: Int, fault: String?) =
            automation.onReading(DeviceUi(BANK, "Bank", Kind.ANKER, celsius = celsius, fault = fault), Rules(), 0).size
        assertEquals(1, at(50, null))
        assertEquals(0, at(52, null))
        assertEquals(0, at(48, null))
        assertEquals(0, at(40, null))
        assertEquals(2, at(51, "Fault"))
        assertEquals(0, at(51, "Fault"))
    }

    @Test
    fun rulesSurviveStorage() {
        val rules = Rules(
            listOf(AutoOff(CHARGER, 2, 1.5, 90)),
            listOf(ChargeLimit(BANK, 0, 80), ChargeLimit(CABLE, 2, 85, CHARGER to 1)),
            listOf(Schedule(7, null, null, 1380, setOf(1, 5, 7), false), Schedule(8, CHARGER, 0, 5, setOf(2), true, enabled = false, since = 29_996_580)),
            Night(true, 1300, 400),
        )
        assertEquals(rules, Rules.fromJson(rules.toJson()))
        assertEquals(Rules(), Rules.fromJson("{}"))
        // Version 0.3.0 stored a schedule without a switch.
        assertEquals(Schedule(1, null, null, 420, setOf(1), true), Rules.fromJson("""{"schedules":[{"i":1,"m":420,"d":[1],"on":true}]}""").schedules.single())
        val left = rules.without(CHARGER)
        assertTrue(left.autoOff.isEmpty())
        assertEquals(listOf(BANK), left.chargeLimits.map { it.address })
        assertEquals(listOf(7), left.schedules.map { it.id })
    }
}

class ToolsTest {
    private fun points(vararg parts: Pair<Int, Double>) =
        parts.flatMap { (seconds, watts) -> List(seconds) { watts } }.mapIndexed { i, w -> Point(i, w, 20.0, w / 20, 30 + i / 60) }

    @Test
    fun benchmarkMeasuresEnergyAndPeak() {
        val result = Benchmark.of(points(3601 to 60.0))!!
        assertEquals(3600, result.seconds)
        assertEquals(60.0, result.wattHours, 1e-6)
        assertEquals(60.0, result.average, 1e-6)
        assertNull(result.dropAt)
        assertEquals(90, result.hottest)
    }

    @Test
    fun benchmarkFindsALastingDrop() {
        val result = Benchmark.of(points(300 to 100.0, 300 to 60.0))!!
        assertEquals(100.0, result.sustained!!, 1e-6)
        assertTrue("drop at ${result.dropAt}", result.dropAt!! in 285..305)
        assertEquals(60.0, result.afterDrop!!, 2.0)
        // A dip that recovers is not a drop.
        assertNull(Benchmark.of(points(300 to 100.0, 60 to 40.0, 300 to 100.0))!!.dropAt)
        assertNull(Benchmark.of(emptyList()))
    }

    @Test
    fun benchmarkCountsSecondsAndNotReadings() {
        // The CUKTECH charger sends a reading only now and then.
        val slow = List(31) { Point(it * 10, if (it in 10..13) 90.0 else 60.0, 20.0, 3.0) }
        assertEquals(90.0, Benchmark.of(slow)!!.sustained!!, 1e-6)
    }

    @Test
    fun benchmarkLeavesOutAPause() {
        // Nobody knows the power while the connection was lost.
        fun stretch(from: Int) = List(21) { Point(from + it, 60.0, 20.0, 3.0) }
        val broken = Benchmark.of(stretch(0) + stretch(620))!!
        assertNull(broken.sustained)
        assertEquals(60.0 * 40 / 3600, broken.wattHours, 1e-6)
        assertEquals(60.0, broken.average, 1e-6)
        assertEquals(640, broken.seconds)
    }

    private fun device(model: Model, vararg ports: Port) = DeviceUi(model.name, model.title, model.kind, model, Link.LIVE, ports = ports.toList())

    @Test
    fun efficiencyNeedsASourceAndATaker() {
        val charger = device(Model.CHARGER_160, Port("C1", 20.0, 3.0, 60.0), Port("C2", 9.0, 2.0, 18.0))
        val bank = device(Model.BANK_26K, Port("C1", 20.0, 2.7, 54.0, output = false), Port("C2", 9.0, 2.0, 18.0))
        val cable = device(Model.CUK_CABLE, Port("Out 1", 20.0, 2.0, 40.0), Port(INPUT, 20.0, 2.5, 50.0, output = false))
        fun of(a: DeviceUi, i: Int, b: DeviceUi, j: Int) = efficiency(a to a.ports[i], b to b.ports[j])
        assertEquals(0.9, of(charger, 0, bank, 0)!!, 1e-9)
        assertEquals(0.9, of(bank, 0, charger, 0)!!, 1e-9)
        // The input of a cable feeds its own outputs.
        assertEquals(0.8, of(cable, 0, cable, 1)!!, 1e-9)
        assertNull(of(charger, 0, charger, 1))
        assertNull(of(bank, 0, bank, 1))
        // Nothing gets more than its source gives, so these two don't belong together.
        assertNull(of(charger, 1, bank, 0))
    }

    @Test
    fun theFarEndOfACableHasToFit() {
        val cable = device(Model.CUK_CABLE, Port("Out 1", 19.5, 2.9, 56.5), Port(INPUT, 19.6, 3.0, 58.8, output = false))
        fun points(volts: Double, amps: Double) = List(12) { Point(it, volts * amps, volts, amps) }
        assertEquals(19.6, farEnd(listOf(cable), "charger", points(20.0, 3.1))!!, 1e-9)
        // Another load can have the same current by chance, but not the same voltage.
        assertNull(farEnd(listOf(cable), "charger", points(9.0, 3.1)))
        assertNull(farEnd(listOf(cable), "charger", points(20.0, 2.0)))
        assertNull(farEnd(listOf(cable), cable.address, points(19.6, 3.0)))
    }

    @Test
    fun cableCheckGradesRippleAndResistance() {
        fun steady(volts: Double, amps: Double, ripple: Double = 0.0) =
            List(12) { Point(it, volts * amps, volts + if (it % 2 == 0) ripple else 0.0, amps) }
        assertEquals(Grade.GOOD, CableCheck.of(steady(20.0, 3.0))!!.grade)
        assertEquals(Grade.FAIR, CableCheck.of(steady(20.0, 3.0, ripple = 0.6))!!.grade)
        assertEquals(Grade.POOR, CableCheck.of(steady(20.0, 3.0, ripple = 1.5))!!.grade)
        val measured = CableCheck.of(steady(20.0, 5.0), farEnd = 19.0)!!
        assertEquals(200.0, measured.milliohms!!, 1e-6)
        assertEquals(Grade.FAIR, measured.grade)
        assertNull(CableCheck.of(steady(20.0, 0.1)))
    }

    @Test
    fun slowChargeNamesTheReason() {
        fun reasons(device: DeviceUi, index: Int = 0) = slowCharge(device, index).joinToString { it.reason }
        assertTrue("Nothing draws" in reasons(charger(0.0)))
        val five = charger(0.0).copy(ports = listOf(port(10.0, volts = 5.0)))
        assertTrue("slowest level" in reasons(five))
        val cable = charger(0.0).copy(ports = listOf(port(58.0).copy(cable = "60 W cable")))
        assertTrue("60 W at most" in reasons(cable))
        val limits = PowerLimits(listOf(Limit("C1", 45, 15, 140), Limit("C2", 100, 15, 140)), 160)
        val custom = listOf(ControlGroup("", listOf(Control.Choice("mode", "", listOf(3 to "Custom"), 3))))
        assertTrue("limits C1 to 45 W" in reasons(charger(44.0, 0.0).copy(limits = limits, groups = custom)))
        assertTrue("of 160 W" in reasons(charger(40.0, 100.0).copy(limits = limits)))
        assertTrue("80 %" in slowCharge(charger(0.0).copy(ports = listOf(port(20.0, percent = 91))), 0).joinToString { it.advice })
        assertTrue("Nothing limits" in reasons(charger(20.0)))
        assertTrue("is off" in reasons(charger(0.0).copy(ports = listOf(port(0.0).copy(on = false)))))
    }

    @Test
    fun fullEnergyNeedsAClearChange() {
        assertEquals(100.0, fullEnergy(90, 40, 50.0)!!, 1e-9)
        assertEquals(100.0, fullEnergy(20, 45, 25.0)!!, 1e-9)
        assertNull(fullEnergy(50, 45, 5.0))
        assertNull(fullEnergy(50, 10, 0.0))
    }

    @Test
    fun limitsExplainWhyTheyAreWrong() {
        val limits = PowerLimits(listOf(Limit("C1", 0, 15, 140), Limit("C1 in", 0, 20, 140, input = true)), 160, 100)
        assertNull(limits.problem())
        assertEquals("C1 accepts 0 W, or 15 W to 140 W.", limits.with(listOf(10, 0)).problem())
        assertEquals("The inputs add up to 140 W. The device allows 100 W.", limits.with(listOf(100, 140)).problem())
    }
}

class EnergyTest {
    @Test
    fun addsEnergyBetweenReadings() {
        val meter = EnergyMeter()
        assertEquals(0.0, meter.add(0, 100.0), 1e-9)
        var wh = 0.0
        for (s in 1..3600) wh += meter.add(s * 1000L, 100.0)
        assertEquals(100.0, wh, 1e-6)
    }

    @Test
    fun aGapOrAClockThatGoesBackAddsNothing() {
        val meter = EnergyMeter()
        meter.add(100_000, 100.0)
        assertEquals(0.0, meter.add(200_000, 100.0), 1e-9)
        assertEquals(0.0, meter.add(150_000, 100.0), 1e-9)
        assertTrue(meter.add(151_000, 100.0) > 0)
    }

    @Test
    fun csvQuotesNames() {
        val lines = liveCsv("Desk, left", listOf(LivePoint(0, listOf(port(30.0), port(5.0, "C2", output = false))))).toList()
        assertEquals("time,device,port,volts,amps,watts,direction", lines[0])
        assertEquals("1970-01-01T00:00:00Z,\"Desk, left\",C1,20.000,1.500,30.00,out", lines[1])
        assertTrue(lines[2].endsWith(",in"))
        val history = historyCsv(listOf(Slice("a", "C1", 60, 0.5, 31.0, false))) { "He said \"hi\"" }.toList()
        assertEquals("1970-01-01T01:00:00Z,\"He said \"\"hi\"\"\",C1,0.5000,31.00,out", history[1])
        assertNotNull(history)
    }
}
