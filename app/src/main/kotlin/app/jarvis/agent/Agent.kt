package app.jarvis.agent

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.core.jsonMapper
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.Tool
import com.anthropic.models.messages.ToolResultBlockParam
import app.jarvis.JarvisApp
import app.jarvis.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Builds a Claude client from the saved API key, and rebuilds it when the key changes. */
object Claude {
    @Volatile private var client: AnthropicClient? = null
    @Volatile private var clientKey = ""

    fun client(app: JarvisApp): AnthropicClient {
        val key = app.settings.apiKey
        if (key.isBlank()) throw ToolError("Add your Claude API key in Jarvis → Settings first.")
        // checked here because the HTTP library puts a header it can't send, key and all, into its error
        if (!Settings.usableKey(key)) throw ToolError("The saved Claude API key has a character that doesn't belong in it. Paste it again in Jarvis → Settings.")
        synchronized(this) {
            if (client == null || key != clientKey) {
                client = AnthropicOkHttpClient.builder().apiKey(key).build()
                clientKey = key
            }
            return client!!
        }
    }

    /** Server-side refusal fallback for the Sonnet/Opus agent: a refused request is retried on a suitable model. */
    fun MessageCreateParams.Builder.withFallbacks(model: String): MessageCreateParams.Builder {
        if (model == Settings.MODEL_HAIKU) return this
        return putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
            .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
    }
}

/** The tool-use loop: send the conversation, run the tools Claude asks for, send the results back, until it answers. */
class Agent(private val app: JarvisApp, private val tools: List<JarvisTool>) {
    val dispatcher = Dispatcher(tools)

    // Sorted so the tool list is byte-identical on every request; any change would break the prompt cache.
    private val toolDefs: List<Tool> by lazy { tools.sortedBy { it.name }.map { it.toSdkTool() } }

    /** [error] is set when a request failed after tools had already run; [history] then ends with their results. */
    class Turn(val text: String, val pending: List<PendingAction>, val history: List<MessageParam>, val error: Exception? = null)

    /**
     * Runs one user turn. [notes] are the outcomes of earlier cards, told to Claude before [userText]. [history] is never modified: the returned [Turn.history] has the new messages appended, and
     * the caller keeps it. A failure before any tool ran is thrown, so nothing is kept; a later one is returned as
     * [Turn.error] with the tool results, so a retry does not repeat what is done. Neither leaves a dangling tool call.
     */
    suspend fun runTurn(history: List<MessageParam>, notes: List<String>, userText: String, onStep: (String) -> Unit): Turn =
        withContext(Dispatchers.IO) {
            val work = history.toMutableList()
            val said = if (notes.isEmpty()) listOf(userText) else listOf(Prompt.note(notes), userText)
            work += MessageParam.ofUserOfContentBlockParams(
                said.map { ContentBlockParam.ofText(TextBlockParam.builder().text(it).build()) }
            )
            val pending = mutableListOf<PendingAction>()
            val model = app.settings.agentModel
            val client = Claude.client(app)
            var ranTools = false

            repeat(MAX_STEPS) {
                val response = try {
                    client.messages().create(buildParams(model, work))
                } catch (e: Exception) {
                    if (!ranTools) throw e
                    return@withContext Turn("", pending, work, e)
                }
                Usage.record(app, model, response.usage())
                val text = response.content().mapNotNull { it.text().orElse(null)?.text() }
                    .joinToString("\n").trim()

                // A cut-off tool call or an empty answer would make every later request fail, so only the words are kept.
                fun finish(reply: String): Turn {
                    val clean = text.isNotBlank() && response.content().none { it.toolUse().isPresent }
                    work += if (clean) response.toParam() else assistantText(reply)
                    return Turn(reply, pending, work)
                }
                when (response.stopReason().orElse(null)) {
                    StopReason.TOOL_USE -> {
                        work += response.toParam()
                        val results = response.content().mapNotNull { it.toolUse().orElse(null) }.map { call ->
                            dispatcher.tool(call.name())?.let { onStep(it.label) }
                            val input = jsonMapper().writeValueAsString(call._input())
                            val (content, isError) = when (val d = dispatcher.dispatch(call.name(), input)) {
                                is Dispatch.Ran -> d.result to d.isError
                                is Dispatch.Pending -> if (pending.any { it.sameAs(d.action) }) Dispatcher.DUPLICATE_NOTE to true else {
                                    pending += d.action
                                    Dispatcher.PENDING_NOTE to false
                                }
                            }
                            ContentBlockParam.ofToolResult(
                                ToolResultBlockParam.builder().toolUseId(call.id()).content(content)
                                    .isError(isError).build()
                            )
                        }
                        // all results of one assistant turn go back together, in a single user message
                        work += MessageParam.ofUserOfContentBlockParams(results)
                        ranTools = true
                        onStep("Thinking")
                    }
                    StopReason.REFUSAL -> {
                        val reply = text.ifBlank { "Sorry, I can't help with that one." }
                        // A refused message that stays in the history gets the next ones refused too. It is only kept
                        // when tools already ran, so Claude still knows what was done.
                        if (!ranTools) return@withContext Turn(reply, pending, history)
                        work += assistantText(reply)
                        return@withContext Turn(reply, pending, work)
                    }
                    StopReason.MAX_TOKENS -> return@withContext finish(
                        text.ifBlank { "That answer got cut off. Try asking for something shorter." }
                    )
                    else -> return@withContext finish(text.ifBlank { "Done." })
                }
            }
            Turn("I stopped after too many steps. Try breaking that into smaller requests.", pending, work)
        }

    private fun assistantText(text: String): MessageParam =
        MessageParam.ofAssistant(text)

    private fun buildParams(model: String, messages: List<MessageParam>): MessageCreateParams {
        // Tools and the stable instructions come first and are cached; the clock goes after the cache breakpoint.
        val stable = TextBlockParam.builder().text(Prompt.stable(app.memory.read(), app.settings.userName))
            .cacheControl(CacheControlEphemeral.builder().build()).build()
        val now = TextBlockParam.builder().text(Prompt.now()).build()
        return with(Claude) {
            MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .systemOfTextBlockParams(listOf(stable, now))
                .tools(toolDefs.map { com.anthropic.models.messages.ToolUnion.ofTool(it) })
                .messages(messages)
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.MEDIUM).build())
                .withFallbacks(model)
                .build()
        }
    }

    companion object {
        const val MAX_STEPS = 10
    }
}

/** Turns a tool's JSON Schema string into the SDK's Tool definition. */
@Suppress("UNCHECKED_CAST")
fun JarvisTool.toSdkTool(): Tool {
    val schema = jsonMapper().readValue(schemaJson, Map::class.java) as Map<String, Any?>
    val props = Tool.InputSchema.Properties.builder()
    (schema["properties"] as? Map<String, Any?>)?.forEach { (k, v) -> props.putAdditionalProperty(k, JsonValue.from(v)) }
    val input = Tool.InputSchema.builder().properties(props.build())
    (schema["required"] as? List<String>)?.let { input.required(it) }
    return Tool.builder().name(name).description(description).inputSchema(input.build()).build()
}
