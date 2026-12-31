package io.github.amandhakar.agentapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLanguageTest {
    @Test
    fun everyLanguageHasItsOwnCodeAndAPinnedFile() {
        val all = VoiceLanguage.ALL
        assertEquals(all.size, all.map { it.code }.toSet().size)
        assertEquals(all.size, all.map { it.label }.toSet().size)
        for (model in all.map { it.model }.toSet() + VoiceModels.VAD) {
            assertTrue(model.name, model.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(model.name, model.size > 1_000_000)
        }
        assertEquals(37, all.map { it.model }.toSet().size)
    }

    @Test
    fun codesAreFoundHoweverTheyAreWritten() {
        assertEquals("hi", VoiceLanguage.of("HI")!!.code)
        assertEquals("zh-Hans", VoiceLanguage.of("zh")!!.code)
        assertEquals("sr_latn", VoiceLanguage.of("sr-Latn")!!.code)
        assertEquals("no-Bokmål", VoiceLanguage.of("no")!!.code)
        assertNull(VoiceLanguage.of("xx"))
    }
}
