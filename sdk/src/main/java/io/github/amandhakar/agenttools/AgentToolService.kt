package io.github.amandhakar.agenttools

import kotlinx.coroutines.asContextElement

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Extend this in your app and declare it as an exported service with the [AgentTools.ACTION_TOOL_SERVICE] action.
 * It speaks MCP's JSON-RPC messages (initialize, ping, tools/list, tools/call) over a binder.
 *
 * Every caller other than the app itself must first be allowed by the user, once, from a notification.
 * A tool with [AgentTool.confirm] also asks the user before each run.
 */
abstract class AgentToolService : Service() {
    /** The tools this app offers. Called for each request, so it may change with the app's settings. */
    abstract fun tools(): List<AgentTool>

    /** Name shown to agents and in the user's notifications. Defaults to the app's label. */
    open fun serverName(): String = applicationInfo.loadLabel(packageManager).toString()

    /**
     * Return false while the user has agent access turned off in your app's settings. Callers then get an error
     * and the user isn't asked anything. Keep it off by default for anything private.
     */
    open fun isEnabled(): Boolean = true

    /**
     * Return true while the user has turned on events for agents in your app. Agent apps can then read what you
     * record with [AgentEvents.record]. Off by default.
     */
    open fun eventsEnabled(): Boolean = false

    /** Optional hints for the agent on how to use these tools. */
    open fun instructions(): String? = null

    open fun serverVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
    } catch (_: Exception) {
        "0"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Large responses waiting for their pieces to be fetched. */
    private val parts = Parts()

    private val binder = object : IAgentToolService.Stub() {
        override fun handle(request: String?, callback: IAgentToolCallback?) {
            val uid = Binder.getCallingUid()
            scope.launch {
                val raw = request.orEmpty()
                val response = try {
                    parts.answer(uid, raw) ?: run {
                        val pieces = Parts.callerTakesPieces(raw)
                        val out = process(uid, raw, pieces)?.toString().orEmpty()
                        parts.wrap(uid, Parts.requestId(raw), out, pieces)
                    }
                } catch (e: Throwable) {
                    JsonRpc.error(null, JsonRpc.INTERNAL_ERROR, e.message ?: e.javaClass.simpleName).toString()
                }
                if (Parts.retrySend { callback?.onResponse(response) }) {
                    parts.delivered(uid, raw)
                    return@launch
                }
                // The binder wouldn't take it. Say so, instead of leaving the caller to wait until it times out. To an
                // agent app that takes pieces this is a full buffer; to an older one the answer is just too big.
                val why = if (Parts.callerTakesPieces(raw) || Parts.isPieceRequest(raw)) {
                    "${serverName()}'s answer (${response.length / 1000}K characters) ${Parts.DIDNT_FIT}"
                } else {
                    "${serverName()}'s answer was too big to send (${response.length / 1000}K characters). " +
                        "Ask for less, or use an agent app built with Agent Tools SDK 0.14.0 or later."
                }
                Parts.retrySend {
                    callback?.onResponse(JsonRpc.error(Parts.requestId(raw), JsonRpc.INTERNAL_ERROR, why).toString())
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun process(uid: Int, raw: String, pieces: Boolean): JSONObject? {
        val req = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return JsonRpc.error(null, JsonRpc.PARSE_ERROR, "Request is not JSON")
        }
        val id = req.opt("id")
        val method = req.optString("method")
        if (!req.has("id")) return null // a notification, such as notifications/initialized
        val params = req.optJSONObject("params") ?: JSONObject()

        val caller = Callers.identify(this, uid)
            ?: return JsonRpc.error(id, JsonRpc.NOT_ALLOWED, "${serverName()} can't tell which app is calling")
        val app = serverName()
        if (!isEnabled()) {
            return JsonRpc.error(id, JsonRpc.NOT_ALLOWED, "$app has agent access turned off. The user can turn it on in $app's settings.")
        }
        if (!caller.isSelf) {
            val refused: String? = when (Access.state(this, caller)) {
                Access.State.ALLOWED -> null
                Access.State.DENIED ->
                    "The user didn't allow ${caller.label} to use $app. They can change this in $app's agent access screen."
                Access.State.UNKNOWN -> when (Prompts.offerAccess(this, caller, app)) {
                    Prompts.Offer.ASKED ->
                        "$app is asking the user on the phone whether ${caller.label} may use it. Ask them to tap Allow in $app's notification, then try again."
                    Prompts.Offer.CANT_ASK ->
                        "$app can't ask the user to allow ${caller.label} because its notifications are off. Turn them on for $app, then try again."
                }
            }
            if (refused != null) {
                if (method == "tools/call") {
                    val args = params.optJSONObject("arguments") ?: JSONObject()
                    log(caller, params.optString("name"), args, AgentActivityLog.NOT_ALLOWED, refused, System.currentTimeMillis(), refused)
                }
                return JsonRpc.error(id, JsonRpc.NOT_ALLOWED, refused)
            }
        }

        return when (method) {
            "initialize" -> JsonRpc.result(id, JSONObject().apply {
                put("protocolVersion", AgentTools.PROTOCOL_VERSION)
                put("capabilities", JSONObject().put("tools", JSONObject()).apply {
                    if (eventsEnabled()) put("experimental", JSONObject().put(AgentTools.CAPABILITY_EVENTS, JSONObject()))
                })
                put("serverInfo", JSONObject().put("name", app).put("version", serverVersion()))
                instructions()?.let { put("instructions", it) }
            })
            "ping" -> JsonRpc.result(id, JSONObject())
            "tools/list" -> JsonRpc.result(id, JSONObject().put("tools", JSONArray().apply {
                tools().forEach { put(it.toJson()) }
            }))
            "tools/call" -> callTool(id, caller, app, params, pieces)
            AgentTools.METHOD_EVENTS -> if (!eventsEnabled()) {
                JsonRpc.error(id, JsonRpc.NOT_ALLOWED, "$app has events for agents turned off. The user can turn them on in $app's settings.")
            } else {
                val events = AgentEvents.list(this, params.optLong("after", 0), params.optInt("limit", 50))
                JsonRpc.result(id, JSONObject().put("events", JSONArray().apply { events.forEach { put(it.toJson()) } }))
            }
            else -> JsonRpc.error(id, JsonRpc.METHOD_NOT_FOUND, "Unknown method $method")
        }
    }

    private suspend fun callTool(id: Any?, caller: Caller, app: String, params: JSONObject, pieces: Boolean): JSONObject {
        val started = System.currentTimeMillis()
        val name = params.optString("name")
        val given = params.optJSONObject("arguments") ?: JSONObject()
        val tool = tools().firstOrNull { it.name == name } ?: run {
            log(caller, name, given, AgentActivityLog.ERROR, "No such tool", started, "No such tool")
            return JsonRpc.error(id, JsonRpc.INVALID_PARAMS, "$app has no tool named '$name'")
        }
        // The reason is for the log; the tool itself gets the rest.
        val args = JSONObject(given.toString()).apply { remove(AgentTools.ARG_REASON) }
        fun refuse(outcome: String, message: String): JSONObject {
            log(caller, name, given, outcome, message, started, message)
            return JsonRpc.result(id, ToolResult.error(message).toJson())
        }
        val confirm = tool.confirm
        if (confirm != null && !caller.isSelf && AgentConfirmations.isOn(this, name)) {
            val what = try {
                confirm(args)
            } catch (e: Exception) {
                return refuse(AgentActivityLog.ERROR, e.message ?: "Invalid arguments")
            }
            val why = given.optString(AgentTools.ARG_REASON).trim().take(300)
            when (Prompts.confirm(this, caller, app, what, why, Prompts.yesLabel(tool.title ?: tool.name))) {
                Prompts.Answer.YES -> Unit
                Prompts.Answer.NO -> return refuse(AgentActivityLog.DECLINED, "The user cancelled this on the phone.")
                Prompts.Answer.NO_ANSWER -> return refuse(
                    AgentActivityLog.NO_ANSWER, "The user didn't confirm this on the phone within 2 minutes, so nothing was done.",
                )
                Prompts.Answer.DISMISSED -> return refuse(
                    AgentActivityLog.NO_ANSWER,
                    "The user didn't confirm this on the phone (they swiped the question away), so nothing was done.",
                )
                Prompts.Answer.CANT_ASK -> return refuse(
                    AgentActivityLog.ERROR, "$app can't ask the user to confirm because its notifications are off, so nothing was done.",
                )
            }
        }
        val result = try {
            kotlinx.coroutines.withContext(
                AgentTools.callingAgent.asContextElement(caller.label) + AgentTools.largeResults.asContextElement(pieces),
            ) { tool.run(args) }
        } catch (e: IllegalArgumentException) {
            ToolResult.error(e.message ?: "Invalid arguments")
        } catch (e: SecurityException) {
            ToolResult.error("$app doesn't have the Android permission this needs: ${e.message}")
        } catch (e: Exception) {
            ToolResult.error("${e.javaClass.simpleName}: ${e.message}")
        }
        log(
            caller, name, given,
            if (result.isError) AgentActivityLog.ERROR else AgentActivityLog.DONE,
            if (result.isError) result.text.take(300) else "",
            started,
            result.forLog(),
        )
        return JsonRpc.result(id, result.toJson())
    }

    private fun log(
        caller: Caller, tool: String, given: JSONObject, outcome: String, message: String, started: Long, reply: String,
    ) {
        if (caller.isSelf) return
        try {
            AgentActivityLog.record(this, AgentActivityLog.Entry(
                time = started,
                agentPackage = caller.packageName,
                agentLabel = caller.label,
                tool = tool.take(64),
                reason = given.optString(AgentTools.ARG_REASON).trim().take(300),
                arguments = AgentActivityLog.shortArguments(given),
                outcome = outcome,
                message = message,
                durationMs = System.currentTimeMillis() - started,
            ), AgentActivityLog.Details(
                sent = AgentActivityLog.cap(AgentActivityLog.withoutReason(given)),
                reply = AgentActivityLog.cap(reply),
            ))
        } catch (_: Exception) {
            // A log that can't be written never stops the call.
        }
    }
}
