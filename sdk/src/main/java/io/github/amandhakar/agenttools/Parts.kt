package io.github.amandhakar.agenttools

import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/**
 * Large responses in pieces. A binder call carries well under 1 MB, so a response with a big file can't go in one.
 *
 * A client that can join pieces says so in every request: params._meta[[AgentTools.META_PARTS]] = true. When such a
 * request's response is longer than [PIECE_CHARS], the tool app keeps it here and answers with a small envelope,
 * {jsonrpc, id, [AgentTools.RESPONSE_PARTS]: {id, count, length}}. The client then asks for each piece with
 * [AgentTools.METHOD_PART] {id, index}, gets {result: {data}}, joins them and reads the joined text as the response.
 *
 * Clients that don't set the flag (every agent app before SDK 0.14.0) never get pieces, and tool apps before 0.14.0
 * never send them, so old apps on either side keep working as before.
 */
internal class Parts(
    private val pieceChars: Int = PIECE_CHARS,
    private val keepMs: Long = KEEP_MS,
    private val maxKept: Int = MAX_KEPT,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Kept(val uid: Int, val text: String, val count: Int, val at: Long, val sent: BooleanArray)

    private val kept = LinkedHashMap<String, Kept>()

    /**
     * The answer to a request for a piece, or null when [raw] isn't one. Only the app that made the first request
     * ([uid]) gets its pieces.
     */
    @Synchronized
    fun answer(uid: Int, raw: String): String? {
        val req = try { JSONObject(raw) } catch (_: JSONException) { return null }
        if (req.optString("method") != AgentTools.METHOD_PART) return null
        val id = req.opt("id")
        val params = req.optJSONObject("params") ?: JSONObject()
        val key = params.optString("id")
        val index = params.optInt("index", -1)
        expire()
        val k = kept[key]
        if (k == null || k.uid != uid) {
            return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, "That response is gone; make the call again.").toString()
        }
        if (index !in 0 until k.count) return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, "No piece $index").toString()
        val start = index * pieceChars
        val data = k.text.substring(start, minOf(k.text.length, start + pieceChars))
        k.sent[index] = true
        if (k.sent.all { it }) kept.remove(key)
        return JsonRpc.result(id, JSONObject().put("data", data).put("index", index)).toString()
    }

    /**
     * [response] as it should go over the binder: unchanged when it's short or the caller can't take pieces,
     * otherwise kept here and replaced by the envelope that tells the caller how to fetch it.
     */
    @Synchronized
    fun wrap(uid: Int, requestId: Any?, response: String, callerTakesPieces: Boolean): String {
        if (!callerTakesPieces || response.length <= pieceChars) return response
        expire()
        while (kept.size >= maxKept) kept.remove(kept.keys.first())
        val key = UUID.randomUUID().toString()
        val count = (response.length + pieceChars - 1) / pieceChars
        kept[key] = Kept(uid, response, count, now(), BooleanArray(count))
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", requestId ?: JSONObject.NULL)
            .put(AgentTools.RESPONSE_PARTS, JSONObject().put("id", key).put("count", count).put("length", response.length))
            .toString()
    }

    private fun expire() {
        val cutoff = now() - keepMs
        kept.entries.removeAll { it.value.at < cutoff }
    }

    @Synchronized
    fun size(): Int = kept.size

    companion object {
        /** Characters per piece: about 200 KB as UTF-16 on the binder, well inside a oneway call's share. */
        const val PIECE_CHARS = 100_000
        /** How long a response waits for its pieces to be fetched. */
        const val KEEP_MS = 2 * 60_000L
        /** Responses kept at once; the oldest goes first. */
        const val MAX_KEPT = 3

        /** True when [raw] is a request from a client that can join pieces. */
        fun callerTakesPieces(raw: String): Boolean = try {
            JSONObject(raw).optJSONObject("params")?.optJSONObject("_meta")?.optBoolean(AgentTools.META_PARTS, false) == true
        } catch (_: JSONException) {
            false
        }

        /** The request's id, or null. */
        fun requestId(raw: String): Any? = try { JSONObject(raw).opt("id") } catch (_: JSONException) { null }

        /** [params] with the flag that says this client joins pieces. Doesn't change [params]. */
        fun flag(params: JSONObject): JSONObject {
            val out = JSONObject(params.toString())
            val meta = out.optJSONObject("_meta") ?: JSONObject().also { out.put("_meta", it) }
            meta.put(AgentTools.META_PARTS, true)
            return out
        }

        /**
         * Joins a response sent in pieces. [fetch] asks the tool app for one piece and returns its raw response.
         * Returns [first] itself when it isn't an envelope.
         */
        suspend fun join(first: String, fetch: suspend (id: String, index: Int) -> String): String {
            // Android's JSON writes "/" as "\/", so look for the key's first word, not the whole key, then parse.
            if (first.length > 4_096 || !first.contains("agenttools")) return first
            val env = try { JSONObject(first) } catch (_: JSONException) { return first }
            val parts = env.optJSONObject(AgentTools.RESPONSE_PARTS) ?: return first
            val id = parts.getString("id")
            val count = parts.getInt("count")
            val length = parts.optInt("length", count * PIECE_CHARS)
            val sb = StringBuilder(length)
            for (i in 0 until count) {
                val piece = JSONObject(fetch(id, i))
                piece.optJSONObject("error")?.let {
                    throw AgentToolException(it.optInt("code"), "Piece ${i + 1} of $count: ${it.optString("message")}")
                }
                sb.append(piece.getJSONObject("result").getString("data"))
            }
            if (sb.length != length) {
                throw AgentToolException(JsonRpc.INTERNAL_ERROR, "The answer came in $count pieces but ${sb.length} of $length characters arrived.")
            }
            return sb.toString()
        }
    }
}
