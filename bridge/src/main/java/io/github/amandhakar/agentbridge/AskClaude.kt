package io.github.amandhakar.agentbridge

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.toBitmap
import io.github.amandhakar.agenttools.AgentToolClient
import io.github.amandhakar.agenttools.ToolProvider
import org.json.JSONObject

/**
 * "Ask Claude" notifications: when an app the user turned this on for records an event, the bridge shows it with
 * a button that opens Claude with a message about it already typed. Nothing is sent until the user sends it there.
 */
object AskClaude {
    const val CHANNEL = "events"
    /** The Claude app's package on Android, as far as known. If it doesn't take shared text, the share sheet opens. */
    const val CLAUDE_PACKAGE = "com.anthropic.claude"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ask_claude", Context.MODE_PRIVATE)

    fun enabled(ctx: Context, pkg: String) = prefs(ctx).getBoolean("on:$pkg", false)

    fun setEnabled(ctx: Context, pkg: String, on: Boolean) =
        prefs(ctx).edit().putBoolean("on:$pkg", on).remove("last:$pkg").apply()

    fun createChannel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "New events", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Things your apps recorded, with a button to ask Claude about them"
            },
        )
    }

    /** Shows a notification for each event of [provider] that is newer than the last one shown. */
    suspend fun showNew(ctx: Context, provider: ToolProvider) {
        val pkg = provider.packageName
        if (!enabled(ctx, pkg)) return
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            BridgeState.logMcp("Ask Claude: can't show a notification, notifications are off for Agent Bridge")
            return
        }
        val p = prefs(ctx)
        val last = p.getLong("last:$pkg", -1)
        val events = AgentToolClient(ctx).listEvents(provider, maxOf(last, 0), 50)
        if (events.length() == 0) return
        // The first time, only the newest one, so turning this on doesn't bring up old events.
        val from = if (last < 0) events.length() - 1 else maxOf(0, events.length() - 5)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        var maxId = maxOf(last, 0)
        for (i in from until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            maxId = maxOf(maxId, e.optLong("id"))
            nm.notify(("$pkg:${e.optLong("id")}").hashCode(), build(ctx, provider, e))
        }
        for (i in 0 until events.length()) events.optJSONObject(i)?.let { maxId = maxOf(maxId, it.optLong("id")) }
        p.edit().putLong("last:$pkg", maxId).apply()
        BridgeState.logMcp("Ask Claude: showed ${events.length() - from} notification(s) for ${provider.label}")
    }

    private fun build(ctx: Context, provider: ToolProvider, e: JSONObject): android.app.Notification {
        val title = e.optString("title").ifEmpty { e.optString("type") }
        val text = "From my phone (${provider.label}): $title. What should I do about it?"
        val ask = PendingIntent.getActivity(
            ctx, e.optLong("id").toInt(), shareIntent(ctx, text),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val id = ("${provider.packageName}:${e.optLong("id")}").hashCode()
        val at = runCatching { java.time.Instant.parse(e.optString("time")).toEpochMilli() }.getOrNull()
        val icon = runCatching {
            val size = (48 * ctx.resources.displayMetrics.density).toInt()
            ctx.packageManager.getApplicationIcon(provider.packageName).toBitmap(size, size)
        }.getOrNull()
        val dismiss = PendingIntent.getBroadcast(
            ctx, id, Intent(ctx, DismissReceiver::class.java).setAction("dismiss.$id").putExtra(DismissReceiver.ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ctx.getColor(R.color.accent))
            .setLargeIcon(icon)
            .setContentTitle(title)
            .setContentText(if (at != null) "At ${RunLog.time(at)}" else "From ${provider.label}")
            .setSubText("${provider.label} · via Agent Bridge")
            .setAutoCancel(true)
            .setContentIntent(ask)
            .addAction(0, "Ask Claude", ask)
            .addAction(0, "Dismiss", dismiss)
        if (at != null) b.setWhen(at).setShowWhen(true)
        return b.build()
    }

    /** Opens Claude with [text] ready to send, or the share sheet when Claude doesn't take shared text. */
    fun shareIntent(ctx: Context, text: String): Intent {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        val toClaude = Intent(send).setPackage(CLAUDE_PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (toClaude.resolveActivity(ctx.packageManager) != null) {
            toClaude
        } else {
            Intent.createChooser(send, "Ask about it in").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
