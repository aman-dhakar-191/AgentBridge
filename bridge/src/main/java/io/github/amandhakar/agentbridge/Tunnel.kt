package io.github.amandhakar.agentbridge

import android.content.Context
import java.io.File

/**
 * Runs cloudflared, which carries https requests from Cloudflare to the local server.
 *  - Quick tunnel (no account): a new random https://*.trycloudflare.com address each time it starts.
 *  - Named tunnel (the user's own free Cloudflare account): the token from their dashboard, a fixed address.
 * Restarts cloudflared if it exits while the connector is on.
 */
class Tunnel(private val context: Context, private val port: Int) {
    @Volatile private var running = false
    @Volatile private var process: Process? = null
    private var thread: Thread? = null

    private val quickUrl = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com")

    fun binary(): File = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    @Synchronized
    fun start(token: String, host: String) {
        if (running) return
        val bin = binary()
        if (!bin.exists()) {
            BridgeState.tunnelStatus.value = "Not in this build. The console still works; install a release build for the connector."
            return
        }
        running = true
        thread = Thread({ loop(bin, token, host) }, "bridge-tunnel").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        running = false
        process?.destroy()
        thread?.interrupt()
        thread = null
        BridgeState.publicBase.value = null
        BridgeState.tunnelStatus.value = "Off"
    }

    private fun loop(bin: File, token: String, host: String) {
        var backoff = 2_000L
        while (running) {
            val named = token.isNotEmpty()
            BridgeState.tunnelStatus.value = "Connecting…"
            BridgeState.publicBase.value = if (named && host.isNotEmpty()) "https://$host" else null
            val cmd = mutableListOf(bin.absolutePath, "tunnel", "--no-autoupdate", "--protocol", "http2")
            if (named) cmd += "run" else cmd += listOf("--url", "http://127.0.0.1:$port")
            val started = System.currentTimeMillis()
            try {
                val pb = ProcessBuilder(cmd).redirectErrorStream(true)
                pb.environment()["HOME"] = context.filesDir.absolutePath
                if (named) pb.environment()["TUNNEL_TOKEN"] = token
                val p = pb.start()
                process = p
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        BridgeState.log(line)
                        if (!named) quickUrl.find(line)?.let { BridgeState.publicBase.value = it.value }
                        if (line.contains("Registered tunnel connection")) {
                            BridgeState.tunnelStatus.value = "Connected"
                            backoff = 2_000L
                        }
                        if (!running) break
                    }
                }
                val code = try { p.waitFor() } catch (_: InterruptedException) { -1 }
                BridgeState.log("cloudflared exited with code $code")
            } catch (e: Exception) {
                BridgeState.log("cloudflared failed to start: ${e.message}")
            }
            process = null
            if (!running) break
            BridgeState.publicBase.value = null
            BridgeState.tunnelStatus.value = "Disconnected, retrying…"
            if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
            try { Thread.sleep(backoff) } catch (_: InterruptedException) { break }
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }
}
