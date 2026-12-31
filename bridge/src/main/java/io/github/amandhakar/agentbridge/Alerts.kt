package io.github.amandhakar.agentbridge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

/**
 * Pop-ups for the times Claude can't reach the phone and the user didn't ask for that: a pause on low battery, and
 * a stop the phone made, told once the connector runs again. A screen-off pause stays quiet, since unlocking ends it.
 * Everything here rides on something that already happens (a battery update, a service start): nothing polls.
 */
object Alerts {
    const val CHANNEL = "alerts"
    const val LOW_BATTERY_ID = 3
    const val STOPPED_ID = 4
    private const val GROUP = "alerts"

    fun createChannel(ctx: Context) {
        manager(ctx).createNotificationChannel(
            NotificationChannel(CHANNEL, "Pauses and stops", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "When Claude can't reach your phone: low battery, or the phone closed Agent Bridge"
            },
        )
    }

    /**
     * Keeps the low-battery alert in step with the pause. It shows once per pause, also across a restart of the
     * app, and goes when the pause ends.
     */
    fun lowBattery(ctx: Context, paused: Boolean) {
        val p = ctx.getSharedPreferences("alerts", Context.MODE_PRIVATE)
        if (paused == p.getBoolean("low_battery", false)) return
        p.edit().putBoolean("low_battery", paused).apply()
        if (paused) {
            post(ctx, LOW_BATTERY_ID, "Agent Bridge paused on low battery", "Claude can't reach your phone. Resumes when you charge.")
        } else {
            manager(ctx).cancel(LOW_BATTERY_ID)
        }
    }

    fun stopped(ctx: Context, stop: RunLog.UnexpectedStop) {
        val at = RunLog.time(stop.at)
        val since = if (stop.exact) "Stopped at $at" else "Stopped some time after $at"
        post(
            ctx, STOPPED_ID, "Agent Bridge had stopped",
            "$since: ${stop.why}. It started again at ${RunLog.time(System.currentTimeMillis())}.",
        )
    }

    /** The user turned the connector off, so neither alert is news any more. */
    fun clearAll(ctx: Context) {
        lowBattery(ctx, false)
        manager(ctx).cancel(STOPPED_ID)
    }

    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    /** Without the notification permission Android drops this by itself. */
    private fun post(ctx: Context, id: Int, title: String, text: String) {
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager(ctx).notify(
            id,
            NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ctx.getColor(R.color.accent))
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                // Its own group, so Android never folds it into the quiet notification (a bundled one may not pop up).
                .setGroup(GROUP)
                .build(),
        )
    }
}
