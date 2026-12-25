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
    data class Action(
        val app: String, val tool: String, val outcome: Outcome, val ms: Long, val at: Long, val serial: Int = 0,
        /** The tool app's package, for its icon; null for the bridge itself. */
        val pkg: String? = null,
        /** For a failed action, what the app said. */
        val error: String = "",
    )

    private val starts = java.util.concurrent.atomic.AtomicInteger()

    /** The latest action, or null when the notification should show the bridge as idle. */
    val latest = MutableStateFlow<Action?>(null)

    /** Calls running now, so the notification stays on "running" while any of them is. */
    val running = MutableStateFlow(0)

    /** Agent actions since the bridge started. */
    val count = MutableStateFlow(0)

    fun started(registry: Registry, publicName: String) {
        val (app, tool, pkg) = describe(registry, publicName)
        running.update { it + 1 }
        latest.value = Action(app, tool, Outcome.RUNNING, 0, System.currentTimeMillis(), starts.incrementAndGet(), pkg)
    }

    fun finished(registry: Registry, publicName: String, result: JSONObject, ms: Long) {
        val (app, tool, pkg) = describe(registry, publicName)
        running.update { (it - 1).coerceAtLeast(0) }
        count.update { it + 1 }
        val failed = result.optBoolean("isError", false)
        val error = if (failed) {
            result.optJSONArray("content")?.optJSONObject(0)?.optString("text").orEmpty().substringBefore('\n').take(120)
        } else ""
        latest.value = Action(app, tool, if (failed) Outcome.FAILED else Outcome.DONE, ms, System.currentTimeMillis(), starts.get(), pkg, error)
    }

    /** Back to the idle line, unless another call started meanwhile. */
    fun settle(at: Long) {
        latest.update { if (it != null && it.at == at && running.value == 0) null else it }
    }

    /** A sample action for the "Test pop-up" button: shows running, then done 1.5 s later. Not counted. */
    /**
     * Waits [TEST_WAIT_MS] so you can leave the app, then runs a few sample actions [TEST_GAP_MS] apart, using real
     * tools from your apps when it knows some (so their names and icons show), else made-up ones. The last one fails,
     * to show that state too. Nothing is called and nothing is counted.
     */
    fun test(registry: Registry? = null) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val real = registry?.allTools().orEmpty().filter { !it.publicName.startsWith("bridge__") }
            .distinctBy { it.provider.packageName }.take(3)
            .map { t -> describe(registry!!, t.publicName) }
        val samples = real.ifEmpty {
            listOf(Triple("Sonique", "Play song", null), Triple("Contacts", "Search contacts", null), Triple("Pinpoint", "Where am I", null))
        }
        samples.forEachIndexed { i, (app, title, pkg) ->
            main.postDelayed({
                val serial = starts.incrementAndGet()
                latest.value = Action(app, title, Outcome.RUNNING, 0, System.currentTimeMillis(), serial, pkg)
                main.postDelayed({
                    if (latest.value?.serial == serial) {
                        val end = if (i == samples.lastIndex && samples.size > 1) Outcome.FAILED else Outcome.DONE
                        latest.value = Action(app, title, end, 1_500, System.currentTimeMillis(), serial, pkg)
                    }
                }, 1_500)
            }, TEST_WAIT_MS + i * TEST_GAP_MS)
        }
    }

    const val TEST_WAIT_MS = 8_000L
    const val TEST_GAP_MS = 5_000L

    fun reset() {
        latest.value = null
        running.value = 0
        count.value = 0
    }

    /** The app's name, a readable title for the tool (its own title, else its name in words), and the app's package. */
    private fun describe(registry: Registry, publicName: String): Triple<String, String, String?> {
        if (publicName.startsWith("bridge__")) {
            return Triple("Agent Bridge", if (publicName == BridgeTools.GET_EVENTS) "Read events" else "Mark events seen", null)
        }
        val tool = registry.allTools().firstOrNull { it.publicName == publicName }
        val app = tool?.provider?.label ?: publicName.substringBefore("__").replaceFirstChar { it.uppercase() }
        val name = tool?.name ?: publicName.substringAfter("__")
        val title = tool?.json?.optString("title")?.takeIf { it.isNotBlank() }
            ?: name.replace('_', ' ').replaceFirstChar { it.uppercase() }
        return Triple(app, title, tool?.provider?.packageName)
    }

    /** A tool's readable title, such as "Search contacts". */
    fun title(registry: Registry, publicName: String): String = describe(registry, publicName).second

    /** "Search contacts" becomes "Searching contacts", for the line shown while an action runs. */
    fun doing(title: String): String {
        val words = title.trim().split(" ", limit = 2)
        val verb = words[0].lowercase()
        if (verb.length < 2 || verb.endsWith("ing") || !verb.all { it.isLetter() } || verb in NOT_VERBS) return title
        val ing = IRREGULAR[verb] ?: when {
            verb.endsWith("ie") -> verb.dropLast(2) + "ying"
            verb.endsWith("e") && !verb.endsWith("ee") && !verb.endsWith("ye") -> verb.dropLast(1) + "ing"
            verb.length == 3 && verb[0] !in VOWELS && verb[1] in VOWELS && verb[2] !in VOWELS && verb[2] !in "wxy" ->
                verb + verb[2] + "ing"
            else -> verb + "ing"
        }
        val head = ing.replaceFirstChar { it.uppercase() }
        return if (words.size > 1) "$head ${words[1]}" else head
    }

    private const val VOWELS = "aeiou"
    private val IRREGULAR = mapOf("skip" to "skipping", "stop" to "stopping", "plan" to "planning", "drop" to "dropping")
    private val NOT_VERBS = setOf("where", "what", "who", "when", "how", "now", "my", "on", "recent", "missed")
}
