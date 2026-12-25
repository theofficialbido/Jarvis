package app.jarvis.agent

import org.json.JSONObject
import java.math.BigDecimal

/** Checks what Claude sends against the tool's own schema before anything runs: model output is untrusted input. */
internal object ToolArgs {
    const val MAX_TEXT = 4000

    /**
     * A copy of [input] with every value in the type the schema asks for. Optional fields that are null or blank are left
     * out. Throws [ToolError] for an unknown field, a wrong type, a value outside the enum or a text that is too long, so
     * Claude hears about it instead of the field being ignored. Tools keep resolved values in fields starting with "_";
     * those are never in a schema, so they cannot be sent from outside.
     */
    fun check(schemaJson: String, input: JSONObject): JSONObject {
        val props = JSONObject(schemaJson).optJSONObject("properties") ?: return input
        val out = JSONObject()
        val unknown = mutableListOf<String>()
        for (name in input.keys()) {
            val spec = props.optJSONObject(name)
            if (spec == null) { unknown += name; continue }
            if (input.isNull(name)) continue
            val value = input.get(name)
            if (value is String && value.isBlank()) continue
            val clean = convert(name, spec.optString("type"), value)
            val allowed = spec.optJSONArray("enum")
            if (allowed != null && (0 until allowed.length()).none { allowed.get(it) == clean })
                throw ToolError("$name must be one of: ${(0 until allowed.length()).joinToString { allowed.getString(it) }}.")
            out.put(name, clean)
        }
        if (unknown.isNotEmpty())
            throw ToolError("Unknown field(s): ${unknown.joinToString { it.take(40) }}. This tool takes: ${props.keys().asSequence().joinToString()}.")
        return out
    }

    private fun convert(name: String, type: String, value: Any): Any = when (type) {
        "string" -> when (value) {
            is String -> value
            is Number, is Boolean -> value.toString()
            else -> throw ToolError("$name must be text.")
        }.also { if (it.length > MAX_TEXT) throw ToolError("$name is too long (at most $MAX_TEXT characters).") }
        "integer" -> number(value)?.let { runCatching { it.longValueExact() }.getOrNull() } ?: throw ToolError("$name must be a whole number.")
        "number" -> number(value)?.toDouble()?.takeIf { it.isFinite() } ?: throw ToolError("$name must be a number.")
        "boolean" -> value as? Boolean ?: (value as? String)?.trim()?.lowercase()?.toBooleanStrictOrNull()
            ?: throw ToolError("$name must be true or false.")
        else -> value
    }

    /** Numbers also arrive as text now and then. */
    private fun number(value: Any): BigDecimal? =
        if (value is Number || value is String) value.toString().trim().toBigDecimalOrNull() else null
}
