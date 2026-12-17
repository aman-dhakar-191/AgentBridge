package io.github.amandhakar.agentbridge

import android.app.NotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest

/** Keeps the local MCP server and the tunnel running while the connector is on. */
class BridgeService : Service() {
    companion object {
        /** The quiet, collapsed notification while no agent is acting. */
        const val CHANNEL = "connector"
        /** The expanded notification while an agent action runs and just after, set to pop up on screen. */
        const val ACTIONS_CHANNEL = "agent_actions"
        /** How long the notification stays expanded after the latest action before it shrinks again. */
        const val SHRINK_AFTER_MS = 3_000L
        const val PORT = 8765
        private const val NOTIFICATION_ID = 1
        /** A short notice posted fresh for each agent action, so it pops up every time. */
        private const val POP_ID = 2
        /** How long that notice stays before it goes away by itself. */
        private const val POP_MS = 4_000L
        private const val ACTION_STOP = "stop"
        private const val KEEP_ALIVE_MS = 20_000L

        fun start(ctx: Context) {
            Prefs(ctx).wantOn = true
            ctx.startForegroundService(Intent(ctx, BridgeService::class.java))
        }

        fun stop(ctx: Context) {
            Prefs(ctx).wantOn = false
            ctx.stopService(Intent(ctx, BridgeService::class.java))
        }

        /** The full connector URL to paste into Claude, or null until the tunnel has an address. */
        fun connectorUrl(ctx: Context, base: String?): String? = base?.let { "$it/mcp/${Prefs(ctx).secret}" }
    }

    private var server: HttpServer? = null
    private var tunnel: Tunnel? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).wantOn = false
            stopSelf()
            return START_NOT_STICKY
        }
        val n = notification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        startAll()
        watchActivity()
        return START_STICKY
    }

    private fun startAll() {
        if (server == null) {
            val registry = (application as BridgeApp).registry
            val handler = McpHandler(
                registry,
                BuildConfig.VERSION_NAME,
                onToolCall = {
                    ActivityLog.record(applicationContext, it)
                    LiveActivity.finished(registry, it.name, it.result, it.durationMs)
                },
                onToolStart = { LiveActivity.started(registry, it) },
            )
            val prefs = Prefs(this)
            val s = HttpServer(PORT) { req -> route(req, handler, prefs.secret) }
            try {
                s.start()
                server = s
                BridgeState.serverOn.value = true
            } catch (e: Exception) {
                BridgeState.tunnelStatus.value = "Couldn't start the local server: ${e.message}"
                return
            }
        }
        if (tunnel == null) {
            val prefs = Prefs(this)
            tunnel = Tunnel(this, PORT).also { it.start(prefs.tunnelToken, prefs.tunnelHost) }
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgentBridge:connector")
                .apply { setReferenceCounted(false); acquire() }
        }
    }

    /** "tools/call bridge__get_events" for the Console, or null for notifications and batches. */
    private fun describe(body: String): String? = try {
        val j = org.json.JSONObject(body)
        val m = j.optString("method")
        if (!j.has("id") || m.isEmpty()) null
        else if (m == "tools/call") "tools/call ${j.optJSONObject("params")?.optString("name").orEmpty()}" else m
    } catch (_: Exception) { null }

    private fun route(req: HttpServer.Request, handler: McpHandler, secret: String): HttpServer.Response {
        if (req.path == "/" || req.path == "/health") return HttpServer.Response.text(200, "Agent Bridge is on")
        val bearer = req.headers["authorization"]?.removePrefix("Bearer ")?.trim()
        val authorized = same(req.path, "/mcp/$secret") || (req.path == "/mcp" && bearer != null && same(bearer, secret))
        if (!authorized) return HttpServer.Response.text(404, "Not found")
        val sessions = (application as BridgeApp).sessions
        val sid = req.headers["mcp-session-id"]
        return when (req.method) {
            "POST" -> {
                val ctx = CallContext(sessions, sessions.forHeader(sid))
                val body = String(req.body, Charsets.UTF_8)
                val what = describe(body)
                val t0 = System.currentTimeMillis()
                // Logged before the work too, so a call that never finishes still shows in the Console.
                if (what != null && what.startsWith("tools/call")) BridgeState.logMcp("$what started")
                val out = runBlocking { handler.handle(body, ctx) }
                val ms = System.currentTimeMillis() - t0
                if (what != null && (ms > 5_000 || what.startsWith("tools/call"))) BridgeState.logMcp("$what answered in ${ms} ms")
                val headers = ctx.started?.let { mapOf("Mcp-Session-Id" to it.id) } ?: emptyMap()
                if (out == null) HttpServer.Response(202, headers = headers)
                else HttpServer.Response(200, out.toByteArray(), "application/json", headers)
            }
            "GET" -> {
                if (req.headers["accept"]?.contains("text/event-stream") != true) {
                    return HttpServer.Response(405, headers = mapOf("Allow" to "POST, DELETE"))
                }
                val session = sessions.forHeader(sid)
                if (session == null) {
                    BridgeState.logMcp("A client tried to open an event stream without a session id")
                    return HttpServer.Response.text(400, "Send the Mcp-Session-Id from initialize")
                }
                HttpServer.Response(200, contentType = "text/event-stream", stream = { send ->
                    val st = sessions.openStream(session)
                    try {
                        send(": connected\n\n")
                        while (st.open) {
                            val msg = st.next(KEEP_ALIVE_MS)
                            if (msg == null) send(": keep-alive\n\n") else send("event: message\ndata: $msg\n\n")
                        }
                    } finally {
                        sessions.closeStream(session, st)
                    }
                })
            }
            "DELETE" -> {
                sessions.close(sid)
                HttpServer.Response(200)
            }
            else -> HttpServer.Response(405, headers = mapOf("Allow" to "GET, POST, DELETE"))
        }
    }

    private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null

    /**
     * Redraws the ongoing notification as agent actions start and end. It expands while an action runs, then shrinks
     * back to the quiet one 3 seconds after the latest action ends. Android won't let it go away entirely, since the
     * bridge needs a notification to keep running.
     *
     * Android and HyperOS pop up an update to a notification that's already showing only the first time, if at all, so
     * each action that starts also posts a fresh short notice (cancelled first, so it counts as new), which goes away
     * by itself after a few seconds.
     */
    private fun watchActivity() {
        if (watching != null) return
        val nm = getSystemService(NotificationManager::class.java)
        watching = scope.launch {
            launch {
                combine(LiveActivity.latest, LiveActivity.count) { a, _ -> a }.collect { action ->
                    nm.notify(NOTIFICATION_ID, notification(action))
                }
            }
            launch {
                LiveActivity.latest.collect { action ->
                    when {
                        action == null -> nm.cancel(POP_ID)
                        action.outcome == LiveActivity.Outcome.RUNNING -> {
                            nm.cancel(POP_ID)
                            nm.notify(POP_ID, popNotice(action))
                        }
                    }
                }
            }
            LiveActivity.latest.collectLatest { action ->
                if (action != null && action.outcome != LiveActivity.Outcome.RUNNING) {
                    delay(SHRINK_AFTER_MS)
                    LiveActivity.settle(action.at)
                }
            }
        }
    }

    /** The fresh notice for one action: app and action only, never arguments or results. */
    private fun popNotice(action: LiveActivity.Action): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, ACTIONS_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${action.app}: ${action.tool}")
            .setContentText("Your AI agent is using ${action.app}.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(POP_MS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setWhen(action.at)
            .setShowWhen(true)
            .build()
    }

    private fun notification(action: LiveActivity.Action? = null): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = LiveActivity.count.value
        if (action == null) {
            // Shrunk: a silent, collapsed one-liner in the quiet channel, not promoted to a Live Update.
            val text = if (n == 0) "Waiting for your AI agent." else "$n agent ${if (n == 1) "action" else "actions"} so far."
            return NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Agent Bridge is on")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setSilent(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .addAction(0, "Turn off", stop)
                .build()
        }
        val title = "${action.app}: ${action.tool}"
        val text: String
        val chip: String
        when (action.outcome) {
            LiveActivity.Outcome.RUNNING -> {
                text = "Your AI agent is using ${action.app}."
                chip = action.app
            }
            LiveActivity.Outcome.DONE -> {
                text = "Done in ${seconds(action.ms)}."
                chip = "Done"
            }
            LiveActivity.Outcome.FAILED -> {
                text = "Didn't work. The agent got the reason."
                chip = "Failed"
            }
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            // The fresh notice pops up; this one only changes in place.
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setShowWhen(true)
            .setWhen(action.at)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            // Android 16 Live Updates: shown at the top of the shade, on the lock screen and as a status bar chip.
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(chip)
            .addAction(0, "Turn off", stop)
            .build()
    }

    private fun seconds(ms: Long): String =
        if (ms < 1000) "under a second" else String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)

    override fun onDestroy() {
        scope.cancel()
        getSystemService(NotificationManager::class.java).cancel(POP_ID)
        watching = null
        LiveActivity.reset()
        tunnel?.stop()
        tunnel = null
        server?.stop()
        server = null
        BridgeState.serverOn.value = false
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }
}
