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
    private val ids = AtomicInteger(0x5A6E0000)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()

    // One access question per caller at a time, however many calls arrive meanwhile.
    private val accessQuestions = ConcurrentHashMap<String, CompletableDeferred<Answer>>()

    suspend fun askAccess(ctx: Context, caller: Caller, appName: String): Answer {
        val mine = CompletableDeferred<Answer>()
        val existing = accessQuestions.putIfAbsent(caller.key, mine)
        if (existing != null) return existing.await()
        try {
            val answer = ask(
                ctx,
                title = "Let ${caller.label} use $appName?",
                text = "${caller.label} wants to use $appName's tools for an AI agent. You can remove it later in $appName.",
                yes = "Allow",
                no = "Don't allow",
            )
            if (answer == Answer.YES) Access.set(ctx, caller, true)
            if (answer == Answer.NO) Access.set(ctx, caller, false)
            mine.complete(answer)
            return answer
        } finally {
            accessQuestions.remove(caller.key)
        }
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

    private suspend fun ask(ctx: Context, title: String, text: String, yes: String, no: String): Answer {
        if (!canNotify(ctx)) return Answer.CANT_ASK
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Agent requests", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Questions before an AI agent uses this app"
                },
            )
        }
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
        Prompts.answer(id, intent.getBooleanExtra("yes", false))
        context.getSystemService(android.app.NotificationManager::class.java).cancel(id)
    }
}
