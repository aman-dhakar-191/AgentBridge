package io.github.amandhakar.agenttools

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Every tool call an agent app made to this app: which agent, which tool, when, why (the agent's own words, from
 * the optional "reason" argument every tool gets), short arguments, the outcome and how long it took.
 * Kept in this app's own files on the phone only: the last [MAX_ENTRIES], at most [MAX_AGE_DAYS] days old.
 */
object AgentActivityLog {
    const val DONE = "done"
    const val DECLINED = "declined on the phone"
    const val NO_ANSWER = "no answer on the phone"
    const val NOT_ALLOWED = "not allowed"
    const val ERROR = "error"

    data class Entry(
        val time: Long,
        val agentPackage: String,
        val agentLabel: String,
        val tool: String,
        /** Why the agent says it called, in its own words; empty when it gave no reason. */
        val reason: String,
        /** The arguments, shortened. */
        val arguments: String,
        val outcome: String,
        /** For an error or a refusal, what was said; otherwise empty. */
        val message: String,
        val durationMs: Long,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("time", time).put("agentPackage", agentPackage).put("agentLabel", agentLabel)
            .put("tool", tool).put("reason", reason).put("arguments", arguments)
            .put("outcome", outcome).put("message", message).put("durationMs", durationMs)

        companion object {
            fun fromJson(o: JSONObject) = Entry(
                o.optLong("time"), o.optString("agentPackage"), o.optString("agentLabel"), o.optString("tool"),
                o.optString("reason"), o.optString("arguments"), o.optString("outcome"), o.optString("message"),
                o.optLong("durationMs"),
            )
        }
    }

    const val MAX_ENTRIES = 300
    const val MAX_AGE_DAYS = 30
    private const val FILE = "agent_tools_activity.json"
    private val lock = Any()

    fun record(context: Context, entry: Entry) = synchronized(lock) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_DAYS * 24L * 60 * 60 * 1000
        val list = load(context).filter { it.time >= cutoff } + entry
        save(context, list.takeLast(MAX_ENTRIES))
    }

    /** Newest first. */
    fun all(context: Context): List<Entry> = synchronized(lock) { load(context).asReversed() }

    fun clear(context: Context) = synchronized(lock) { file(context).delete(); Unit }

    /** The arguments as short JSON, without the reason, for the log. */
    fun shortArguments(args: JSONObject, max: Int = 160): String {
        val copy = JSONObject(args.toString())
        copy.remove(AgentTools.ARG_REASON)
        val s = copy.toString()
        return if (s.length <= max) s else s.take(max - 1) + "…"
    }

    private fun file(context: Context) = File(context.filesDir, FILE)

    private fun load(context: Context): List<Entry> = try {
        val f = file(context)
        if (!f.exists()) emptyList() else {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(Entry::fromJson) }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun save(context: Context, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val f = file(context)
        val tmp = File(f.parentFile, "$FILE.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(f)) { f.writeText(arr.toString()); tmp.delete() }
    }
}
