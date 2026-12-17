package io.github.amandhakar.agentbridge

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * A copy of Island Lab's test I, line for line, posted straight from the app (not from the connector's service).
 * If this pops up and Test pop-up doesn't, the difference is in how the connector posts, not in the phone's settings.
 */
object PopupProbe {
    private const val ID = 121

    fun run(context: Context) {
        val app = context.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val actions = listOf("Sonique: Play song", "Sonique: Skip", "Contacts: Search contacts")
        fun build(title: String, running: Boolean, alert: Boolean): Notification {
            val name = title.substringBefore(":")
            val extras = Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true)
                putCharSequence("android.shortCriticalText", if (running) name else "Done")
            }
            val b = Notification.Builder(app, BridgeService.ACTIONS_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(if (running) "Your AI agent is using $name." else "Done in 1.5 s.")
                .setOngoing(true)
                .setOnlyAlertOnce(!alert)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .addExtras(extras)
            if (Build.VERSION.SDK_INT >= 36) {
                val style = Notification.ProgressStyle()
                    .setStyledByProgress(true)
                    .addProgressSegment(Notification.ProgressStyle.Segment(100))
                if (running) style.setProgressIndeterminate(true) else style.setProgress(100)
                b.setStyle(style)
            } else {
                b.setProgress(100, if (running) 0 else 100, running)
            }
            return b.build()
        }
        actions.forEachIndexed { i, title ->
            val at = LiveActivity.TEST_WAIT_MS + i * 6_000L
            main.postDelayed({
                runCatching { nm.notify(ID, build(title, running = true, alert = true)) }
                    .onFailure { BridgeState.logMcp("Island Lab copy failed: ${it.javaClass.simpleName}") }
                BridgeState.logMcp("Island Lab copy: action ${i + 1} posted")
            }, at)
            main.postDelayed({ runCatching { nm.notify(ID, build(title, running = false, alert = false)) } }, at + 1_500L)
        }
        main.postDelayed({ nm.cancel(ID) }, LiveActivity.TEST_WAIT_MS + actions.size * 6_000L)
    }
}
