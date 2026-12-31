package io.github.amandhakar.agentapp

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoDetectTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun choosesAmongHindiEnglishAndWhatWasRecordedInByHand() {
        fun codes(used: List<String>, ready: (VoiceLanguage) -> Boolean = { true }) =
            AutoDetect.candidates(used, ready).map { it.code }
        assertEquals(listOf("hi", "en"), codes(emptyList()))
        assertEquals(listOf("hi", "en", "ta"), codes(listOf("ta", "hi", "", "nonsense")))
        assertEquals(listOf("en"), codes(listOf("ta")) { it == VoiceLanguage.ENGLISH })
    }

    @Test
    fun itNeedsTheDetectorAndBothLanguages() {
        val dir = folder.newFolder()
        val models = VoiceModels(dir)
        val all = listOf(VoiceModels.VAD, VoiceModels.LID, VoiceLanguage.HINDI.model, VoiceLanguage.ENGLISH.model)
        assertEquals(all.sumOf { it.size }, models.bytesNeeded(null))
        all.forEach { File(dir, it.name).writeText("x") }
        assertTrue(models.ready(null))
        File(dir, VoiceModels.LID.name).delete()
        assertFalse(models.ready(null))
        assertTrue(models.ready(VoiceLanguage.HINDI))
    }

    private val tenth = FloatArray(1_600)

    @Test
    fun theStartIsHeldUntilThereIsEnoughSpeech() {
        // Everything after the first second counts as speech.
        val opening = AutoDetect.Opening { _, count -> (count - 16_000).coerceAtLeast(0) / 16_000.0 }
        var added = 1
        while (!opening.add(tenth, tenth.size)) added++
        assertEquals(40, added) // 1 quiet second and 3 of speech, none of it dropped
        assertEquals(64_000, opening.size)
    }

    @Test
    fun aLongQuietStartIsCutShort() {
        val opening = AutoDetect.Opening { _, _ -> 0.0 }
        repeat(1_000) { assertFalse(opening.add(tenth, tenth.size)) }
        assertTrue(opening.size <= 16_000 * 31)
    }

    @Test
    fun aDetectedLanguageIsKeptWithTheRecording() {
        val recordings = Recordings(folder.newFolder())
        val live = recordings.start(null)
        live.audio(FloatArray(32_000), 32_000)
        live.language("hi")
        live.text("नमस्ते")
        val saved = live.finish()!!
        assertEquals("hi", saved.language)
        assertEquals("Hindi / Hinglish (auto)", saved.languageShown)

        val silent = recordings.start(null)
        silent.audio(FloatArray(32_000), 32_000)
        assertEquals("Language not detected", silent.finish()!!.languageShown)

        val chosen = recordings.start(VoiceLanguage.ENGLISH)
        chosen.audio(FloatArray(32_000), 32_000)
        assertEquals("English", chosen.finish()!!.languageShown)
    }
}
