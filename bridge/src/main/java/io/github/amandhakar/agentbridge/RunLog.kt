package io.github.amandhakar.agentbridge

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Remembers why the connector last stopped or paused, and when, so the Connector screen can say it even after
 * the phone closed the app. Kept in prefs because a process the phone kills loses everything in memory.
 */
object RunLog {
    data class Event(val what: String, val why: String, val at: Long)

    /** A stop nobody asked for. [exact] is false when [at] is only the last moment the connector was seen running. */
    data class UnexpectedStop(val why: String, val at: Long, val exact: Boolean)

    /** How a run that never reached a clean stop ended. Only [UNEXPECTED] is worth an alert. */
    enum class End { UNEXPECTED, APP_UPDATED, PHONE_RESTARTED }

    /** True once this process has started the connector, so a second start is never read as a new stop. */
    private var startedHere = false

    /** The latest stops, pauses and resumes, newest first, for the screen. Loaded from prefs on first use. */
    val events = MutableStateFlow<List<Event>>(emptyList())

    /** Why the next stop happens, set by whoever asks the service to stop (same process). */
    @Volatile var stopWhy: String? = null

    private const val PREFS = "run_log"
    private const val KEEP = 6
    /** How close to an install or a boot a process must have ended to be put down to it. */
    private const val NEAR_MS = 2 * 60_000L
    private const val SYSTEM_STOPPED = "Android stopped the connector's service"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): List<Event> {
        val list = try {
            val a = org.json.JSONArray(prefs(ctx).getString("events", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }.map { Event(it.getString("what"), it.getString("why"), it.getLong("at")) }
        } catch (_: Exception) { emptyList() }
        events.value = list
        return list
    }

    fun record(ctx: Context, what: String, why: String, at: Long = System.currentTimeMillis()) {
        val list = (listOf(Event(what, why, at)) + load(ctx)).sortedByDescending { it.at }.take(KEEP)
        val a = org.json.JSONArray()
        list.forEach { a.put(org.json.JSONObject().put("what", it.what).put("why", it.why).put("at", it.at)) }
        prefs(ctx).edit().putString("events", a.toString()).apply()
        events.value = list
        BridgeState.logMcp("$what: $why")
    }

    /**
     * Called each time the service starts. If the last run never reached a clean stop, the phone ended it:
     * Android's own record of how the process ended says why. Returns that stop when nobody asked for it, so the
     * user can be told; not after an app update or a phone restart.
     */
    fun noteStart(ctx: Context): UnexpectedStop? {
        val p = prefs(ctx)
        val startedAt = p.getLong("running_since", 0)
        var unexpected: UnexpectedStop? = null
        if (p.getBoolean("running", false) && !startedHere) {
            val exit = exitOf(ctx, startedAt)
            val at = exit?.at ?: p.getLong("alive_at", startedAt)
            val updatedAt = try {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
            } catch (_: Exception) { 0L }
            val bootedAt = System.currentTimeMillis() - SystemClock.elapsedRealtime()
            when (howItEnded(exit?.updated == true, exit?.at, startedAt, updatedAt, bootedAt)) {
                End.APP_UPDATED -> record(ctx, "Stopped", "Agent Bridge was updated", at)
                End.PHONE_RESTARTED -> record(ctx, "Stopped", "the phone restarted", at)
                End.UNEXPECTED -> {
                    val why = exit?.why
                        ?: if (Build.VERSION.SDK_INT < 30) "the phone closed Agent Bridge"
                        else "the phone closed Agent Bridge (Android didn't say why)"
                    record(ctx, "Stopped", why + exit?.detail.orEmpty(), at)
                    unexpected = UnexpectedStop(why, at, exit != null)
                }
            }
        } else if (p.contains("system_stopped_at")) {
            unexpected = UnexpectedStop(SYSTEM_STOPPED, p.getLong("system_stopped_at", 0), true)
        }
        startedHere = true
        p.edit().putBoolean("running", true).putLong("running_since", System.currentTimeMillis())
            .putLong("alive_at", System.currentTimeMillis()).remove("system_stopped_at").apply()
        return unexpected
    }

    /**
     * An update or a restart of the phone ends the process too, and neither is worth an alert. An update kills the
     * app as it is installed; without Android's record, anything installed or booted since the start explains it.
     */
    fun howItEnded(saidUpdated: Boolean, exitAt: Long?, startedAt: Long, updatedAt: Long, bootedAt: Long): End = when {
        saidUpdated -> End.APP_UPDATED
        exitAt == null && updatedAt > startedAt -> End.APP_UPDATED
        exitAt == null && bootedAt > startedAt -> End.PHONE_RESTARTED
        exitAt != null && updatedAt > startedAt && abs(updatedAt - exitAt) < NEAR_MS -> End.APP_UPDATED
        exitAt != null && bootedAt > startedAt && bootedAt - exitAt in 0..NEAR_MS -> End.PHONE_RESTARTED
        else -> End.UNEXPECTED
    }

    /** A cheap mark of the latest moment the connector was known to be running, for when Android gives no time. */
    fun alive(ctx: Context) = prefs(ctx).edit().putLong("alive_at", System.currentTimeMillis()).apply()

    /** Called when the service ends on its own terms (onDestroy). [why] is null when nobody asked: Android ended it itself. */
    fun noteCleanStop(ctx: Context, what: String, why: String?) {
        val edit = prefs(ctx).edit().putBoolean("running", false)
        if (why == null) edit.putLong("system_stopped_at", System.currentTimeMillis()) else edit.remove("system_stopped_at")
        edit.apply()
        startedHere = false
        record(ctx, what, why ?: SYSTEM_STOPPED)
    }

    /** True if the last run ended without a clean stop, i.e. the phone closed the app. */
    fun endedUncleanly(ctx: Context) = prefs(ctx).getBoolean("running", false)

    /** Android's record of how the process ended: when, why in words, and its own note on it ("" if none). */
    private class Exit(val at: Long, val updated: Boolean, val why: String, val detail: String)

    /** The latest such record since [after], or null if Android has none (or is too old to keep them). */
    private fun exitOf(ctx: Context, after: Long): Exit? {
        if (Build.VERSION.SDK_INT < 30) return null
        val info = try {
            ctx.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
                .firstOrNull { it.timestamp >= after }
        } catch (_: Exception) { null } ?: return null
        val why = when (info.reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone ran low on memory and closed Agent Bridge"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "Agent Bridge was force-stopped or cleared from recent apps"
            ApplicationExitInfo.REASON_USER_STOPPED -> "Agent Bridge was force-stopped"
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "Agent Bridge crashed"
            ApplicationExitInfo.REASON_ANR -> "Agent Bridge stopped responding and Android closed it"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android closed Agent Bridge for using too much battery or CPU"
            ApplicationExitInfo.REASON_FREEZER -> "Android froze and closed Agent Bridge in the background"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission changed, so Android restarted Agent Bridge"
            ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "Agent Bridge was updated"
            ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_OTHER ->
                "the phone's battery saver most likely closed Agent Bridge"
            else -> "the phone closed Agent Bridge"
        }
        val detail = info.description?.takeIf { it.isNotBlank() }?.let { " (Android: $it)" }.orEmpty()
        val updated = Build.VERSION.SDK_INT >= 34 && info.reason == ApplicationExitInfo.REASON_PACKAGE_UPDATED
        return Exit(info.timestamp, updated, why, detail)
    }

    fun time(at: Long): String {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).let { it.format(Date()) == it.format(Date(at)) }
        return SimpleDateFormat(if (today) "h:mm a" else "d MMM, h:mm a", Locale.getDefault()).format(Date(at))
    }
}
