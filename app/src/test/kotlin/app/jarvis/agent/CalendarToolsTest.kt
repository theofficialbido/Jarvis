package app.jarvis.agent

import android.content.ContextWrapper
import app.jarvis.agent.tools.CalendarDelete
import app.jarvis.agent.tools.PhoneCalendar
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class CalendarToolsTest {
    private val day = LocalDate.of(2026, 11, 3)

    private fun allDay(date: LocalDate, zone: String) = PhoneCalendar.inRange(
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        true, day, day.plusDays(1), ZoneId.of(zone),
    )

    private fun timed(start: String, end: String): Boolean {
        val zone = ZoneId.of("Africa/Cairo")
        fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        return PhoneCalendar.inRange(ms(start), ms(end), false, day, day.plusDays(1), zone)
    }

    @Test
    fun allDayEventsStayOnTheirOwnDay() {
        for (zone in listOf("UTC", "Africa/Cairo", "America/New_York")) {
            assertTrue(zone, allDay(day, zone))
            assertFalse(zone, allDay(day.minusDays(1), zone))
            assertFalse(zone, allDay(day.plusDays(1), zone))
        }
    }

    @Test
    fun timedEventsThatOnlyTouchMidnightAreLeftOut() {
        assertFalse(timed("2026-11-02T22:00", "2026-11-03T00:00"))
        assertFalse(timed("2026-11-04T00:00", "2026-11-04T01:00"))
        assertTrue(timed("2026-11-02T23:00", "2026-11-03T00:30"))
        assertTrue(timed("2026-11-03T00:00", "2026-11-03T00:00"))
    }
}
