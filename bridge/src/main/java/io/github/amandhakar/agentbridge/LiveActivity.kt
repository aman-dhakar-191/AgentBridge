package io.github.amandhakar.agentbridge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * What agents are doing on the phone right now, for the bridge's ongoing notification. It holds only the app's
 * name, the tool's title and how the call ended: never the arguments or the result, which can be private (a text
 * message, a photo in a private album).
 */
object LiveActivity {
    enum class Outcome { RUNNING, DONE, FAILED }

    /** [serial] counts started actions, so the notification can tell a new action from the result of one it showed. */
    data class Action(val app: String, val tool: String, val outcome: Outcome, val ms: Long, val at: Long, val serial: Int = 0)

    private val starts = java.util.concurrent.atomic.AtomicInteger()

    /** The latest action, or null when the notification should show the bridge as idle. */
    val latest = MutableStateFlow<Action?>(null)

    /** Calls running now, so the notification stays on "running" while any of them is. */
    val running = MutableStateFlow(0)

    /** Agent actions since the bridge started. */
    val count = MutableStateFlow(0)

    fun started(registry: Registry, publicName: String) {
        val (app, tool) = describe(registry, publicName)
        running.update { it + 1 }
        latest.value = Action(app, tool, Outcome.RUNNING, 0, System.currentTimeMillis(), starts.incrementAndGet())
    }

    fun finished(registry: Registry, publicName: String, result: JSONObject, ms: Long) {
        val (app, tool) = describe(registry, publicName)
        running.update { (it - 1).coerceAtLeast(0) }
        count.update { it + 1 }
        val failed = result.optBoolean("isError", false)
        latest.value = Action(app, tool, if (failed) Outcome.FAILED else Outcome.DONE, ms, System.currentTimeMillis(), starts.get())
    }

    /** Back to the idle line, unless another call started meanwhile. */
    fun settle(at: Long) {
        latest.update { if (it != null && it.at == at && running.value == 0) null else it }
    }

    /** A sample action for the "Test pop-up" button: shows running, then done 1.5 s later. Not counted. */
    /** Waits [TEST_WAIT_MS] so you can leave the app, then runs a few sample actions [TEST_GAP_MS] apart. */
    fun test() {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val samples = listOf("Test action 1", "Test action 2", "Test action 3")
        samples.forEachIndexed { i, title ->
            val startAt = TEST_WAIT_MS + i * TEST_GAP_MS
            main.postDelayed({
                val serial = starts.incrementAndGet()
                latest.value = Action("Agent Bridge", title, Outcome.RUNNING, 0, System.currentTimeMillis(), serial)
                main.postDelayed({
                    if (latest.value?.serial == serial) {
                        latest.value = Action("Agent Bridge", title, Outcome.DONE, 1_500, System.currentTimeMillis(), serial)
                    }
                }, 1_500)
            }, startAt)
        }
    }

    const val TEST_WAIT_MS = 8_000L
    const val TEST_GAP_MS = 5_000L

    fun reset() {
        latest.value = null
        running.value = 0
        count.value = 0
    }

    /** The app's name and a readable title for the tool: its own title, else its name in words. */
    private fun describe(registry: Registry, publicName: String): Pair<String, String> {
        if (publicName.startsWith("bridge__")) {
            return "Agent Bridge" to if (publicName == BridgeTools.GET_EVENTS) "Read events" else "Mark events seen"
        }
        val tool = registry.allTools().firstOrNull { it.publicName == publicName }
        val app = tool?.provider?.label ?: publicName.substringBefore("__").replaceFirstChar { it.uppercase() }
        val name = tool?.name ?: publicName.substringAfter("__")
        val title = tool?.json?.optString("title")?.takeIf { it.isNotBlank() }
            ?: name.replace('_', ' ').replaceFirstChar { it.uppercase() }
        return app to title
    }
}
