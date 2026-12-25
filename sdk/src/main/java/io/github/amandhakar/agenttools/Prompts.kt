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
    enum class Answer { YES, NO, NO_ANSWER, DISMISSED, CANT_ASK }

    private const val CHANNEL = "agent_tools_prompts"
    private const val MISSED_CHANNEL = "agent_tools_missed"
    private const val TIMEOUT_MS = 120_000L
    private const val ACCESS_ID_BASE = 0x5A6F0000
    private val ids = AtomicInteger(0x5A6E0000)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Answer>>()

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

    /**
     * What a confirm question says. The agent's reason leads, with what will happen on the line under it; with no
     * reason, what will happen is the title. [full] is shown when the question is opened out.
     */
    data class Wording(val title: String, val line: String, val full: String)

    fun wording(what: String, reason: String): Wording {
        if (reason.isBlank()) return Wording(what, "No reason given.", "$what\n\nNo reason given.")
        // A long title is cut off, so then the whole reason is repeated below.
        return Wording(reason, what, if (reason.length > 40) "$what\n\nWhy: $reason" else what)
    }

    private val VERBS = setOf(
        "add", "block", "call", "clear", "create", "delete", "download", "edit", "install", "mark", "move", "open",
        "pause", "play", "remove", "save", "send", "set", "share", "start", "stop", "uninstall", "update",
    )

    /** The button that says yes: the action's own verb when the tool's title starts with one, such as "Send". */
    fun yesLabel(title: String): String {
        val first = title.trim().split(' ', '_').first().lowercase()
        return if (first in VERBS) first.replaceFirstChar { it.uppercase() } else "Do it"
    }

    suspend fun confirm(
        ctx: Context, caller: Caller, appName: String, what: String, reason: String, yes: String,
    ): Answer = ask(ctx, wording(what, reason), "asked by ${caller.label}", yes = yes, no = "Cancel", what = what)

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

    private suspend fun ask(ctx: Context, words: Wording, by: String, yes: String, no: String, what: String): Answer {
        if (!canNotify(ctx)) return Answer.CANT_ASK
        val nm = ensureChannel(ctx)
        val id = ids.incrementAndGet()
        val deferred = CompletableDeferred<Answer>()
        pending[id] = deferred
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.agent_tools_ic)
            .setContentTitle(words.title)
            .setContentText(words.line)
            .setSubText(by)
            .setStyle(NotificationCompat.BigTextStyle().bigText(words.full))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            // Counts down, so it is clear the question doesn't wait for ever.
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(System.currentTimeMillis() + TIMEOUT_MS)
            .setShowWhen(true)
            // A little past our own timeout, so Android removing it is never mistaken for a swipe.
            .setTimeoutAfter(TIMEOUT_MS + 5_000)
            .addAction(0, no, answerIntent(ctx, id, false))
            .addAction(0, yes, answerIntent(ctx, id, true))
            .setDeleteIntent(swipeIntent(ctx, id))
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
        if (result == null) tellMissed(ctx, id, what)
        return result ?: Answer.NO_ANSWER
    }

    /** A quiet note after a question nobody answered, so it doesn't just vanish. */
    private fun tellMissed(ctx: Context, id: Int, what: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(MISSED_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(MISSED_CHANNEL, "Missed agent requests", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Says when a question from an AI agent timed out"
                },
            )
        }
        val text = "You didn't answer within 2 minutes, so nothing was done."
        val note = NotificationCompat.Builder(ctx, MISSED_CHANNEL)
            .setSmallIcon(R.drawable.agent_tools_ic)
            .setContentTitle("Not done: $what")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$what\n\n$text"))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()
        try { nm.notify(id, note) } catch (_: SecurityException) {}
    }

    private fun answerIntent(ctx: Context, id: Int, yes: Boolean): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        id * 2 + if (yes) 1 else 0,
        Intent(ctx, PromptReceiver::class.java).putExtra("id", id).putExtra("yes", yes),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Swiped away: not a "Cancel", just no answer. */
    private fun swipeIntent(ctx: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        id,
        Intent(ctx, PromptReceiver::class.java).setAction("agent_tools.SWIPED.$id").putExtra("id", id).putExtra("swiped", true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun answer(id: Int, yes: Boolean) {
        pending.remove(id)?.complete(if (yes) Answer.YES else Answer.NO)
    }

    fun swiped(id: Int) {
        pending.remove(id)?.complete(Answer.DISMISSED)
    }
}

class PromptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        intent.getStringExtra("dismissed")?.let { Prompts.forgetShown(it); return }
        if (intent.getBooleanExtra("swiped", false)) { Prompts.swiped(id); return }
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
