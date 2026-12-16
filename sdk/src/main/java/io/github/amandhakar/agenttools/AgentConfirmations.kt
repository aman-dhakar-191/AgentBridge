package io.github.amandhakar.agenttools

import android.content.Context

/**
 * Whether a tool that has [AgentTool.confirm] asks the user on the phone before each run.
 * On by default. An app can offer a switch for this; turning it off means the agent's own
 * approval is the only check, so anyone who can reach that agent can run the tool.
 */
object AgentConfirmations {
    private const val PREFS = "agent_tools_confirm"

    fun isOn(context: Context, tool: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(tool, true)

    fun set(context: Context, tool: String, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(tool, on).apply()
    }
}
