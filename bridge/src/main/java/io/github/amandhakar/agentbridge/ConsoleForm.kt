package io.github.amandhakar.agentbridge

import org.json.JSONArray
import org.json.JSONObject

/** One argument of a tool, as a field in the console's form. */
data class Field(
    val name: String,
    val kind: Kind,
    val required: Boolean,
    val description: String,
    val choices: List<String> = emptyList(),
) {
    enum class Kind { TEXT, NUMBER, WHOLE, YES_NO, CHOICE, JSON }

    val label: String
        get() = name.replace('_', ' ').replaceFirstChar { it.uppercase() } + if (required) "" else " (optional)"
}

/** The form for a tool's input schema, required fields first. */
internal fun fields(schema: JSONObject): List<Field> {
    val props = schema.optJSONObject("properties") ?: return emptyList()
    val required = schema.optJSONArray("required")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    return props.keys().asSequence().mapNotNull { name ->
        val p = props.optJSONObject(name) ?: return@mapNotNull null
        val choices = p.optJSONArray("enum")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val kind = when {
            choices.isNotEmpty() -> Field.Kind.CHOICE
            p.optString("type") == "integer" -> Field.Kind.WHOLE
            p.optString("type") == "number" -> Field.Kind.NUMBER
            p.optString("type") == "boolean" -> Field.Kind.YES_NO
            p.optString("type") == "object" || p.optString("type") == "array" -> Field.Kind.JSON
            else -> Field.Kind.TEXT
        }
        Field(name, kind, name in required, p.optString("description"), choices)
    }.toList().sortedBy { !it.required }
}

/**
 * The arguments to send: only what was filled in, so an empty option is left out and the app uses its usual value.
 * Throws [IllegalArgumentException] with words for the user when a field can't be read.
 */
internal fun arguments(fields: List<Field>, entered: Map<String, String>): JSONObject {
    val out = JSONObject()
    for (f in fields) {
        val raw = entered[f.name].orEmpty()
        val text = raw.trim()
        if (text.isEmpty()) {
            require(!f.required || f.kind == Field.Kind.YES_NO || f.kind == Field.Kind.TEXT) { "Fill in ${f.label}." }
            if (f.required && f.kind == Field.Kind.YES_NO) out.put(f.name, false)
            if (f.required && f.kind == Field.Kind.TEXT) out.put(f.name, "")
            continue
        }
        out.put(
            f.name,
            when (f.kind) {
                Field.Kind.TEXT, Field.Kind.CHOICE -> raw
                Field.Kind.WHOLE -> requireNotNull(text.toLongOrNull()) { "${f.label} needs a whole number." }
                Field.Kind.NUMBER -> requireNotNull(text.toDoubleOrNull()?.takeIf { it.isFinite() }) { "${f.label} needs a number." }
                Field.Kind.YES_NO -> text == "true"
                Field.Kind.JSON -> try {
                    if (text.startsWith("[")) JSONArray(text) else JSONObject(text)
                } catch (_: Exception) {
                    throw IllegalArgumentException("${f.label} isn't valid JSON.")
                }
            },
        )
    }
    return out
}
