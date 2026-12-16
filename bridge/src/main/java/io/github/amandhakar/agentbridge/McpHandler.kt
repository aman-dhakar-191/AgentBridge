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
}

/** The MCP server side of the bridge: one JSON-RPC body in, the response body out (null = nothing to send). */
class McpHandler(
    private val backend: ToolBackend,
    private val version: String,
    private val onToolCall: (name: String, ok: Boolean) -> Unit = { _, _ -> },
) {
    companion object {
        val SUPPORTED_VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")

        fun jsonResult(data: JSONObject): JSONObject = JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", data.toString(2))))
            .put("structuredContent", data)
            .put("isError", false)

        fun errorResult(message: String): JSONObject = JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", message)))
            .put("isError", true)
    }

    suspend fun handle(body: String): String? {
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
                val r = if (item == null) JsonRpc.error(null, JsonRpc.INVALID_REQUEST, "Not an object") else one(item)
                if (r != null) out.put(r)
            }
            return if (out.length() == 0) null else out.toString()
        }
        val msg = try {
            JSONObject(trimmed)
        } catch (_: JSONException) {
            return JsonRpc.error(null, JsonRpc.PARSE_ERROR, "Body is not JSON").toString()
        }
        return one(msg)?.toString()
    }

    private suspend fun one(msg: JSONObject): JSONObject? {
        if (!msg.has("method")) return null // a response to us; we never send requests
        if (!msg.has("id")) return null // a notification
        val id = msg.opt("id")
        val params = msg.optJSONObject("params") ?: JSONObject()
        return when (val method = msg.optString("method")) {
            "initialize" -> {
                val asked = params.optString("protocolVersion")
                val v = if (asked in SUPPORTED_VERSIONS) asked else SUPPORTED_VERSIONS.first()
                JsonRpc.result(id, JSONObject()
                    .put("protocolVersion", v)
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", "Agent Bridge").put("version", version))
                    .put(
                        "instructions",
                        "Tools from apps on the user's Android phone. Each tool name starts with the app's name. " +
                            "Tools that change something or reach someone ask the user to confirm on the phone first, " +
                            "so a call can wait up to 2 minutes for their tap. bridge__get_events returns things apps recorded, " +
                            "such as missed calls; after reading them, pass its cursor to bridge__mark_events_seen.",
                    ))
            }
            "ping" -> JsonRpc.result(id, JSONObject())
            "tools/list" -> JsonRpc.result(id, JSONObject().put("tools", backend.listTools()))
            "tools/call" -> {
                val name = params.optString("name")
                if (name.isEmpty()) return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, "Missing tool name")
                val result = backend.callTool(name, params.optJSONObject("arguments") ?: JSONObject())
                onToolCall(name, !result.optBoolean("isError"))
                JsonRpc.result(id, result)
            }
            "resources/list" -> JsonRpc.result(id, JSONObject().put("resources", JSONArray()))
            "prompts/list" -> JsonRpc.result(id, JSONObject().put("prompts", JSONArray()))
            else -> JsonRpc.error(id, JsonRpc.METHOD_NOT_FOUND, "Unknown method $method")
        }
    }
}
