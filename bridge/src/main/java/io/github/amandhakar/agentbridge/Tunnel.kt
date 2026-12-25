package io.github.amandhakar.agentbridge

import android.content.Context
import java.io.File

/**
 * Runs cloudflared, which carries https requests from Cloudflare to the local server.
 *  - Quick tunnel (no account): a new random trycloudflare.com address each time it starts.
 *  - Named tunnel (the user's own free Cloudflare account): the token from their dashboard, a fixed address.
 * Restarts cloudflared if it exits while the connector is on.
 */
class Tunnel(private val context: Context, private val port: Int) {
    @Volatile private var running = false
    @Volatile private var process: Process? = null
    private var thread: Thread? = null
    @Volatile private var generation = 0

    private val quickUrl = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com")

    fun binary(): File = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    @Synchronized
    fun start(token: String, host: String) {
        if (running) return
        val bin = binary()
        if (!bin.exists()) {
            BridgeState.tunnelStatus.value = "Not in this build. The console still works; install a release build for the connector."
            BridgeState.problem.value = "This build has no tunnel. Install a release build to connect."
            return
        }
        running = true
        BridgeState.tunnelToken = token
        thread = Thread({ loop(bin, token, host) }, "bridge-tunnel").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        running = false
        process?.destroy()
        thread?.interrupt()
        thread = null
        generation++
        BridgeState.addressLive.value = false
        BridgeState.addressDown.value = false
        BridgeState.publicBase.value = null
        BridgeState.tunnelStatus.value = "Off"
        BridgeState.problem.value = null
    }

    private fun loop(bin: File, token: String, host: String) {
        var backoff = 2_000L
        while (running) {
            val named = token.isNotEmpty()
            val gen = ++generation
            BridgeState.addressLive.value = false
            BridgeState.addressDown.value = false
            BridgeState.tunnelStatus.value = "Connecting…"
            BridgeState.publicBase.value = if (named && host.isNotEmpty()) "https://$host" else null
            val cmd = mutableListOf(bin.absolutePath, "tunnel", "--no-autoupdate", "--protocol", "http2")
            if (named) cmd += "run" else cmd += listOf("--url", "http://127.0.0.1:$port")
            val started = System.currentTimeMillis()
            var checking = false
            var refused: String? = null
            watchRegistration(gen)
            try {
                val pb = ProcessBuilder(cmd).redirectErrorStream(true)
                pb.environment()["HOME"] = context.filesDir.absolutePath
                if (named) pb.environment()["TUNNEL_TOKEN"] = token
                // The phone's DNS servers, for cloudflared's own DNS client (see scripts/build-cloudflared.sh).
                val dns = phoneDns()
                if (dns.isNotEmpty()) pb.environment()["BRIDGE_DNS"] = dns.joinToString(",")
                // A fixed address for cloudflared's private-network DNS proxy, which we don't use, so it stops
                // looking one up every 5 minutes. Only "tunnel run" knows this setting: as a command-line flag on
                // a quick tunnel it makes cloudflared print its help and exit, so it goes in the environment.
                pb.environment()["TUNNEL_DNS_RESOLVER_ADDRS"] = "1.1.1.1:53"
                val p = pb.start()
                process = p
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        BridgeState.log(line)
                        // cloudflared's own errors (like "connection refused" to the local server) also go to the
                        // Console, because they are what a "Bad Gateway" from Claude's side looks like here.
                        if (line.contains(" ERR ")) BridgeState.logMcp("Tunnel: " + line.substringAfter(" ERR ").take(200))
                        if (!named) quickUrl.find(line)?.let { BridgeState.publicBase.value = it.value }
                        if (named && tokenRefused(line)) {
                            refused = BAD_TOKEN
                            BridgeState.problem.value = BAD_TOKEN
                        }
                        if (line.contains("Registered tunnel connection")) {
                            backoff = 2_000L
                            registered = gen
                            if (generation == gen && running) BridgeState.problem.value = null
                            if (!checking) {
                                checking = true
                                BridgeState.tunnelStatus.value = "Registered, checking the public address…"
                                Thread({ watchAddress(gen, p) }, "bridge-address").apply { isDaemon = true; start() }
                            }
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
            generation++
            BridgeState.addressLive.value = false
            BridgeState.addressDown.value = false
            BridgeState.publicBase.value = null
            BridgeState.tunnelStatus.value = "Disconnected, retrying…"
            BridgeState.problem.value = refused ?: CANT_CONNECT
            if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
            try { Thread.sleep(backoff) } catch (_: InterruptedException) { break }
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }

    /** The latest run that reached Cloudflare. */
    @Volatile private var registered = -1

    /** Says so when a run hasn't reached Cloudflare after [REGISTER_MS], instead of "connecting" for ever. */
    private fun watchRegistration(gen: Int) {
        Thread({
            if (sleep(REGISTER_MS) && running && generation == gen && registered != gen && BridgeState.problem.value == null) {
                BridgeState.problem.value = CANT_CONNECT
            }
        }, "bridge-register").apply { isDaemon = true; start() }
    }

    /**
     * Runs while one cloudflared process is up. Marks the address live only once public DNS has it
     * and /health answers through it. A quick-tunnel address that Cloudflare still hasn't published
     * after [GIVE_UP_MS] is replaced by restarting cloudflared (which gets a new address).
     */
    private fun watchAddress(gen: Int, p: Process) {
        val since = System.currentTimeMillis()
        var wasLive = false
        var everLive = false // an address that worked once is never thrown away, only re-checked
        var misses = 0
        var failing = false
        fun current() = running && generation == gen
        while (current()) {
            val base = BridgeState.publicBase.value
            val host = base?.removePrefix("https://")?.substringBefore('/')
            if (host.isNullOrEmpty()) {
                if (!sleep(5_000)) return
                continue
            }
            val minutes = (System.currentTimeMillis() - since) / 60_000
            when (AddressCheck.publicDns(host)) {
                AddressCheck.Dns.RESOLVES -> {
                    misses = 0
                    when (AddressCheck.health(base)) {
                        AddressCheck.Reach.OK -> {
                            if (failing) BridgeState.log("${now()} Public address answers again")
                            failing = false
                            if (!wasLive) BridgeState.log("Public address is live: $host answered /health after ${minutes} min")
                            wasLive = true
                            everLive = true
                            set(gen, true, "Connected, address is live")
                        }
                        AddressCheck.Reach.PHONE_DNS_CACHED -> {
                            failing = false
                            if (!wasLive) BridgeState.log("Public DNS has $host; this phone's DNS still says not found (cached), which doesn't affect Claude")
                            wasLive = true
                            everLive = true
                            set(gen, true, "Connected, address is live (this phone hasn't caught up yet)")
                        }
                        AddressCheck.Reach.FAILED -> {
                            if (wasLive && !failing) BridgeState.log("${now()} Public address didn't answer /health; checking again in 30 s")
                            failing = wasLive
                            // Not live while it doesn't answer, so the screen never says "Live" and "didn't answer" at once.
                            set(gen, false, if (wasLive) "Connected, but the address isn't answering right now. Checking again in 30 s." else "Address published, waiting for it to answer…", down = wasLive)
                        }
                    }
                }
                AddressCheck.Dns.NOT_FOUND -> {
                    misses++
                    if (wasLive && misses < 3) {
                        // one bad answer after being live: check again before saying anything
                    } else {
                        wasLive = false
                        set(gen, false, "Registered, but Cloudflare hasn't published the address yet (${minutes} min). Don't add it to Claude until it says live.")
                        if (!everLive && BridgeState.tunnelToken.isEmpty() && System.currentTimeMillis() - since > GIVE_UP_MS) {
                            BridgeState.log("Cloudflare never published $host after ${minutes} min; restarting for a new address")
                            p.destroy()
                            return
                        }
                    }
                }
                AddressCheck.Dns.UNKNOWN ->
                    if (!wasLive) set(gen, false, "Registered, couldn't check the public address (no answer from public DNS)")
            }
            // Once live, a check every 10 minutes is plenty, and each one wakes the radio.
            if (!sleep(if (failing) 30_000 else if (wasLive) 600_000 else 15_000)) return
        }
    }

    private fun set(gen: Int, live: Boolean, status: String, down: Boolean = false) {
        if (!running || generation != gen) return
        BridgeState.addressLive.value = live
        BridgeState.addressDown.value = down
        BridgeState.tunnelStatus.value = status
    }

    private fun sleep(ms: Long): Boolean = try { Thread.sleep(ms); true } catch (_: InterruptedException) { false }

    companion object {
        const val GIVE_UP_MS = 30L * 60 * 1000
        private const val REGISTER_MS = 45_000L
        const val CANT_CONNECT = "Can't connect to Cloudflare. It keeps retrying."
        const val BAD_TOKEN = "Cloudflare didn't accept the tunnel token. Check it under Fixed address."

        /** True for the lines cloudflared prints when a named tunnel's token is wrong or its tunnel is gone. */
        fun tokenRefused(line: String): Boolean =
            "token is not valid" in line || "Invalid tunnel secret" in line || "Unauthorized: Tunnel not found" in line
    }

    private fun phoneDns(): List<String> = try {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .map { if (it.contains(':')) "[$it]:53" else "$it:53" }
    } catch (_: Exception) {
        emptyList()
    }

    private fun now(): String = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
}
