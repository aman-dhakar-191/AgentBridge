package io.github.amandhakar.agenttools

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The activity log's files in [dir]: one small list of the calls, rewritten on each call, and one file per call
 * with what was sent and received, so the big part is written once and read only when someone looks.
 */
internal class ActivityStore(private val dir: File, private val maxEntries: Int) {
    private val index = File(dir, "calls.json")
    private val detailsDir = File(dir, "details")

    /** Oldest first. */
    fun load(): List<AgentActivityLog.Entry> = try {
        if (!index.exists()) emptyList() else {
            val arr = JSONArray(index.readText())
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(AgentActivityLog.Entry::fromJson) }
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** Adds [entry], dropping entries older than [cutoff] and the oldest past [maxEntries], with their details. */
    fun add(entry: AgentActivityLog.Entry, details: AgentActivityLog.Details?, cutoff: Long) {
        val old = load()
        val kept = (old.filter { it.time >= cutoff } + entry).takeLast(maxEntries)
        if (details != null && entry.id.isNotEmpty()) {
            detailsDir.mkdirs()
            write(file(entry.id), JSONObject().put("sent", details.sent).put("reply", details.reply).toString())
        }
        dir.mkdirs()
        val arr = JSONArray()
        kept.forEach { arr.put(it.toJson()) }
        write(index, arr.toString())
        val ids = kept.mapTo(HashSet()) { it.id }
        old.filter { it.id.isNotEmpty() && it.id !in ids }.forEach { file(it.id).delete() }
    }

    fun details(id: String): AgentActivityLog.Details? = try {
        val f = file(id)
        if (id.isEmpty() || !f.exists()) null else {
            val o = JSONObject(f.readText())
            AgentActivityLog.Details(o.optString("sent"), o.optString("reply"))
        }
    } catch (_: Exception) {
        null
    }

    fun clear() {
        dir.deleteRecursively()
    }

    /** Takes over the single file that older SDKs kept the log in. */
    fun moveFrom(old: File) {
        if (!old.exists()) return
        if (!index.exists()) {
            dir.mkdirs()
            write(index, old.readText())
        }
        old.delete()
    }

    private fun file(id: String) = File(detailsDir, "$id.json")

    private fun write(f: File, text: String) {
        val tmp = File(f.parentFile, "${f.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }
}
