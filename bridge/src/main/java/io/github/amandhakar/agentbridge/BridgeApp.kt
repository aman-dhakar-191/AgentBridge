package io.github.amandhakar.agentbridge

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class BridgeApp : Application() {
    lateinit var registry: Registry
        private set

    override fun onCreate() {
        super.onCreate()
        registry = Registry(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(BridgeService.CHANNEL, "Connector", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while the connector is on"
            },
        )
    }
}
