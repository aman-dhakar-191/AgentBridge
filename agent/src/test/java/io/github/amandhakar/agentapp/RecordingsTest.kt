package io.github.amandhakar.agentapp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecordingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 12, 31)

    private fun at(day: LocalDate, hour: Int = 10) =
        LocalDateTime.of(day.year, day.month, day.dayOfMonth, hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun record(
        recordings: Recordings,
        text: String,
        day: LocalDate = today,
        seconds: Int = 2,
        language: VoiceLanguage = VoiceLanguage.ENGLISH,
    ): Recording {
        val live = recordings.start(language, at(day))
        live.audio(FloatArray(16_000 * seconds), 16_000 * seconds)
        live.text(text)
        return live.finish()!!
    }

    @Test
    fun aRecordingKeepsItsSoundAndWords() {
        val recordings = Recordings(folder.newFolder())
        val saved = record(recordings, "Call the plumber", seconds = 3)
        assertEquals(3.0, saved.seconds, 0.001)
        assertEquals("Call the plumber", saved.text)
        assertEquals("English", saved.languageLabel)
        val wav = recordings.audioFile(saved.id)!!.readBytes()
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals(96_000, ByteBuffer.wrap(wav, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test
    fun oneBeingRecordedIsNotListedAndAnEmptyOneIsDropped() {
        val dir = folder.newFolder()
        val recordings = Recordings(dir)
        val live = recordings.start(VoiceLanguage.HINDI, at(today))
        assertEquals(emptyList<Recording>(), recordings.all())
        assertEquals(0, recordings.delete(listOf(live.id)))
        assertNull(live.finish())
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    @Test
    fun searchByDateNameOrWords() {
        val recordings = Recordings(folder.newFolder())
        val milk = record(recordings, "Buy milk and eggs")
        val old = record(recordings, "कल सुबह मीटिंग है", LocalDate.of(2026, 12, 29), language = VoiceLanguage.HINDI)
        recordings.rename(old.id, "Office plan")
        fun ids(query: String, from: LocalDate? = null, to: LocalDate? = null) =
            recordings.search(query, from, to, zone, today).map { it.id }
        assertEquals(listOf(milk.id, old.id), ids(""))
        assertEquals(listOf(milk.id), ids("MILK eggs"))
        assertEquals(listOf(old.id), ids("मीटिंग"))
        assertEquals(listOf(old.id), ids("office"))
        assertEquals(listOf(milk.id), ids("today"))
        assertEquals(listOf(old.id), ids("29 dec"))
        assertEquals(listOf(old.id), ids("tuesday"))
        assertEquals(listOf(old.id), ids("2026-12-29"))
        assertEquals(listOf(old.id), ids("", to = LocalDate.of(2026, 12, 30)))
        assertEquals(listOf(milk.id), ids("", from = today))
        assertEquals(emptyList<String>(), ids("banana"))
    }

    @Test
    fun daysAndLengthsAreNamed() {
        assertEquals("Today", Recordings.dayLabel(today, today))
        assertEquals("Yesterday", Recordings.dayLabel(today.minusDays(1), today))
        assertEquals("Tuesday, 29 December", Recordings.dayLabel(today.minusDays(2), today))
        assertEquals("1 January 2025", Recordings.dayLabel(LocalDate.of(2025, 1, 1), today))
        assertEquals("0:05", Recordings.length(5.4))
        assertEquals("1:02:03", Recordings.length(3723.0))
    }

    @Test
    fun agentsCanSearchAndReadButDeleteOnlyAfterTheQuestion() = runBlocking {
        val recordings = Recordings(folder.newFolder())
        val first = record(recordings, "a".repeat(RecordingTools.PART + 5))
        val second = record(recordings, "second note", LocalDate.of(2026, 12, 29))
        fun tool(name: String) = RecordingTools.tools(recordings).first { it.name == name }

        val found = JSONObject(tool("search_recordings").run(JSONObject().put("query", "second")).text)
        assertEquals(second.id, found.getJSONArray("recordings").getJSONObject(0).getString("id"))
        val part = JSONObject(tool("get_recording").run(JSONObject().put("id", first.id)).text)
        assertEquals(RecordingTools.PART, part.getInt("next_start"))

        val delete = tool("delete_recordings")
        assertFalse(delete.readOnly)
        // Without the question on the phone, nothing goes.
        assertTrue(delete.run(JSONObject().put("all", true)).isError)
        assertEquals(2, recordings.all().size)

        val one = JSONObject().put("ids", JSONArray().put(second.id))
        assertEquals("Delete “${second.name}” (0:02)", delete.confirm!!(one))
        assertEquals("Delete all 2 recordings", tool("delete_recordings").confirm!!(JSONObject().put("all", true)))
        assertThrows(IllegalArgumentException::class.java) { delete.confirm!!(JSONObject()) }
        assertThrows(IllegalArgumentException::class.java) {
            delete.confirm!!(JSONObject().put("ids", JSONArray().put("../x")))
        }

        val asked = tool("delete_recordings")
        asked.confirm!!(JSONObject().put("all", true))
        // Made after the question, so it wasn't part of what was approved.
        val later = record(recordings, "made while the question was up")
        assertEquals(2, JSONObject(asked.run(JSONObject().put("all", true)).text).getInt("deleted"))
        assertEquals(listOf(later.id), recordings.all().map { it.id })
    }
}
