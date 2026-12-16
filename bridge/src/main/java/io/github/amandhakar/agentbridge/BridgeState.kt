package io.github.amandhakar.agentbridge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** What the connector is doing right now, for the screen and the notification. */
object BridgeState {
    data class CallEntry(val at: Long, val tool: String, val ok: Boolean)

    val serverOn = MutableStateFlow(false)
    val tunnelStatus = MutableStateFlow("Off")
    val publicBase = MutableStateFlow<String?>(null)
    val calls = MutableStateFlow<List<CallEntry>>(emptyList())
    val tunnelLog = MutableStateFlow<List<String>>(emptyList())

    fun recordCall(tool: String, ok: Boolean) =
        calls.update { (listOf(CallEntry(System.currentTimeMillis(), tool, ok)) + it).take(50) }

    fun log(line: String) = tunnelLog.update { (it + line).takeLast(200) }
}
