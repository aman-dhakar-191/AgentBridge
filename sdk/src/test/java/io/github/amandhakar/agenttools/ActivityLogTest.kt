package io.github.amandhakar.agenttools

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityLogTest {
    @Test
    fun everyToolGetsAnOptionalReason() {
        val t = AgentTool("call_number", "Calls", schema { string("number", "Number", required = true) }) { ToolResult.text("ok") }
        val props = t.toJson().getJSONObject("inputSchema").getJSONObject("properties")
        assertTrue(props.has("reason"))
        assertTrue(props.has("number"))
        val required = t.toJson().getJSONObject("inputSchema").getJSONArray("required").toString()
        assertFalse("reason" in required)
    }

    @Test
    fun toolWithNoArgumentsStillGetsReason() {
        val t = AgentTool("ping_me", "Pings") { ToolResult.text("ok") }
        assertTrue(t.toJson().getJSONObject("inputSchema").getJSONObject("properties").has("reason"))
    }

    @Test
    fun shortArgumentsDropReasonAndCut() {
        val args = JSONObject().put("number", "+911234567890").put("reason", "asked to call")
        assertEquals("""{"number":"+911234567890"}""", AgentActivityLog.shortArguments(args))
        val long = JSONObject().put("text", "x".repeat(500))
        val s = AgentActivityLog.shortArguments(long, 50)
        assertEquals(50, s.length)
        assertTrue(s.endsWith("…"))
    }

    @Test
    fun entryRoundTrips() {
        val e = AgentActivityLog.Entry(1L, "p", "Agent Bridge", "call_number", "why", "{}", AgentActivityLog.DONE, "", 12)
        assertEquals(e, AgentActivityLog.Entry.fromJson(e.toJson()))
    }
}
