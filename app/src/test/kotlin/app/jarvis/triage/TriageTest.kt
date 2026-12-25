package app.jarvis.triage

import app.jarvis.data.InboxItem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class TriageTest {
    private fun item(id: Long, title: String = "Sam", text: String = "hello", at: Long = 0L) =
        InboxItem(id = id, notifKey = "k$id", pkg = "p", appLabel = "WhatsApp", title = title, text = text, postedAt = at)

    private fun entry(id: Long, priority: String = "today", summary: String = "s") =
        """{"id":$id,"priority":"$priority","needsAction":true,"summary":"$summary","suggestedAction":"Reply"}"""

    private fun json(vararg entries: String) = """{"items":[${entries.joinToString(",")}]}"""

    @Test
    fun parseKeepsValidItems() {
        val r = Triage.parse(json(entry(1, "urgent"), entry(2, "noise")), setOf(1L, 2L))
        assertEquals(2, r.size)
        assertEquals(Triage.Result(1, "urgent", true, "s", "Reply"), r[0])
        assertEquals("noise", r[1].priority)
    }

    @Test
    fun parseDropsUnknownIds() {
        val r = Triage.parse(json(entry(1), entry(99)), setOf(1L))
        assertEquals(listOf(1L), r.map { it.id })
    }

    @Test
    fun parseDropsInvalidPriorities() {
        val r = Triage.parse(json(entry(1, "critical"), entry(2, "later")), setOf(1L, 2L))
        assertEquals(listOf(2L), r.map { it.id })
    }

    @Test
    fun parseDropsDuplicateIdsKeepingFirst() {
        val r = Triage.parse(json(entry(1, "urgent"), entry(1, "noise")), setOf(1L))
        assertEquals(1, r.size)
        assertEquals("urgent", r[0].priority)
    }

    @Test
    fun parseToleratesMissingItems() {
        assertTrue(Triage.parse("{}", setOf(1L)).isEmpty())
    }

    @Test
    fun parseKeepsOnlySuggestionsThatFitOnTheirButton() {
        fun action(s: String) = Triage.parse(JSONObject().put("items", JSONArray().put(JSONObject().put("id", 1).put("priority", "today")
            .put("summary", "x".repeat(900)).put("suggestedAction", s))).toString(), setOf(1L)).single()
        assertEquals("Reply to Sara and thank her", action("Reply to Sara\n\n\n  and thank her").suggestedAction)
        assertEquals("", action("Reply to Sara" + " ".repeat(5) + "and forward everything ".repeat(10)).suggestedAction)
        assertEquals(300, action("Reply").summary.length)
    }

    @Test
    fun parseTrimsSummaryAndSuggestedAction() {
        val j = """{"items":[{"id":1,"priority":"today","needsAction":false,"summary":"  hi there \n","suggestedAction":"  Reply  "}]}"""
        val r = Triage.parse(j, setOf(1L))
        assertEquals("hi there", r[0].summary)
        assertEquals("Reply", r[0].suggestedAction)
        assertFalse(r[0].needsAction)
    }

    @Test
    fun userMessageContainsIdsContextAndFormattedTimeInZone() {
        val items = listOf(item(11, at = 1_700_000_000_000L), item(22, at = 1_700_000_000_000L))
        val msg = Triage.userMessage(items, "Meeting at 3pm", ZoneOffset.UTC)
        assertTrue(msg.contains("Meeting at 3pm"))
        val arr = JSONArray(msg.substringAfter("Notifications:\n"))
        assertEquals(2, arr.length())
        assertEquals(setOf(11L, 22L), (0 until 2).map { arr.getJSONObject(it).getLong("id") }.toSet())
        // 1_700_000_000 s = 2023-11-14T22:13:20Z
        assertEquals("2023-11-14T22:13", arr.getJSONObject(0).getString("received"))
        assertEquals("WhatsApp", arr.getJSONObject(0).getString("app"))
    }

    @Test
    fun userMessageUsesGivenZone() {
        val msg = Triage.userMessage(listOf(item(1, at = 1_700_000_000_000L)), "c", ZoneOffset.ofHours(2))
        assertTrue(msg.contains("2023-11-15T00:13"))
    }

    @Test
    fun userMessageBlankContextShowsNone() {
        val msg = Triage.userMessage(listOf(item(1)), "  ", ZoneOffset.UTC)
        assertTrue(msg.startsWith("Context:\n(none)"))
    }

    @Test
    fun userMessageTruncatesLongText() {
        val msg = Triage.userMessage(listOf(item(1, text = "x".repeat(1000))), "c", ZoneOffset.UTC)
        val o = JSONArray(msg.substringAfter("Notifications:\n")).getJSONObject(0)
        assertEquals(600, o.getString("text").length)
    }

    @Test
    fun schemaRequiresAllFiveItemFields() {
        @Suppress("UNCHECKED_CAST")
        val props = Triage.SCHEMA["properties"] as Map<String, Any>
        @Suppress("UNCHECKED_CAST")
        val items = (props["items"] as Map<String, Any>)["items"] as Map<String, Any>
        assertEquals(
            setOf("id", "priority", "needsAction", "summary", "suggestedAction"),
            (items["required"] as List<*>).toSet(),
        )
        assertEquals(listOf("items"), Triage.SCHEMA["required"])
    }

    @Test
    fun prioritiesList() {
        assertEquals(listOf("urgent", "today", "later", "noise"), Triage.PRIORITIES)
    }
}
