package io.github.amandhakar.agenttools

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Every tool call an agent app made to this app: which agent, which tool, when, why (the agent's own words, from
 * the optional "reason" argument every tool gets), the outcome and how long it took, plus the whole of what was
 * sent and what came back ([details], up to [MAX_DETAIL_CHARS] characters each).
 * Kept on the phone only, outside Android's backup: the last [MAX_ENTRIES], at most [MAX_AGE_DAYS] days old.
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
        /** The arguments, shortened. [details] has all of them. */
        val arguments: String,
        val outcome: String,
        /** For an error or a refusal, what was said; otherwise empty. */
        val message: String,
        val durationMs: Long,
        /** Finds [details]; empty on entries written before SDK 0.15.0, which kept none. */
        val id: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("time", time).put("agentPackage", agentPackage).put("agentLabel", agentLabel)
            .put("tool", tool).put("reason", reason).put("arguments", arguments)
            .put("outcome", outcome).put("message", message).put("durationMs", durationMs).put("id", id)

        companion object {
            fun fromJson(o: JSONObject) = Entry(
                o.optLong("time"), o.optString("agentPackage"), o.optString("agentLabel"), o.optString("tool"),
                o.optString("reason"), o.optString("arguments"), o.optString("outcome"), o.optString("message"),
                o.optLong("durationMs"), o.optString("id"),
            )
        }
    }

    /** The whole of what an agent sent with a call and what the app answered. */
    data class Details(val sent: String, val reply: String)

    const val MAX_ENTRIES = 300
    const val MAX_AGE_DAYS = 30
    /** For each of what was sent and what came back, per call. A spreadsheet cell holds no more than about twice this. */
    const val MAX_DETAIL_CHARS = 16_000
    private const val DIR = "agent_tools_activity"
    /** Where the log was before SDK 0.15.0. */
    private const val OLD_FILE = "agent_tools_activity.json"
    private val lock = Any()

    fun record(context: Context, entry: Entry, details: Details? = null) = synchronized(lock) {
        val named = if (details != null && entry.id.isEmpty()) entry.copy(id = UUID.randomUUID().toString()) else entry
        store(context).add(named, details, System.currentTimeMillis() - MAX_AGE_DAYS * 24L * 60 * 60 * 1000)
    }

    /** Newest first. */
    fun all(context: Context): List<Entry> = synchronized(lock) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_DAYS * 24L * 60 * 60 * 1000
        store(context).load().filter { it.time >= cutoff }.asReversed()
    }

    /** Null when none were kept for this entry. */
    fun details(context: Context, entry: Entry): Details? = synchronized(lock) { store(context).details(entry.id) }

    /**
     * Writes the log as a CSV file and returns the share sheet for it, for an app that shows the log in a screen of
     * its own (the Agent access screen has its own Export). Reads every call's details: run it off the main thread.
     */
    fun export(context: Context, appLabel: String): android.content.Intent =
        ActivityExport.share(context, ActivityExport.write(context, appLabel))

    /** Erases the log, what was sent and received, and any exported copy still in the cache. */
    fun clear(context: Context) = synchronized(lock) {
        store(context).clear()
        ActivityExport.clear(context)
    }

    /** The arguments as short JSON, without the reason, for the log. */
    fun shortArguments(args: JSONObject, max: Int = 160): String {
        val s = withoutReason(args)
        return if (s.length <= max) s else s.take(max - 1) + "…"
    }

    internal fun withoutReason(args: JSONObject): String =
        JSONObject(args.toString()).apply { remove(AgentTools.ARG_REASON) }.toString()

    /** [s], or its start and a line that says how much was left out. */
    internal fun cap(s: String, max: Int = MAX_DETAIL_CHARS): String =
        if (s.length <= max) s else s.take(max) + "\n[cut here: ${s.length - max} more characters were not kept]"

    private fun store(context: Context): ActivityStore {
        val dir = File(context.noBackupFilesDir, DIR)
        val store = ActivityStore(dir, MAX_ENTRIES)
        store.moveFrom(File(context.filesDir, OLD_FILE))
        return store
    }
}
