package app.jarvis.agent

import app.jarvis.JarvisApp
import app.jarvis.agent.tools.BudgetAddExpense
import app.jarvis.agent.tools.Toolbox
import app.jarvis.agent.tools.eventTimes
import app.jarvis.agent.tools.movedTimes
import app.jarvis.agent.tools.parseDate
import app.jarvis.agent.tools.parseDateTime
import app.jarvis.agent.tools.parseMonth
import app.jarvis.agent.tools.phoneDigits
import app.jarvis.agent.tools.reminderTime
import app.jarvis.agent.tools.utcMidnight
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ToolArgsTest {
    private val schema = """{"type":"object","properties":{"id":{"type":"integer"},"amount":{"type":"number"},"on":{"type":"boolean"},
        "text":{"type":"string"},"status":{"type":"string","enum":["done","dismissed"]}}}"""

    private fun check(json: String) = ToolArgs.check(schema, JSONObject(json))
    private fun refused(json: String) = assertThrows(ToolError::class.java) { check(json) }.message!!

    @Test
    fun keepsGoodValuesAndDropsEmptyOnes() {
        val o = check("""{"id":5,"amount":12.5,"on":true,"text":"hi","status":null}""")
        assertEquals(5L, o.getLong("id"))
        assertEquals(12.5, o.getDouble("amount"), 0.0)
        assertTrue(o.getBoolean("on"))
        assertEquals("hi", o.getString("text"))
        assertFalse(o.has("status"))
        assertFalse(check("""{"status":" "}""").has("status"))
    }

    @Test
    fun readsNumbersSentAsText() {
        assertEquals(7L, check("""{"id":"7"}""").getLong("id"))
        assertEquals(5L, check("""{"id":5.0}""").getLong("id"))
    }

    @Test
    fun refusesWrongTypes() {
        assertTrue(refused("""{"id":5.9}""").contains("whole number"))
        assertTrue(refused("""{"id":99999999999999999999}""").contains("whole number"))
        assertTrue(refused("""{"id":"abc"}""").contains("id"))
        assertTrue(refused("""{"amount":"lots"}""").contains("number"))
        assertTrue(refused("""{"on":"maybe"}""").contains("true or false"))
        assertTrue(refused("""{"text":{"a":1}}""").contains("text"))
    }

    @Test
    fun refusesValuesOutsideTheEnum() {
        assertTrue(refused("""{"status":"archived"}""").contains("done, dismissed"))
    }

    @Test
    fun refusesUnknownFieldsAndTheToolsOwn() {
        assertTrue(refused("""{"repeat":"weekly"}""").contains("repeat"))
        assertTrue(refused("""{"text":"x","_phone":"123"}""").contains("_phone"))
    }

    @Test
    fun refusesHugeTexts() {
        check("""{"text":"${"a".repeat(ToolArgs.MAX_TEXT)}"}""")
        assertTrue(refused("""{"text":"${"a".repeat(ToolArgs.MAX_TEXT + 1)}"}""").contains("too long"))
    }

    @Test
    fun everyToolHasASchemaThatCanBeChecked() {
        for (tool in Toolbox.all(JarvisApp())) {
            val props = JSONObject(tool.schemaJson).getJSONObject("properties")
            for (name in props.keys()) assertTrue("${tool.name}.$name", props.getJSONObject(name).getString("type") in setOf("string", "integer", "number", "boolean"))
            assertTrue(tool.name, tool.requiredFields.all { props.has(it) })
        }
    }

    @Test
    fun theToolsThatNeedAConfirmation() = assertEquals(
        setOf("calendar_delete", "budget_add_expense", "whatsapp_reply", "whatsapp_send_new"),
        Toolbox.all(JarvisApp()).filter { it.risk == Risk.CONFIRM }.map { it.name }.toSet(),
    )

    // ---------------------------------------------------------------- dates, times, amounts, numbers

    private val cairo = ZoneId.of("Africa/Cairo")
    private val now = Instant.parse("2026-11-03T10:00:00Z").toEpochMilli()

    @Test
    fun timesWithAZoneAreRefusedInsteadOfReadAsLocal() {
        assertEquals("2026-11-03T15:30", parseDateTime("2026-11-03T15:30:00", "at").toString())
        for (s in listOf("2026-11-03T15:30Z", "2026-11-03T15:30:00+02:00", "2026-11-03", "tomorrow", "9999-01-01T00:00"))
            assertThrows(s, ToolError::class.java) { parseDateTime(s, "at") }
    }

    @Test
    fun datesAndMonths() {
        assertEquals(LocalDate.of(2026, 11, 3), parseDate("2026-11-03T15:30", "d"))
        for (s in listOf("2026-11-031", "2026-02-30", "0001-01-01", "")) assertThrows(s, ToolError::class.java) { parseDate(s, "d") }
        assertEquals("2026-11", parseMonth(" 2026-11 "))
        assertThrows(ToolError::class.java) { parseMonth("2026-13") }
    }

    @Test
    fun reminderTimes() {
        fun at(json: String) = reminderTime(JSONObject(json), now, cairo)
        assertEquals(now + 20 * 60_000, at("""{"in_minutes":20}"""))
        assertEquals(now + 60 * 60_000, at("""{"at":"2026-11-03T13:00"}"""))
        for (bad in listOf("""{"in_minutes":-5}""", """{"in_minutes":0}""", """{"in_minutes":${Long.MAX_VALUE}}""", """{"at":"2026-11-03T09:00"}""", "{}"))
            assertThrows(bad, ToolError::class.java) { at(bad) }
    }

    @Test
    fun allDayEventsLastUntilTheirLastDay() {
        val t = eventTimes(JSONObject("""{"start":"2026-11-03","end":"2026-11-05"}"""), cairo)
        assertTrue(t.allDay)
        assertEquals(utcMidnight(LocalDate.of(2026, 11, 3)), t.start)
        assertEquals(utcMidnight(LocalDate.of(2026, 11, 6)), t.end)
        val one = eventTimes(JSONObject("""{"start":"2026-11-03T09:00","all_day":true}"""), cairo)
        assertEquals(24 * 3_600_000L, one.end - one.start)
    }

    @Test
    fun timedEvents() {
        val t = eventTimes(JSONObject("""{"start":"2026-11-03T13:00"}"""), cairo)
        assertEquals(now + 3_600_000, t.start)
        assertEquals(3_600_000L, t.end - t.start)
        for (bad in listOf("""{"start":"2026-11-03T13:00","end":"2026-11-03T12:00"}""", """{"start":"2026-11-03T13:00","duration_minutes":-10}""",
            """{"start":"2026-11-03T13:00","duration_minutes":99999999}""", """{"start":"2026-11-05","end":"2026-11-03"}"""))
            assertThrows(bad, ToolError::class.java) { eventTimes(JSONObject(bad), cairo) }
    }

    @Test
    fun anAllDayEventMovesToTheDayThatWasAsked() {
        val day = utcMidnight(LocalDate.of(2026, 11, 3))
        val dayMs = 24 * 3_600_000L
        for (start in listOf("2026-11-05", "2026-11-05T00:00")) {
            val t = movedTimes(start, null, day, day + 2 * dayMs, true, cairo)
            assertEquals(day + 2 * dayMs, t.start)
            assertEquals(day + 4 * dayMs, t.end)
        }
        assertThrows(ToolError::class.java) { movedTimes("2026-11-05T15:00", null, day, day + dayMs, true, cairo) }
        val timed = movedTimes("2026-11-03T14:00", null, now, now + 1_800_000, false, cairo)
        assertEquals(now + 2 * 3_600_000, timed.start)
        assertEquals(1_800_000L, timed.end - timed.start)
    }

    @Test
    fun amountsMatchWhatTheCardShows() {
        for (ok in listOf(0.01, 12.5, 12.34, 1200.0, 10_000_000.0)) assertNull("$ok", BudgetAddExpense.amountProblem(ok))
        for (bad in listOf(0.0, -5.0, 0.001, 12.345, 1e12, Double.NaN)) assertNotNull("$bad", BudgetAddExpense.amountProblem(bad))
    }

    @Test
    fun phoneNumbers() {
        assertEquals("447700900123", phoneDigits("+44 7700 900-123"))
        assertEquals("447700900123", phoneDigits("00447700900123"))
        assertEquals("447700900123", phoneDigits("\u202a+447700900123\u202c"))
        for (bad in listOf("Mum", "Mum 447700900123", "", "+", "12345", "*100#", "1234567890123456")) assertNull(bad, phoneDigits(bad))
    }
}
