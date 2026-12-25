package app.jarvis.agent

import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** AUTO tools run as soon as Claude calls them. CONFIRM tools (sending messages, money, deleting) never run inside the
 *  agent loop: they become a [PendingAction] that only runs when the user taps Confirm or says yes. */
enum class Risk { AUTO, CONFIRM }

/** A failure the user should hear about ("Calendar permission isn't granted"). Sent back to Claude as an error result. */
class ToolError(message: String) : Exception(message)

abstract class JarvisTool(
    val name: String,
    val description: String,
    /** JSON Schema of the input object: {"type":"object","properties":{...},"required":[...]} */
    val schemaJson: String,
    val risk: Risk = Risk.AUTO,
) {
    abstract suspend fun run(input: JSONObject): String

    /** Runs before a CONFIRM tool becomes pending, so impossible actions (no such chat, ambiguous contact) fail right
     *  away instead of asking the user to confirm something that can't work. May fill in resolved values. */
    open suspend fun precheck(input: JSONObject): String? = null

    /** One line shown on the confirmation card and read aloud. */
    open fun describe(input: JSONObject): String = "$name $input"

    /** The input field the user may edit on the confirmation card (the message text, say). */
    open val editableField: String? = null

    /** Short status shown while the tool runs ("Checking your calendar"). */
    open val label: String = "Working"

    val requiredFields: List<String> by lazy {
        val req = JSONObject(schemaJson).optJSONArray("required") ?: return@lazy emptyList()
        List(req.length()) { req.getString(it) }
    }
}

class PendingAction(
    val tool: JarvisTool,
    val input: JSONObject,
    val summary: String,
    val id: String = UUID.randomUUID().toString(),
) {
    val editableValue: String? get() = tool.editableField?.let { input.optString(it, "") }

    private val claimed = AtomicBoolean(false)

    /** True for the first caller only: one approval runs an action once. */
    fun claim(): Boolean = claimed.compareAndSet(false, true)

    /** Whether [other] would do exactly the same thing. */
    fun sameAs(other: PendingAction): Boolean = tool.name == other.tool.name && fields() == other.fields()

    private fun fields() = input.keys().asSequence().associateWith { input.get(it).toString() }
}

sealed class Dispatch {
    data class Ran(val result: String, val isError: Boolean) : Dispatch()
    data class Pending(val action: PendingAction) : Dispatch()
}

/** Decides, for each tool call Claude makes, whether it runs now or waits for the user. Pure logic, unit-tested. */
class Dispatcher(tools: List<JarvisTool>) {
    private val byName = tools.associateBy { it.name }

    fun tool(name: String): JarvisTool? = byName[name]

    suspend fun dispatch(name: String, inputJson: String): Dispatch {
        val tool = byName[name] ?: return Dispatch.Ran("Unknown tool: $name", true)
        val raw = try {
            JSONObject(inputJson)
        } catch (e: JSONException) {
            return Dispatch.Ran("The tool input was not valid JSON.", true)
        }
        val missing = tool.requiredFields.filter { !raw.has(it) || raw.isNull(it) || raw.optString(it).isBlank() }
        if (missing.isNotEmpty()) return Dispatch.Ran("Missing required field(s): ${missing.joinToString()}", true)
        val input = try {
            ToolArgs.check(tool.schemaJson, raw)
        } catch (e: ToolError) {
            return Dispatch.Ran(e.message ?: "The tool input was not valid.", true)
        }

        if (tool.risk == Risk.CONFIRM) {
            val problem = safely { tool.precheck(input) }
            if (problem.second != null) return Dispatch.Ran(problem.second!!, true)
            problem.first?.let { return Dispatch.Ran(it, true) }
            return Dispatch.Pending(PendingAction(tool, input, tool.describe(input)))
        }
        return run(tool, input)
    }

    /** Runs a pending action after the user approved it. [edited] replaces the editable field, if any. */
    suspend fun execute(action: PendingAction, edited: String? = null): Dispatch.Ran {
        if (!action.claim()) return Dispatch.Ran("That was already confirmed once.", true)
        val field = action.tool.editableField
        if (field != null && edited != null) action.input.put(field, edited)
        return run(action.tool, action.input)
    }

    private suspend fun run(tool: JarvisTool, input: JSONObject): Dispatch.Ran {
        val (result, error) = safely { tool.run(input) }
        return if (error != null) Dispatch.Ran(error, true) else Dispatch.Ran(result ?: "", false)
    }

    private inline fun <T> safely(block: () -> T): Pair<T?, String?> = try {
        block() to null
    } catch (e: ToolError) {
        null to (e.message ?: "Failed")
    } catch (e: SecurityException) {
        null to "Permission denied: ${e.message}"
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null to "Failed: ${e.message ?: e.javaClass.simpleName}"
    }

    companion object {
        const val PENDING_NOTE = "NOT DONE YET: this action needs the user's confirmation. It is now shown to them as a " +
            "card with Confirm and Cancel. In one short sentence, say exactly what will happen and ask them to " +
            "confirm. Do not call this tool again for the same action."
        const val DUPLICATE_NOTE = "NOT ADDED: exactly the same action is already waiting on a card. If the user really wants it " +
            "twice, do the second one after they confirmed the first."
    }
}

/** Recognises a spoken yes/no while an action is waiting, so "yes, send it" confirms without another model call. */
object YesNo {
    enum class Answer { YES, NO, OTHER }

    private val yes = Regex(
        "^(yes|yeah|yep|yup|sure|ok|okay|confirm(ed)?|do it|go ahead|send it|send|correct|right|please do|affirmative)" +
            "( please| it| that| now| go ahead| send it| do it)*[.!]?$"
    )
    private val no = Regex(
        "^(no|nope|nah|cancel( it| that)?|stop|don't|do not|never mind|nevermind|forget it|don't send( it)?)" +
            "( please| thanks| thank you)*[.!]?$"
    )

    // Arabic, after [Lang.normalizeArabic] (no diacritics, plain alef, ه for ة, ي for ى). Covers Gulf, Egyptian and
    // Levantine everyday forms. "يا ريت" etc. are not here on purpose: anything unusual goes to the model instead.
    private val yesAr = Regex(
        "^(نعم|ايوه|ايوا|ايه|اي|اكيد|تمام|ماشي|اوكي|اوك|طيب|موافق|صح|يلا|ابشر|حاضر|ارسل|ارسلها|ارسله|ابعت|ابعتها|ابعته|نفذ|اعتمد|اكد)" +
            "( (ي?لا|ارسلها|ارسله|ابعتها|ابعته|نفذ|من فضلك|لو سمحت|بالله|اكيد|تمام))*[.!]?$"
    ) // no "؟": in Egyptian "ايه؟" means "what?", not yes
    private val noAr = Regex(
        "^(لا|لأ|لاء|كلا|الغي|الغيها|الغيه|الغاء|بلاش|خلاص لا|لا خلاص|انسي|انسى|لا تبعت|لا ترسل|لا ترسلها|لا تبعتها|وقف|ستوب)" +
            "( (شكرا|خلاص|لو سمحت|من فضلك))*[.!؟]?$"
    )

    fun classify(text: String): Answer {
        if (Lang.isArabic(text)) {
            val t = Lang.normalizeArabic(text).replace(Regex("[,،]"), "").replace(Regex("\\s+"), " ").trim()
            return when {
                yesAr.matches(t) -> Answer.YES
                noAr.matches(t) -> Answer.NO
                else -> Answer.OTHER
            }
        }
        val t = text.trim().lowercase().replace('’', '\'').replace(Regex("[,]"), "").replace(Regex("\\s+"), " ")
        return when {
            yes.matches(t) -> Answer.YES
            no.matches(t) -> Answer.NO
            else -> Answer.OTHER
        }
    }
}

object Lang {
    private val arabicChar = Regex("[؀-ۿݐ-ݿࢠ-ࣿﭐ-﷿ﹰ-\uFEFF]")

    /** True when most letters are Arabic script (so "ok تمام" counts, a stray Arabic name in English doesn't). */
    fun isArabic(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        return letters.count { arabicChar.matches(it.toString()) } * 2 >= letters.length
    }

    /** Spelling-insensitive form for matching: strips diacritics and tatweel, unifies alef/ya/ta marbuta. */
    fun normalizeArabic(text: String): String = text
        .replace(Regex("[ً-ْٰـ]"), "")
        .replace(Regex("[أإآ]"), "ا")
        .replace('ى', 'ي')
        .replace('ة', 'ه')
        .trim()
}
