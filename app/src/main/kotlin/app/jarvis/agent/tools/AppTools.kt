package app.jarvis.agent.tools

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import app.jarvis.JarvisApp
import app.jarvis.agent.JarvisTool
import app.jarvis.agent.Risk
import app.jarvis.agent.ToolError
import app.jarvis.data.InboxItem
import app.jarvis.notify.ReplyCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * Calls the assistant API of the ToDo and BudgetSync apps: a ContentProvider.call() guarded by the signature
 * permissions (app.todo.permission.ASSISTANT, app.budgetsync.permission.ASSISTANT). Every reply is a Bundle with ok / json / error.
 */
object AppApi {
    const val TODO = "app.todo.assistant"
    const val BUDGET = "app.budgetsync.assistant"

    suspend fun call(ctx: Context, authority: String, method: String, extras: Bundle = Bundle()): String =
        withContext(Dispatchers.IO) {
            val app = if (authority == TODO) "ToDo" else "BudgetSync"
            val missing = "$app isn't installed, or is an old version without the assistant API. Install its latest build."
            val refused = "$app refused access. Jarvis and $app must be signed with the same key (install both from the same release)."
            // The permission stops strangers from calling the app. This stops a stranger from posing as the app.
            val pm = ctx.packageManager
            val provider = pm.resolveContentProvider(authority, 0) ?: throw ToolError(missing)
            if (pm.checkSignatures(ctx.packageName, provider.packageName) != PackageManager.SIGNATURE_MATCH) throw ToolError(refused)
            val res = try {
                ctx.contentResolver.call(Uri.parse("content://$authority"), method, null, extras)
            } catch (e: SecurityException) {
                throw ToolError(refused)
            } catch (e: IllegalArgumentException) {
                null
            } ?: throw ToolError(missing)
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

/** Years outside this are a slip, not a plan. */
internal val YEARS = 1900..2100

/** A day. A time after it is ignored. */
internal fun parseDate(s: String, field: String): LocalDate = try {
    LocalDate.parse(s.trim().substringBefore('T')).also { if (it.year !in YEARS) throw ToolError("$field is too far away.") }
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
        input.optString("month").takeIf { it.isNotBlank() }?.let { b.putString("month", parseMonth(it)) }
        return AppApi.call(ctx, AppApi.BUDGET, "monthSummary", b)
    }
}

internal fun parseMonth(s: String): String = try {
    YearMonth.parse(s.trim()).toString()
} catch (e: DateTimeParseException) {
    throw ToolError("month must look like 2026-11.")
}

class BudgetRecent(private val ctx: Context) : JarvisTool(
    "budget_recent",
    "List the most recent BudgetSync entries (expenses and income), newest first.",
    """{"type":"object","properties":{"count":{"type":"integer","description":"How many, 1-100. Default 10."}}}""",
) {
    override val label = "Checking your budget"
    override suspend fun run(input: JSONObject): String =
        AppApi.call(ctx, AppApi.BUDGET, "recentExpenses", Bundle().apply { putInt("n", input.optInt("count", 10).coerceIn(1, 100)) })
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
        amountProblem(input.optDouble("amount", Double.NaN))?.let { return it }
        input.optString("date").takeIf { it.isNotBlank() }?.let { input.put("date", parseDate(it, "date").toString()) }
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

    companion object {
        private const val MAX_AMOUNT = 10_000_000.0

        /** Why [amount] can't be logged, or null. The card shows two decimals, so nothing finer may be sent. */
        internal fun amountProblem(amount: Double): String? = when {
            amount.isNaN() || amount <= 0 -> "amount must be a positive number."
            amount > MAX_AMOUNT -> "amount is too large."
            BigDecimal(amount.toString()).stripTrailingZeros().scale() > 2 -> "amount can have at most two decimals."
            else -> null
        }
    }
}

// ---------------------------------------------------------------- memory and inbox

class Remember(private val app: JarvisApp) : JarvisTool(
    "remember",
    "Save a lasting fact or preference about the user so you know it in future conversations, e.g. 'Sam is my brother Samir' or 'Rent (950) is due on the 1st'.",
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
        val status = input.optString("status").takeIf { it.isNotBlank() }
        val snooze = if (input.has("snooze_minutes")) checkMinutes(input.getLong("snooze_minutes"), "snooze_minutes") else null
        if (status == null && snooze == null) throw ToolError("Give either status or snooze_minutes.")
        app.db.inbox().byId(id) ?: throw ToolError("No inbox item $id.")
        if (snooze != null) app.db.inbox().snooze(id, System.currentTimeMillis() + snooze * 60_000)
        if (status != null) app.db.inbox().setStatus(id, status)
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
