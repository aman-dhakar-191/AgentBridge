package io.github.amandhakar.agentbridge

import org.json.JSONObject

/** The bridge's own tools, next to the apps' tools. */
object BridgeTools {
    const val GET_EVENTS = "bridge__get_events"
    const val MARK_SEEN = "bridge__mark_events_seen"

    /** Same "reason" argument the SDK adds to every app's tool, for the activity log. */
    private val REASON = JSONObject()
        .put("type", "string")
        .put("description", "Why you are making this call, in a few words, for the user's activity log on the phone. Optional but please fill it in.")

    fun definitions(): List<JSONObject> = rawDefinitions().onEach { d ->
        d.optJSONObject("inputSchema")?.let { sch ->
            val props = sch.optJSONObject("properties") ?: JSONObject().also { sch.put("properties", it) }
            if (!props.has("reason")) props.put("reason", REASON)
        }
    }

    private fun rawDefinitions(): List<JSONObject> = listOf(
        JSONObject("""
        {
          "name": "$GET_EVENTS",
          "title": "Events from phone apps",
          "description": "[Agent Bridge ${BuildConfig.VERSION_NAME}] Things apps on the phone recorded for agents, such as missed calls, oldest first. By default only events not yet marked seen. Returns a cursor to pass to $MARK_SEEN once you have dealt with them.",
          "inputSchema": {
            "type": "object",
            "properties": {
              "unseen_only": {"type": "boolean", "description": "Only events not marked seen yet (default true)"},
              "limit": {"type": "integer", "minimum": 1, "maximum": 200, "description": "Most events to return (default 50)"}
            }
          },
          "annotations": {"title": "Events from phone apps", "readOnlyHint": true, "openWorldHint": false}
        }
        """.trimIndent()),
        JSONObject("""
        {
          "name": "$MARK_SEEN",
          "title": "Mark events seen",
          "description": "[Agent Bridge] Marks the events returned by $GET_EVENTS as seen, up to its cursor, so they aren't returned again.",
          "inputSchema": {
            "type": "object",
            "properties": {"cursor": {"type": "string", "description": "The cursor from $GET_EVENTS"}},
            "required": ["cursor"]
          },
          "annotations": {"title": "Mark events seen", "readOnlyHint": false, "destructiveHint": false, "idempotentHint": true, "openWorldHint": false}
        }
        """.trimIndent()),
    )
}
