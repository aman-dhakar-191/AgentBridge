package io.github.amandhakar.agenttools

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** An app on the phone that offers tools. */
data class ToolProvider(
    val packageName: String,
    val serviceName: String,
    val label: String,
    val description: String?,
) {
    val component: ComponentName get() = ComponentName(packageName, serviceName)
}

class AgentToolException(val code: Int, message: String) : Exception(message)

/**
 * For agent apps: finds the apps that offer tools and talks to them.
 * Requests wait up to [timeoutMs] unless a call says otherwise, long enough for the user to answer the tool app's
 * notification. A connection to an app stays open for [idleMs] after its latest request, so calls close together
 * don't wake the app each time, then closes so the app can sleep.
 */
class AgentToolClient(
    context: Context,
    private val timeoutMs: Long = 150_000,
    private val idleMs: Long = DEFAULT_IDLE_MS,
    /** Optional: told when an app had to be woken, for the agent app's own log. */
    private val onWake: ((label: String, ms: Long, woke: Boolean) -> Unit)? = null,
) : Closeable {
    private val ctx = context.applicationContext
    private val ids = AtomicLong(1)
    private val lock = Mutex()
    private val connections = HashMap<ComponentName, Connection>()
    private val reads = ReadTurns()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Every installed app with an exported tool service. Needs no permission and no network. */
    fun discover(): List<ToolProvider> {
        val pm = ctx.packageManager
        val intent = Intent(AgentTools.ACTION_TOOL_SERVICE)
        val found = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }
        return found.mapNotNull { ri ->
            val si = ri.serviceInfo ?: return@mapNotNull null
            if (!si.exported || si.packageName == ctx.packageName) return@mapNotNull null
            ToolProvider(
                packageName = si.packageName,
                serviceName = si.name,
                label = si.applicationInfo.loadLabel(pm).toString(),
                description = si.metaData?.getString(AgentTools.META_DESCRIPTION),
            )
        }.sortedBy { it.label.lowercase() }
    }

    /**
     * Sends one JSON-RPC request and returns the whole response (with either "result" or "error"). Throws
     * [AgentToolException] with [JsonRpc.TIMEOUT] when the app doesn't answer within [waitMs].
     */
    suspend fun request(
        provider: ToolProvider,
        method: String,
        params: JSONObject = JSONObject(),
        waitMs: Long = timeoutMs,
    ): JSONObject {
        val message = JsonRpc.request(ids.getAndIncrement(), method, Parts.flag(params)).toString()
        val first = try {
            send(provider, message, waitMs)
        } catch (_: DeadObjectException) {
            drop(provider.component)
            send(provider, message, waitMs)
        }
        // A big response (a video, say) comes in pieces: fetch and join them. Each piece is small and quick.
        val raw = Parts.join(first) { key, index ->
            send(
                provider,
                JsonRpc.request(ids.getAndIncrement(), AgentTools.METHOD_PART, JSONObject().put("id", key).put("index", index))
                    .toString(),
                PART_WAIT_MS,
            )
        }
        return JSONObject(raw)
    }

    suspend fun initialize(provider: ToolProvider): JSONObject = unwrap(
        request(provider, "initialize", JSONObject()
            .put("protocolVersion", AgentTools.PROTOCOL_VERSION)
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", ctx.packageName).put("version", AgentTools.SDK_VERSION))),
    )

    suspend fun listTools(provider: ToolProvider): JSONArray =
        unwrap(request(provider, "tools/list")).optJSONArray("tools") ?: JSONArray()

    /**
     * Returns the tool's result ({content, structuredContent?, isError}). Protocol errors are thrown.
     * Set [readOnly] for a tool that only reads (its readOnlyHint): such calls to one app then run one at a time, so
     * big answers don't crowd each other out, and run once more when an answer was lost on the way.
     */
    suspend fun callTool(
        provider: ToolProvider,
        name: String,
        arguments: JSONObject,
        waitMs: Long = timeoutMs,
        readOnly: Boolean = false,
    ): JSONObject {
        val call = suspend {
            unwrap(request(provider, "tools/call", JSONObject().put("name", name).put("arguments", arguments), waitMs))
        }
        return if (readOnly) reads.run(provider.component, call) else call()
    }

    /** The app's recorded events after [afterId], oldest first. Throws when the app has events turned off. */
    suspend fun listEvents(provider: ToolProvider, afterId: Long = 0, limit: Int = 50, waitMs: Long = timeoutMs): JSONArray =
        unwrap(request(provider, AgentTools.METHOD_EVENTS, JSONObject().put("after", afterId).put("limit", limit), waitMs))
            .optJSONArray("events") ?: JSONArray()

    private fun unwrap(response: JSONObject): JSONObject {
        response.optJSONObject("error")?.let {
            throw AgentToolException(it.optInt("code"), it.optString("message"))
        }
        return response.optJSONObject("result")
            ?: throw AgentToolException(JsonRpc.INTERNAL_ERROR, "The app's answer had neither a result nor an error.")
    }

    private suspend fun send(provider: ToolProvider, message: String, waitMs: Long): String {
        val c = connection(provider.component)
        c.inFlight.incrementAndGet()
        try {
            val service = c.service?.takeIf { it.asBinder().isBinderAlive }
                ?: withTimeoutOrNull(BIND_TIMEOUT_MS) { c.ready.await() }
                ?: run {
                    drop(provider.component)
                    throw AgentToolException(JsonRpc.TIMEOUT, "${provider.label} didn't start within ${BIND_TIMEOUT_MS / 1000} seconds.")
                }
            // Requests are oneway, and some phones (HyperOS's freezer, for one) leave a oneway call queued in a frozen
            // app until something else thaws it, while a plain sync call thaws it. So ping first, a sync no-op that
            // libbinder answers without the app's code, and the app is awake before the request lands.
            wake(provider, service)
            val reply = CompletableDeferred<String>()
            service.handle(message, object : IAgentToolCallback.Stub() {
                override fun onResponse(response: String?) {
                    reply.complete(response.orEmpty())
                }
            })
            // Keep it awake while the request runs, in case the phone freezes it again mid-request. Only while a
            // request is waiting, so nothing runs when no agent is calling.
            val keepAwake = scope.launch {
                while (true) {
                    delay(KEEP_AWAKE_EVERY_MS)
                    ping(service)
                }
            }
            val answer = try {
                withTimeoutOrNull(waitMs) { reply.await() }
            } finally {
                keepAwake.cancel()
            }
            return answer
                ?: throw AgentToolException(
                    JsonRpc.TIMEOUT,
                    "${provider.label} didn't answer within ${waitMs / 1000} seconds. It may be asleep or offline; try again.",
                )
        } finally {
            c.inFlight.decrementAndGet()
            c.lastUsed = System.currentTimeMillis()
            scheduleIdleClose(provider.component, c)
        }
    }

    /** Pings [service] until it answers, a few times, so a frozen app is thawed before a request is sent to it. */
    private suspend fun wake(provider: ToolProvider, service: IAgentToolService) {
        val started = System.currentTimeMillis()
        repeat(WAKE_TRIES) { attempt ->
            if (ping(service)) {
                val ms = System.currentTimeMillis() - started
                if (attempt > 0 || ms > SLOW_PING_MS) onWake?.invoke(provider.label, ms, true)
                return
            }
            if (!service.asBinder().isBinderAlive) return
            delay(WAKE_RETRY_MS)
        }
        onWake?.invoke(provider.label, System.currentTimeMillis() - started, false)
    }

    /** One sync ping on a background thread; false when it fails or takes too long. */
    private suspend fun ping(service: IAgentToolService): Boolean = withTimeoutOrNull(PING_TIMEOUT_MS) {
        runInterruptible(Dispatchers.IO) {
            try { service.asBinder().pingBinder() } catch (_: Exception) { false }
        }
    } ?: false

    /** The open connection to [component], binding it if needed. */
    private suspend fun connection(component: ComponentName): Connection = lock.withLock {
        connections[component]?.let { c ->
            val s = c.service
            if (!c.ready.isCompleted || (s != null && s.asBinder().isBinderAlive)) return@withLock c
            try { ctx.unbindService(c) } catch (_: Exception) {}
            connections.remove(component)
        }
        val c = Connection()
        // Include capabilities: while bound, the tool app shares the caller's network access, so a request made
        // while the phone dozes doesn't hang on a blocked connection.
        val flags = Context.BIND_AUTO_CREATE or
            (if (Build.VERSION.SDK_INT >= 29) Context.BIND_INCLUDE_CAPABILITIES else 0)
        val bound = ctx.bindService(Intent().setComponent(component), c, flags)
        if (!bound) {
            try { ctx.unbindService(c) } catch (_: Exception) {}
            throw AgentToolException(JsonRpc.INTERNAL_ERROR, "Couldn't connect to ${component.packageName}")
        }
        connections[component] = c
        c
    }

    /** Closes the connection once it has had no request for [idleMs], so the tool app can go back to sleep. */
    private fun scheduleIdleClose(component: ComponentName, c: Connection) {
        c.idleJob?.cancel()
        c.idleJob = scope.launch {
            delay(idleMs)
            lock.withLock {
                val idle = c.inFlight.get() == 0 && System.currentTimeMillis() - c.lastUsed >= idleMs
                if (idle && connections[component] === c) {
                    connections.remove(component)
                    try { ctx.unbindService(c) } catch (_: Exception) {}
                }
            }
        }
    }

    private suspend fun drop(component: ComponentName) = lock.withLock {
        connections.remove(component)?.let { try { ctx.unbindService(it) } catch (_: Exception) {} }
    }

    override fun close() {
        scope.cancel()
        connections.values.forEach { try { ctx.unbindService(it) } catch (_: Exception) {} }
        connections.clear()
    }

    companion object {
        /** How long a connection stays open after the latest request to it. */
        const val DEFAULT_IDLE_MS = 5 * 60_000L
        private const val BIND_TIMEOUT_MS = 10_000L
        private const val WAKE_TRIES = 4
        private const val WAKE_RETRY_MS = 500L
        private const val PING_TIMEOUT_MS = 3_000L
        private const val SLOW_PING_MS = 300L
        private const val KEEP_AWAKE_EVERY_MS = 3_000L
        private const val PART_WAIT_MS = 15_000L
    }

    private class Connection : ServiceConnection {
        val ready = CompletableDeferred<IAgentToolService>()
        @Volatile var service: IAgentToolService? = null
        val inFlight = AtomicInteger(0)
        @Volatile var lastUsed = System.currentTimeMillis()
        var idleJob: Job? = null

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = IAgentToolService.Stub.asInterface(binder)
            service = s
            ready.complete(s)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }
}
