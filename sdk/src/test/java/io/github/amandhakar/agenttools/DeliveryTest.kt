package io.github.amandhakar.agenttools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Big answers on their way from a tool app to the agent app, through a pretend binder. */
class DeliveryTest {
    /**
     * The agent app's buffer for one-way binder calls: about half a megabyte, shared by every answer on its way to it,
     * and a Java string takes two bytes a character. What doesn't fit is answered as AgentToolService answers it.
     */
    private class Buffer(private val bytes: Int = (1024 * 1024 - 8 * 1024) / 2) {
        private var used = 0

        suspend fun deliver(response: String): String {
            val size = response.length * 2
            val fits = synchronized(this) { (used + size <= bytes).also { if (it) used += size } }
            if (!fits) {
                return JsonRpc.error(1, JsonRpc.INTERNAL_ERROR,
                    "Lumora's answer was too big to send (${response.length / 1000}K characters).").toString()
            }
            try { delay(20) } finally { synchronized(this) { used -= size } }
            return response
        }
    }

    private fun photo(n: Int): String =
        JsonRpc.result(n, JSONObject().put("n", n).put("blob", "abc/def+".repeat(18_000))).toString()

    private fun partRequest(id: String, index: Int) =
        JsonRpc.request(99, AgentTools.METHOD_PART, JSONObject().put("id", id).put("index", index)).toString()

    /** Several photo_file calls at once: all their envelopes are out before the first piece is asked for. */
    private fun allArrive(calls: Int) = runBlocking {
        val app = Parts()
        val buffer = Buffer()
        val envelopes = (1..calls).map { app.wrap(1, it, photo(it), callerTakesPieces = true) }
        val joined = envelopes.map { envelope ->
            async(Dispatchers.Default) { Parts.join(envelope) { id, i -> buffer.deliver(app.answer(1, partRequest(id, i))!!).also {
                if (!JSONObject(it).has("error")) app.delivered(1, partRequest(id, i))
            } } }
        }.awaitAll()
        assertEquals((1..calls).map { photo(it) }, joined)
    }

    @Test
    fun threeBigAnswersAtOnceAllArrive() = allArrive(3)

    @Test
    fun sixBigAnswersAtOnceAllArrive() = allArrive(6)

    @Test
    fun aPieceThatDidNotFitIsAskedForAgainEvenTheLastOne() = runBlocking {
        val app = Parts()
        val refused = HashSet<Int>()
        val envelope = app.wrap(1, 1, photo(1), callerTakesPieces = true)
        val joined = Parts.join(envelope) { id, i ->
            val piece = app.answer(1, partRequest(id, i))!!
            if (refused.add(i)) {
                // As a tool app built before this fix words it.
                JsonRpc.error(99, JsonRpc.INTERNAL_ERROR, "Lumora's answer was too big to send (102K characters).").toString()
            } else {
                piece.also { app.delivered(1, partRequest(id, i)) }
            }
        }
        assertEquals(photo(1), joined)
        assertEquals(0, app.size())
    }

    @Test
    fun readsOfOneAppTakeTurnsAndALostAnswerIsReadAgain() = runBlocking {
        val turns = ReadTurns()
        var running = 0
        var most = 0
        var lost = true
        (1..5).map {
            async(Dispatchers.Default) {
                turns.run("lumora") {
                    synchronized(turns) { running++; most = maxOf(most, running) }
                    delay(10)
                    synchronized(turns) { running-- }
                    if (lost) {
                        lost = false
                        throw AgentToolException(JsonRpc.INTERNAL_ERROR, "Piece 3 of 3: That response is gone; make the call again.")
                    }
                }
            }
        }.awaitAll()
        assertEquals(1, most)
    }

    @Test(expected = AgentToolException::class)
    fun otherErrorsAreNotTriedAgain(): Unit = runBlocking {
        var runs = 0
        ReadTurns().run("lumora") {
            assertEquals(1, ++runs)
            throw AgentToolException(JsonRpc.NOT_ALLOWED, "Not allowed")
        }
    }

    @Test
    fun aRefusedSendIsTriedAgain() = runBlocking {
        var tries = 0
        assertTrue(Parts.retrySend { if (++tries < 3) throw IllegalStateException("full") })
        assertEquals(3, tries)
        assertFalse(Parts.retrySend { throw IllegalStateException("full") })
    }
}
