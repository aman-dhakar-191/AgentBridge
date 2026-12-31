package io.github.amandhakar.agentapp

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptTest {
    @Test
    fun partialsAreReplacedAndCommitsStay() {
        val transcript = Transcript()
        transcript.accept("""[{"type":"partial","open":[{"text":"कल"}],"tail":[{"text":"mor"}]}]""")
        assertEquals("कल mor", transcript.text)
        transcript.accept("""[{"type":"partial","open":[{"text":"कल"},{"text":"morning"}],"tail":[]}]""")
        assertEquals("कल morning", transcript.text)
        transcript.accept(
            """[{"type":"commit","words":[{"text":"कल"},{"text":"morning."}]},
               {"type":"partial","open":[{"text":"मेरी"}],"tail":[]}]""",
        )
        assertEquals("कल morning. मेरी", transcript.text)
    }

    /** The order TinyASR uses when a recording ends: the open words, then the same words committed. */
    @Test
    fun aCommitAfterAPartialDoesNotRepeatIt() {
        val transcript = Transcript()
        transcript.accept(
            """[{"type":"eou","at":2.7,"p":0.7},
               {"type":"partial","open":[{"text":"call"},{"text":"mom"}],"tail":[]},
               {"type":"commit","words":[{"text":"Call"},{"text":"mom."}]}]""",
        )
        assertEquals("Call mom.", transcript.text)
    }
}
