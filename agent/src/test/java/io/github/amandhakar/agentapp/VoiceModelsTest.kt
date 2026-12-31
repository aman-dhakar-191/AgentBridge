package io.github.amandhakar.agentapp

import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceModelsTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Files with the right names but other contents must not be kept. */
    @Test
    fun aDamagedDownloadIsThrownAway() {
        val server = folder.newFolder("server")
        for (name in listOf(VoiceModels.VAD.name, VoiceLanguage.HINDI.model.name)) {
            GZIPOutputStream(File(server, "$name.gz").outputStream()).use { it.write("not a model".toByteArray()) }
        }
        val dir = folder.newFolder("models")
        val models = VoiceModels(dir, server.toURI().toString())
        assertThrows(IOException::class.java) { models.download(VoiceLanguage.HINDI) {} }
        assertEquals(emptyList<String>(), dir.list()!!.toList())
        assertFalse(models.bytesNeeded(VoiceLanguage.HINDI) == 0L)
    }
}
