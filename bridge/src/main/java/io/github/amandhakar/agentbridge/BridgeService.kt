package io.github.amandhakar.agentbridge

import android.app.NotificationManager
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.KeyguardManager
import android.os.BatteryManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.annotation.RequiresApi
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest

/** Keeps the local MCP server and the tunnel running while the connector is on. */
class BridgeService : Service() {
    companion object {
        /** The quiet, collapsed notification while no agent is acting. */
        const val CHANNEL = "connector"
        /** The expanded notification while an agent action runs and just after, set to pop up on screen. */
        const val ACTIONS_CHANNEL = "agent_actions_live"
        /** The channel before 0.12.3; deleted so a phone-side setting on it can't hold back the pop-up. */
        const val OLD_ACTIONS_CHANNEL = "agent_actions"
        const val LIVE_GROUP = "agent_action"
        private const val DONE_COLOR = 0xFF2E7D32.toInt()
        private const val FAILED_COLOR = 0xFFC62828.toInt()
        const val CONNECTOR_GROUP = "connector"
        /** How long the notification stays expanded after the latest action before it shrinks again. */
        const val SHRINK_AFTER_MS = 3_000L
        /** How long a quick action's running state stays up before its result replaces it. */
        private const val MIN_RUNNING_SHOWN_MS = 1_200L
        const val PORT = 8765
        private const val NOTIFICATION_ID = 1
        /** The one live notification for agent actions, shown while an agent is acting and updated in place. */
        private const val LIVE_ID = 2
        private const val ACTION_STOP = "stop"
        private const val ACTION_RETRY = "retry"
        private const val KEEP_ALIVE_MS = 20_000L

        /** Longest a single agent request may keep the phone awake. */
        private const val CALL_WAKE_MAX_MS = 10 * 60_000L

        fun start(ctx: Context) {
            Prefs(ctx).wantOn = true
            BridgeState.wantOn.value = true
            ctx.startForegroundService(Intent(ctx, BridgeService::class.java))
            BridgeTile.refresh(ctx)
        }

        fun stop(ctx: Context, why: String = "You turned it off") {
            RunLog.stopWhy = why
            Prefs(ctx).wantOn = false
            BridgeState.wantOn.value = false
            Alerts.clearAll(ctx)
            ctx.stopService(Intent(ctx, BridgeService::class.java))
            BridgeTile.refresh(ctx)
        }

        /** Starts the tunnel again, for "Try again". */
        fun retry(ctx: Context) {
            Prefs(ctx).wantOn = true
            BridgeState.wantOn.value = true
            ctx.startForegroundService(Intent(ctx, BridgeService::class.java).setAction(ACTION_RETRY))
        }

        /** The full connector URL to paste into Claude, or null until the tunnel has an address. */
        fun connectorUrl(ctx: Context, base: String?): String? = base?.let { "$it/mcp/${Prefs(ctx).secret}" }
    }

    private var server: HttpServer? = null
    private var tunnel: Tunnel? = null
    /** Held the whole time only when the user turned on "Keep phone awake"; otherwise never. */
    private var wakeLock: PowerManager.WakeLock? = null
    /** Held only while an agent request is being answered (reference counted, one per request). */
    private val callWake: PowerManager.WakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgentBridge:call")
            .apply { setReferenceCounted(true) }
    }
    private var screenOffSince: Long? = null
    private var batteryLow = false
    /** False until the battery has been looked at, so a start never clears the low-battery alert by guessing. */
    private var batteryRead = false
    /** A stop nobody asked for, kept until the connector runs again and the user can be told. */
    private var pendingStop: RunLog.UnexpectedStop? = null
    private var screenTimer: Job? = null
    private var powerReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            RunLog.stopWhy = "You tapped Stop in the notification"
            Prefs(this).wantOn = false
            BridgeState.wantOn.value = false
            Alerts.clearAll(this)
            stopSelf()
            return START_NOT_STICKY
        }
        val n = notification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        BridgeState.wantOn.value = Prefs(this).wantOn
        if (intent?.action == ACTION_RETRY) restartTunnel()
        startAll()
        watchNetwork()
        watchActivity()
        watchPower()
        return START_STICKY
    }

    private fun startAll() {
        if (server == null) {
            RunLog.noteStart(this)?.let { pendingStop = it }
            val registry = (application as BridgeApp).registry
            val handler = McpHandler(
                registry,
                BuildConfig.VERSION_NAME,
                onToolCall = {
                    ActivityLog.record(applicationContext, it)
                    BridgeState.lastFailure.value = if (it.result.optBoolean("isError")) {
                        BridgeState.Failure(LiveActivity.title(registry, it.name), it.started)
                    } else null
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
                BridgeState.problem.value = null
                pendingStop?.let { Alerts.stopped(this, it) }
                pendingStop = null
            } catch (e: Exception) {
                BridgeState.tunnelStatus.value = "Couldn't start the local server: ${e.message}"
                BridgeState.problem.value = "The server on this phone didn't start. Another app may be using its port."
                RunLog.record(this, "Couldn't start", "the local server didn't start (${e.message})")
                return
            }
        }
        if (tunnel == null) {
            tunnel = Tunnel(this, PORT)
            if (BridgeState.paused.value == null) startTunnel()
        }
        applyKeepAwake()
    }

    /** Drops the tunnel so [startAll] makes a new one. A paused connector stays paused. */
    private fun restartTunnel() {
        BridgeState.problem.value = null
        tunnel?.stop()
        tunnel = null
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Tracks whether the phone has a network, so nothing says "Live" without one. */
    private fun watchNetwork() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        BridgeState.online.value = cm.activeNetwork != null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { BridgeState.online.value = true }
            override fun onLost(network: Network) { BridgeState.online.value = false }
        }
        cm.registerDefaultNetworkCallback(callback)
        networkCallback = callback
    }

    private fun startTunnel() {
        val prefs = Prefs(this)
        tunnel?.start(prefs.tunnelToken, prefs.tunnelHost)
    }

    /**
     * The phone stays awake only while an agent request is being answered, unless the user asked for the old
     * always-awake mode. An incoming request wakes the phone by itself, since it arrives on the tunnel's open
     * connection; the lock then keeps it awake until the answer has gone out.
     */
    private fun applyKeepAwake() {
        if (Prefs(this).keepAwakeAlways) {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgentBridge:connector")
                    .apply { setReferenceCounted(false); acquire() }
            }
        } else {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
    }

    private inline fun <T> awakeWhile(block: () -> T): T {
        callWake.acquire(CALL_WAKE_MAX_MS)
        try {
            return block()
        } finally {
            try { if (callWake.isHeld) callWake.release() } catch (_: Exception) {}
        }
    }

    /**
     * Pauses the tunnel after the screen has been off for the user's chosen time, or while the battery is at or
     * below their level and not charging. Resumes on unlock (screen) or once charging or above the level + 5
     * (battery). The local server stays up; it costs nothing while no request comes in.
     */
    private fun watchPower() {
        if (powerReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        RunLog.alive(c)
                        screenOffSince = System.currentTimeMillis()
                        armScreenTimer()
                    }
                    Intent.ACTION_USER_PRESENT -> screenOn()
                    Intent.ACTION_SCREEN_ON ->
                        if (!getSystemService(KeyguardManager::class.java).isKeyguardLocked) screenOn()
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                        val pct = if (level < 0) 100 else level * 100 / scale
                        val charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                        val limit = Prefs(c).pauseBelowBatteryPct
                        batteryLow = when {
                            limit <= 0 || charging -> false
                            batteryLow -> pct <= limit + 5
                            else -> pct <= limit
                        }
                        batteryRead = true
                        evaluatePause()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, filter, RECEIVER_NOT_EXPORTED) else registerReceiver(r, filter)
        powerReceiver = r
        if (!getSystemService(PowerManager::class.java).isInteractive) {
            screenOffSince = System.currentTimeMillis()
            armScreenTimer()
        }
        scope.launch {
            BridgeState.settingsChanged.collect {
                applyKeepAwake()
                // A new battery level limit is applied on the next battery update; the sticky one comes now.
                registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { r.onReceive(this@BridgeService, it) }
                armScreenTimer()
            }
        }
    }

    private fun screenOn() {
        screenOffSince = null
        screenTimer?.cancel()
        evaluatePause()
    }

    private fun armScreenTimer() {
        screenTimer?.cancel()
        val since = screenOffSince ?: return evaluatePause()
        val min = Prefs(this).pauseAfterScreenOffMin
        if (min <= 0) return evaluatePause()
        val left = since + min * 60_000L - System.currentTimeMillis()
        // Without a wake lock this fires late if the phone sleeps through it, which is fine: pausing late only
        // costs what the phone was already spending.
        screenTimer = scope.launch {
            if (left > 0) delay(left)
            evaluatePause()
        }
    }

    private fun evaluatePause() {
        val prefs = Prefs(this)
        val min = prefs.pauseAfterScreenOffMin
        val since = screenOffSince
        val screenLong = min > 0 && since != null && System.currentTimeMillis() - since >= min * 60_000L
        val why = when {
            batteryLow -> "low battery"
            screenLong -> "screen off"
            else -> null
        }
        // Before the check below: after a restart, an alert from the last run may no longer apply.
        if (batteryRead) Alerts.lowBattery(this, why == "low battery")
        if (why == BridgeState.paused.value) return
        val was = BridgeState.paused.value
        BridgeState.paused.value = why
        if (why != null) {
            if (was == null) tunnel?.stop()
            RunLog.alive(this)
            RunLog.record(
                this, "Paused",
                if (why == "screen off") "the screen had been off for ${min} min. Resumes when you unlock."
                else "battery at ${prefs.pauseBelowBatteryPct}% or lower and not charging. Resumes when you charge.",
            )
            BridgeState.tunnelStatus.value = "Paused ($why). " +
                if (why == "screen off") "Resumes when you unlock." else "Resumes when you charge."
        } else {
            RunLog.alive(this)
            RunLog.record(this, "Resumed", if (was == "screen off") "you unlocked the phone" else "the phone is charging or the battery is back up")
            startTunnel()
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        BridgeTile.refresh(this)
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
                val out = awakeWhile { runBlocking { handler.handle(body, ctx) } }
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
     * Shows agent actions in one live notification, updated in place: each action that starts replaces what it shows
     * and asks Android to alert again, then the result shows in the same notification. 3 seconds after the latest
     * action ends, the live notification goes away, which leaves only the bridge's own quiet one-liner (Android needs
     * that one while the bridge runs, so it is never the live one).
     */
    private fun watchActivity() {
        if (watching != null) return
        val nm = getSystemService(NotificationManager::class.java)
        watching = scope.launch {
            launch {
                LiveActivity.count.collect { nm.notify(NOTIFICATION_ID, notification()) }
            }
            launch {
                BridgeState.lastFailure.collect { nm.notify(NOTIFICATION_ID, notification()) }
            }
            launch {
                // The log gives the notification its count of today's actions.
                withContext(Dispatchers.IO) { ActivityLog.load(applicationContext) }
                BridgeState.activity.collect { nm.notify(NOTIFICATION_ID, notification()) }
            }
            launch {
                // The notification and the tile follow the connection, not just the switch.
                combine(
                    BridgeState.serverOn, BridgeState.paused, BridgeState.online, BridgeState.problem,
                    BridgeState.publicBase, BridgeState.addressLive, BridgeState.addressDown,
                ) { _ -> Connection.now(this@BridgeService) }.distinctUntilChanged().collect {
                    nm.notify(NOTIFICATION_ID, notification())
                    BridgeTile.refresh(this@BridgeService)
                }
            }
            launch {
                // Most read calls end in well under a second, and a StateFlow keeps only its newest value, so the
                // "running" state of a quick call was often never seen and its result was posted without an alert:
                // nothing popped up. So alert on every action not shown yet, whatever state it arrives in, and keep
                // a running action up for a moment before its result replaces it.
                var alerted = -1
                var alertedAt = 0L
                LiveActivity.latest.collect { action ->
                    if (action == null) {
                        nm.cancel(LIVE_ID)
                        alerted = -1
                        return@collect
                    }
                    val fresh = action.serial != alerted
                    if (!fresh && action.outcome != LiveActivity.Outcome.RUNNING) {
                        val wait = MIN_RUNNING_SHOWN_MS - (System.currentTimeMillis() - alertedAt)
                        if (wait > 0) delay(wait)
                    }
                    nm.notify(LIVE_ID, live(action, alert = fresh))
                    if (fresh) logPopup(nm)
                    if (fresh) {
                        alerted = action.serial
                        alertedAt = System.currentTimeMillis()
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

    /** Opens the app; with [entry], at that call in the activity log. */
    private fun openIntent(entry: Long = 0L): PendingIntent = PendingIntent.getActivity(
        this, if (entry == 0L) 0 else 4,
        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ENTRY, entry),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun stopIntent(): PendingIntent = PendingIntent.getService(
        this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
    )

    /** The bridge's own notification: a silent, collapsed one-liner in the quiet channel, never promoted. */
    private fun notification(): Notification {
        val c = Connection.now(this)
        val today = BridgeState.activity.value.count { dayLabel(it.time) == "Today" }
        val failure = BridgeState.lastFailure.value.takeIf { c.phase == Connection.Phase.LIVE }
        val title = when (c.phase) {
            Connection.Phase.LIVE -> "Claude can reach your phone"
            Connection.Phase.PAUSED ->
                if (BridgeState.paused.value == "screen off") "Paused while the screen is off" else "Paused on low battery"
            Connection.Phase.PROBLEM, Connection.Phase.NOT_ANSWERING -> "Can't reach your phone"
            else -> "Connecting\u2026"
        }
        val text = when {
            failure != null -> "Last action failed: ${failure.tool.lowercase()}. Tap to see why."
            c.phase == Connection.Phase.LIVE -> if (today == 1) "1 action today." else "$today actions today."
            c.phase == Connection.Phase.PAUSED ->
                if (BridgeState.paused.value == "screen off") "Resumes when you unlock." else "Resumes when you charge."
            c.starting -> "Claude can't reach your apps yet."
            else -> c.detail
        }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.accent))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent(failure?.at ?: 0L))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setGroup(CONNECTOR_GROUP)
        if (c.canRetry) b.addAction(0, "Try again", retryIntent())
        return b.addAction(0, "Turn off", stopIntent()).build()
    }

    private fun retryIntent(): PendingIntent = PendingIntent.getForegroundService(
        this, 3, Intent(this, BridgeService::class.java).setAction(ACTION_RETRY), PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * The live notification for one action: app and action only, never arguments or results. It shows the tool app's
     * own icon and name, a plain line ("Searching contacts"), a moving bar while it runs, then a full green bar with a
     * tick (or a red one with a cross) for a moment before it goes. On Android 16 it is a promoted Live Update.
     */
    private fun live(action: LiveActivity.Action, alert: Boolean): Notification {
        val running = action.outcome == LiveActivity.Outcome.RUNNING
        val title: String
        val text: String
        val chip: String
        when (action.outcome) {
            LiveActivity.Outcome.RUNNING -> {
                title = LiveActivity.doing(action.tool) + "…"
                text = "Your AI agent is using ${action.app}"
                chip = action.app
            }
            LiveActivity.Outcome.DONE -> {
                title = action.tool
                text = "Done in ${seconds(action.ms)}"
                chip = "✓ Done"
            }
            LiveActivity.Outcome.FAILED -> {
                title = "Couldn't ${action.tool.replaceFirstChar { it.lowercase() }}"
                text = action.error.ifEmpty { "Your agent was told why." }
                chip = "Failed"
            }
        }
        val icon = appIcon(action.pkg)
        if (Build.VERSION.SDK_INT >= 36) return live36(action, title, text, chip, icon, alert)
        val b = NotificationCompat.Builder(this, ACTIONS_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(action.app)
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(!alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setShowWhen(true)
            .setWhen(action.at)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setGroup(LIVE_GROUP)
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(chip)
        if (running) b.setProgress(100, 0, true) else b.setProgress(100, 100, false)
        return b.build()
    }

    @RequiresApi(36)
    private fun live36(
        action: LiveActivity.Action, title: String, text: String, chip: String, icon: android.graphics.Bitmap?, alert: Boolean,
    ): Notification {
        val color = when (action.outcome) {
            LiveActivity.Outcome.RUNNING -> 0
            LiveActivity.Outcome.DONE -> DONE_COLOR
            LiveActivity.Outcome.FAILED -> FAILED_COLOR
        }
        val segment = Notification.ProgressStyle.Segment(100).apply { if (color != 0) setColor(color) }
        val style = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .addProgressSegment(segment)
        when (action.outcome) {
            LiveActivity.Outcome.RUNNING -> style.setProgressIndeterminate(true)
            LiveActivity.Outcome.DONE -> style.setProgress(100)
                .setProgressEndIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_live_done))
            LiveActivity.Outcome.FAILED -> style.setProgress(100)
                .setProgressEndIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_live_failed))
        }
        val b = Notification.Builder(this, ACTIONS_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(action.app)
            .setStyle(style)
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(!alert)
            .setShowWhen(true)
            .setWhen(action.at)
            .setCategory(Notification.CATEGORY_PROGRESS)
            // Its own group, so Android never bundles it with the bridge's own notification (a bundled one may not pop up).
            .setGroup(LIVE_GROUP)
            // Notification.EXTRA_REQUEST_PROMOTED_ONGOING and EXTRA_SHORT_CRITICAL_TEXT, by their keys, as Island Lab does.
            .addExtras(Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true)
                putCharSequence("android.shortCriticalText", chip)
            })
        if (icon != null) b.setLargeIcon(android.graphics.drawable.Icon.createWithBitmap(icon))
        return b.build()
    }

    /** The tool app's launcher icon, kept after the first use so each action costs no more than a lookup. */
    private fun appIcon(pkg: String?): android.graphics.Bitmap? {
        if (pkg == null) return null
        iconCache[pkg]?.let { return it }
        val bitmap = try {
            val size = (48 * resources.displayMetrics.density).toInt()
            packageManager.getApplicationIcon(pkg).toBitmap(size, size)
        } catch (_: Exception) {
            null
        } ?: return null
        iconCache[pkg] = bitmap
        return bitmap
    }

    private val iconCache = java.util.concurrent.ConcurrentHashMap<String, android.graphics.Bitmap>()

    /** Writes to the Console what Android was told, so a missing pop-up can be traced to a setting. */
    private fun logPopup(nm: NotificationManager) {
        val importance = nm.getNotificationChannel(ACTIONS_CHANNEL)?.importance ?: -1
        val live = if (Build.VERSION.SDK_INT >= 36) nm.canPostPromotedNotifications().toString() else "n/a"
        BridgeState.logMcp("Pop-up posted (Agent actions importance $importance, Live Updates allowed $live)")
    }

    private fun seconds(ms: Long): String =
        if (ms < 1000) "under a second" else String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)

    override fun onDestroy() {
        RunLog.noteCleanStop(this, "Stopped", RunLog.stopWhy)
        RunLog.stopWhy = null
        Alerts.lowBattery(this, false)
        powerReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        powerReceiver = null
        BridgeState.paused.value = null
        scope.cancel()
        getSystemService(NotificationManager::class.java).cancel(LIVE_ID)
        watching = null
        LiveActivity.reset()
        networkCallback?.let { try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Exception) {} }
        networkCallback = null
        tunnel?.stop()
        tunnel = null
        BridgeState.problem.value = null
        BridgeState.online.value = true
        server?.stop()
        server = null
        BridgeState.serverOn.value = false
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        BridgeTile.refresh(this)
        super.onDestroy()
    }
}
