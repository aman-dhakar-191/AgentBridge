package io.github.amandhakar.agenttools

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * An app's event inbox for agents: things that happened that an agent may want to hear about later, such as a
 * missed call. Events stay in the app's own storage on the phone. An agent app reads them with the SDK's
 * events/list request, which needs the same one-time approval as tools, and only while the app's
 * [AgentToolService.eventsEnabled] is true.
 *
 * Record only when the user has turned events on in your app. Keep titles short and plain.
 */
object AgentEvents {
    private const val FILE = "agent_tools_events.json"
    private const val MAX_EVENTS = 200
    private const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000

    /** One recorded event. [id] only grows, so an agent can ask for everything after the last id it saw. */
    data class Event(val id: Long, val time: Long, val type: String, val title: String, val data: JSONObject?) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("time", java.time.Instant.ofEpochMilli(time).toString())
            put("type", type)
            put("title", title)
            if (data != null) put("data", data)
        }
    }

    private val lock = Any()

    /** Adds an event. [type] is a short machine name such as "missed_call"; [title] is one plain sentence. */
    fun record(context: Context, type: String, title: String, data: JSONObject? = null) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val list = load(context).filter { now - it.time < MAX_AGE_MS }.toMutableList()
            val id = maxOf(now, (list.lastOrNull()?.id ?: 0) + 1)
            list += Event(id, now, type.take(48), title.take(300), data)
            save(context, list.takeLast(MAX_EVENTS))
        }
        notifyAllowed(context)
    }

    /** Tells each allowed agent app that there is something new, without saying what. */
    private fun notifyAllowed(context: Context) {
        for (e in Access.all(context)) {
            if (!e.allowed || e.packageName == context.packageName) continue
            try {
                context.sendBroadcast(
                    android.content.Intent(AgentTools.ACTION_EVENTS_CHANGED)
                        .setPackage(e.packageName)
                        .putExtra(AgentTools.EXTRA_PACKAGE, context.packageName),
                )
            } catch (_: Exception) {
                // The agent app is gone or refuses; it can still read the events when it asks.
            }
        }
    }

    /** Events newer than [afterId], oldest first, at most [limit]. */
    fun list(context: Context, afterId: Long = 0, limit: Int = 50): List<Event> = synchronized(lock) {
        val now = System.currentTimeMillis()
        load(context).filter { it.id > afterId && now - it.time < MAX_AGE_MS }.take(limit.coerceIn(1, MAX_EVENTS))
    }

    /** Deletes every stored event, for example when the user turns events off. */
    fun clear(context: Context) = synchronized(lock) { file(context).delete(); Unit }

    private fun file(context: Context) = File(context.filesDir, FILE)

    private fun load(context: Context): List<Event> = try {
        val f = file(context)
        if (!f.exists()) emptyList() else {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Event(o.optLong("id"), o.optLong("time"), o.optString("type"), o.optString("title"), o.optJSONObject("data"))
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun save(context: Context, events: List<Event>) {
        val arr = JSONArray()
        events.forEach { e ->
            arr.put(JSONObject().put("id", e.id).put("time", e.time).put("type", e.type).put("title", e.title)
                .apply { if (e.data != null) put("data", e.data) })
        }
        val f = file(context)
        val tmp = File(f.parentFile, "$FILE.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(f)
    }
}
