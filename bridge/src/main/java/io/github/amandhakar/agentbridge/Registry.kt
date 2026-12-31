package io.github.amandhakar.agentbridge

import android.content.Context
import io.github.amandhakar.agenttools.AgentToolClient
import io.github.amandhakar.agenttools.AgentTools
import io.github.amandhakar.agenttools.AgentToolException
import io.github.amandhakar.agenttools.JsonRpc
import io.github.amandhakar.agenttools.ToolProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** One tool as the bridge shows it: [publicName] is "<app>__<tool>". */
data class RemoteTool(
    val provider: ToolProvider,
    val publicName: String,
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
    val json: JSONObject,
)

data class ProviderStatus(
    val provider: ToolProvider,
    val prefix: String,
    val tools: List<RemoteTool>,
    val error: String?,
    /** True when the app has its events for agents turned on. */
    val events: Boolean = false,
)

/** Finds the apps that offer tools, keeps their tool lists, and routes calls to them. */
class Registry(context: Context) : ToolBackend {
    private val client = AgentToolClient(context, onWake = { app, ms, woke ->
        BridgeState.logMcp(if (woke) "$app was asleep; woke it in $ms ms" else "$app didn't wake after $ms ms of pings")
    })
    private val seen = context.getSharedPreferences("events_seen", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _status = MutableStateFlow<List<ProviderStatus>>(emptyList())
    val status: StateFlow<List<ProviderStatus>> = _status

    @Volatile private var byName: Map<String, RemoteTool> = emptyMap()

    fun discover(): List<ToolProvider> = client.discover()

    suspend fun refresh(): List<ProviderStatus> = lock.withLock {
        val providers = client.discover()
        val prefixes = prefixes(providers)
        val statuses = coroutineScope {
            providers.map { p ->
                async {
                    val prefix = prefixes.getValue(p)
                    try {
                        // A slow app, or one still waiting for the user to allow the bridge in its notification, must
                        // not hold up every other app's tools, so each app gets a few seconds and is skipped after.
                        val answer = withTimeoutOrNull(APP_TIMEOUT_MS) {
                            val init = client.initialize(p)
                            init to client.listTools(p)
                        }
                        if (answer == null) {
                            val last = _status.value.firstOrNull { it.provider == p && it.tools.isNotEmpty() }
                            val why = "Didn't answer within ${APP_TIMEOUT_MS / 1000} seconds, so it was skipped" +
                                (if (last != null) " (showing its last tools)" else "") +
                                ". If it's asking in a notification whether Agent Bridge may use it, tap Allow, then refresh."
                            BridgeState.logMcp("Skipped ${p.label}: no answer in ${APP_TIMEOUT_MS / 1000} s")
                            return@async ProviderStatus(p, prefix, last?.tools.orEmpty(), why, last?.events ?: false)
                        }
                        val (init, arr) = answer
                        val events = init.optJSONObject("capabilities")?.optJSONObject("experimental")
                            ?.has(AgentTools.CAPABILITY_EVENTS) == true
                        val tools = (0 until arr.length()).mapNotNull { i ->
                            val t = arr.optJSONObject(i) ?: return@mapNotNull null
                            val name = t.optString("name").ifEmpty { return@mapNotNull null }
                            RemoteTool(
                                provider = p,
                                publicName = "${prefix}__$name".take(64),
                                name = name,
                                description = t.optString("description"),
                                inputSchema = t.optJSONObject("inputSchema") ?: JSONObject().put("type", "object"),
                                json = t,
                            )
                        }
                        ProviderStatus(p, prefix, tools, null, events)
                    } catch (e: AgentToolException) {
                        ProviderStatus(p, prefix, emptyList(), e.message)
                    } catch (e: Exception) {
                        ProviderStatus(p, prefix, emptyList(), "${e.javaClass.simpleName}: ${e.message}")
                    }
                }
            }.awaitAll()
        }
        byName = statuses.flatMap { it.tools }.associateBy { it.publicName }
        _status.value = statuses
        statuses
    }

    fun allTools(): List<RemoteTool> = byName.values.sortedBy { it.publicName }

    override suspend fun listTools(): JSONArray {
        refresh()
        val out = JSONArray()
        BridgeTools.definitions().forEach { out.put(it) }
        for (t in allTools()) {
            val o = JSONObject(t.json.toString())
            o.put("name", t.publicName)
            o.put("description", "[${t.provider.label}] ${t.description}")
            out.put(o)
        }
        return out
    }

    override suspend fun callTool(name: String, arguments: JSONObject): JSONObject {
        when (name) {
            BridgeTools.GET_EVENTS -> return getEvents(arguments)
            BridgeTools.MARK_SEEN -> return markSeen(arguments)
        }
        val tool = byName[name] ?: run { refresh(); byName[name] }
            ?: return McpHandler.errorResult("No tool named $name on this phone. List the tools again.")
        return call(tool, arguments)
    }

    suspend fun call(tool: RemoteTool, arguments: JSONObject): JSONObject = try {
        // A tool that only reads gets a short wait, so a sleeping app gives a clear error instead of hanging. One
        // that changes something may wait for the user's tap on the phone, but not past the tunnel's own limit.
        val readOnly = tool.json.optJSONObject("annotations")?.optBoolean("readOnlyHint", false) == true
        client.callTool(
            tool.provider, tool.name, arguments, if (readOnly) READ_CALL_TIMEOUT_MS else ACT_CALL_TIMEOUT_MS, readOnly,
        )
    } catch (e: AgentToolException) {
        McpHandler.errorResult("${e.message ?: "The app refused the call"} (Agent Bridge ${BuildConfig.VERSION_NAME})")
    } catch (e: Exception) {
        McpHandler.errorResult(
            "${tool.provider.label} didn't answer: ${e.javaClass.simpleName} ${e.message.orEmpty()} (Agent Bridge ${BuildConfig.VERSION_NAME})",
        )
    }

    /** Events from every app that has them on, oldest first, as one tool result. */
    suspend fun getEvents(arguments: JSONObject): JSONObject {
        val unseenOnly = arguments.optBoolean("unseen_only", true)
        val limit = arguments.optInt("limit", 50).coerceIn(1, 200)
        // The list the bridge already has: asking every app for its tools again first could wait on the slowest one.
        val statuses = (_status.value.takeIf { it.isNotEmpty() } ?: refresh()).filter { it.events }
        if (statuses.isEmpty()) {
            return McpHandler.jsonResult(JSONObject()
                .put("events", JSONArray())
                .put("note", "No app on this phone has events for agents turned on. In Contacts it is Settings > AI agents."))
        }
        val all = ArrayList<Pair<ToolProvider, JSONObject>>()
        val errors = JSONArray()
        val answers = coroutineScope {
            statuses.map { st ->
                async {
                    val p = st.provider
                    val after = if (unseenOnly) seen.getLong(p.packageName, 0) else 0
                    p to try {
                        Result.success(client.listEvents(p, after, limit, EVENTS_TIMEOUT_MS))
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }.awaitAll()
        }
        for ((p, r) in answers) {
            r.onSuccess { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { all += p to it } }
            r.onFailure { e ->
                val why = if (e is AgentToolException && e.code == JsonRpc.TIMEOUT) {
                    "didn't answer within ${EVENTS_TIMEOUT_MS / 1000} seconds, so its events are left out"
                } else {
                    e.message ?: e.javaClass.simpleName
                }
                errors.put("${p.label}: $why")
            }
        }
        all.sortBy { it.second.optLong("id") }
        val shown = all.take(limit)
        val cursor = shown.groupBy { it.first.packageName }
            .map { (pkg, evs) -> "$pkg:${evs.maxOf { it.second.optLong("id") }}" }.joinToString(",")
        val list = JSONArray()
        shown.forEach { (p, e) -> list.put(JSONObject(e.toString()).put("app", p.label)) }
        val out = JSONObject()
            .put("events", list)
            .put("more", all.size > shown.size)
            .put("apps", JSONArray(statuses.map { it.provider.label }))
        if (cursor.isNotEmpty()) out.put("cursor", cursor)
        if (errors.length() > 0) out.put("errors", errors)
        return McpHandler.jsonResult(out)
    }

    override suspend fun listResources(): JSONArray {
        val out = JSONArray()
        for (st in refresh().filter { it.events }) {
            out.put(JSONObject()
                .put("uri", eventsUri(st.prefix))
                .put("name", "${st.provider.label} events")
                .put("description", "Things ${st.provider.label} recorded for agents, such as missed calls, newest last. " +
                    "Subscribe to hear when there is a new one.")
                .put("mimeType", "application/json"))
        }
        return out
    }

    override suspend fun readResource(uri: String): JSONObject? {
        val st = (_status.value.takeIf { it.isNotEmpty() } ?: refresh())
            .firstOrNull { it.events && eventsUri(it.prefix) == uri } ?: return null
        val p = st.provider
        val lastSeen = seen.getLong(p.packageName, 0)
        val arr = try {
            client.listEvents(p, 0, 200)
        } catch (e: Exception) {
            return JSONObject().put("uri", uri).put("mimeType", "application/json")
                .put("text", JSONObject().put("error", e.message ?: e.javaClass.simpleName).toString())
        }
        val events = JSONArray()
        val from = maxOf(0, arr.length() - 50)
        for (i in from until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            events.put(JSONObject(e.toString()).put("unseen", e.optLong("id") > lastSeen))
        }
        val body = JSONObject().put("app", p.label).put("events", events)
            .put("note", "Use the bridge__get_events and bridge__mark_events_seen tools to page and mark them seen.")
        return JSONObject().put("uri", uri).put("mimeType", "application/json").put("text", body.toString())
    }

    /** The events resource of the app with [packageName], if the bridge knows it and its events are on. */
    fun eventsUriFor(packageName: String): String? =
        _status.value.firstOrNull { it.provider.packageName == packageName && it.events }?.let { eventsUri(it.prefix) }

    fun providerFor(packageName: String): ToolProvider? =
        _status.value.firstOrNull { it.provider.packageName == packageName }?.provider

    /** Marks events up to a cursor from get_events as seen, so unseen_only skips them next time. */
    fun markSeen(arguments: JSONObject): JSONObject {
        val cursor = arguments.optString("cursor").trim()
        if (cursor.isEmpty()) return McpHandler.errorResult("cursor is empty. Pass the cursor from get_events.")
        val edit = seen.edit()
        var n = 0
        for (part in cursor.split(',')) {
            val pkg = part.substringBeforeLast(':', "")
            val id = part.substringAfterLast(':').toLongOrNull()
            if (pkg.isEmpty() || id == null) return McpHandler.errorResult("That isn't a cursor from get_events.")
            if (id > seen.getLong(pkg, 0)) edit.putLong(pkg, id)
            n++
        }
        edit.apply()
        return McpHandler.jsonResult(JSONObject().put("marked", true).put("apps", n))
    }

    companion object {
        /** How long one app gets to say what tools it has before the list goes out without it. */
        const val APP_TIMEOUT_MS = 8_000L

        /** How long one app gets to hand over its events. */
        const val EVENTS_TIMEOUT_MS = 5_000L

        /** How long a read-only tool call may take. */
        const val READ_CALL_TIMEOUT_MS = 20_000L

        /** How long any other call may take: under Cloudflare's 100-second limit, so the error reaches the agent. */
        const val ACT_CALL_TIMEOUT_MS = 90_000L

        fun eventsUri(prefix: String) = "events://$prefix"

        /** Short, unique, tool-name-safe prefix per app, from its label: "Contacts" -> "contacts". */
        fun prefixes(providers: List<ToolProvider>): Map<ToolProvider, String> {
            val used = HashSet<String>()
            return providers.associateWith { p ->
                val base = p.label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(14)
                    .ifEmpty { p.packageName.substringAfterLast('.').lowercase().replace(Regex("[^a-z0-9]+"), "_").take(14) }
                    .ifEmpty { "app" }
                var name = base
                var n = 2
                while (!used.add(name)) name = "${base}${n++}"
                name
            }
        }
    }
}
