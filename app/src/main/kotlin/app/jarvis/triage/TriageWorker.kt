package app.jarvis.triage

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import app.jarvis.JarvisApp
import app.jarvis.agent.Claude
import app.jarvis.agent.Conversation
import app.jarvis.agent.Usage
import app.jarvis.agent.tools.AppApi
import app.jarvis.agent.tools.PhoneCalendar
import app.jarvis.data.InboxItem
import app.jarvis.data.Settings
import app.jarvis.notify.Notifs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Ranks new inbox items with Claude Haiku, in batches, and raises a heads-up for anything urgent. */
class TriageWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = lock.withLock {
        val app = applicationContext as JarvisApp
        val dao = app.db.inbox()
        dao.purge(System.currentTimeMillis() - 7 * 24 * 3_600_000L)
        if (app.settings.apiKey.isBlank()) return Result.success()

        val asked = inputData.getBoolean(KEY_ASKED, false)
        _busy.value = true
        try {
            val context = dayContext(app)
            var skipped = false
            for (i in 1..4) {
                val batch = dao.unscored(25)
                if (batch.isEmpty()) break
                if (!rank(app, batch, context)) skipped = true
            }
            _problem.value = if (skipped) "Some notifications couldn't be ranked, so they are under Later." else null
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val passing = e is AnthropicIoException || (e is AnthropicServiceException && (e.statusCode() == 429 || e.statusCode() >= 500))
            // A passing problem is retried quietly, unless the user is waiting for the answer.
            if (asked || !passing) _problem.value = Conversation.errorText(e)
            if (passing && !asked) Result.retry() else Result.failure()
        } finally {
            _busy.value = false
        }
    }

    /** Returns false when Claude's answer could not be used. */
    private suspend fun rank(app: JarvisApp, batch: List<InboxItem>, context: String): Boolean {
        val params = MessageCreateParams.builder()
            .model(Settings.MODEL_HAIKU)
            .maxTokens(8000L)
            .system(Triage.SYSTEM)
            .addUserMessage(Triage.userMessage(batch, context))
            .outputConfig(
                OutputConfig.builder()
                    .effort(OutputConfig.Effort.LOW)
                    .format(
                        JsonOutputFormat.builder().schema(
                            JsonOutputFormat.Schema.builder()
                                .apply { Triage.SCHEMA.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) } }
                                .build()
                        ).build()
                    ).build()
            )
            .build()
        val response = Claude.client(app).messages().create(params)
        Usage.record(app, Settings.MODEL_HAIKU, response.usage())

        val json = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        val results = if (response.stopReason().orElse(null) == StopReason.END_TURN)
            runCatching { Triage.parse(json, batch.map { it.id }.toSet()) }.getOrDefault(emptyList())
        else emptyList()
        val byId = results.associateBy { it.id }

        val dao = app.db.inbox()
        for (item in batch) {
            val r = byId[item.id]
            // Anything the model skipped is filed as "later" so it is not sent again and again.
            val updated = if (r == null) item.copy(priority = "later") else item.copy(
                priority = r.priority, needsAction = r.needsAction, summary = r.summary, suggestedAction = r.suggestedAction,
            )
            dao.setRanking(item.id, updated.priority ?: "later", updated.needsAction, updated.summary, updated.suggestedAction)
            if (updated.priority != "urgent" || item.alerted) continue
            // it may have been handled or snoozed while Claude was ranking
            val now = dao.byId(item.id) ?: continue
            if (now.status != InboxItem.STATUS_OPEN || now.snoozeUntil > System.currentTimeMillis()) continue
            dao.setAlerted(item.id)
            Notifs.postUrgent(app, updated)
        }
        return results.isNotEmpty()
    }

    /** What the ranking should know about the user's day. Each part is optional. */
    private suspend fun dayContext(app: JarvisApp): String {
        val parts = mutableListOf<String>()
        runCatching {
            val today = LocalDate.now()
            val events = PhoneCalendar.events(app, today, today.plusDays(1))
            parts += "Today ($today) on their calendar: " +
                (if (events.isEmpty()) "nothing" else events.joinToString("; ") { e ->
                    if (e.allDay) "${e.title} (all day)" else "${PhoneCalendar.localString(e.begin).substring(11)} ${e.title}"
                })
        }
        runCatching {
            val today = LocalDate.now().toEpochDay()
            val tasks = JSONArray(AppApi.call(app, AppApi.TODO, "listTasks", android.os.Bundle().apply {
                putLong("fromDay", today - 30); putLong("toDay", today + 1)
            }))
            if (tasks.length() > 0) parts += "Open todos due by tomorrow: " +
                (0 until minOf(tasks.length(), 15)).joinToString("; ") { tasks.getJSONObject(it).getString("title") }
        }
        app.memory.read().takeIf { it.isNotBlank() }?.let { parts += "What they told their assistant:\n$it" }
        return parts.joinToString("\n")
    }

    companion object {
        private val lock = Mutex()
        private const val KEY_ASKED = "asked"

        /** For the inbox screen: whether a ranking is running, and why the last one failed (null when it worked). */
        private val _busy = MutableStateFlow(false)
        val busy = _busy.asStateFlow()
        private val _problem = MutableStateFlow<String?>(null)
        val problem = _problem.asStateFlow()

        /** The Rank button: runs now, even while a background ranking is waiting to retry, and reports any failure. */
        fun rankNow(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniqueWork(
            "triage-asked", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<TriageWorker>().setInputData(workDataOf(KEY_ASKED to true)).build(),
        )

        /** Messages with a reply box are ranked straight away; everything else waits a couple of minutes to batch up. */
        fun enqueue(ctx: Context, immediate: Boolean) {
            val req = OneTimeWorkRequestBuilder<TriageWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .apply { if (!immediate) setInitialDelay(2, TimeUnit.MINUTES) }
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                if (immediate) "triage-now" else "triage", ExistingWorkPolicy.KEEP, req,
            )
        }
    }
}
