package com.bido.jarvis.agent.tools

import com.bido.jarvis.JarvisApp
import com.bido.jarvis.agent.JarvisTool
import com.bido.jarvis.agent.ToolError
import com.bido.jarvis.data.Reminder
import com.bido.jarvis.reminders.ReminderScheduler
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

class ReminderSet(private val app: JarvisApp) : JarvisTool(
    "reminder_set",
    "Set a reminder that pops up as a notification at an exact time. Give either 'at' or 'in_minutes'.",
    """{"type":"object","properties":{
        "text":{"type":"string","description":"What to remind the user about, e.g. 'Call Mum back'"},
        "at":{"type":"string","description":"Local time, yyyy-MM-ddTHH:mm"},
        "in_minutes":{"type":"integer","description":"Minutes from now"}},"required":["text"]}""",
) {
    override val label = "Setting a reminder"
    override suspend fun run(input: JSONObject): String {
        val now = System.currentTimeMillis()
        val at = when {
            input.has("in_minutes") -> now + input.getLong("in_minutes").coerceAtLeast(1) * 60_000
            input.optString("at").isNotBlank() ->
                parseDateTime(input.getString("at"), "at").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            else -> throw ToolError("Give either 'at' or 'in_minutes'.")
        }
        if (at <= now) throw ToolError("That time has already passed.")
        val r = Reminder(text = input.getString("text").trim(), at = at)
        val id = app.db.reminders().insert(r)
        val exact = ReminderScheduler.schedule(app, r.copy(id = id))
        return JSONObject().put("id", id).put("at", PhoneCalendar.localString(at))
            .apply { if (!exact) put("note", "Exact alarms are off for Jarvis, so it may fire a few minutes late.") }
            .toString()
    }
}

class ReminderList(private val app: JarvisApp) : JarvisTool(
    "reminder_list", "List upcoming reminders set with Jarvis.", """{"type":"object","properties":{}}""",
) {
    override val label = "Checking your reminders"
    override suspend fun run(input: JSONObject): String {
        val list = app.db.reminders().upcoming()
        if (list.isEmpty()) return "No upcoming reminders."
        return JSONArray(list.map { JSONObject().put("id", it.id).put("text", it.text).put("at", PhoneCalendar.localString(it.at)) }).toString()
    }
}

class ReminderCancel(private val app: JarvisApp) : JarvisTool(
    "reminder_cancel", "Cancel a reminder by id (from reminder_list).",
    """{"type":"object","properties":{"id":{"type":"integer"}},"required":["id"]}""",
) {
    override val label = "Updating your reminders"
    override suspend fun run(input: JSONObject): String {
        val id = input.getLong("id")
        ReminderScheduler.cancel(app, id)
        if (app.db.reminders().delete(id) == 0) throw ToolError("No reminder $id.")
        return "Cancelled."
    }
}
