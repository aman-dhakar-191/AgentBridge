package io.github.amandhakar.agenttools

import org.junit.Assert.assertEquals
import org.junit.Test

class PromptsTest {
    private val what = "Send a text to Ravi: “Running late”"

    @Test fun theReasonLeadsAndTheActionFollows() {
        val w = Prompts.wording(what, "Telling Ravi you're late")
        assertEquals("Telling Ravi you're late", w.title)
        assertEquals(what, w.line)
    }

    @Test fun withNoReasonTheActionIsTheTitle() {
        assertEquals(what, Prompts.wording(what, " ").title)
    }

    @Test fun theYesButtonNamesTheAction() {
        assertEquals("Send", Prompts.yesLabel("Send text message"))
        assertEquals("Call", Prompts.yesLabel("call_contact"))
        assertEquals("Do it", Prompts.yesLabel("Where am I"))
    }
}
