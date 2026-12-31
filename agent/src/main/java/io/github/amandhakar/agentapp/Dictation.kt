package io.github.amandhakar.agentapp

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Records from the microphone and turns it into text on the phone. One thread reads the audio and another runs
 * TinyASR, so nothing said while the model loads is lost. [onAudio] arrives on the microphone thread, the other
 * callbacks on the TinyASR thread.
 */
class Dictation(private val models: VoiceModels) {
    private val asr = Executors.newSingleThreadExecutor()

    // The next two are only touched on the asr thread.
    private var model = 0L
    private var loaded: ModelFile? = null

    @Volatile
    private var recording = false
    private var microphone: Thread? = null

    /**
     * Listens until [stop]. With no [language] it is detected from the first seconds of speech, among [candidates], and
     * told to [onLanguage]; the words start after that. [onEnd] comes once, after the last [onText], with a message if
     * something failed.
     */
    @SuppressLint("MissingPermission") // The screen asks for the microphone first.
    fun start(
        language: VoiceLanguage?,
        candidates: List<VoiceLanguage>,
        onLanguage: (VoiceLanguage) -> Unit,
        onAudio: (FloatArray, Int) -> Unit,
        onText: (String) -> Unit,
        onEnd: (String?) -> Unit,
    ) {
        recording = true
        var session = 0L
        var failure: String? = null
        val transcript = Transcript()
        // Only while the language is still unknown.
        var detector: LanguageDetector? = null
        var opening: AutoDetect.Opening? = null

        fun guard(step: () -> Unit) {
            if (failure != null) return
            // Throwable: a missing native library is an Error, not an Exception.
            try {
                step()
            } catch (e: Throwable) {
                failure = e.message ?: "Voice input failed"
                recording = false
            }
        }

        fun take(events: ByteArray) {
            transcript.accept(String(events, Charsets.UTF_8))
            onText(transcript.text)
        }

        fun begin(spoken: VoiceLanguage) {
            load(spoken)
            session = TinyAsr.newSession(model, spoken.code)
        }

        /** Picks the language from what has been held, then gives the recognizer all of it. */
        fun detect() {
            val held = opening ?: return
            val spoken = detector?.detect(held.samples, held.size) ?: return
            detector?.close()
            detector = null
            opening = null
            onLanguage(spoken)
            begin(spoken)
            var from = 0
            while (from < held.size) {
                val count = minOf(RATE / 10, held.size - from)
                take(TinyAsr.push(session, held.samples.copyOfRange(from, from + count), count))
                from += count
            }
        }

        asr.execute {
            guard {
                if (language != null) {
                    begin(language)
                } else {
                    val loaded = LanguageDetector(models, candidates)
                    detector = loaded
                    opening = AutoDetect.Opening(loaded::speechSeconds)
                }
            }
        }
        microphone = thread(name = "microphone") {
            var microphoneFailure: String? = null
            var recorder: AudioRecord? = null
            try {
                val minimum = AudioRecord.getMinBufferSize(RATE, CHANNEL, FORMAT)
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, CHANNEL, FORMAT,
                    maxOf(minimum, RATE * Float.SIZE_BYTES),
                )
                check(recorder.state == AudioRecord.STATE_INITIALIZED) { "The microphone isn't available" }
                recorder.startRecording()
                while (recording) {
                    val buffer = FloatArray(RATE / 10)
                    val n = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    check(n >= 0) { "The microphone stopped ($n)" }
                    if (n > 0) {
                        onAudio(buffer, n)
                        asr.execute {
                            guard {
                                if (session != 0L) take(TinyAsr.push(session, buffer, n))
                                else if (opening?.add(buffer, n) == true) detect()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                microphoneFailure = e.message ?: "The microphone isn't available"
                recording = false
            } finally {
                recorder?.release()
            }
            asr.execute {
                guard {
                    // Stopped before there was much to go on: detect from what there is.
                    if (session == 0L) detect()
                    if (session != 0L) take(TinyAsr.finish(session))
                }
                detector?.close()
                detector = null
                if (session != 0L) TinyAsr.freeSession(session)
                onEnd(failure ?: microphoneFailure)
            }
        }
    }

    fun stop() {
        recording = false
    }

    fun close() {
        stop()
        // Once the microphone thread has queued its last work, so the model is freed when nothing uses it.
        val last = microphone
        thread {
            last?.join()
            asr.execute { release() }
            asr.shutdown()
        }
    }

    private fun load(language: VoiceLanguage) {
        // Languages that share a model file share the loaded model.
        if (loaded == language.model) return
        release()
        val file = models.file(language.model)
        try {
            model = TinyAsr.load(file.path, models.file(VoiceModels.VAD).path)
        } catch (e: IllegalStateException) {
            // A model that doesn't load is downloaded again next time.
            file.delete()
            models.file(VoiceModels.VAD).delete()
            throw e
        }
        loaded = language.model
    }

    private fun release() {
        if (model != 0L) TinyAsr.free(model)
        model = 0L
        loaded = null
    }

    private companion object {
        const val RATE = 16_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val FORMAT = AudioFormat.ENCODING_PCM_FLOAT
    }
}
