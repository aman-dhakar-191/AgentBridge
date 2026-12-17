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

    @Test
    fun imagesBecomeImageContent() {
        val r = ToolResult.withImages(
            org.json.JSONObject().put("count", 1),
            listOf(ToolResult.Image(byteArrayOf(1, 2, 3), "image/jpeg")),
        ).toJson()
        val content = r.getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("image", content.getJSONObject(1).getString("type"))
        assertEquals("AQID", content.getJSONObject(1).getString("data"))
        assertEquals("image/jpeg", content.getJSONObject(1).getString("mimeType"))
    }

    @Test
    fun imagesPastTheLimitAreLeftOut() {
        val big = ByteArray(ToolResult.MAX_IMAGE_BYTES / 2 + 1)
        val r = ToolResult.withImages(org.json.JSONObject(), listOf(ToolResult.Image(big), ToolResult.Image(big)))
        assertEquals(1, r.images.size)
        assertEquals(1, r.structured!!.getInt("imagesLeftOut"))
    }

    @Test
    fun filesBecomeEmbeddedResources() {
        val r = ToolResult.withFiles(
            org.json.JSONObject().put("seconds", 2),
            listOf(ToolResult.File(byteArrayOf(1, 2, 3), "video/mp4", "test://clip")),
        ).toJson()
        val res = r.getJSONArray("content").getJSONObject(1)
        assertEquals("resource", res.getString("type"))
        assertEquals("video/mp4", res.getJSONObject("resource").getString("mimeType"))
        assertEquals("test://clip", res.getJSONObject("resource").getString("uri"))
        assertEquals("AQID", res.getJSONObject("resource").getString("blob"))
    }

    @Test
    fun filesShareTheLimitWithImages() {
        val big = ByteArray(ToolResult.MAX_IMAGE_BYTES / 2 + 1)
        val r = ToolResult.withFiles(org.json.JSONObject(), listOf(ToolResult.File(big, "video/mp4", "a://b")), listOf(ToolResult.Image(big)))
        assertEquals(1, r.images.size)
        assertEquals(0, r.files.size)
        assertEquals(1, r.structured!!.getInt("filesLeftOut"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun badNameRejected() {
        AgentTool("has space", "x") { ToolResult.text("") }
    }
}
