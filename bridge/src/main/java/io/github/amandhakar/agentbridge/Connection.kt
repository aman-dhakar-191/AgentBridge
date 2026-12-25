package io.github.amandhakar.agentbridge

import android.content.Context

/**
 * The one answer to "can Claude reach this phone right now?". The Connector screen, the ongoing notification and the
 * Quick Settings tile all read it, so they can't disagree.
 */
data class Connection(val phase: Phase, val title: String, val detail: String, val short: String) {
    enum class Phase { OFF, STARTING, CONNECTING, NOT_LIVE, LIVE, NOT_ANSWERING, PAUSED, PROBLEM }

    enum class Tone { PLAIN, GOOD, WARN, BAD }

    val tone: Tone
        get() = when (phase) {
            Phase.LIVE -> Tone.GOOD
            Phase.NOT_LIVE, Phase.NOT_ANSWERING, Phase.PAUSED -> Tone.WARN
            Phase.PROBLEM -> Tone.BAD
            else -> Tone.PLAIN
        }

    /** Whether starting the tunnel again could help. */
    val canRetry: Boolean
        get() = phase == Phase.PROBLEM || phase == Phase.NOT_ANSWERING || phase == Phase.NOT_LIVE

    companion object {
        const val NO_INTERNET = "This phone has no internet connection."

        fun of(
            wantOn: Boolean,
            serverOn: Boolean,
            paused: String?,
            online: Boolean,
            problem: String?,
            hasAddress: Boolean,
            live: Boolean,
            down: Boolean,
        ): Connection = when {
            !wantOn -> Connection(Phase.OFF, "Off", "Claude can't reach your apps.", "Off")
            paused != null -> Connection(
                Phase.PAUSED, "Paused",
                if (paused == "screen off") "The screen is off. Unlock the phone to resume."
                else "The battery is low. Charge the phone to resume.",
                "Paused",
            )
            !online -> Connection(Phase.PROBLEM, "Claude can't reach this phone", NO_INTERNET, "No internet")
            problem != null -> Connection(Phase.PROBLEM, "Claude can't reach this phone", problem, "Not connected")
            !serverOn -> Connection(Phase.STARTING, "Starting", "One moment.", "Starting")
            live -> Connection(Phase.LIVE, "Live", "Claude can reach your apps.", "Live")
            down -> Connection(
                Phase.NOT_ANSWERING, "Not answering",
                "The address isn't answering right now. Checking again every 30 seconds.", "Not answering",
            )
            !hasAddress -> Connection(Phase.CONNECTING, "Connecting", "Asking Cloudflare for a connection.", "Connecting")
            else -> Connection(
                Phase.NOT_LIVE, "Not live yet",
                "Waiting for Cloudflare to publish the address. Add it to Claude only once it says Live.", "Not live yet",
            )
        }

        /** The state now, read from [BridgeState]. */
        fun now(ctx: Context): Connection = of(
            Prefs(ctx).wantOn, BridgeState.serverOn.value, BridgeState.paused.value, BridgeState.online.value,
            BridgeState.problem.value, BridgeState.publicBase.value != null, BridgeState.addressLive.value,
            BridgeState.addressDown.value,
        )
    }
}
