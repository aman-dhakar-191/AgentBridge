package io.github.amandhakar.agentbridge

import android.content.Context
import android.util.Base64
import java.security.SecureRandom

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("bridge", Context.MODE_PRIVATE)

    /** The secret part of the connector URL. Anyone with the URL can use the tools, so it is long and random. */
    val secret: String
        get() = p.getString("secret", null) ?: newSecret()

    fun newSecret(): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val s = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        p.edit().putString("secret", s).apply()
        return s
    }

    /** Optional: a Cloudflare named tunnel's token, for an address that stays the same. Empty = quick tunnel. */
    var tunnelToken: String
        get() = p.getString("tunnel_token", "") ?: ""
        // Cloudflare shows the token inside a command ("cloudflared service install eyJ..."), so keep only the token.
        set(v) = p.edit().putString("tunnel_token", v.trim().split(Regex("\\s+")).lastOrNull().orEmpty()).apply()

    /** The public hostname that named tunnel routes to this phone, e.g. phone.example.com. */
    var tunnelHost: String
        get() = p.getString("tunnel_host", "") ?: ""
        set(v) = p.edit().putString("tunnel_host", v.trim().removePrefix("https://").trimEnd('/')).apply()

    var wantOn: Boolean
        get() = p.getBoolean("want_on", false)
        set(v) = p.edit().putBoolean("want_on", v).apply()
}
