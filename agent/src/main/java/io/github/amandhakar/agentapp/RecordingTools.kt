package io.github.amandhakar.agentapp

import io.github.amandhakar.agenttools.AgentTool
import io.github.amandhakar.agenttools.ToolResult
import io.github.amandhakar.agenttools.schema
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/**
 * The agent tools for saved recordings: search, read, and delete. Delete is the only one that changes anything, and
 * it asks on the phone every time. None of them records, plays or edits.
 */
object RecordingTools {
    /** Transcript characters shown for each search result, and in each part of [get]. */
    const val PREVIEW = 600
    const val PART = 20_000

    fun tools(recordings: Recordings) = listOf(search(recordings), get(recordings), delete(recordings))

    private fun search(recordings: Recordings) = AgentTool(
        name = "search_recordings",
        title = "Search recordings",
        description = "Searches the recordings saved in the app, newest first, by date, file name or words in the " +
            "transcript. With nothing to search for, lists the newest. Transcripts are in the script of their " +
            "language (Hindi in Devanagari), so search in that script. Long transcripts are cut here: read them " +
            "with get_recording.",
        inputSchema = schema {
            string("query", "Words that must all be in the name or transcript")
            string("from", "First day to include, YYYY-MM-DD")
            string("to", "Last day to include, YYYY-MM-DD")
            integer("limit", "How many, 20 if left out", min = 1, max = 50)
        },
    ) { args ->
        val query = args.optString("query")
        val found = recordings.search(query, day(args, "from"), day(args, "to"))
        val shown = found.take(args.optInt("limit", 20).coerceIn(1, 50))
        ToolResult.json(JSONObject().apply {
            put("matches", found.size)
            put("recordings", JSONArray().apply {
                for (recording in shown) {
                    val whole = recording.text.length <= PREVIEW
                    put(about(recording).apply {
                        put("text", if (whole) recording.text else Recordings.snippet(recording.text, query, PREVIEW))
                        if (!whole) put("text_cut", true)
                    })
                }
            })
        })
    }

    private fun get(recordings: Recordings) = AgentTool(
        name = "get_recording",
        title = "Read a recording",
        description = "The whole transcript of one saved recording, with its date, name, language and length. A very " +
            "long one comes in parts: call again with start set to next_start.",
        inputSchema = schema {
            string("id", "The id from search_recordings", required = true)
            integer("start", "Character to start from, 0 if left out", min = 0)
        },
    ) { args ->
        val recording = recordings.get(args.getString("id")) ?: throw IllegalArgumentException(missing(args.getString("id")))
        val start = args.optInt("start", 0).coerceIn(0, recording.text.length)
        val end = minOf(start + PART, recording.text.length)
        ToolResult.json(about(recording).apply {
            put("text", recording.text.substring(start, end))
            if (end < recording.text.length) put("next_start", end)
        })
    }

    private fun delete(recordings: Recordings): AgentTool {
        // What the question on the phone named. Only that is deleted, and nothing without the question. The service
        // builds its tools afresh for every call, so this never carries over to another one.
        var approved: List<String>? = null
        val input = schema { boolean("all", "true to delete every saved recording. Use it or ids, not both.") }
        input.getJSONObject("properties").put(
            "ids",
            JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))
                .put("description", "The ids from search_recordings of the recordings to delete"),
        )
        return AgentTool(
            name = "delete_recordings",
            title = "Delete recordings",
            description = "Deletes saved recordings (sound and transcript) for good, after the user approves it on " +
                "the phone. Only when the user asked for it.",
            inputSchema = input,
            readOnly = false,
            confirm = { args ->
                val all = args.optBoolean("all")
                val chosen = chosen(recordings, all, args.optJSONArray("ids"))
                approved = chosen.map { it.id }
                question(chosen, all)
            },
        ) { _ ->
            val ids = approved
            approved = null
            if (ids == null) {
                ToolResult.error("Deleting needs your user's approval on the phone, so nothing was deleted.")
            } else {
                ToolResult.json(JSONObject().put("deleted", recordings.delete(ids)))
            }
        }
    }

    private fun chosen(recordings: Recordings, all: Boolean, ids: JSONArray?): List<Recording> {
        val wanted = if (ids == null) emptyList() else List(ids.length()) { ids.getString(it) }.distinct()
        require(all != wanted.isNotEmpty()) { "Give either ids or all=true." }
        val saved = recordings.all()
        if (all) return saved.also { require(it.isNotEmpty()) { "There are no recordings to delete." } }
        val byId = saved.associateBy { it.id }
        return wanted.map { requireNotNull(byId[it]) { missing(it) } }
    }

    /** What the phone asks. It names what goes, first, because a pop-up cuts off long text. */
    fun question(chosen: List<Recording>, all: Boolean): String {
        if (all) return "Delete all ${chosen.size} recording" + if (chosen.size == 1) "" else "s"
        if (chosen.size == 1) {
            val one = chosen.single()
            return "Delete “${one.name}” (${Recordings.length(one.seconds)})"
        }
        val named = chosen.take(3).joinToString { it.name }
        val more = chosen.size - 3
        return "Delete ${chosen.size} recordings: $named" + if (more > 0) " and $more more" else ""
    }

    private fun missing(id: String) = "No recording with id $id. Use search_recordings to get one."

    private fun day(args: JSONObject, key: String): LocalDate? {
        val given = args.optString(key).trim()
        if (given.isEmpty()) return null
        return runCatching { LocalDate.parse(given) }.getOrNull()
            ?: throw IllegalArgumentException("$key must be a date like 2026-12-31")
    }

    private fun about(recording: Recording) = JSONObject()
        .put("id", recording.id)
        .put("name", recording.name)
        .put(
            "date",
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                Instant.ofEpochMilli(recording.createdMillis / 1000 * 1000).atZone(ZoneId.systemDefault()),
            ),
        )
        .put("language", recording.languageLabel)
        .put("language_code", recording.language)
        .put("language_detected", recording.detected)
        .put("seconds", recording.seconds)
}
