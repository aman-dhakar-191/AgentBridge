package io.github.amandhakar.agentbridge

import android.content.Context
import io.github.amandhakar.agenttools.AgentActivityLog
import io.github.amandhakar.agenttools.AgentTools
import org.json.JSONObject

/**
 * The bridge's activity log: every tool call an agent made through the connector, with the agent's reason.
 * Uses the SDK's log, kept in the bridge's own files on the phone. Each app the call reached keeps its own too.
 */
object ActivityLog {
    fun record(ctx: Context, r: ToolCallRecord) {
        val text = r.result.optJSONArray("content")?.optJSONObject(0)?.optString("text").orEmpty()
        val error = r.result.optBoolean("isError")
        val outcome = when {
            !error -> AgentActivityLog.DONE
            "cancelled this on the phone" in text -> AgentActivityLog.DECLINED
            "didn't confirm this on the phone" in text || "got no answer" in text -> AgentActivityLog.NO_ANSWER
            "didn't allow" in text || "turned off" in text -> AgentActivityLog.NOT_ALLOWED
            else -> AgentActivityLog.ERROR
        }
        val client = r.client ?: "MCP client"
        try {
            AgentActivityLog.record(ctx, AgentActivityLog.Entry(
                time = r.started,
                agentPackage = "mcp:$client",
                agentLabel = client,
                tool = r.name.take(64),
                reason = r.arguments.optString("reason").trim().take(300),
                arguments = AgentActivityLog.shortArguments(r.arguments),
                outcome = outcome,
                message = if (error) text.take(300) else "",
                durationMs = r.durationMs,
            ), AgentActivityLog.Details(
                sent = JSONObject(r.arguments.toString()).apply { remove(AgentTools.ARG_REASON) }.toString()
                    .take(AgentActivityLog.MAX_DETAIL_CHARS),
                reply = text.take(AgentActivityLog.MAX_DETAIL_CHARS),
            ))
        } catch (_: Exception) {
        }
        load(ctx)
    }

    fun load(ctx: Context) {
        BridgeState.activity.value = AgentActivityLog.all(ctx)
    }

    fun clear(ctx: Context) {
        AgentActivityLog.clear(ctx)
        BridgeState.activity.value = emptyList()
    }
}
