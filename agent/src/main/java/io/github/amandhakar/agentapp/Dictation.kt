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

    /** Listens until [stop]. [onEnd] comes once, after the last [onText], with a message if something failed. */
    @SuppressLint("MissingPermission") // The screen asks for the microphone first.
    fun start(
        language: VoiceLanguage,
        onAudio: (FloatArray, Int) -> Unit,
        onText: (String) -> Unit,
        onEnd: (String?) -> Unit,
    ) {
        recording = true
        var session = 0L
        var failure: String? = null
        val transcript = Transcript()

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

        asr.execute {
            guard {
                load(language)
                session = TinyAsr.newSession(model, language.code)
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
                        asr.execute { guard { take(TinyAsr.push(session, buffer, n)) } }
                    }
                }
            } catch (e: Exception) {
                microphoneFailure = e.message ?: "The microphone isn't available"
                recording = false
            } finally {
                recorder?.release()
            }
            asr.execute {
                guard { take(TinyAsr.finish(session)) }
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
