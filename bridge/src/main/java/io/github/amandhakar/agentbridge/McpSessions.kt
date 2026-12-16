package io.github.amandhakar.agentbridge

import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * MCP sessions over Streamable HTTP. Each client that initializes gets an Mcp-Session-Id. A client can then
 * subscribe to resources (resources/subscribe) and open a GET stream (Server-Sent Events) on which the bridge
 * sends notifications/resources/updated when an app records an event.
 *
 * Everything that happens here is logged to [BridgeState.mcpLog] so the Console tab shows whether a client
 * ever subscribes or opens a stream.
 */
class McpSessions(private val log: (String) -> Unit = BridgeState::logMcp) {
    class Session(val id: String, val client: String) {
        val subscriptions: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val streams = CopyOnWriteArrayList<Stream>()
        /** Notifications that came while no stream was open, sent when the next one opens. */
        val pending = LinkedBlockingQueue<String>(MAX_PENDING)
        @Volatile var lastUsed: Long = System.currentTimeMillis()
        val short: String get() = id.take(6)
    }

    /** One open GET stream. The HTTP thread takes messages off [queue] and writes them as SSE events. */
    class Stream {
        val queue = LinkedBlockingQueue<String>(MAX_PENDING)
        @Volatile var open = true

        /** The next message to send, or null after [waitMs] with nothing (send a keep-alive then). */
        fun next(waitMs: Long): String? = queue.poll(waitMs, TimeUnit.MILLISECONDS)
    }

    private val sessions = ConcurrentHashMap<String, Session>()
    private val random = SecureRandom()

    fun create(client: String): Session {
        prune()
        val bytes = ByteArray(16).also { random.nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        return Session(id, client).also {
            sessions[id] = it
            log("Session ${it.short} started by $client")
        }
    }

    /**
     * The session for an Mcp-Session-Id header. An id the bridge doesn't know (it restarted) is taken on
     * rather than refused, so a client that doesn't handle 404 by starting over keeps working.
     */
    fun forHeader(id: String?): Session? {
        if (id.isNullOrBlank() || id.length > 128) return null
        sessions[id]?.let { it.lastUsed = System.currentTimeMillis(); return it }
        prune()
        return Session(id, "an earlier connection").also {
            sessions[id] = it
            log("Session ${it.short} picked up again after a restart")
        }
    }

    fun close(id: String?) {
        val s = id?.let { sessions.remove(it) } ?: return
        s.streams.forEach { it.open = false }
        log("Session ${s.short} ended by the client")
    }

    fun subscribe(s: Session, uri: String) {
        s.subscriptions += uri
        log("Session ${s.short} subscribed to $uri")
    }

    fun unsubscribe(s: Session, uri: String) {
        s.subscriptions -= uri
        log("Session ${s.short} unsubscribed from $uri")
    }

    fun openStream(s: Session): Stream {
        val st = Stream()
        while (true) st.queue.offer(s.pending.poll() ?: break)
        s.streams += st
        log("Session ${s.short} opened an event stream" + if (st.queue.isNotEmpty()) " (${st.queue.size} waiting)" else "")
        return st
    }

    fun closeStream(s: Session, st: Stream) {
        st.open = false
        s.streams -= st
        log("Session ${s.short} event stream closed")
    }

    /** Sends notifications/resources/updated to every session subscribed to [uri]. */
    fun resourceUpdated(uri: String) {
        val subs = sessions.values.filter { uri in it.subscriptions }
        if (subs.isEmpty()) {
            log("New event at $uri, but no client is subscribed to it")
            return
        }
        val msg = notification("notifications/resources/updated", JSONObject().put("uri", uri)).toString()
        for (s in subs) send(s, msg, "resources/updated $uri")
    }

    /** Sends notifications/resources/list_changed to every session. */
    fun listChanged() {
        if (sessions.isEmpty()) return
        val msg = notification("notifications/resources/list_changed", JSONObject()).toString()
        for (s in sessions.values) send(s, msg, "resources/list_changed")
    }

    private fun send(s: Session, msg: String, what: String) {
        val live = s.streams.filter { it.open }
        if (live.isEmpty()) {
            if (!s.pending.offer(msg)) { s.pending.poll(); s.pending.offer(msg) }
            log("Session ${s.short}: $what held, no event stream open")
            return
        }
        // One stream is enough: MCP says a message goes on one of the client's streams, not all of them.
        val st = live.last()
        if (!st.queue.offer(msg)) { st.queue.poll(); st.queue.offer(msg) }
        log("Session ${s.short}: sent $what")
    }

    val count: Int get() = sessions.size

    private fun prune() {
        val cutoff = System.currentTimeMillis() - IDLE_MS
        sessions.values.filter { it.lastUsed < cutoff && it.streams.none { st -> st.open } }
            .forEach { sessions.remove(it.id) }
        if (sessions.size > MAX_SESSIONS) {
            sessions.values.sortedBy { it.lastUsed }.take(sessions.size - MAX_SESSIONS).forEach { sessions.remove(it.id) }
        }
    }

    companion object {
        fun notification(method: String, params: JSONObject): JSONObject =
            JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params)

        const val MAX_PENDING = 50
        const val MAX_SESSIONS = 20
        const val IDLE_MS = 24L * 60 * 60 * 1000
    }
}
