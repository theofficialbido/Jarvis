package app.jarvis.agent.tools

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import app.jarvis.agent.JarvisTool
import app.jarvis.agent.Risk
import app.jarvis.agent.ToolError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.TimeZone

/** The phone's own calendar (CalendarContract), which covers every account synced to the device. */
object PhoneCalendar {
    const val MAX_EVENTS = 100

    fun requirePermission(ctx: Context, write: Boolean = false) {
        val perm = if (write) Manifest.permission.WRITE_CALENDAR else Manifest.permission.READ_CALENDAR
        if (ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED)
            throw ToolError("Calendar permission isn't granted. Open Jarvis, Settings, and allow Calendar.")
    }

    data class Event(val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean, val location: String, val calendar: String)

    /** Events overlapping [from, to) in local time, recurring ones expanded, whose title contains [search]. At most [limit]. */
    fun events(ctx: Context, from: LocalDate, toExclusive: LocalDate, search: String = "", limit: Int = MAX_EVENTS): List<Event> {
        requirePermission(ctx)
        val zone = ZoneId.systemDefault()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from.atStartOfDay(zone).toInstant().toEpochMilli())
            ContentUris.appendId(it, toExclusive.atStartOfDay(zone).toInstant().toEpochMilli())
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        )
        val out = mutableListOf<Event>()
        ctx.contentResolver.query(uri, proj, "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext() && out.size < limit) {
                val e = Event(c.getLong(0), c.getString(1) ?: "(no title)", c.getLong(2), c.getLong(3), c.getInt(4) == 1, c.getString(5) ?: "", c.getString(6) ?: "")
                if (inRange(e.begin, e.end, e.allDay, from, toExclusive, zone) && e.title.contains(search, ignoreCase = true)) out += e
            }
        }
        return out
    }

    /** The provider also returns events that only touch the range, and compares all-day ones (UTC midnights) as if local. */
    internal fun inRange(begin: Long, end: Long, allDay: Boolean, from: LocalDate, toExclusive: LocalDate, zone: ZoneId): Boolean {
        val z = if (allDay) ZoneOffset.UTC else zone
        val start = from.atStartOfDay(z).toInstant().toEpochMilli()
        val stop = toExclusive.atStartOfDay(z).toInstant().toEpochMilli()
        return begin < stop && (end > start || begin >= start)
    }

    fun toJson(e: Event): JSONObject = JSONObject().apply {
        put("event_id", e.id)
        put("title", e.title)
        if (e.allDay) {
            // all-day events are stored at UTC midnight
            put("date", Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).toLocalDate().toString())
            put("all_day", true)
        } else {
            put("start", localString(e.begin))
            put("end", localString(e.end))
        }
        if (e.location.isNotBlank()) put("location", e.location)
        put("calendar", e.calendar)
    }

    fun localString(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime().toString().take(16)

    /** The calendar new events go to: the primary visible one the user can write to. */
    fun defaultCalendarId(ctx: Context): Long {
        val proj = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val sel = "${CalendarContract.Calendars.VISIBLE} = 1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}"
        ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, sel, null, "${CalendarContract.Calendars.IS_PRIMARY} DESC")?.use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        throw ToolError("There's no writable calendar on this phone. Add a Google or Samsung account calendar first.")
    }
}

internal fun parseDateTime(s: String, field: String): LocalDateTime = try {
    LocalDateTime.parse(s.trim().take(16))
} catch (e: DateTimeParseException) {
    throw ToolError("$field must look like 2026-11-03T15:30.")
}

class CalendarList(private val ctx: Context) : JarvisTool(
    "calendar_list",
    "List calendar events between two dates (inclusive), from every calendar on the phone. Returns event_id, title, start/end in local time (or date for all-day events), location.",
    """{"type":"object","properties":{
        "from_date":{"type":"string","description":"yyyy-MM-dd"},
        "to_date":{"type":"string","description":"yyyy-MM-dd, inclusive. Defaults to from_date."},
        "search":{"type":"string","description":"Optional text to filter titles"}},"required":["from_date"]}""",
) {
    override val label = "Checking your calendar"
    override suspend fun run(input: JSONObject): String = withContext(Dispatchers.IO) {
        val from = parseDate(input.getString("from_date"), "from_date")
        val to = input.optString("to_date").takeIf { it.isNotBlank() }?.let { parseDate(it, "to_date") } ?: from
        if (to.isBefore(from)) throw ToolError("to_date is before from_date.")
        if (to.isAfter(from.plusDays(92))) throw ToolError("Ask for at most three months at a time.")
        val q = input.optString("search").trim()
        val max = PhoneCalendar.MAX_EVENTS
        val events = PhoneCalendar.events(ctx, from, to.plusDays(1), q, limit = max + 1)
        if (events.isEmpty()) "No events." else JSONArray(events.take(max).map(PhoneCalendar::toJson)).toString() +
            (if (events.size > max) "\nOnly the first $max events are listed; there are more. Use a shorter period or a search." else "")
    }
}

class CalendarCreate(private val ctx: Context) : JarvisTool(
    "calendar_create",
    "Create a calendar event on the phone's primary calendar.",
    """{"type":"object","properties":{
        "title":{"type":"string"},
        "start":{"type":"string","description":"Local start, yyyy-MM-ddTHH:mm. For all-day events just yyyy-MM-dd."},
        "end":{"type":"string","description":"Local end, yyyy-MM-ddTHH:mm. Optional."},
        "duration_minutes":{"type":"integer","description":"Used when end is missing. Default 60."},
        "all_day":{"type":"boolean"},
        "location":{"type":"string"},
        "notes":{"type":"string"},
        "reminder_minutes":{"type":"integer","description":"Alert this many minutes before. Default 30; -1 for none."}},
        "required":["title","start"]}""",
) {
    override val label = "Adding it to your calendar"
    override suspend fun run(input: JSONObject): String = withContext(Dispatchers.IO) {
        PhoneCalendar.requirePermission(ctx, write = true)
        val cal = PhoneCalendar.defaultCalendarId(ctx)
        val allDay = input.optBoolean("all_day", false) || input.getString("start").trim().length <= 10
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, cal)
            put(CalendarContract.Events.TITLE, input.getString("title"))
            input.optString("location").takeIf { it.isNotBlank() }?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
            input.optString("notes").takeIf { it.isNotBlank() }?.let { put(CalendarContract.Events.DESCRIPTION, it) }
            if (allDay) {
                val day = parseDate(input.getString("start"), "start")
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                put(CalendarContract.Events.DTSTART, day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND, day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            } else {
                val zone = ZoneId.systemDefault()
                val start = parseDateTime(input.getString("start"), "start")
                val end = input.optString("end").takeIf { it.isNotBlank() }?.let { parseDateTime(it, "end") }
                    ?: start.plusMinutes(input.optLong("duration_minutes", 60))
                if (!end.isAfter(start)) throw ToolError("The end must be after the start.")
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(CalendarContract.Events.DTSTART, start.atZone(zone).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND, end.atZone(zone).toInstant().toEpochMilli())
            }
        }
        val uri = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: throw ToolError("The calendar didn't accept the event.")
        val id = ContentUris.parseId(uri)
        val mins = input.optInt("reminder_minutes", if (allDay) -1 else 30)
        if (mins >= 0) {
            ctx.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, id)
                put(CalendarContract.Reminders.MINUTES, mins)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            })
        }
        JSONObject().put("event_id", id).put("created", true).toString()
    }
}

class CalendarUpdate(private val ctx: Context) : JarvisTool(
    "calendar_update",
    "Change an existing calendar event (get event_id from calendar_list). Moving the start keeps the duration unless end is given. Changing a recurring event changes the whole series.",
    """{"type":"object","properties":{
        "event_id":{"type":"integer"},
        "title":{"type":"string"},
        "start":{"type":"string","description":"yyyy-MM-ddTHH:mm"},
        "end":{"type":"string","description":"yyyy-MM-ddTHH:mm"},
        "location":{"type":"string"}},"required":["event_id"]}""",
) {
    override val label = "Updating your calendar"
    override suspend fun run(input: JSONObject): String = withContext(Dispatchers.IO) {
        PhoneCalendar.requirePermission(ctx, write = true)
        val id = input.getLong("event_id")
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        var oldStart = 0L
        var oldEnd = 0L
        var recurring = false
        ctx.contentResolver.query(uri, arrayOf(CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND, CalendarContract.Events.RRULE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) throw ToolError("No event $id.")
            oldStart = c.getLong(0); oldEnd = c.getLong(1); recurring = !c.getString(2).isNullOrBlank()
        } ?: throw ToolError("No event $id.")
        val zone = ZoneId.systemDefault()
        val values = ContentValues()
        input.optString("title").takeIf { it.isNotBlank() }?.let { values.put(CalendarContract.Events.TITLE, it) }
        input.optString("location").takeIf { it.isNotBlank() }?.let { values.put(CalendarContract.Events.EVENT_LOCATION, it) }
        val newStart = input.optString("start").takeIf { it.isNotBlank() }?.let { parseDateTime(it, "start").atZone(zone).toInstant().toEpochMilli() }
        val newEnd = input.optString("end").takeIf { it.isNotBlank() }?.let { parseDateTime(it, "end").atZone(zone).toInstant().toEpochMilli() }
        if (newStart != null || newEnd != null) {
            if (recurring) throw ToolError("That's a recurring event; change its time in the calendar app so only the right occurrence moves.")
            val s = newStart ?: oldStart
            val e = newEnd ?: (if (oldEnd > 0) s + (oldEnd - oldStart) else s + 3_600_000)
            if (e <= s) throw ToolError("The end must be after the start.")
            values.put(CalendarContract.Events.DTSTART, s)
            values.put(CalendarContract.Events.DTEND, e)
        }
        if (values.size() == 0) throw ToolError("Nothing to change.")
        ctx.contentResolver.update(uri, values, null, null)
        "Updated."
    }
}

class CalendarDelete(private val ctx: Context) : JarvisTool(
    "calendar_delete",
    "Delete a calendar event (get event_id from calendar_list). Deleting a recurring event deletes the whole series, past and future; a single occurrence can't be deleted here. Needs the user's confirmation.",
    """{"type":"object","properties":{"event_id":{"type":"integer"}},"required":["event_id"]}""",
    Risk.CONFIRM,
) {
    override val label = "Updating your calendar"

    override suspend fun precheck(input: JSONObject): String? = withContext(Dispatchers.IO) {
        PhoneCalendar.requirePermission(ctx, write = true)
        val id = input.getLong("event_id")
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        ctx.contentResolver.query(uri, arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART, CalendarContract.Events.ALL_DAY, CalendarContract.Events.RRULE, CalendarContract.Events.RDATE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@withContext "No event $id."
            input.put("_title", c.getString(0) ?: "(no title)")
            input.put("_when", if (c.getInt(2) == 1) Instant.ofEpochMilli(c.getLong(1)).atZone(ZoneOffset.UTC).toLocalDate().toString()
                else PhoneCalendar.localString(c.getLong(1)))
            input.put("_series", !c.getString(3).isNullOrBlank() || !c.getString(4).isNullOrBlank())
        } ?: return@withContext "No event $id."
        null
    }

    override fun describe(input: JSONObject) =
        if (input.optBoolean("_series")) "Delete the whole repeating series \"${input.optString("_title")}\" (every occurrence, past and future) from your calendar"
        else "Delete \"${input.optString("_title")}\" (${input.optString("_when").replace('T', ' ')}) from your calendar"

    override suspend fun run(input: JSONObject): String = withContext(Dispatchers.IO) {
        val n = ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, input.getLong("event_id")), null, null)
        if (n == 0) throw ToolError("That event was already gone.")
        "Deleted \"${input.optString("_title")}\"."
    }
}
