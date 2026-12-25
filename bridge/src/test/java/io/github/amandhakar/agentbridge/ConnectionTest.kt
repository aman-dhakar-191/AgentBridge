package io.github.amandhakar.agentbridge

import io.github.amandhakar.agentbridge.Connection.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTest {
    private fun of(
        wantOn: Boolean = true, serverOn: Boolean = true, paused: String? = null, online: Boolean = true,
        problem: String? = null, hasAddress: Boolean = true, live: Boolean = false, down: Boolean = false,
    ) = Connection.of(wantOn, serverOn, paused, online, problem, hasAddress, live, down)

    @Test fun onlyAWorkingAddressIsLive() {
        assertEquals(Phase.LIVE, of(live = true).phase)
        assertEquals(Phase.NOT_LIVE, of().phase)
        assertEquals(Phase.CONNECTING, of(hasAddress = false).phase)
        assertEquals(Phase.NOT_ANSWERING, of(down = true).phase)
    }

    @Test fun offAndPausedWinOverEverythingElse() {
        assertEquals(Phase.OFF, of(wantOn = false, problem = "x", live = true).phase)
        assertEquals(Phase.PAUSED, of(paused = "screen off", problem = "x").phase)
    }

    @Test fun noNetworkOrAKnownProblemIsNeverShownAsFine() {
        val offline = of(online = false, live = true)
        assertEquals(Phase.PROBLEM, offline.phase)
        assertEquals(Connection.NO_INTERNET, offline.detail)
        val refused = of(problem = Tunnel.BAD_TOKEN, serverOn = false)
        assertEquals(Phase.PROBLEM, refused.phase)
        assertTrue(refused.canRetry)
        assertFalse(of(live = true).canRetry)
    }

    @Test fun cloudflaredsRefusalsAreRecognised() {
        assertTrue(Tunnel.tokenRefused("Provided Tunnel token is not valid."))
        assertTrue(Tunnel.tokenRefused("ERR Register tunnel error from server side error=\"Unauthorized: Invalid tunnel secret\""))
        assertFalse(Tunnel.tokenRefused("INF Registered tunnel connection"))
    }
}
