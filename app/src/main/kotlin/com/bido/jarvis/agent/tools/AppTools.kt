package com.bido.jarvis.agent.tools

import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.bido.jarvis.JarvisApp
import com.bido.jarvis.agent.JarvisTool
import com.bido.jarvis.agent.Risk
import com.bido.jarvis.agent.ToolError
import com.bido.jarvis.data.InboxItem
import com.bido.jarvis.notify.ReplyCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * Calls the assistant API of the ToDo and BudgetSync apps: a ContentProvider.call() guarded by the signature
 * permission com.bido.permission.ASSISTANT. Every reply is a Bundle with ok / json / error.
 */
object AppApi {
    const val TODO = "com.bido.todo.assistant"
    const val BUDGET = "com.bido.budgetsync.assistant"

    suspend fun call(ctx: Context, authority: String, method: String, extras: Bundle = Bundle()): String =
        withContext(Dispatchers.IO) {
            val app = if (authority == TODO) "ToDo" else "BudgetSync"
            val res = try {
                ctx.contentResolver.call(Uri.parse("content://$authority"), method, null, extras)
            } catch (e: SecurityException) {
                throw ToolError("$app refused access. Jarvis and $app must be signed with the same key; reinstall the latest builds of both.")
            } catch (e: IllegalArgumentException) {
                null
            } ?: throw ToolError("$app isn't installed, or is an old version without the assistant API. Install its latest build.")
            if (!res.getBoolean("ok")) throw ToolError(res.getString("error") ?: "$app reported an error.")
            res.getString("json") ?: "{}"
        }

    /** Checks both apps answer, for the Settings screen. */
    suspend fun status(ctx: Context, authority: String): String = try {
        call(ctx, authority, "listCategories"); "Connected"
    } catch (e: ToolError) {
        e.message ?: "Not connected"
    }
}

internal fun parseDate(s: String, field: String): LocalDate = try {
    LocalDate.parse(s.trim().take(10))
} catch (e: DateTimeParseException) {
    throw ToolError("$field must be a date like 2026-11-03.")
}

// ---------------------------------------------------------------- ToDo

class TodoList(private val ctx: Context) : JarvisTool(
    "todo_list",
    "List tasks from the user's ToDo app. Without dates it returns all open tasks. Each task has id, title, date (due day), category and done.",
    """{"type":"object","properties":{
        "from_date":{"type":"string","description":"First due date to include, yyyy-MM-dd"},
        "to_date":{"type":"string","description":"Last due date to include, yyyy-MM-dd"},
        "include_done":{"type":"boolean","description":"Also return completed tasks. Default false."}}}""",
) {
    override val label = "Checking your todos"
    override suspend fun run(input: JSONObject): String {
        val b = Bundle()
        input.optString("from_date").takeIf { it.isNotBlank() }?.let { b.putLong("fromDay", parseDate(it, "from_date").toEpochDay()) }
        input.optString("to_date").takeIf { it.isNotBlank() }?.let { b.putLong("toDay", parseDate(it, "to_date").toEpochDay()) }
        b.putBoolean("includeDone", input.optBoolean("include_done", false))
        return AppApi.call(ctx, AppApi.TODO, "listTasks", b)
    }
}

class TodoAdd(private val ctx: Context) : JarvisTool(
    "todo_add",
    "Add a task to the user's ToDo app. Tasks have a due day but no time; use reminder_set as well when a time matters.",
    """{"type":"object","properties":{
        "title":{"type":"string","description":"Short task title, e.g. 'Pay electricity bill'"},
        "due_date":{"type":"string","description":"Due day, yyyy-MM-dd. Defaults to today."},
        "category":{"type":"string","description":"Optional category name; an existing one is reused, otherwise it is created."}},
        "required":["title"]}""",
) {
    override val label = "Adding a todo"
    override suspend fun run(input: JSONObject): String {
        val b = Bundle().apply {
            putString("title", input.getString("title").trim())
            input.optString("due_date").takeIf { it.isNotBlank() }?.let { putLong("dueDay", parseDate(it, "due_date").toEpochDay()) }
            input.optString("category").takeIf { it.isNotBlank() }?.let { putString("category", it.trim()) }
        }
        return AppApi.call(ctx, AppApi.TODO, "addTask", b)
    }
}

class TodoComplete(private val ctx: Context) : JarvisTool(
    "todo_complete",
    "Mark a ToDo task as done. Get the id from todo_list first.",
    """{"type":"object","properties":{"id":{"type":"integer","description":"Task id"}},"required":["id"]}""",
) {
    override val label = "Updating your todos"
    override suspend fun run(input: JSONObject): String =
        AppApi.call(ctx, AppApi.TODO, "completeTask", Bundle().apply { putLong("id", input.getLong("id")) })
}

class TodoCategories(private val ctx: Context) : JarvisTool(
    "todo_categories", "List the ToDo app's task categories.", """{"type":"object","properties":{}}""",
) {
    override val label = "Checking your todos"
    override suspend fun run(input: JSONObject) = AppApi.call(ctx, AppApi.TODO, "listCategories")
}

// ---------------------------------------------------------------- BudgetSync

class BudgetSummary(private val ctx: Context) : JarvisTool(
    "budget_summary",
    "Get the BudgetSync month summary: income, total spent, planned, remaining, and per-category planned/spent/remaining. Same numbers the app shows.",
    """{"type":"object","properties":{"month":{"type":"string","description":"yyyy-MM. Defaults to the current budget month."}}}""",
) {
    override val label = "Checking your budget"
    override suspend fun run(input: JSONObject): String {
        val b = Bundle()
        input.optString("month").takeIf { it.isNotBlank() }?.let { b.putString("month", it.trim()) }
        return AppApi.call(ctx, AppApi.BUDGET, "monthSummary", b)
    }
}

class BudgetRecent(private val ctx: Context) : JarvisTool(
    "budget_recent",
    "List the most recent BudgetSync entries (expenses and income), newest first.",
    """{"type":"object","properties":{"count":{"type":"integer","description":"How many, 1-100. Default 10."}}}""",
) {
    override val label = "Checking your budget"
    override suspend fun run(input: JSONObject): String =
        AppApi.call(ctx, AppApi.BUDGET, "recentExpenses", Bundle().apply { putInt("n", input.optInt("count", 10)) })
}

class BudgetCategories(private val ctx: Context) : JarvisTool(
    "budget_categories",
    "List BudgetSync's categories with their monthly plan. Income is a category too.",
    """{"type":"object","properties":{}}""",
) {
    override val label = "Checking your budget"
    override suspend fun run(input: JSONObject) = AppApi.call(ctx, AppApi.BUDGET, "listCategories")
}

class BudgetAddExpense(private val ctx: Context) : JarvisTool(
    "budget_add_expense",
    "Log an expense (or income, with category Income) in BudgetSync. Needs the user's confirmation. The category must match one from budget_categories.",
    """{"type":"object","properties":{
        "amount":{"type":"number","description":"Positive amount"},
        "category":{"type":"string","description":"Exact BudgetSync category name"},
        "description":{"type":"string","description":"What it was, e.g. 'Lunch with Sam'"},
        "date":{"type":"string","description":"yyyy-MM-dd, defaults to today"}},
        "required":["amount","category"]}""",
    Risk.CONFIRM,
) {
    override val label = "Logging it in BudgetSync"
    override val editableField = "description"

    override suspend fun precheck(input: JSONObject): String? {
        val amount = input.optDouble("amount", Double.NaN)
        if (amount.isNaN() || amount <= 0) return "amount must be a positive number."
        input.optString("date").takeIf { it.isNotBlank() }?.let { parseDate(it, "date") }
        val cats = JSONArray(AppApi.call(ctx, AppApi.BUDGET, "listCategories"))
        val names = List(cats.length()) { cats.getJSONObject(it).getString("name") }
        val match = names.firstOrNull { it.equals(input.getString("category").trim(), ignoreCase = true) }
            ?: return "No BudgetSync category called \"${input.getString("category")}\". Valid: ${names.joinToString()}."
        input.put("category", match)
        return null
    }

    override fun describe(input: JSONObject): String {
        val desc = input.optString("description").takeIf { it.isNotBlank() }?.let { " for \"$it\"" } ?: ""
        val date = input.optString("date").takeIf { it.isNotBlank() } ?: "today"
        return "Log %.2f under %s%s (%s) in BudgetSync".format(input.getDouble("amount"), input.getString("category"), desc, date)
    }

    override suspend fun run(input: JSONObject): String {
        val b = Bundle().apply {
            putDouble("amount", input.getDouble("amount"))
            putString("category", input.getString("category"))
            putString("description", input.optString("description", ""))
            putString("date", input.optString("date").takeIf { it.isNotBlank() } ?: LocalDate.now().toString())
        }
        AppApi.call(ctx, AppApi.BUDGET, "addExpense", b)
        return "Logged %.2f under %s.".format(input.getDouble("amount"), input.getString("category"))
    }
}

// ---------------------------------------------------------------- memory and inbox

class Remember(private val app: JarvisApp) : JarvisTool(
    "remember",
    "Save a lasting fact or preference about the user so you know it in future conversations, e.g. 'Mo is my brother Mohammed' or 'Rent (950) is due on the 1st'.",
    """{"type":"object","properties":{"fact":{"type":"string","description":"One short sentence"}},"required":["fact"]}""",
) {
    override val label = "Remembering"
    override suspend fun run(input: JSONObject): String {
        app.memory.append(input.getString("fact"))
        return "Saved."
    }
}

class InboxQuery(private val app: JarvisApp) : JarvisTool(
    "inbox_query",
    "Read the user's ranked notification inbox (open items, newest first). Priority is urgent, today, later or noise; needsAction marks items the user must act on; canReply means whatsapp_reply works for it.",
    """{"type":"object","properties":{
        "priority":{"type":"string","enum":["urgent","today","later","noise"]},
        "needs_action_only":{"type":"boolean"},
        "limit":{"type":"integer","description":"Default 20, max 50"}}}""",
) {
    override val label = "Checking your notifications"
    override suspend fun run(input: JSONObject): String {
        val items = app.db.inbox().query(
            System.currentTimeMillis(),
            input.optString("priority").takeIf { it.isNotBlank() },
            input.optBoolean("needs_action_only", false),
            input.optInt("limit", 20).coerceIn(1, 50),
        )
        return JSONArray(items.map { it.toJson() }).toString()
    }
}

class InboxUpdate(private val app: JarvisApp) : JarvisTool(
    "inbox_update",
    "Mark an inbox item as done or dismissed, or snooze it for some minutes.",
    """{"type":"object","properties":{
        "id":{"type":"integer"},
        "status":{"type":"string","enum":["done","dismissed"]},
        "snooze_minutes":{"type":"integer"}},"required":["id"]}""",
) {
    override val label = "Updating your inbox"
    override suspend fun run(input: JSONObject): String {
        val id = input.getLong("id")
        app.db.inbox().byId(id) ?: throw ToolError("No inbox item $id.")
        if (input.has("snooze_minutes")) {
            app.db.inbox().snooze(id, System.currentTimeMillis() + input.getLong("snooze_minutes") * 60_000)
        }
        input.optString("status").takeIf { it.isNotBlank() }?.let { app.db.inbox().setStatus(id, it) }
        return "Updated."
    }
}

internal fun InboxItem.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("app", appLabel)
    put("from", title)
    put("text", text.take(400))
    put("received", Instant.ofEpochMilli(postedAt).atZone(ZoneId.systemDefault()).toLocalDateTime().toString().take(16))
    put("priority", priority ?: "unranked")
    put("needsAction", needsAction)
    if (summary.isNotBlank()) put("summary", summary)
    if (suggestedAction.isNotBlank()) put("suggestedAction", suggestedAction)
    put("canReply", conversationKey != null && ReplyCache.has(conversationKey))
}
