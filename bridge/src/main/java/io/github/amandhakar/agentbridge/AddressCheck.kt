package io.github.amandhakar.agentbridge

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

/**
 * Checks that the tunnel's public address really works, because cloudflared can say
 * "Registered tunnel connection" before Cloudflare publishes the address in DNS.
 * Since mid-December 2026 new quick-tunnel addresses have sometimes taken 5 to 20+ minutes
 * to resolve (cloudflare/cloudflared issue 1835), and an address looked up too early can stay
 * "not found" in a phone's or Claude's DNS cache for a while after it goes live.
 */
object AddressCheck {
    enum class Dns { RESOLVES, NOT_FOUND, UNKNOWN }

    /** Asks public DNS-over-HTTPS resolvers, so this phone's own cached answer doesn't decide it. */
    fun publicDns(host: String): Dns {
        val name = URLEncoder.encode(host, "UTF-8")
        var sawNotFound = false
        for (base in listOf("https://cloudflare-dns.com/dns-query", "https://dns.google/resolve")) {
            val result = try {
                val c = URL("$base?name=$name&type=A").openConnection() as HttpURLConnection
                c.connectTimeout = 8_000
                c.readTimeout = 8_000
                c.setRequestProperty("accept", "application/dns-json")
                try {
                    if (c.responseCode != 200) null
                    else JSONObject(c.inputStream.bufferedReader().readText())
                } finally { c.disconnect() }
            } catch (_: Exception) { null } ?: continue
            val answers = result.optJSONArray("Answer")
            if (result.optInt("Status", -1) == 0 && answers != null && answers.length() > 0) return Dns.RESOLVES
            if (result.optInt("Status", -1) == 3 || answers == null) sawNotFound = true
        }
        return if (sawNotFound) Dns.NOT_FOUND else Dns.UNKNOWN
    }

    enum class Reach { OK, PHONE_DNS_CACHED, FAILED }

    /** Calls the bridge's own /health through the public address, the way Claude would. */
    fun health(base: String): Reach = try {
        val c = URL("$base/health").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        try {
            if (c.responseCode == 200 && c.inputStream.bufferedReader().readText().contains("Agent Bridge")) Reach.OK
            else Reach.FAILED
        } finally { c.disconnect() }
    } catch (_: UnknownHostException) {
        Reach.PHONE_DNS_CACHED
    } catch (_: Exception) {
        Reach.FAILED
    }
}
