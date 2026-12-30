package app.chargehub

import android.app.ApplicationExitInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontWeight
import app.chargehub.ui.checkedAt
import app.chargehub.ui.lines
import app.chargehub.ui.marked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class UpdatesTest {
    init {
        Locale.setDefault(Locale.UK)
    }

    private val hour = 3_600_000L

    @Test
    fun looksOnceADay() {
        val now = 1_800_000_000_000
        assertTrue(isDue(0, now))
        assertFalse(isDue(now - 23 * hour, now))
        assertTrue(isDue(now - 24 * hour, now))
        // Somebody set the clock back after the last look.
        assertTrue(isDue(now + hour, now))
    }

    @Test
    fun saysWhenItLooked() {
        val now = ZonedDateTime.of(2027, 1, 1, 9, 0, 0, 0, ZoneId.of("Europe/Paris"))
        fun text(at: ZonedDateTime) = checkedAt(at.toInstant().toEpochMilli(), now)
        assertEquals("Checked today at 08:05", text(now.withHour(8).withMinute(5)))
        assertEquals("Checked yesterday at 23:59", text(now.minusDays(1).withHour(23).withMinute(59)))
        assertEquals("Checked on 28 December", text(now.minusDays(4)))
        assertEquals("Not checked for updates yet", checkedAt(0, now))
    }

    @Test
    fun waitsForWhatMustNotStop() {
        assertNull(unfinished(null, null, emptyMap()))
        assertNull(unfinished(Flash("a", "Done", 1f, ended = true), null, emptyMap()))
        assertTrue("firmware" in unfinished(Flash("a", "Preparing"), null, emptyMap())!!)
        assertTrue("recording" in unfinished(null, Recording("a", 0, "C1", 0, 0, emptyList()), emptyMap())!!)
        assertTrue("picture" in unfinished(null, null, mapOf("a" to 0.5f))!!)
    }

    @Test
    fun noticesThatAndroidEndedTheApp() {
        val now = 1_800_000_000_000
        val start = now - 9 * hour
        val pause = Pause(now - 2 * hour, now)
        fun found(reason: Int, ended: Long = pause.from, started: Long = start) = pauseOf(listOf(ended to reason), started, now)
        for (reason in listOf(ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_OTHER, ApplicationExitInfo.REASON_FREEZER))
            assertEquals("$reason", pause, found(reason))
        // The owner, an update, or a mistake of the app ended it.
        for (reason in listOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_PACKAGE_UPDATED, ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_EXIT_SELF))
            assertNull("$reason", found(reason))
        val lowMemory = ApplicationExitInfo.REASON_LOW_MEMORY
        // Android started the app again soon, or somebody set the clock back.
        assertNull(found(lowMemory, now - 4 * 60_000))
        assertNull(found(lowMemory, now + hour))
        // Nobody wanted the app to run.
        assertNull(found(lowMemory, started = 0))
        // A restart of the phone leaves no record, so the last one belongs to an earlier run.
        assertNull(found(lowMemory, start - hour))
        // A widget can start the app for a moment without its service. The first end after the start counts.
        assertEquals(pause, pauseOf(listOf(now - hour to lowMemory, pause.from to lowMemory, start - hour to lowMemory), start, now))
        assertNull(pauseOf(listOf(now - hour to lowMemory, pause.from to ApplicationExitInfo.REASON_USER_REQUESTED), start, now))
    }

    @Test
    fun namesThePause() {
        val zone = ZoneId.of("Europe/Paris")
        val now = ZonedDateTime.of(2027, 1, 1, 13, 0, 0, 0, zone)
        fun text(from: ZonedDateTime, to: ZonedDateTime) = Pause(from.toInstant().toEpochMilli(), to.toInstant().toEpochMilli()).text(now)
        assertEquals("from 10:42 to 12:15", text(now.withHour(10).withMinute(42), now.withHour(12).withMinute(15)))
        assertEquals("from 31 December, 22:10 to today, 06:30", text(now.minusDays(1).withHour(22).withMinute(10), now.withHour(6).withMinute(30)))
        // Without the word, this looks like one night.
        assertEquals("from 28 December, 22:10 to today, 06:30", text(now.minusDays(4).withHour(22).withMinute(10), now.withHour(6).withMinute(30)))
        assertEquals("from 28 December, 22:10 to 29 December, 06:30", text(now.minusDays(4).withHour(22).withMinute(10), now.minusDays(3).withHour(6).withMinute(30)))
        assertEquals("from 28 December, 10:42 to 12:15", text(now.minusDays(4).withHour(10).withMinute(42), now.minusDays(4).withHour(12).withMinute(15)))
    }

    @Test
    fun splitsTheNewsIntoLines() {
        val news = "The first public\nversion.\n\n- One item\n  goes on.\n- Another\n\nThe end."
        assertEquals(listOf("The first public version.", "- One item goes on.", "- Another", "The end."), lines(news))
        assertEquals(emptyList<String>(), lines(" \n"))
        // GitHub ends the lines of a text from its editor like Windows.
        assertEquals(listOf("One", "- Two"), lines("One\r\n\r\n- Two\r\n"))
    }

    @Test
    fun showsTheMarksOfTheNews() {
        val text = marked("Open **Lab**, run `x`, and read [the page](https://example.com/a?b=1). 2 * 3 [no link](javascript:x)", Color.Blue)
        assertEquals("Open Lab, run x, and read the page. 2 * 3 [no link](javascript:x)", text.text)
        val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.SemiBold }
        assertEquals("Lab", text.text.substring(bold.start, bold.end))
        val link = text.getLinkAnnotations(0, text.length).single()
        assertEquals("the page", text.text.substring(link.start, link.end))
        assertEquals("https://example.com/a?b=1", (link.item as LinkAnnotation.Url).url)
    }
}
