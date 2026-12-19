package io.github.amandhakar.agentbridge

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Remembers why the connector last stopped or paused, and when, so the Connector screen can say it even after
 * the phone closed the app. Kept in prefs because a process the phone kills loses everything in memory.
 */
object RunLog {
    data class Event(val what: String, val why: String, val at: Long)

    /** The latest stops, pauses and resumes, newest first, for the screen. Loaded from prefs on first use. */
    val events = MutableStateFlow<List<Event>>(emptyList())

    /** Why the next stop happens, set by whoever asks the service to stop (same process). */
    @Volatile var stopWhy: String? = null

    private const val PREFS = "run_log"
    private const val KEEP = 6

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
     * Android's own record of how the process ended says why.
     */
    fun noteStart(ctx: Context) {
        val p = prefs(ctx)
        val startedAt = p.getLong("running_since", 0)
        if (p.getBoolean("running", false)) {
            val (why, at) = exitReason(ctx, startedAt)
            record(ctx, "Stopped", why, at ?: p.getLong("alive_at", startedAt))
        }
        p.edit().putBoolean("running", true).putLong("running_since", System.currentTimeMillis())
            .putLong("alive_at", System.currentTimeMillis()).apply()
    }

    /** A cheap mark of the latest moment the connector was known to be running, for when Android gives no time. */
    fun alive(ctx: Context) = prefs(ctx).edit().putLong("alive_at", System.currentTimeMillis()).apply()

    /** Called when the service ends on its own terms (onDestroy). */
    fun noteCleanStop(ctx: Context, what: String, why: String) {
        prefs(ctx).edit().putBoolean("running", false).apply()
        record(ctx, what, why)
    }

    /** True if the last run ended without a clean stop, i.e. the phone closed the app. */
    fun endedUncleanly(ctx: Context) = prefs(ctx).getBoolean("running", false)

    private fun exitReason(ctx: Context, after: Long): Pair<String, Long?> {
        if (Build.VERSION.SDK_INT < 30) return "the phone closed Agent Bridge" to null
        val info = try {
            ctx.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
                .firstOrNull { it.timestamp >= after }
        } catch (_: Exception) { null } ?: return "the phone closed Agent Bridge (Android didn't say why)" to null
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
        return (why + detail) to info.timestamp
    }

    fun time(at: Long): String {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).let { it.format(Date()) == it.format(Date(at)) }
        return SimpleDateFormat(if (today) "h:mm a" else "d MMM, h:mm a", Locale.getDefault()).format(Date(at))
    }
}
