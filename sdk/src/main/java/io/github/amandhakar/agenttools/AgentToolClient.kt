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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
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
 * Requests wait up to [timeoutMs], long enough for the user to answer the tool app's notification.
 */
class AgentToolClient(context: Context, private val timeoutMs: Long = 150_000) : Closeable {
    private val ctx = context.applicationContext
    private val ids = AtomicLong(1)
    private val lock = Mutex()
    private val connections = HashMap<ComponentName, Connection>()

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

    /** Sends one JSON-RPC request and returns the whole response (with either "result" or "error"). */
    suspend fun request(provider: ToolProvider, method: String, params: JSONObject = JSONObject()): JSONObject {
        val message = JsonRpc.request(ids.getAndIncrement(), method, params).toString()
        val raw = try {
            send(provider, message)
        } catch (_: DeadObjectException) {
            drop(provider.component)
            send(provider, message)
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

    /** Returns the tool's result ({content, structuredContent?, isError}). Protocol errors are thrown. */
    suspend fun callTool(provider: ToolProvider, name: String, arguments: JSONObject): JSONObject =
        unwrap(request(provider, "tools/call", JSONObject().put("name", name).put("arguments", arguments)))

    /** The app's recorded events after [afterId], oldest first. Throws when the app has events turned off. */
    suspend fun listEvents(provider: ToolProvider, afterId: Long = 0, limit: Int = 50): JSONArray =
        unwrap(request(provider, AgentTools.METHOD_EVENTS, JSONObject().put("after", afterId).put("limit", limit)))
            .optJSONArray("events") ?: JSONArray()

    private fun unwrap(response: JSONObject): JSONObject {
        response.optJSONObject("error")?.let {
            throw AgentToolException(it.optInt("code"), it.optString("message"))
        }
        return response.optJSONObject("result") ?: JSONObject()
    }

    private suspend fun send(provider: ToolProvider, message: String): String {
        val service = service(provider.component)
        val reply = CompletableDeferred<String>()
        service.handle(message, object : IAgentToolCallback.Stub() {
            override fun onResponse(response: String?) {
                reply.complete(response.orEmpty())
            }
        })
        return withTimeout(timeoutMs) { reply.await() }
    }

    private suspend fun service(component: ComponentName): IAgentToolService = lock.withLock {
        connections[component]?.let { c ->
            val s = c.service
            if (s != null && s.asBinder().isBinderAlive) return@withLock s
            ctx.unbindService(c)
            connections.remove(component)
        }
        val c = Connection()
        val bound = ctx.bindService(Intent().setComponent(component), c, Context.BIND_AUTO_CREATE)
        if (!bound) {
            try { ctx.unbindService(c) } catch (_: Exception) {}
            throw AgentToolException(JsonRpc.INTERNAL_ERROR, "Couldn't connect to ${component.packageName}")
        }
        connections[component] = c
        withTimeout(10_000) { c.ready.await() }
    }

    private suspend fun drop(component: ComponentName) = lock.withLock {
        connections.remove(component)?.let { try { ctx.unbindService(it) } catch (_: Exception) {} }
    }

    override fun close() {
        connections.values.forEach { try { ctx.unbindService(it) } catch (_: Exception) {} }
        connections.clear()
    }

    private class Connection : ServiceConnection {
        val ready = CompletableDeferred<IAgentToolService>()
        @Volatile var service: IAgentToolService? = null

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
