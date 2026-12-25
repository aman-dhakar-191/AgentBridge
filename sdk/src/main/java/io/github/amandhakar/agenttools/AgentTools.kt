package io.github.amandhakar.agenttools

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/** Names every app and agent agree on. */
object AgentTools {
    /** Intent action of the exported service that serves an app's tools. */
    const val ACTION_TOOL_SERVICE = "io.github.amandhakar.agenttools.TOOL_SERVICE"

    /** Optional `<meta-data>` on that service: one line saying what the app's tools are for. */
    const val META_DESCRIPTION = "io.github.amandhakar.agenttools.DESCRIPTION"

    /** MCP protocol revision whose message shapes the SDK uses. */
    const val PROTOCOL_VERSION = "2025-06-18"

    const val SDK_VERSION = "0.15.0"

    /** Request that returns an app's recorded events: params {after: last id seen, limit}. Not part of MCP. */
    const val METHOD_EVENTS = "events/list"

    /**
     * Broadcast an app sends, only to the agent apps the user allowed, each time it records an event.
     * It carries no event content: the agent app reads the events itself with [METHOD_EVENTS].
     * Agent apps that want it declare a receiver for this action.
     */
    const val ACTION_EVENTS_CHANGED = "io.github.amandhakar.agenttools.EVENTS_CHANGED"

    /** Extra on [ACTION_EVENTS_CHANGED]: the package of the app that recorded the event. */
    const val EXTRA_PACKAGE = "io.github.amandhakar.agenttools.extra.PACKAGE"

    /**
     * Every tool gets this optional argument: the agent's reason for the call, kept in the activity log
     * ([AgentActivityLog]). It is taken out of the arguments before the tool runs.
     */
    const val ARG_REASON = "reason"

    /** Request for one piece of a response sent in pieces: params {id, index}. Not part of MCP. See [Parts]. */
    const val METHOD_PART = "agenttools/part"

    /** Key under a request's params._meta: true when the agent app can join a response sent in pieces. */
    const val META_PARTS = "io.github.amandhakar.agenttools/parts"

    /** Member of a response envelope that was sent in pieces: {id, count, length}. */
    const val RESPONSE_PARTS = "agenttools/parts"

    /** Listed under capabilities.experimental by apps whose events are on. */
    const val CAPABILITY_EVENTS = "agentEvents"

    /**
     * Opens the Agent access screen: the agent apps allowed to use this app's tools, and what they did.
     *
     * To give it your app's look, override these resources: the colours `agent_tools_accent` and
     * `agent_tools_on_accent` (in both `values` and `values-night`), the bool `agent_tools_dark_only` for an app
     * that is always dark, and the bool `agent_tools_secure` to block screenshots of it.
     */
    fun openAccessSettings(context: Context) {
        context.startActivity(
            Intent(context, AgentAccessActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    internal val callingAgent = ThreadLocal<String?>()

    /**
     * Inside [AgentTool.run]: the name of the agent app that made this call (for example "Agent Bridge"),
     * or null outside a call. Lets an app show who is acting, like a "Claude is calling" notification.
     */
    fun callingAgentLabel(): String? = callingAgent.get()

    internal val largeResults = ThreadLocal<Boolean?>()

    /**
     * Inside [AgentTool.run]: how many bytes of pictures and files this call's result may carry.
     * [ToolResult.MAX_LARGE_RESULT_BYTES] when the agent app takes responses in pieces (SDK 0.14.0 and later),
     * otherwise [ToolResult.MAX_SINGLE_CALL_BYTES]. [ToolResult.withFiles] uses it unless given maxBytes.
     */
    fun resultLimitBytes(): Int =
        if (largeResults.get() == true) ToolResult.MAX_LARGE_RESULT_BYTES else ToolResult.MAX_SINGLE_CALL_BYTES

    private val NAME = Regex("^[a-zA-Z0-9_-]{1,48}$")
    internal fun checkName(name: String) =
        require(NAME.matches(name)) { "Tool name '$name' must be 1-48 letters, digits, _ or -" }
}

/**
 * One tool an app offers.
 *
 * @param readOnly true when the tool only reads. Shown to agents as a hint; it changes nothing on its own.
 * @param confirm  set it for anything that changes something or reaches someone (a call, a message, a delete).
 *                 Before [run], the app shows a notification with this text and runs the tool only on the user's tap.
 *                 Name who it goes to before what is sent ("Send a text to Ravi: ..."): a popup cuts off long text.
 */
class AgentTool(
    val name: String,
    val description: String,
    val inputSchema: JSONObject = schema { },
    val title: String? = null,
    val readOnly: Boolean = true,
    val confirm: ((JSONObject) -> String)? = null,
    val run: suspend (args: JSONObject) -> ToolResult,
) {
    init {
        AgentTools.checkName(name)
    }

    internal fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        if (title != null) put("title", title)
        put("description", description)
        put("inputSchema", withReason(inputSchema))
        put("annotations", JSONObject().apply {
            if (title != null) put("title", title)
            put("readOnlyHint", readOnly)
            put("destructiveHint", !readOnly)
            put("openWorldHint", false)
        })
    }
}

/**
 * What a tool returns: text for the model, plus the same data as JSON when there is some, plus optional
 * pictures (MCP image content) and files (MCP embedded resources). Pictures and files travel over a binder:
 * [MAX_IMAGE_BYTES] in all, or up to [MAX_LARGE_RESULT_BYTES] when the agent app takes responses in pieces
 * ([AgentTools.resultLimitBytes]).
 */
class ToolResult private constructor(
    val text: String,
    val structured: JSONObject?,
    val isError: Boolean,
    val images: List<Image> = emptyList(),
    val files: List<File> = emptyList(),
) {
    /** One picture: the encoded bytes (JPEG, PNG or WebP) and their MIME type. */
    class Image(val bytes: ByteArray, val mimeType: String = "image/jpeg")

    /**
     * One file, such as a short video clip, sent as an MCP embedded resource ({type: "resource", resource:
     * {uri, mimeType, blob}}). [uri] names it for the agent, for example "lumora://video/ms:video:12/clip".
     * Whether the agent can use it depends on the agent: many models read pictures but not video or audio.
     */
    class File(val bytes: ByteArray, val mimeType: String, val uri: String)

    companion object {
        /** All pictures of one result together, before base64. The binder limit is about 1 MB of UTF-16. */
        const val MAX_IMAGE_BYTES = 300_000

        /**
         * What really fits in one binder reply, for agent apps that can't take pieces. The reply is a oneway call,
         * which gets only about half of the 1 MB binder buffer, and base64 text in UTF-16 takes 2.7 bytes per byte.
         * A bigger reply fails on the binder; the service then sends an error instead.
         */
        const val MAX_SINGLE_CALL_BYTES = 170_000

        /**
         * Pictures and files of one result together when the agent app takes responses in pieces. The tool app holds
         * the whole response in memory (about 3 times this as base64 text), and so does the agent app.
         */
        const val MAX_LARGE_RESULT_BYTES = 10 * 1024 * 1024

        fun text(text: String) = ToolResult(text, null, false)
        fun json(data: JSONObject) = ToolResult(data.toString(2), data, false)
        fun error(message: String) = ToolResult(message, null, true)

        /**
         * JSON plus pictures. Pictures past [MAX_IMAGE_BYTES] in all are left out, and the text says how many were.
         */
        fun withImages(data: JSONObject, images: List<Image>): ToolResult {
            var total = 0
            val kept = images.takeWhile { total += it.bytes.size; total <= MAX_IMAGE_BYTES }
            val out = if (kept.size < images.size) {
                JSONObject(data.toString()).put("imagesLeftOut", images.size - kept.size)
            } else data
            return ToolResult(out.toString(2), out, false, kept)
        }

        /**
         * JSON plus files (and optionally pictures), sharing one limit, pictures first: [maxBytes], by default
         * [AgentTools.resultLimitBytes] (up to [MAX_LARGE_RESULT_BYTES] for agent apps that take responses in pieces,
         * [MAX_SINGLE_CALL_BYTES] for others). Files past the limit are left out, and the JSON says how many were
         * ("filesLeftOut").
         */
        fun withFiles(
            data: JSONObject,
            files: List<File>,
            images: List<Image> = emptyList(),
            maxBytes: Int = AgentTools.resultLimitBytes(),
        ): ToolResult {
            val limit = maxBytes.coerceIn(0, MAX_LARGE_RESULT_BYTES)
            var total = 0L
            val keptImages = images.takeWhile { total += it.bytes.size; total <= limit }
            val keptFiles = if (keptImages.size < images.size) emptyList() else
                files.takeWhile { total += it.bytes.size; total <= limit }
            val out = JSONObject(data.toString()).apply {
                if (keptImages.size < images.size) put("imagesLeftOut", images.size - keptImages.size)
                if (keptFiles.size < files.size) put("filesLeftOut", files.size - keptFiles.size)
            }
            return ToolResult(out.toString(2), out, false, keptImages, keptFiles)
        }
    }

    /** What the activity log keeps of this result: the text, and a note for each picture or file, not their bytes. */
    internal fun forLog(): String = buildString {
        append(text)
        images.forEach { append("\n[picture, ${it.mimeType}, ${(it.bytes.size + 999) / 1000} KB, not kept]") }
        files.forEach { append("\n[file ${it.uri}, ${it.mimeType}, ${(it.bytes.size + 999) / 1000} KB, not kept]") }
    }

    internal fun toJson(): JSONObject = JSONObject().apply {
        put("content", JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", text))
            images.forEach { img ->
                put(JSONObject()
                    .put("type", "image")
                    .put("data", java.util.Base64.getEncoder().encodeToString(img.bytes))
                    .put("mimeType", img.mimeType))
            }
            files.forEach { f ->
                put(JSONObject()
                    .put("type", "resource")
                    .put("resource", JSONObject()
                        .put("uri", f.uri)
                        .put("mimeType", f.mimeType)
                        .put("blob", java.util.Base64.getEncoder().encodeToString(f.bytes))))
            }
        })
        if (structured != null) put("structuredContent", structured)
        put("isError", isError)
    }
}

/** The schema with the optional "reason" argument added, unless the tool has its own. */
internal fun withReason(schema: JSONObject): JSONObject {
    val out = JSONObject(schema.toString())
    val props = out.optJSONObject("properties") ?: JSONObject().also { out.put("properties", it) }
    if (!props.has(AgentTools.ARG_REASON)) {
        props.put(AgentTools.ARG_REASON, JSONObject().put("type", "string").put(
            "description",
            "Why you are making this call, in a few words, for the user's activity log on the phone " +
                "(for example: \"the user asked me to call Nandani\"). Optional but please fill it in.",
        ))
    }
    if (!out.has("type")) out.put("type", "object")
    return out
}

/** Builds a JSON schema for a tool's arguments. */
class SchemaBuilder {
    private val props = JSONObject()
    private val required = JSONArray()

    fun string(name: String, description: String, required: Boolean = false) =
        add(name, JSONObject().put("type", "string").put("description", description), required)

    fun integer(name: String, description: String, required: Boolean = false, min: Int? = null, max: Int? = null) =
        add(name, JSONObject().put("type", "integer").put("description", description).apply {
            if (min != null) put("minimum", min)
            if (max != null) put("maximum", max)
        }, required)

    fun boolean(name: String, description: String, required: Boolean = false) =
        add(name, JSONObject().put("type", "boolean").put("description", description), required)

    private fun add(name: String, prop: JSONObject, req: Boolean) {
        props.put(name, prop)
        if (req) required.put(name)
    }

    fun build(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", props)
        if (required.length() > 0) put("required", required)
        put("additionalProperties", false)
    }
}

fun schema(block: SchemaBuilder.() -> Unit): JSONObject = SchemaBuilder().apply(block).build()
