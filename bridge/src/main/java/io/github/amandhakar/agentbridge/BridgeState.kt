package io.github.amandhakar.agentbridge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** What the connector is doing right now, for the screen and the notification. */
object BridgeState {
    val serverOn = MutableStateFlow(false)
    /** Whether the user wants the connector on: [Prefs.wantOn], here so screens follow it as it changes. */
    val wantOn = MutableStateFlow(false)
    /** The latest action, if it failed: the quiet notification says so until something works. */
    data class Failure(val tool: String, val at: Long)
    val lastFailure = MutableStateFlow<Failure?>(null)
    /** False while the phone has no network at all. */
    val online = MutableStateFlow(true)
    /** Why the connector can't connect, in words for the user, or null while nothing is known to be wrong. */
    val problem = MutableStateFlow<String?>(null)
    val tunnelStatus = MutableStateFlow("Off")
    val publicBase = MutableStateFlow<String?>(null)
    /** True once the public address resolves in public DNS and answers /health (see [AddressCheck]). */
    val addressLive = MutableStateFlow(false)
    /** True while an address that worked before isn't answering (e.g. Cloudflare returning 502 for a moment). */
    val addressDown = MutableStateFlow(false)
    /** The named-tunnel token in use ("" for a quick tunnel), set when the tunnel starts. */
    @Volatile var tunnelToken: String = ""
    /** The activity log (newest first), as saved by [ActivityLog]. */
    val activity = MutableStateFlow<List<io.github.amandhakar.agenttools.AgentActivityLog.Entry>>(emptyList())
    val tunnelLog = MutableStateFlow<List<String>>(emptyList())

    /** Why the tunnel is paused to save battery ("screen off", "low battery"), or null while it isn't. */
    val paused = MutableStateFlow<String?>(null)

    /** Bumped when a battery setting changes, so the running service applies it. */
    val settingsChanged = MutableStateFlow(0)

    /** What MCP clients did with sessions, subscriptions and event streams, for the Console tab. */
    val mcpLog = MutableStateFlow<List<String>>(emptyList())

    fun log(line: String) = tunnelLog.update { (it + line).takeLast(200) }

    fun logMcp(line: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        mcpLog.update { (it + "$time  $line").takeLast(200) }
    }
}
