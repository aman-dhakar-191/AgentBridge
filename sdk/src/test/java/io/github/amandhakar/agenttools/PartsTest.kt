package io.github.amandhakar.agenttools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartsTest {
    private fun response(chars: Int): String =
        JsonRpc.result(7, JSONObject().put("blob", "ab/c\"d".repeat(chars / 6 + 1))).toString()

    private fun partRequest(id: String, index: Int) =
        JsonRpc.request(99, AgentTools.METHOD_PART, JSONObject().put("id", id).put("index", index)).toString()

    /** What the tool app does with a request for a piece: answer it, and note that the answer went. */
    private fun Parts.send(uid: Int, raw: String): String = answer(uid, raw)!!.also { delivered(uid, raw) }

    @Test
    fun shortOrUnflaggedResponsesGoAsTheyAre() {
        val parts = Parts(pieceChars = 100)
        val short = response(10)
        assertEquals(short, parts.wrap(1, 7, short, callerTakesPieces = true))
        val long = response(1_000)
        assertEquals(long, parts.wrap(1, 7, long, callerTakesPieces = false))
        assertEquals(0, parts.size())
    }

    @Test
    fun longResponseComesBackWholeFromItsPieces() = runBlocking {
        val parts = Parts(pieceChars = 100)
        val long = response(1_234)
        val envelope = parts.wrap(1, 7, long, callerTakesPieces = true)
        assertTrue(envelope.length < 200)
        assertEquals(7, JSONObject(envelope).getInt("id"))
        val joined = Parts.join(envelope) { id, i -> parts.send(1, partRequest(id, i)) }
        assertEquals(long, joined)
        // Fully read, so it's gone.
        assertEquals(0, parts.size())
    }

    @Test
    fun envelopeWithAndroidsEscapedSlashesIsStillJoined() = runBlocking {
        // Android's org.json writes "/" as "\/" (the JVM's doesn't), which hid the envelope's key from 0.14.0-0.14.2.
        val parts = Parts(pieceChars = 100)
        val long = response(700)
        val envelope = parts.wrap(1, 7, long, callerTakesPieces = true).replace("/", "\\/")
        assertTrue(envelope.contains("agenttools\\/parts"))
        assertEquals(long, Parts.join(envelope) { id, i -> parts.send(1, partRequest(id, i)) })
    }

    @Test
    fun missingPiecesAreAnErrorNotAShortAnswer() = runBlocking {
        val parts = Parts(pieceChars = 100)
        val envelope = parts.wrap(1, 7, response(700), callerTakesPieces = true)
        val cut = try {
            Parts.join(envelope) { _, i -> JsonRpc.result(99, JSONObject().put("data", "x").put("index", i)).toString() }
            false
        } catch (_: AgentToolException) {
            true
        }
        assertTrue(cut)
    }

    @Test
    fun onlyTheCallerGetsThePieces() {
        val parts = Parts(pieceChars = 100)
        val id = JSONObject(parts.wrap(1, 7, response(500), true)).getJSONObject(AgentTools.RESPONSE_PARTS).getString("id")
        val other = JSONObject(parts.answer(2, partRequest(id, 0))!!)
        assertTrue(other.has("error"))
        assertFalse(JSONObject(parts.answer(1, partRequest(id, 0))!!).has("error"))
    }

    @Test
    fun keptResponsesExpireAndAreCapped() {
        var clock = 0L
        val parts = Parts(pieceChars = 100, keepMs = 1_000, maxKept = 2, now = { clock })
        repeat(3) { parts.wrap(1, it, response(500), true) }
        assertEquals(2, parts.size())
        clock = 5_000
        parts.wrap(1, 9, response(500), true)
        assertEquals(1, parts.size())
    }

    @Test
    fun otherRequestsAreNotPieceRequests() {
        assertEquals(null, Parts().answer(1, JsonRpc.request(1, "tools/list").toString()))
    }

    @Test
    fun flagMarksTheRequestWithoutChangingTheParams() {
        val params = JSONObject().put("name", "x")
        val flagged = Parts.flag(params)
        assertFalse(params.has("_meta"))
        val raw = JsonRpc.request(1, "tools/call", flagged).toString()
        assertTrue(Parts.callerTakesPieces(raw))
        assertFalse(Parts.callerTakesPieces(JsonRpc.request(1, "tools/call", params).toString()))
    }

    @Test
    fun filesUseTheLargerLimitOnlyWhenAsked() {
        val big = ToolResult.File(ByteArray(2_000_000), "video/mp4", "x://1")
        assertEquals(1, ToolResult.withFiles(JSONObject(), listOf(big)).structured!!.getInt("filesLeftOut"))
        val r = ToolResult.withFiles(JSONObject(), listOf(big), maxBytes = ToolResult.MAX_LARGE_RESULT_BYTES)
        assertEquals(1, r.files.size)
        assertEquals(ToolResult.MAX_SINGLE_CALL_BYTES, AgentTools.resultLimitBytes())
        AgentTools.largeResults.set(true)
        try {
            assertEquals(1, ToolResult.withFiles(JSONObject(), listOf(big)).files.size)
        } finally {
            AgentTools.largeResults.remove()
        }
    }
}
