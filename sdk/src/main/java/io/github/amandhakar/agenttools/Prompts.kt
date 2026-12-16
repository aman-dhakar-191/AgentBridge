package io.github.amandhakar.agenttools

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Asks the user on the phone, in the tool app's own notification, so no caller can answer for them.
 * The receiver is not exported: only a tap on the notification's buttons reaches it.
 */
internal object Prompts {
    enum class Answer { YES, NO, NO_ANSWER, CANT_ASK }

    private const val CHANNEL = "agent_tools_prompts"
    private const val TIMEOUT_MS = 120_000L
    private const val ACCESS_ID_BASE = 0x5A6F0000
    private val ids = AtomicInteger(0x5A6E0000)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()

    // When each caller's access question was last shown, so calls close together don't post it again.
    private val accessShown = ConcurrentHashMap<String, Long>()

    enum class Offer { ASKED, CANT_ASK }

    /**
     * Shows "Let [caller] use [appName]?" and returns at once, without waiting for the tap, so a caller is never
     * held for minutes. The tap itself records the answer (in [PromptReceiver]); the caller tries again after.
     */
    fun offerAccess(ctx: Context, caller: Caller, appName: String): Offer {
        if (!canNotify(ctx)) return Offer.CANT_ASK
        val now = System.currentTimeMillis()
        val last = accessShown[caller.key]
        if (last != null && now - last < TIMEOUT_MS) return Offer.ASKED
        val nm = ensureChannel(ctx)
        val id = ACCESS_ID_BASE + (caller.key.hashCode() and 0xFFFF)
        val text = "${caller.label} wants to use $appName's tools for an AI agent. You can remove it later in $appName."
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.agent_tools_ic)
            .setContentTitle("Let ${caller.label} use $appName?")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .addAction(0, "Don't allow", accessIntent(ctx, id, caller, false))
            .addAction(0, "Allow", accessIntent(ctx, id, caller, true))
            .setDeleteIntent(dismissIntent(ctx, id, caller))
            .build()
        try {
            nm.notify(id, notification)
        } catch (_: SecurityException) {
            return Offer.CANT_ASK
        }
        accessShown[caller.key] = now
        return Offer.ASKED
    }

    private fun accessIntent(ctx: Context, id: Int, caller: Caller, yes: Boolean): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        id * 3 + if (yes) 1 else 0,
        Intent(ctx, PromptReceiver::class.java)
            .putExtra("id", id)
            .putExtra("access", true)
            .putExtra("yes", yes)
            .putExtra("package", caller.packageName)
            .putExtra("label", caller.label)
            .putExtra("cert", caller.certSha256),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Swiping the question away records nothing, so the next call asks again. */
    private fun dismissIntent(ctx: Context, id: Int, caller: Caller): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        id * 3 + 2,
        Intent(ctx, PromptReceiver::class.java).putExtra("id", id).putExtra("dismissed", caller.key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal fun answerAccess(ctx: Context, caller: Caller, yes: Boolean) {
        Access.set(ctx, caller, yes)
        accessShown.remove(caller.key)
    }

    internal fun forgetShown(key: String) {
        accessShown.remove(key)
    }

    suspend fun confirm(ctx: Context, caller: Caller, appName: String, what: String): Answer = ask(
        ctx,
        title = "$appName: ${caller.label} asks to",
        text = what,
        yes = "Do it",
        no = "Cancel",
    )

    private fun canNotify(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun ensureChannel(ctx: Context): NotificationManager {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Agent requests", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Questions before an AI agent uses this app"
                },
            )
        }
        return nm
    }

    private suspend fun ask(ctx: Context, title: String, text: String, yes: String, no: String): Answer {
        if (!canNotify(ctx)) return Answer.CANT_ASK
        val nm = ensureChannel(ctx)
        val id = ids.incrementAndGet()
        val deferred = CompletableDeferred<Boolean>()
        pending[id] = deferred
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.agent_tools_ic)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MS)
            .addAction(0, no, answerIntent(ctx, id, false))
            .addAction(0, yes, answerIntent(ctx, id, true))
            .setDeleteIntent(answerIntent(ctx, id, false))
            .build()
        try {
            nm.notify(id, notification)
        } catch (_: SecurityException) {
            pending.remove(id)
            return Answer.CANT_ASK
        }
        val result = withTimeoutOrNull(TIMEOUT_MS) { deferred.await() }
        pending.remove(id)
        nm.cancel(id)
        return when (result) {
            true -> Answer.YES
            false -> Answer.NO
            null -> Answer.NO_ANSWER
        }
    }

    private fun answerIntent(ctx: Context, id: Int, yes: Boolean): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        id * 2 + if (yes) 1 else 0,
        Intent(ctx, PromptReceiver::class.java).putExtra("id", id).putExtra("yes", yes),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun answer(id: Int, yes: Boolean) {
        pending.remove(id)?.complete(yes)
    }
}

class PromptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        intent.getStringExtra("dismissed")?.let { Prompts.forgetShown(it); return }
        if (intent.getBooleanExtra("access", false)) {
            val caller = Caller(
                packageName = intent.getStringExtra("package") ?: return,
                label = intent.getStringExtra("label").orEmpty(),
                certSha256 = intent.getStringExtra("cert").orEmpty(),
                isSelf = false,
            )
            Prompts.answerAccess(context, caller, intent.getBooleanExtra("yes", false))
        } else {
            Prompts.answer(id, intent.getBooleanExtra("yes", false))
        }
        context.getSystemService(android.app.NotificationManager::class.java).cancel(id)
    }
}
