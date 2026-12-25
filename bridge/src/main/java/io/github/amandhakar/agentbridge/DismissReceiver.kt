package io.github.amandhakar.agentbridge

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The "Dismiss" button on an Ask Claude notification. Not exported. */
class DismissReceiver : BroadcastReceiver() {
    companion object {
        const val ID = "id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        context.getSystemService(NotificationManager::class.java).cancel(intent.getIntExtra(ID, 0))
    }
}
