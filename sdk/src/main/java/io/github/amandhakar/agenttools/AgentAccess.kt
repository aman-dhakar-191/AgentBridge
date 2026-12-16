package io.github.amandhakar.agenttools

import android.content.Context

/** The agent apps the user allowed or refused, for an app that draws its own settings screen. */
object AgentAccess {
    data class Agent(
        /** Pass to [remove]. */
        val key: String,
        val packageName: String,
        val label: String,
        val allowed: Boolean,
        /** When the user answered. */
        val since: Long,
    )

    fun list(context: Context): List<Agent> =
        Access.all(context).map { Agent(it.key, it.packageName, it.label, it.allowed, it.at) }

    /** Forgets the answer; that agent app has to ask again next time. */
    fun remove(context: Context, key: String) = Access.remove(context, key)
}
