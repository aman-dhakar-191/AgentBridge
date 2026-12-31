package io.github.amandhakar.agentapp

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.io.File
import kotlin.concurrent.thread

/** The test screen's state. It outlives a rotation, so a download or a recording isn't started twice. */
class VoiceViewModel(application: Application) : AndroidViewModel(application) {
    enum class Stage { IDLE, DOWNLOADING, LISTENING, FINISHING }

    private val models = VoiceModels(File(application.filesDir, "voice"))
    private val dictation = Dictation(models)
    private val main = Handler(Looper.getMainLooper())

    var language by mutableStateOf(VoiceLanguage.HINDI)
        private set
    var stage by mutableStateOf(Stage.IDLE)
        private set
    var text by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var progress by mutableStateOf(0f)
        private set
    var bytesNeeded by mutableStateOf(models.bytesNeeded(VoiceLanguage.HINDI))
        private set

    /** What happened to the last audio another app shared. */
    var shared by mutableStateOf<String?>(null)
        private set

    fun addShared(uri: Uri) {
        thread {
            val said = try {
                val name = AudioLibrary(getApplication()).addShared(uri)
                val off = !VoiceToolService.enabled(getApplication())
                "Added $name." + if (off) " Switch on agent access below to have it transcribed." else ""
            } catch (e: Exception) {
                "Couldn't add that audio. ${e.message.orEmpty()}".trim()
            }
            main.post { shared = said }
        }
    }

    fun choose(choice: VoiceLanguage) {
        if (stage != Stage.IDLE) return
        language = choice
        bytesNeeded = models.bytesNeeded(choice)
        error = null
    }

    fun download() {
        if (stage != Stage.IDLE) return
        val wanted = language
        stage = Stage.DOWNLOADING
        progress = 0f
        error = null
        thread {
            val failure = try {
                models.download(wanted) { p -> main.post { progress = p } }
                null
            } catch (e: Exception) {
                "Couldn't download the voice model. ${e.message.orEmpty()}".trim()
            }
            main.post {
                error = failure
                bytesNeeded = models.bytesNeeded(language)
                stage = Stage.IDLE
            }
        }
    }

    /** Needs the microphone permission. What is said is added after what is already in the box. */
    fun listen() {
        if (stage != Stage.IDLE || bytesNeeded != 0L) return
        val before = text.trimEnd()
        stage = Stage.LISTENING
        error = null
        dictation.start(
            language,
            onText = { said ->
                main.post { text = listOf(before, said).filter { it.isNotEmpty() }.joinToString(" ") }
            },
            onEnd = { failure ->
                main.post {
                    error = failure
                    bytesNeeded = models.bytesNeeded(language)
                    stage = Stage.IDLE
                }
            },
        )
    }

    fun stop() {
        if (stage != Stage.LISTENING) return
        stage = Stage.FINISHING
        dictation.stop()
    }

    override fun onCleared() = dictation.close()
}
