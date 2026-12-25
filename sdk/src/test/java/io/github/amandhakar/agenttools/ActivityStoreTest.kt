package io.github.amandhakar.agenttools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ActivityStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun entry(id: String, time: Long, tool: String = "find", reason: String = "why") =
        AgentActivityLog.Entry(time, "p", "Agent Bridge", tool, reason, "{}", AgentActivityLog.DONE, "", 5, id)

    @Test
    fun keepsDetailsAndDropsThemWithTheirEntry() {
        val dir = folder.newFolder()
        val store = ActivityStore(dir, maxEntries = 2)
        store.add(entry("a", 1), AgentActivityLog.Details("sent a", "reply a"), cutoff = 0)
        store.add(entry("b", 2), AgentActivityLog.Details("sent b", "reply b"), cutoff = 0)
        store.add(entry("c", 3), AgentActivityLog.Details("sent c", "reply c"), cutoff = 0)
        assertEquals(listOf("b", "c"), store.load().map { it.id })
        assertNull(store.details("a"))
        assertEquals("reply c", store.details("c")!!.reply)
        assertEquals(2, File(dir, "details").listFiles()!!.size)

        store.add(entry("d", 10), null, cutoff = 5)
        assertEquals(listOf("d"), store.load().map { it.id })
        assertEquals(0, File(dir, "details").listFiles()!!.size)
    }

    @Test
    fun takesOverTheOldLog() {
        val old = folder.newFile("agent_tools_activity.json")
        old.writeText("""[{"time":1,"tool":"find","outcome":"done"}]""")
        val store = ActivityStore(folder.newFolder(), maxEntries = 5)
        store.moveFrom(old)
        assertEquals("find", store.load().single().tool)
        assertEquals("", store.load().single().id)
        assertTrue(!old.exists())
    }

    @Test
    fun longTextIsCutAndSaysSo() {
        assertEquals("abc", AgentActivityLog.cap("abc", 5))
        assertEquals("abcde\n[cut here: 3 more characters were not kept]", AgentActivityLog.cap("abcdefgh", 5))
    }

    @Test
    fun csvQuotesAndDisarmsFormulas() {
        assertEquals("plain", ActivityExport.cell("plain"))
        assertEquals("\"a,\"\"b\"\"\"", ActivityExport.cell("a,\"b\""))
        assertEquals("'=1+1", ActivityExport.cell("=1+1"))
        assertEquals("'+911234", ActivityExport.cell("+911234"))
        val csv = ActivityExport.csv(listOf(entry("a", 0, reason = "one, two") to AgentActivityLog.Details("""{"q":1}""", "ok")))
        val lines = csv.split("\r\n")
        assertEquals("Time,Agent app,Tool,Reason,Sent,Result,Reply,Error,Took (ms)", lines[0])
        assertTrue(lines[1].endsWith(",Agent Bridge,find,\"one, two\",\"{\"\"q\"\":1}\",Done,ok,,5"))
        assertEquals("app-store-agent-activity.csv", ActivityExport.fileName("App Store!"))
    }
}
