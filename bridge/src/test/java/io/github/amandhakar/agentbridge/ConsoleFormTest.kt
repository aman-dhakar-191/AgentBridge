package io.github.amandhakar.agentbridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ConsoleFormTest {
    private val schema = JSONObject(
        """{"type":"object","required":["query"],"properties":{
            "limit":{"type":"integer","minimum":1},"query":{"type":"string"},"starred":{"type":"boolean"}}}""",
    )

    @Test fun requiredFieldsComeFirstAndOptionalOnesSaySo() {
        val f = fields(schema)
        assertEquals("query", f.first().name)
        assertEquals("Query", f.first().label)
        assertEquals("Limit (optional)", f.first { it.name == "limit" }.label)
    }

    @Test fun emptyOptionsAreLeftOut() {
        val args = arguments(fields(schema), mapOf("query" to "Ravi", "limit" to "", "starred" to ""))
        assertEquals("Ravi", args.getString("query"))
        assertFalse(args.has("limit"))
        assertFalse(args.has("starred"))
    }

    @Test fun numbersAreReadAsNumbers() {
        assertEquals(5L, arguments(fields(schema), mapOf("query" to "a", "limit" to "5")).getLong("limit"))
        assertThrows(IllegalArgumentException::class.java) { arguments(fields(schema), mapOf("query" to "a", "limit" to "five")) }
    }
}
