package io.github.amandhakar.agentbridge

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class BridgeApp : Application() {
    lateinit var registry: Registry
        private set

    /** MCP sessions and their subscriptions, kept while the app runs so a service restart doesn't drop them. */
    val sessions = McpSessions()

    override fun onCreate() {
        super.onCreate()
        registry = Registry(this)
        BridgeState.wantOn.value = Prefs(this).wantOn
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(BridgeService.CHANNEL, "Connector", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown, small and silent, while the connector is on and no agent is acting"
            },
        )
        nm.deleteNotificationChannel(BridgeService.OLD_ACTIONS_CHANNEL)
        nm.createNotificationChannel(
            NotificationChannel(BridgeService.ACTIONS_CHANNEL, "Agent actions", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Pops up while an AI agent uses an app on this phone"
                setSound(null, null)
                enableVibration(false)
            },
        )
        AskClaude.createChannel(this)
        Alerts.createChannel(this)
    }
}
