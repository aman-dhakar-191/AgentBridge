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
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(BridgeService.CHANNEL, "Connector", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while the connector is on"
            },
        )
        AskClaude.createChannel(this)
    }
}
