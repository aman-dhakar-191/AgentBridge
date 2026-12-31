package io.github.amandhakar.agenttools

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Large responses in pieces. A binder call carries well under 1 MB, so a response with a big file can't go in one.
 *
 * A client that can join pieces says so in every request: params._meta[[AgentTools.META_PARTS]] = true. When such a
 * request's response is longer than [PIECE_CHARS], the tool app keeps it here and answers with a small envelope,
 * {jsonrpc, id, [AgentTools.RESPONSE_PARTS]: {id, count, length}}. The client then asks for each piece with
 * [AgentTools.METHOD_PART] {id, index}, gets {result: {data}}, joins them and reads the joined text as the response.
 *
 * One-way binder calls to an app share a buffer of about half a megabyte, at two bytes a character, so only a couple of
 * big answers fit on their way at once. Pieces are kept small, a client fetches one at a time, asks again for one that
 * didn't fit, and a tool app tries again when the binder refuses an answer.
 *
 * Clients that don't set the flag (every agent app before SDK 0.14.0) never get pieces, and tool apps before 0.14.0
 * never send them, so old apps on either side keep working as before.
 */
internal class Parts(
    private val pieceChars: Int = PIECE_CHARS,
    private val keepMs: Long = KEEP_MS,
    private val maxKept: Int = MAX_KEPT,
    private val maxKeptChars: Int = MAX_KEPT_CHARS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Kept(val uid: Int, val text: String, val count: Int, val at: Long, val sent: BooleanArray)

    private val kept = LinkedHashMap<String, Kept>()

    /**
     * The answer to a request for a piece, or null when [raw] isn't one. Only the app that made the first request
     * ([uid]) gets its pieces. Call [delivered] once the answer has gone, so a piece that couldn't be sent can still be
     * asked for again.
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
            return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, GONE).toString()
        }
        if (index !in 0 until k.count) return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, "No piece $index").toString()
        val start = index * pieceChars
        val data = k.text.substring(start, minOf(k.text.length, start + pieceChars))
        return JsonRpc.result(id, JSONObject().put("data", data).put("index", index)).toString()
    }

    /** The answer to [raw] reached the agent app. Once every piece of a response has, it is let go. */
    @Synchronized
    fun delivered(uid: Int, raw: String) {
        val req = try { JSONObject(raw) } catch (_: JSONException) { return }
        if (req.optString("method") != AgentTools.METHOD_PART) return
        val params = req.optJSONObject("params") ?: return
        val key = params.optString("id")
        val k = kept[key]?.takeIf { it.uid == uid } ?: return
        val index = params.optInt("index", -1)
        if (index !in 0 until k.count) return
        k.sent[index] = true
        if (k.sent.all { it }) kept.remove(key)
    }

    /**
     * [response] as it should go over the binder: unchanged when it's short or the caller can't take pieces,
     * otherwise kept here and replaced by the envelope that tells the caller how to fetch it.
     */
    @Synchronized
    fun wrap(uid: Int, requestId: Any?, response: String, callerTakesPieces: Boolean): String {
        if (!callerTakesPieces || response.length <= pieceChars) return response
        expire()
        while (kept.isNotEmpty() && (kept.size >= maxKept || kept.values.sumOf { it.text.length } + response.length > maxKeptChars)) {
            kept.remove(kept.keys.first())
        }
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
        /** Characters per piece: about 100 KB as UTF-16 on the binder, so several fit in the shared buffer. */
        const val PIECE_CHARS = 50_000
        /** How long a response waits for its pieces to be fetched. */
        const val KEEP_MS = 2 * 60_000L
        /** Responses kept at once, and their characters in all; the oldest goes first. */
        const val MAX_KEPT = 16
        const val MAX_KEPT_CHARS = 32_000_000
        /** How often an answer is tried before giving up, a little longer apart each time. */
        const val TRIES = 4
        private const val RETRY_MS = 150L

        /** What a tool app says when the binder had no room for its answer. */
        const val DIDNT_FIT = "couldn't be sent: too much was on its way to the agent app at once. Make the call again."
        private const val GONE = "That response is gone; make the call again."

        /** One piece on its way at a time, whoever asks and from whichever app. */
        private val pieceTurn = Mutex()

        /** True when [message] says an answer was dropped for lack of room (also as apps before 0.18.1 word it). */
        fun didNotFit(message: String?): Boolean =
            message != null && (message.contains(DIDNT_FIT) || message.contains("answer was too big to send"))

        /** True when [message] says an answer was lost on the way, so a tool that only reads can simply run again. */
        fun wasLost(message: String?): Boolean = didNotFit(message) || message?.contains(GONE) == true

        /**
         * Runs [send] until it gets through, waiting a little longer after each failure: the binder refuses a call
         * while its buffer is full, and it empties in moments. False when it never did.
         */
        suspend fun retrySend(send: () -> Unit): Boolean {
            repeat(TRIES) { attempt ->
                try {
                    send()
                    return true
                } catch (_: Exception) {
                    if (attempt < TRIES - 1) delay(RETRY_MS * (attempt + 1))
                }
            }
            return false
        }

        /** True when [raw] is a request from a client that can join pieces. */
        fun callerTakesPieces(raw: String): Boolean = try {
            JSONObject(raw).optJSONObject("params")?.optJSONObject("_meta")?.optBoolean(AgentTools.META_PARTS, false) == true
        } catch (_: JSONException) {
            false
        }

        /** True when [raw] asks for one piece. Parsed, because Android writes the method's "/" as "\/". */
        fun isPieceRequest(raw: String): Boolean = try {
            JSONObject(raw).optString("method") == AgentTools.METHOD_PART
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
         * Pieces are fetched one at a time across all calls, and one that didn't fit is asked for again.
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
                var tries = 1
                while (true) {
                    val piece = JSONObject(pieceTurn.withLock { fetch(id, i) })
                    val error = piece.optJSONObject("error")
                    if (error == null) {
                        sb.append(piece.getJSONObject("result").getString("data"))
                        break
                    }
                    val message = error.optString("message")
                    if (!didNotFit(message) || tries >= TRIES) {
                        throw AgentToolException(error.optInt("code"), "Piece ${i + 1} of $count: $message")
                    }
                    delay(RETRY_MS * tries++)
                }
            }
            if (sb.length != length) {
                throw AgentToolException(JsonRpc.INTERNAL_ERROR, "The answer came in $count pieces but ${sb.length} of $length characters arrived.")
            }
            return sb.toString()
        }
    }
}

/**
 * For tools that only read: one at a time for each app, so their answers don't pile up in the binder's buffer, and once
 * more when an answer was lost on the way all the same.
 */
internal class ReadTurns {
    private val turns = ConcurrentHashMap<Any, Mutex>()

    suspend fun <T> run(app: Any, read: suspend () -> T): T = turns.getOrPut(app) { Mutex() }.withLock {
        try {
            read()
        } catch (e: AgentToolException) {
            if (!Parts.wasLost(e.message)) throw e
            read()
        }
    }
}
