package io.github.amandhakar.agentapp

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** A file of the official model repository: [name] unpacked, downloaded as `name.gz` with this hash and size. */
data class ModelFile(val name: String, val sha256: String, val size: Long)

/** Downloads each model the first time its language is used and keeps it in the app's own storage. */
class VoiceModels(private val dir: File, private val base: String = BASE) {
    fun file(model: ModelFile) = File(dir, model.name)

    /** What [language] needs; null is auto detect, which needs the detector and the two languages it always offers. */
    private fun missing(language: VoiceLanguage?) =
        if (language == null) {
            listOf(VAD, LID, VoiceLanguage.HINDI.model, VoiceLanguage.ENGLISH.model)
        } else {
            listOf(VAD, language.model)
        }.filter { !file(it).isFile }

    /** Bytes still to download before [language] can be used; 0 when it is ready. */
    fun bytesNeeded(language: VoiceLanguage?): Long = missing(language).sumOf { it.size }

    fun ready(language: VoiceLanguage?) = bytesNeeded(language) == 0L

    /** Blocks. [progress] gets 0..1. A file only appears once it is complete and its hash matched. */
    fun download(language: VoiceLanguage?, progress: (Float) -> Unit) {
        val total = bytesNeeded(language)
        var done = 0L
        var shown = -1L
        dir.mkdirs()
        for (model in missing(language)) {
            val packed = File(dir, model.name + ".gz.part")
            val unpacked = File(dir, model.name + ".part")
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                val connection = URL(base + model.name + ".gz").openConnection()
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                try {
                    if (connection is HttpURLConnection && connection.responseCode != 200) {
                        throw IOException("Download failed (${connection.responseCode})")
                    }
                    connection.inputStream.use { input ->
                        packed.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                hash.update(buffer, 0, n)
                                done += n
                                val percent = done * 100 / total
                                if (percent != shown) {
                                    shown = percent
                                    progress((done.toFloat() / total).coerceAtMost(1f))
                                }
                            }
                        }
                    }
                } finally {
                    (connection as? HttpURLConnection)?.disconnect()
                }
                val got = hash.digest().joinToString("") { "%02x".format(it) }
                if (got != model.sha256) throw IOException("The downloaded model is damaged. Try again.")
                GZIPInputStream(packed.inputStream()).use { input ->
                    unpacked.outputStream().use { input.copyTo(it) }
                }
                if (!unpacked.renameTo(file(model))) throw IOException("Could not save the model")
            } finally {
                packed.delete()
                unpacked.delete()
            }
        }
    }

    companion object {
        // Pinned to one revision, so the files always match the hashes above.
        const val BASE = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/" +
            "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
        val LID = ModelFile(
            "tinylid.bin", "40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876", 3877996L,
        )
        val VAD = ModelFile("silero_vad.onnx", "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13", 1936861L)
    }
}
