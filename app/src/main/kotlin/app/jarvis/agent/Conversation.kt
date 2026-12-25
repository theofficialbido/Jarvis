package app.jarvis.agent

import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.MessageParam
import app.jarvis.JarvisApp
import app.jarvis.agent.tools.Toolbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ChatEntry(val fromUser: Boolean, val text: String, val at: Long = System.currentTimeMillis())

/**
 * The one ongoing conversation, shared by the chat tab and the push-to-talk overlay. After [IDLE_RESET_MS] of silence
 * the next request starts fresh, so old context does not leak into unrelated questions (and requests stay cheap).
 */
class Conversation(private val app: JarvisApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val agent by lazy { Agent(app, Toolbox.all(app)) }
    private val lock = Mutex()

    private val _entries = MutableStateFlow<List<ChatEntry>>(emptyList())
    val entries = _entries.asStateFlow()
    private val _pending = MutableStateFlow<List<PendingAction>>(emptyList())
    val pending = _pending.asStateFlow()
    /** What Jarvis is doing right now ("Checking your calendar"), or null when idle. */
    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()
    /** Every reply, for text-to-speech. */
    private val _replies = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val replies = _replies.asSharedFlow()

    private var history: List<MessageParam> = emptyList()
    private var lastUse = 0L
    /** Ids of the cards the latest turn asked about. */
    private var latestCards = emptySet<String>()
    /** Outcomes of confirmed/cancelled actions, told to Claude at the start of the next turn. */
    private val notes = mutableListOf<String>()
    /** Edited text of waiting cards, by action id. */
    private val drafts = mutableMapOf<String, String>()

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        scope.launch { handle(t) }
    }

    private suspend fun handle(text: String) {
        // A plain "yes"/"no" while something waits for approval is answered here, without another model call. A "yes" only
        // covers the latest turn's cards; when that turn had none it answers something else, so it goes to Claude.
        if (_pending.value.isNotEmpty()) {
            when (YesNo.classify(text)) {
                YesNo.Answer.YES -> {
                    val cards = cardsForYes(_pending.value, latestCards, System.currentTimeMillis() - lastUse)
                    if (cards == null) {
                        _pending.value = emptyList()
                        say(text, fromUser = true)
                        reply("That request expired. Ask me again.")
                        return
                    }
                    if (cards.isNotEmpty()) { say(text, fromUser = true); cards.forEach { confirm(it.id) }; return }
                }
                YesNo.Answer.NO -> { say(text, fromUser = true); _pending.value.toList().forEach { cancel(it.id) }; return }
                YesNo.Answer.OTHER -> Unit
            }
        }
        lock.withLock {
            val now = System.currentTimeMillis()
            if (now - lastUse > IDLE_RESET_MS) {
                history = emptyList()
                notes.clear()
                _pending.value = emptyList()
                if (_entries.value.isNotEmpty()) _entries.value = emptyList()
            }
            latestCards = emptySet()
            say(text, fromUser = true)
            _status.value = "Thinking"
            val sent = notes.toList()
            val userText = if (sent.isEmpty()) text else
                sent.joinToString("\n", prefix = "(Since your last message: ", postfix = ")\n\n") + text
            try {
                val turn = agent.runTurn(history, userText) { _status.value = it }
                val kept = turn.history !== history // a refused message is dropped, with the notes it carried
                history = turn.history
                if (kept) notes.subList(0, sent.size).clear() // a card confirmed meanwhile is told next time
                _pending.update { mergeCards(it, turn.pending, drafts.keys) }
                latestCards = turn.pending.map { it.id }.toSet()
                reply(turn.error?.let { "I started on that, then hit a problem. ${errorText(it)}" } ?: turn.text)
            } catch (e: Exception) {
                reply(errorText(e))
            } finally {
                _status.value = null
                lastUse = System.currentTimeMillis()
            }
        }
    }

    /** Remembers what the user typed on a card, so approving it by voice or in the other screen sends the edited text. */
    fun edit(id: String, text: String) { drafts[id] = text }
    fun draft(id: String): String? = drafts[id]

    fun confirm(id: String, edited: String? = null) {
        val action = _pending.value.firstOrNull { it.id == id } ?: return
        _pending.update { list -> list.filter { it.id != id } }
        val text = edited ?: drafts[id]
        drafts.remove(id)
        scope.launch {
            _status.value = action.tool.label
            val result = agent.dispatcher.execute(action, text)
            _status.value = null
            val what = action.tool.describe(action.input) // the summary may predate the edit
            notes += if (result.isError) "The user confirmed \"$what\" but it failed: ${result.result}"
            else "The user confirmed \"$what\". Result: ${result.result}"
            reply(if (result.isError) "That didn't work: ${result.result}" else result.result.ifBlank { "Done." })
            lastUse = System.currentTimeMillis()
        }
    }

    fun cancel(id: String) {
        val action = _pending.value.firstOrNull { it.id == id } ?: return
        _pending.update { list -> list.filter { it.id != id } }
        drafts.remove(id)
        notes += "The user cancelled \"${action.summary}\"."
        reply("Okay, cancelled.")
    }

    fun reset() {
        scope.launch {
            lock.withLock {
                history = emptyList(); notes.clear()
                _pending.value = emptyList(); _entries.value = emptyList()
            }
        }
    }

    private fun say(text: String, fromUser: Boolean) = _entries.update { it + ChatEntry(fromUser, text) }

    private fun reply(text: String) {
        say(text, fromUser = false)
        _replies.tryEmit(text)
    }

    companion object {
        const val IDLE_RESET_MS = 10 * 60 * 1000L

        /** The cards a bare "yes" approves: those of the latest turn, or null when they waited too long to still be meant. */
        internal fun cardsForYes(pending: List<PendingAction>, latest: Set<String>, idleMs: Long): List<PendingAction>? =
            if (idleMs > IDLE_RESET_MS) null else pending.filter { it.id in latest }

        /** [old] and [new] cards together. A new card replaces an old one for the same action, unless that one was [edited]. */
        internal fun mergeCards(old: List<PendingAction>, new: List<PendingAction>, edited: Set<String>): List<PendingAction> =
            old.filter { o -> o.id in edited || new.none { it.sameAs(o) } } + new

        /** What went wrong with a request to Claude, in words for the user. */
        internal fun errorText(e: Exception): String = when (e) {
            is ToolError -> e.message ?: "Something went wrong."
            is UnauthorizedException -> "Claude rejected the API key. Check it in Settings."
            is RateLimitException -> "Claude is rate limiting me. Try again in a moment."
            is AnthropicIoException -> "I can't reach Claude. Check your internet connection."
            is AnthropicServiceException -> "Claude returned an error (${e.statusCode()}). Try again shortly."
            else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
