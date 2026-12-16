package io.github.amandhakar.agentbridge

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpSessionsTest {
    private val log = ArrayList<String>()
    private val sessions = McpSessions { log += it }

    private val backend = object : ToolBackend {
        override suspend fun listTools() = JSONArray()
        override suspend fun callTool(name: String, arguments: JSONObject) = JSONObject()
        override suspend fun listResources() = JSONArray().put(JSONObject().put("uri", "events://contacts").put("name", "Contacts events"))
        override suspend fun readResource(uri: String) =
            if (uri == "events://contacts") JSONObject().put("uri", uri).put("mimeType", "application/json").put("text", "{}") else null
    }
    private val h = McpHandler(backend, "test")

    private fun call(body: String, ctx: CallContext) = runBlocking { JSONObject(h.handle(body, ctx)!!) }

    @Test
    fun initializeStartsSessionAndOffersSubscriptions() {
        val ctx = CallContext(sessions)
        val r = call("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","clientInfo":{"name":"claude-ai","version":"1"}}}""", ctx)
        assertNotNull(ctx.started)
        val res = r.getJSONObject("result").getJSONObject("capabilities").getJSONObject("resources")
        assertTrue(res.getBoolean("subscribe"))
        assertTrue(res.getBoolean("listChanged"))
    }

    @Test
    fun subscribedSessionGetsUpdateOnItsStream() {
        val ctx = CallContext(sessions)
        call("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""", ctx)
        val s = ctx.started!!
        val r = call("""{"jsonrpc":"2.0","id":2,"method":"resources/subscribe","params":{"uri":"events://contacts"}}""", CallContext(sessions, sessions.forHeader(s.id)))
        assertTrue(r.has("result"))
        val st = sessions.openStream(s)
        sessions.resourceUpdated("events://contacts")
        val msg = JSONObject(st.next(100)!!)
        assertEquals("notifications/resources/updated", msg.getString("method"))
        assertEquals("events://contacts", msg.getJSONObject("params").getString("uri"))
        assertTrue(log.any { "subscribed to events://contacts" in it })
        assertTrue(log.any { "sent resources/updated" in it })
    }

    @Test
    fun updateWaitsForStreamWhenNoneIsOpen() {
        val s = sessions.create("test")
        sessions.subscribe(s, "events://contacts")
        sessions.resourceUpdated("events://contacts")
        assertTrue(log.any { "held" in it })
        val st = sessions.openStream(s)
        assertNotNull(st.next(10))
    }

    @Test
    fun unsubscribedSessionHearsNothing() {
        val s = sessions.create("test")
        val st = sessions.openStream(s)
        sessions.resourceUpdated("events://contacts")
        assertNull(st.next(10))
        assertTrue(log.any { "no client is subscribed" in it })
    }

    @Test
    fun subscribeWithoutSessionIsRefusedAndLogged() {
        val r = call("""{"jsonrpc":"2.0","id":2,"method":"resources/subscribe","params":{"uri":"events://contacts"}}""", CallContext(sessions, null))
        assertTrue(r.has("error"))
    }

    @Test
    fun unknownSessionIdIsTakenOn() {
        assertNotNull(sessions.forHeader("abc123"))
        assertNull(sessions.forHeader(null))
    }

    @Test
    fun readsAndListsResources() {
        val ctx = CallContext(sessions)
        val list = call("""{"jsonrpc":"2.0","id":3,"method":"resources/list"}""", ctx)
        assertEquals("events://contacts", list.getJSONObject("result").getJSONArray("resources").getJSONObject(0).getString("uri"))
        val read = call("""{"jsonrpc":"2.0","id":4,"method":"resources/read","params":{"uri":"events://contacts"}}""", ctx)
        assertEquals(1, read.getJSONObject("result").getJSONArray("contents").length())
        val missing = call("""{"jsonrpc":"2.0","id":5,"method":"resources/read","params":{"uri":"events://nope"}}""", ctx)
        assertEquals(McpHandler.RESOURCE_NOT_FOUND, missing.getJSONObject("error").getInt("code"))
    }
}
