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

    /** True from the switch going on until Claude can reach the phone: what the big button animates through. */
    val starting: Boolean
        get() = phase == Phase.STARTING || phase == Phase.CONNECTING || phase == Phase.NOT_LIVE

    /** Whether starting the tunnel again could help. */
    val canRetry: Boolean
        get() = phase == Phase.PROBLEM || phase == Phase.NOT_ANSWERING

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
                Phase.PAUSED, if (paused == "screen off") "Paused while the screen is off" else "Paused to save battery",
                if (paused == "screen off") "Resumes when you unlock the phone." else "The battery is low. Resumes when you charge.",
                "Paused",
            )
            !online -> Connection(Phase.PROBLEM, CANT_REACH, NO_INTERNET, "No link")
            problem != null -> Connection(Phase.PROBLEM, CANT_REACH, problem, "No link")
            !serverOn -> Connection(Phase.STARTING, "Starting…", "Opening the tunnel.", "Connecting")
            live -> Connection(Phase.LIVE, "Claude can reach your apps", "Address is live.", "Live")
            down -> Connection(
                Phase.NOT_ANSWERING, CANT_REACH,
                "The address isn't answering right now. Checking again every 30 seconds.", "No link",
            )
            !hasAddress -> Connection(Phase.CONNECTING, "Connecting…", "Usually a few seconds. Claude can't reach you yet.", "Connecting")
            else -> Connection(Phase.NOT_LIVE, "Connecting…", "Checking Claude can reach you.", "Connecting")
        }

        private const val CANT_REACH = "Claude can't reach your phone"

        /** The state now, read from [BridgeState]. */
        fun now(ctx: Context): Connection = of(
            Prefs(ctx).wantOn, BridgeState.serverOn.value, BridgeState.paused.value, BridgeState.online.value,
            BridgeState.problem.value, BridgeState.publicBase.value != null, BridgeState.addressLive.value,
            BridgeState.addressDown.value,
        )
    }
}
