package io.github.amandhakar.agenttools

import org.json.JSONObject

/** JSON-RPC 2.0 message helpers, shaped as MCP uses them. */
object JsonRpc {
    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603

    /** The user hasn't allowed this caller (yet), or said no. */
    const val NOT_ALLOWED = -32001
    /** The tool app didn't answer in time (a client-side error, never sent by an app). */
    const val TIMEOUT = -32002

    fun request(id: Any, method: String, params: JSONObject? = null): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        if (params != null) put("params", params)
    }

    fun result(id: Any?, result: JSONObject): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id ?: JSONObject.NULL)
        put("result", result)
    }

    fun error(id: Any?, code: Int, message: String): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id ?: JSONObject.NULL)
        put("error", JSONObject().put("code", code).put("message", message))
    }
}
