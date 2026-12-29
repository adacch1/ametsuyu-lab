package app.chargehub

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class Span(val label: String) { DAY("Day"), WEEK("Week"), MONTH("Month") }

/** One day, week, or month. [offset] 0 holds [today], and -1 is the period before. */
class Period(val span: Span, offset: Int, today: LocalDate, weekStart: DayOfWeek = DayOfWeek.MONDAY) {
    val first: LocalDate = when (span) {
        Span.DAY -> today.plusDays(offset.toLong())
        Span.WEEK -> today.minusDays(((today.dayOfWeek.value - weekStart.value + 7) % 7).toLong()).plusWeeks(offset.toLong())
        Span.MONTH -> today.withDayOfMonth(1).plusMonths(offset.toLong())
    }
    val last: LocalDate = when (span) {
        Span.DAY -> first
        Span.WEEK -> first.plusDays(6)
        Span.MONTH -> first.plusMonths(1).minusDays(1)
    }

    val title: String = when (span) {
        Span.DAY -> when (offset) {
            0 -> "Today"
            -1 -> "Yesterday"
            else -> first.format(if (first.year == today.year) DAY else DATE)
        }
        Span.WEEK -> when (offset) {
            0 -> "This week"
            -1 -> "Last week"
            else -> first.format(if (first.month == last.month) DAY_OF_MONTH else SHORT) + " – " + last.format(if (first.year == today.year) SHORT else DATE)
        }
        Span.MONTH -> if (offset == 0) "This month" else first.format(MONTH)
    }

    /** A day has one column for each hour. Other periods have one for each day. */
    val columns = if (span == Span.DAY) 24 else (last.toEpochDay() - first.toEpochDay()).toInt() + 1

    /** Returns the text for the axis, or null for a column without one. */
    fun label(column: Int): String? = when (span) {
        Span.DAY -> if (column % 6 == 0) clock(column * 60).replace(":00", "") else null
        Span.WEEK -> first.plusDays(column.toLong()).format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH))
        Span.MONTH -> if (column % 7 == 0) "${column + 1}" else null
    }

    fun name(column: Int): String = when (span) {
        Span.DAY -> "${clock(column * 60)} – ${clock((column + 1) % 24 * 60)}"
        else -> first.plusDays(column.toLong()).format(DAY)
    }

    /** Adds up [slices] for each column: minutes for a day, and days for the other periods. */
    fun sum(slices: List<Slice>, zone: ZoneId): List<Double> {
        val sums = DoubleArray(columns)
        for (s in slices) {
            val column = if (span == Span.DAY) Instant.ofEpochSecond(s.time * 60).atZone(zone).hour else (s.time - first.toEpochDay()).toInt()
            if (column in sums.indices) sums[column] += s.wattHours
        }
        return sums.toList()
    }

    /** The first and the last minute, counted since 1970. */
    fun minutes(zone: ZoneId): Pair<Long, Long> =
        first.atStartOfDay(zone).toEpochSecond() / 60 to last.plusDays(1).atStartOfDay(zone).toEpochSecond() / 60 - 1

    /** Whether a slice of the table of days belongs to this period. */
    operator fun contains(slice: Slice) = slice.time in first.toEpochDay()..last.toEpochDay()

    /** The number of periods from [earlier] to this one, with both. */
    fun since(earlier: Period): Int = when (span) {
        Span.DAY -> ChronoUnit.DAYS
        Span.WEEK -> ChronoUnit.WEEKS
        Span.MONTH -> ChronoUnit.MONTHS
    }.between(earlier.first, first).toInt() + 1

    private companion object {
        val DAY_OF_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d", Locale.ENGLISH)
        val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        val MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    }
}
