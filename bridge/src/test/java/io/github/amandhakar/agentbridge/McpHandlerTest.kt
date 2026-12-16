package io.github.amandhakar.agentbridge

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpHandlerTest {
    private val fake = object : ToolBackend {
        override suspend fun listTools() = JSONArray().put(JSONObject().put("name", "contacts__search_contacts"))
        override suspend fun callTool(name: String, arguments: JSONObject) = JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "hi ${arguments.optString("q")}")))
            .put("isError", false)
    }
    private val h = McpHandler(fake, "test")

    private suspend fun call(body: String) = JSONObject(h.handle(body)!!)

    @Test
    fun initializeEchoesKnownVersion() = runTest {
        val r = call("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""")
        assertEquals("2025-03-26", r.getJSONObject("result").getString("protocolVersion"))
    }

    @Test
    fun initializeFallsBackToLatest() = runTest {
        val r = call("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""")
        assertEquals(McpHandler.SUPPORTED_VERSIONS.first(), r.getJSONObject("result").getString("protocolVersion"))
    }

    @Test
    fun notificationGetsNoBody() = runTest {
        assertNull(h.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test
    fun listAndCall() = runTest {
        val list = call("""{"jsonrpc":"2.0","id":"a","method":"tools/list"}""")
        assertEquals("contacts__search_contacts", list.getJSONObject("result").getJSONArray("tools").getJSONObject(0).getString("name"))
        val r = call("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"contacts__search_contacts","arguments":{"q":"Ravi"}}}""")
        assertEquals("hi Ravi", r.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"))
    }

    @Test
    fun badJsonIsParseError() = runTest {
        assertEquals(-32700, call("not json").getJSONObject("error").getInt("code"))
    }

    @Test
    fun batch() = runTest {
        val out = JSONArray(h.handle("""[{"jsonrpc":"2.0","id":1,"method":"ping"},{"jsonrpc":"2.0","method":"notifications/x"}]""")!!)
        assertEquals(1, out.length())
        assertTrue(out.getJSONObject(0).has("result"))
    }

    @Test
    fun skeleton() {
        val s = JSONObject("""{"type":"object","properties":{"query":{"type":"string"},"limit":{"type":"integer","minimum":1}}}""")
        val o = JSONObject(argsSkeleton(s))
        assertEquals("", o.getString("query"))
        assertEquals(1, o.getInt("limit"))
    }
}
