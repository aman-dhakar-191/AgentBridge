package io.github.amandhakar.agenttools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolJsonTest {
    @Test
    fun schemaListsRequiredFields() {
        val s = schema {
            string("query", "Name or number", required = true)
            integer("limit", "How many", min = 1, max = 50)
        }
        assertEquals("object", s.getString("type"))
        assertEquals("query", s.getJSONArray("required").getString(0))
        assertEquals(50, s.getJSONObject("properties").getJSONObject("limit").getInt("maximum"))
    }

    @Test
    fun toolJsonCarriesHints() {
        val t = AgentTool("call_number", "Calls", readOnly = false, confirm = { "Call?" }) { ToolResult.text("ok") }
        val j = t.toJson()
        assertEquals("call_number", j.getString("name"))
        assertTrue(j.getJSONObject("annotations").getBoolean("destructiveHint"))
    }

    @Test
    fun resultShape() {
        val r = ToolResult.error("nope").toJson()
        assertTrue(r.getBoolean("isError"))
        assertEquals("nope", r.getJSONArray("content").getJSONObject(0).getString("text"))
        assertFalse(ToolResult.text("x").toJson().has("structuredContent"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun badNameRejected() {
        AgentTool("has space", "x") { ToolResult.text("") }
    }
}
