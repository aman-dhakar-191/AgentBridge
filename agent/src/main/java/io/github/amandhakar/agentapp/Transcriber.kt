package io.github.amandhakar.agentapp

import android.media.MediaExtractor
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Turns a piece of an audio file into text, on the phone. The model is loaded for each call and then freed. */
class Transcriber(private val models: VoiceModels, private val library: AudioLibrary) {
    data class Result(val text: String, val part: AudioDecoder.Part)

    suspend fun transcribe(id: String, language: VoiceLanguage, start: Double): Result = withContext(thread) {
        require(models.bytesNeeded(language) == 0L) {
            "The ${language.label} voice model isn't on the phone yet. Ask the user to open the app, pick " +
                "${language.label} and tap Download."
        }
        val extractor = MediaExtractor()
        var model = 0L
        var file = 0L
        try {
            library.open(id, extractor)
            model = TinyAsr.load(models.file(language.model).path, models.file(VoiceModels.VAD).path)
            file = TinyAsr.newFile(model, language.code)
            val words = mutableListOf<String>()
            fun drain() {
                while (true) {
                    val json = TinyAsr.fileNext(file) ?: break
                    val array = JSONArray(String(json, Charsets.UTF_8))
                    for (i in 0 until array.length()) words += array.getJSONObject(i).getString("text")
                }
            }
            val part = AudioDecoder.read(extractor, start, PART_SECONDS) { samples ->
                TinyAsr.filePush(file, samples, samples.size)
                drain()
            }
            TinyAsr.fileFinish(file)
            drain()
            Result(words.joinToString(" "), part)
        } finally {
            if (file != 0L) TinyAsr.freeFile(file)
            if (model != 0L) TinyAsr.free(model)
            extractor.release()
        }
    }

    companion object {
        // One thread of its own: TinyASR isn't thread-safe, and loading a model pins its thread to the fast cores.
        private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

        /** Audio per call: short enough to answer within the 20 seconds Agent Bridge waits for a read. */
        const val PART_SECONDS = 90.0
    }
}
