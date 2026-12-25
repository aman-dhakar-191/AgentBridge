package io.github.amandhakar.agentbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamStepsTest {
    private fun run(steps: StreamSteps, from: Float, to: Float, connected: Boolean = false, failed: Boolean = false) {
        var t = from
        while (t <= to && !steps.finished) {
            steps.advance(t, connected, failed)
            t += 0.05f
        }
    }

    @Test fun itWaitsOnTheLockUntilTheConnectorHasStarted() {
        val s = StreamSteps()
        run(s, 0f, 10f)
        assertEquals(1, s.step)
        assertFalse(s.finished)
        run(s, 10f, 20f, connected = true)
        assertEquals(2, s.step)
        assertTrue(s.finished)
        assertEquals("Claude is connected", s.words)
    }

    @Test fun aLongWaitSaysSo() {
        val s = StreamSteps()
        run(s, 0f, 25f)
        assertEquals(StreamSteps.SLOW, s.words)
    }

    @Test fun aFailedStartTurnsRedAndEnds() {
        val s = StreamSteps()
        run(s, 0f, 4f)
        run(s, 4f, 8f, failed = true)
        assertTrue(s.finished)
        assertEquals(StreamSteps.FAIL, s.words)
        assertTrue(s.bad > 0.9f)
    }
}
