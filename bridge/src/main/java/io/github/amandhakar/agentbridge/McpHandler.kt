package io.github.amandhakar.agentbridge

import io.github.amandhakar.agenttools.JsonRpc
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Where the tools come from. The real one is [Registry]; tests use a fake. */
interface ToolBackend {
    suspend fun listTools(): JSONArray

    /** Returns an MCP tool result ({content, isError, ...}). Failures come back as isError results. */
    suspend fun callTool(name: String, arguments: JSONObject): JSONObject

    /** MCP resources ({uri, name, description, mimeType}). Each app with events has one. */
    suspend fun listResources(): JSONArray = JSONArray()

    /** The contents ({uri, mimeType, text}) of one resource, or null when there is no such resource. */
    suspend fun readResource(uri: String): JSONObject? = null
}

/** One tools/call as the bridge saw it, for its activity log. */
class ToolCallRecord(
    val name: String,
    val arguments: JSONObject,
    val result: JSONObject,
    val started: Long,
    val durationMs: Long,
    /** The MCP client's name from initialize, when known. */
    val client: String?,
)

/** Per-request state: the client's MCP session, when the transport keeps sessions. */
class CallContext(val sessions: McpSessions? = null, var session: McpSessions.Session? = null) {
    /** Set when this request started a new session, so the reply carries its Mcp-Session-Id. */
    var started: McpSessions.Session? = null
}

/** The MCP server side of the bridge: one JSON-RPC body in, the response body out (null = nothing to send). */
class McpHandler(
    private val backend: ToolBackend,
    private val version: String,
    private val onToolCall: (ToolCallRecord) -> Unit = {},
    private val onToolStart: (String) -> Unit = {},
) {
    companion object {
        const val RESOURCE_NOT_FOUND = -32002
        val SUPPORTED_VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")

        fun jsonResult(data: JSONObject): JSONObject = JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", data.toString(2))))
            .put("structuredContent", data)
            .put("isError", false)

        fun errorResult(message: String): JSONObject = JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", message)))
            .put("isError", true)
    }

    suspend fun handle(body: String, ctx: CallContext = CallContext()): String? {
        val trimmed = body.trim()
        if (trimmed.startsWith("[")) {
            val batch = try {
                JSONArray(trimmed)
            } catch (_: JSONException) {
                return JsonRpc.error(null, JsonRpc.PARSE_ERROR, "Body is not JSON").toString()
            }
            val out = JSONArray()
            for (i in 0 until batch.length()) {
                val item = batch.optJSONObject(i)
                val r = if (item == null) JsonRpc.error(null, JsonRpc.INVALID_REQUEST, "Not an object") else one(item, ctx)
                if (r != null) out.put(r)
            }
            return if (out.length() == 0) null else out.toString()
        }
        val msg = try {
            JSONObject(trimmed)
        } catch (_: JSONException) {
            return JsonRpc.error(null, JsonRpc.PARSE_ERROR, "Body is not JSON").toString()
        }
        return one(msg, ctx)?.toString()
    }

    private suspend fun one(msg: JSONObject, ctx: CallContext): JSONObject? {
        if (!msg.has("method")) return null // a response to us; we never send requests
        if (!msg.has("id")) { // a notification
            ctx.session?.let { BridgeState.logMcp("Session ${it.short} sent ${msg.optString("method")}") }
            return null
        }
        val id = msg.opt("id")
        val params = msg.optJSONObject("params") ?: JSONObject()
        return when (val method = msg.optString("method")) {
            "initialize" -> {
                val asked = params.optString("protocolVersion")
                val v = if (asked in SUPPORTED_VERSIONS) asked else SUPPORTED_VERSIONS.first()
                ctx.sessions?.let { sessions ->
                    val info = params.optJSONObject("clientInfo")
                    val client = listOfNotNull(info?.optString("name")?.ifEmpty { null }, info?.optString("version")?.ifEmpty { null })
                        .joinToString(" ").ifEmpty { "an unnamed client" }.take(80)
                    val s = sessions.create(client)
                    ctx.session = s
                    ctx.started = s
                    val caps = params.optJSONObject("capabilities")?.keys()?.asSequence()?.toList().orEmpty()
                    BridgeState.logMcp("Session ${s.short}: $client asked for protocol $asked, client capabilities ${caps.ifEmpty { listOf("none") }}")
                }
                JsonRpc.result(id, JSONObject()
                    .put("protocolVersion", v)
                    .put("capabilities", JSONObject()
                        .put("tools", JSONObject().put("listChanged", false))
                        .put("resources", JSONObject().put("subscribe", true).put("listChanged", true)))
                    .put("serverInfo", JSONObject().put("name", "Agent Bridge").put("version", version))
                    .put(
                        "instructions",
                        "Agent Bridge $version: tools from apps on the user's Android phone. Each tool name starts with the app's name. " +
                            "Tools that change something or reach someone usually ask the user to confirm on the phone first (the user can turn that off per app), " +
                            "so a call can wait up to 2 minutes for their tap. bridge__get_events returns things apps recorded, " +
                            "such as missed calls; after reading them, pass its cursor to bridge__mark_events_seen.",
                    ))
            }
            "ping" -> JsonRpc.result(id, JSONObject())
            "tools/list" -> JsonRpc.result(id, JSONObject().put("tools", backend.listTools()))
            "tools/call" -> {
                val name = params.optString("name")
                if (name.isEmpty()) return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, "Missing tool name")
                val started = System.currentTimeMillis()
                val arguments = params.optJSONObject("arguments") ?: JSONObject()
                onToolStart(name)
                val result = backend.callTool(name, arguments).let { r ->
                    // Never hand the agent an empty answer: it can't tell that from "nothing found".
                    if ((r.optJSONArray("content")?.length() ?: 0) == 0) {
                        errorResult("$name came back with nothing in it, which is a fault in the phone app or Agent Bridge $version, not an empty search. Try again, or ask for less.")
                    } else r
                }
                onToolCall(ToolCallRecord(name, arguments, result, started, System.currentTimeMillis() - started, ctx.session?.client))
                JsonRpc.result(id, result)
            }
            "resources/list" -> {
                ctx.session?.let { BridgeState.logMcp("Session ${it.short} listed resources") }
                JsonRpc.result(id, JSONObject().put("resources", backend.listResources()))
            }
            "resources/templates/list" -> JsonRpc.result(id, JSONObject().put("resourceTemplates", JSONArray()))
            "resources/read" -> {
                val uri = params.optString("uri")
                ctx.session?.let { BridgeState.logMcp("Session ${it.short} read $uri") }
                val contents = backend.readResource(uri)
                    ?: return JsonRpc.error(id, RESOURCE_NOT_FOUND, "No resource $uri on this phone")
                JsonRpc.result(id, JSONObject().put("contents", JSONArray().put(contents)))
            }
            "resources/subscribe", "resources/unsubscribe" -> {
                val uri = params.optString("uri")
                if (uri.isEmpty()) return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, "Missing uri")
                val s = ctx.session
                if (s == null || ctx.sessions == null) {
                    BridgeState.logMcp("${method.substringAfter('/')} for $uri without a session; the client sent no Mcp-Session-Id")
                    return JsonRpc.error(id, JsonRpc.INVALID_REQUEST, "Subscribing needs the Mcp-Session-Id from initialize")
                }
                if (method == "resources/subscribe") ctx.sessions.subscribe(s, uri) else ctx.sessions.unsubscribe(s, uri)
                JsonRpc.result(id, JSONObject())
            }
            "prompts/list" -> JsonRpc.result(id, JSONObject().put("prompts", JSONArray()))
            else -> JsonRpc.error(id, JsonRpc.METHOD_NOT_FOUND, "Unknown method $method")
        }
    }
}
