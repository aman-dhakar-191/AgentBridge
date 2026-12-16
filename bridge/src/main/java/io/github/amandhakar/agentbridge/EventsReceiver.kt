package io.github.amandhakar.agentbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.amandhakar.agenttools.AgentTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * An app the user allowed says it recorded an event. The broadcast carries no content and anyone could send it,
 * so all it does is make the bridge look: subscribed MCP clients hear that the app's events resource changed, and
 * the Ask Claude notification (if on) reads the new events from the app itself.
 */
class EventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AgentTools.ACTION_EVENTS_CHANGED) return
        val pkg = intent.getStringExtra(AgentTools.EXTRA_PACKAGE)?.take(200) ?: return
        val app = context.applicationContext as BridgeApp
        val pending = goAsync()
        scope.launch {
            try {
                val registry = app.registry
                var uri = registry.eventsUriFor(pkg)
                if (uri == null) {
                    registry.refresh()
                    uri = registry.eventsUriFor(pkg)
                    if (uri != null) app.sessions.listChanged()
                }
                if (uri == null) {
                    BridgeState.logMcp("Event ping from $pkg, which has no events for agents on")
                    return@launch
                }
                app.sessions.resourceUpdated(uri)
                registry.providerFor(pkg)?.let { AskClaude.showNew(context, it) }
            } catch (e: Exception) {
                BridgeState.logMcp("Event ping from $pkg failed: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
