package io.github.amandhakar.agentapp

import android.media.MediaExtractor
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Turns a piece of an audio file into text, on the phone. The model is loaded for each call and then freed. */
class Transcriber(private val models: VoiceModels, private val library: AudioLibrary) {
    data class Result(val text: String, val part: AudioDecoder.Part, val language: VoiceLanguage)

    /** With no [chosen] language it is detected from the start of the file, among [candidates]. */
    suspend fun transcribe(
        id: String,
        chosen: VoiceLanguage?,
        candidates: () -> List<VoiceLanguage>,
        start: Double,
    ): Result = withContext(thread) {
        require(models.ready(chosen)) {
            val name = chosen?.label ?: "Auto detect"
            "$name isn't on the phone yet. Ask the user to open the app, pick $name and tap Download."
        }
        val language = chosen ?: detect(id, candidates())
        val extractor = MediaExtractor()
        var model = 0L
        var file = 0L
        try {
            library.open(id, extractor)
            model = TinyAsr.load(models.file(language.model).path, models.file(VoiceModels.VAD).path)
            file = TinyAsr.newFile(model, language.code)
            val words = mutableListOf<Word>()
            fun drain() {
                while (true) {
                    val json = TinyAsr.fileNext(file) ?: break
                    words += Word.list(JSONArray(String(json, Charsets.UTF_8)))
                }
            }
            val part = AudioDecoder.read(extractor, start, PART_SECONDS) { samples ->
                TinyAsr.filePush(file, samples, samples.size)
                drain()
            }
            TinyAsr.fileFinish(file)
            drain()
            Result(Word.sentence(words), part, language)
        } finally {
            if (file != 0L) TinyAsr.freeFile(file)
            if (model != 0L) TinyAsr.free(model)
            extractor.release()
        }
    }

    /** Every part of a file is detected from the same stretch, its start, so they all get the same language. */
    private fun detect(id: String, candidates: List<VoiceLanguage>): VoiceLanguage {
        val extractor = MediaExtractor()
        try {
            library.open(id, extractor)
            val pieces = mutableListOf<FloatArray>()
            AudioDecoder.read(extractor, 0.0, DETECT_SECONDS) { pieces += it }
            val samples = FloatArray(pieces.sumOf { it.size })
            var at = 0
            for (piece in pieces) {
                piece.copyInto(samples, at)
                at += piece.size
            }
            val found = LanguageDetector(models, candidates).use { it.detect(samples, samples.size) }
            return requireNotNull(found) { "Couldn't tell which language is spoken. Pass the language." }
        } finally {
            extractor.release()
        }
    }

    companion object {
        private const val DETECT_SECONDS = 60.0

        // One thread of its own: TinyASR isn't thread-safe, and loading a model pins its thread to the fast cores.
        private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

        /** Audio per call: short enough to answer within the 20 seconds Agent Bridge waits for a read. */
        const val PART_SECONDS = 90.0
    }
}
