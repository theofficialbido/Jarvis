package app.jarvis.agent.tools

import app.jarvis.JarvisApp
import app.jarvis.agent.JarvisTool
import app.jarvis.agent.ToolError
import app.jarvis.data.Reminder
import app.jarvis.notify.Notifs
import app.jarvis.reminders.ReminderScheduler
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

private const val MAX_MINUTES = 5 * 366 * 24 * 60L

/** [n] when it is a sensible number of minutes from now: at least one, at most about five years. */
internal fun checkMinutes(n: Long, field: String): Long =
    if (n in 1..MAX_MINUTES) n else throw ToolError("$field must be between 1 and $MAX_MINUTES.")

/** When a reminder asked for at [now] should fire. */
internal fun reminderTime(input: JSONObject, now: Long, zone: ZoneId): Long {
    val at = when {
        input.has("in_minutes") -> now + checkMinutes(input.getLong("in_minutes"), "in_minutes") * 60_000
        input.optString("at").isNotBlank() -> parseDateTime(input.getString("at"), "at").atZone(zone).toInstant().toEpochMilli()
        else -> throw ToolError("Give either 'at' or 'in_minutes'.")
    }
    if (at <= now) throw ToolError("That time has already passed.")
    return at
}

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
        val at = reminderTime(input, now, ZoneId.systemDefault())
        val r = Reminder(text = input.getString("text").trim(), at = at)
        val id = app.db.reminders().insert(r)
        val exact = ReminderScheduler.schedule(app, r.copy(id = id))
        return JSONObject().put("id", id).put("at", PhoneCalendar.localString(at))
            .apply {
                if (!Notifs.allowed(app)) put("note", "Saved, but notifications are off for Jarvis, so it will not pop up until the user allows them in the phone's settings. Tell the user.")
                else if (!exact) put("note", "Exact alarms are off for Jarvis, so it may fire a few minutes late.")
            }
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
