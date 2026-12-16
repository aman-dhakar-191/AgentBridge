package io.github.amandhakar.agenttools

import android.content.Context
import org.json.JSONObject

/** Which agent apps the user has allowed (or refused) to use this app's tools. Kept in the app's own storage. */
internal object Access {
    enum class State { ALLOWED, DENIED, UNKNOWN }

    data class Entry(val key: String, val packageName: String, val label: String, val allowed: Boolean, val at: Long)

    private const val FILE = "agent_tools_access"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun state(ctx: Context, caller: Caller): State {
        val raw = prefs(ctx).getString(caller.key, null) ?: return State.UNKNOWN
        return if (JSONObject(raw).optBoolean("allowed")) State.ALLOWED else State.DENIED
    }

    fun set(ctx: Context, caller: Caller, allowed: Boolean) {
        val value = JSONObject()
            .put("package", caller.packageName)
            .put("label", caller.label)
            .put("allowed", allowed)
            .put("at", System.currentTimeMillis())
        prefs(ctx).edit().putString(caller.key, value.toString()).apply()
    }

    fun all(ctx: Context): List<Entry> = prefs(ctx).all.mapNotNull { (key, v) ->
        val o = try { JSONObject(v as? String ?: return@mapNotNull null) } catch (_: Exception) { return@mapNotNull null }
        Entry(key, o.optString("package"), o.optString("label"), o.optBoolean("allowed"), o.optLong("at"))
    }.sortedBy { it.label.lowercase() }

    fun remove(ctx: Context, key: String) {
        prefs(ctx).edit().remove(key).apply()
    }
}
