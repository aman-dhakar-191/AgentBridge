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

    /** True from making a new URL secret until the new address is copied. */
    var secretChanged: Boolean
        get() = p.getBoolean("secret_changed", false)
        set(v) { p.edit().putBoolean("secret_changed", v).apply() }

    var wantOn: Boolean
        get() = p.getBoolean("want_on", false)
        set(v) = p.edit().putBoolean("want_on", v).apply()

    /** Minutes of screen off before the tunnel pauses (resumes on unlock). 0 = never pause for this. */
    var pauseAfterScreenOffMin: Int
        get() = p.getInt("pause_screen_off_min", 30)
        set(v) { p.edit().putInt("pause_screen_off_min", v).apply(); BridgeState.settingsChanged.value++ }

    /** Battery percent at or below which the tunnel pauses while not charging. 0 = never pause for this. */
    var pauseBelowBatteryPct: Int
        get() = p.getInt("pause_battery_pct", 20)
        set(v) { p.edit().putInt("pause_battery_pct", v).apply(); BridgeState.settingsChanged.value++ }

    /** The old behaviour: hold the phone awake the whole time the connector is on. Off by default. */
    var keepAwakeAlways: Boolean
        get() = p.getBoolean("keep_awake_always", false)
        set(v) { p.edit().putBoolean("keep_awake_always", v).apply(); BridgeState.settingsChanged.value++ }
}
