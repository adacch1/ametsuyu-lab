package app.chargehub

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class PeriodsTest {
    init {
        Locale.setDefault(Locale.US)
    }

    private val monday = LocalDate.of(2027, 1, 4)

    private fun titles(span: Span, vararg offsets: Int) = offsets.map { Period(span, it, monday).title }

    @Test
    fun namesPeriods() {
        assertEquals(listOf("Today", "Yesterday", "Sat, 2 Jan", "31 Dec 2026"), titles(Span.DAY, 0, -1, -2, -4))
        assertEquals(listOf("This week", "Last week", "21 – 27 Dec 2026", "30 Nov – 6 Dec 2026"), titles(Span.WEEK, 0, -1, -2, -5))
        assertEquals(listOf("This month", "December 2026"), titles(Span.MONTH, 0, -1))
    }

    @Test
    fun namesHoursLikeThePhone() {
        val day = Period(Span.DAY, 0, monday)
        // Java puts a narrow space before AM and PM.
        fun String.plain() = replace('\u202F', ' ')
        assertEquals(listOf("12 AM", "6 AM", "12 PM", "6 PM"), (0..23).mapNotNull(day::label).map { it.plain() })
        assertEquals("11:00 PM – 12:00 AM", day.name(23).plain())
    }

    @Test
    fun countsPeriods() {
        fun count(span: Span, earlier: LocalDate) = Period(span, 0, monday).since(Period(span, 0, earlier))
        assertEquals(1, count(Span.DAY, monday))
        assertEquals(366, count(Span.DAY, monday.minusDays(365)))
        assertEquals(2, count(Span.WEEK, monday.minusDays(1)))
        assertEquals(2, count(Span.MONTH, LocalDate.of(2026, 12, 31)))
        assertEquals(13, count(Span.MONTH, LocalDate.of(2026, 1, 31)))
    }

    @Test
    fun addsUpPorts() {
        fun slice(port: String, day: Long, wh: Double, peak: Double) = Slice("a", port, day, wh, peak, false)
        val ports = listOf(slice("C1", 1, 2.0, 60.0), slice("C2", 1, 5.0, 20.0), slice("C1", 2, 4.0, 40.0)).byPort()
        assertEquals(listOf("C1" to 6.0, "C2" to 5.0), ports.map { it.port to it.wattHours })
        assertEquals(60.0, ports[0].peak, 0.0)
        val week = Period(Span.WEEK, 0, monday)
        assertEquals(listOf(true, true, false), listOf(0L, 6L, 7L).map { slice("C1", monday.toEpochDay() + it, 1.0, 1.0) in week })
    }

    @Test
    fun fillsDaysWithoutMinutes() {
        val zone = ZoneId.of("Asia/Bangkok")
        val day = monday.toEpochDay()
        fun slice(time: Long, wh: Double) = Slice("a", "C1", time, wh, 60.0, false)
        val days = listOf(slice(day, 5.0), slice(day + 1, 7.0))
        // Midnight in Bangkok is 17:00 UTC on the day before.
        val midnight = (day * 24 - 7) * 60
        val minute = slice(midnight + 24 * 60 + 90, 7.0)
        assertEquals(listOf(slice(midnight, 5.0), minute), listOf(minute).withDays(days, zone))
        assertEquals(listOf(midnight, midnight + 24 * 60), emptyList<Slice>().withDays(days, zone).map { it.time })
    }

    @Test
    fun theOldestDayKeepsItsEnergy() {
        val zone = ZoneId.of("Asia/Bangkok")
        val day = monday.toEpochDay()
        val midnight = (day * 24 - 7) * 60
        fun slice(time: Long, wh: Double) = Slice("a", "C1", time, wh, 60.0, false)
        val days = listOf(slice(day, 5.0), slice(day + 1, 7.0))
        val evening = slice(midnight + 20 * 60, 2.0)
        val next = slice(midnight + 24 * 60 + 90, 7.0)
        // The minutes of the morning are more than five weeks old, so they are gone.
        assertEquals(listOf(slice(midnight, 5.0), next), listOf(evening, next).withDays(days, zone))
        val whole = evening.copy(wattHours = 5.0)
        assertEquals(listOf(whole, next), listOf(whole, next).withDays(days, zone))
    }

    @Test
    fun knowsTheEnergyThatACablePassesOn() {
        fun passes(port: String) = Slice("a", port, 0, 1.0, 1.0, false).passes
        assertEquals(listOf(true, true, false, false), listOf("Out 1", "Out 2", "C1", "A").map(::passes))
    }
}
