package io.github.amandhakar.agentapp

import android.app.Application
import android.content.Context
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
    val recordings = Recordings(File(application.filesDir, "recordings"))
    val player = Player()
    private val prefs = application.getSharedPreferences("voice", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    var language by mutableStateOf(prefs.getString("language", null)?.let(VoiceLanguage::of) ?: VoiceLanguage.HINDI)
        private set

    /** Whether the language is detected from what is said; [language] is then left as it was. */
    var auto by mutableStateOf(prefs.getBoolean("auto", false))
        private set

    /** What auto detect picked for the latest recording, or null. */
    var detected by mutableStateOf<VoiceLanguage?>(null)
        private set
    var stage by mutableStateOf(Stage.IDLE)
        private set
    var text by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var progress by mutableStateOf(0f)
        private set
    var bytesNeeded by mutableStateOf(models.bytesNeeded(chosen()))
        private set

    /** The saved recordings, newest first. */
    var saved by mutableStateOf(recordings.all())
        private set

    /** The language to use, or null to detect it. */
    private fun chosen() = if (auto) null else language

    fun bytesFor(choice: VoiceLanguage) = models.bytesNeeded(choice)

    fun refresh() {
        saved = recordings.all()
    }

    fun togglePlay(id: String) {
        if (player.playing == id) return player.stop()
        // Not while recording: the microphone would hear it.
        if (stage != Stage.IDLE) return
        val file = recordings.audioFile(id)
        if (file == null || !player.play(id, file)) {
            error = "Couldn't play that recording."
            refresh()
        }
    }

    fun rename(id: String, name: String) {
        recordings.rename(id, name)
        refresh()
    }

    fun delete(ids: List<String>) {
        if (player.playing in ids) player.stop()
        recordings.delete(ids)
        refresh()
    }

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
        auto = false
        prefs.edit().putString("language", choice.code).putBoolean("auto", false).apply()
        picked()
    }

    fun chooseAuto() {
        if (stage != Stage.IDLE) return
        auto = true
        prefs.edit().putBoolean("auto", true).apply()
        picked()
    }

    private fun picked() {
        detected = null
        bytesNeeded = models.bytesNeeded(chosen())
        error = null
    }

    fun download() {
        if (stage != Stage.IDLE) return
        val wanted = chosen()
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
                bytesNeeded = models.bytesNeeded(chosen())
                stage = Stage.IDLE
            }
        }
    }

    /** Needs the microphone permission. What is said is added after what is already in the box. */
    fun listen() {
        if (stage != Stage.IDLE || bytesNeeded != 0L) return
        val before = text.trimEnd()
        val choice = chosen()
        val recording = try {
            recordings.start(choice)
        } catch (e: Exception) {
            error = "Couldn't start a recording. ${e.message.orEmpty()}".trim()
            return
        }
        // Recording in a language by hand makes it one that auto detect chooses between.
        choice?.let { AutoDetect.addUsed(getApplication(), it) }
        val candidates = if (choice == null) AutoDetect.candidates(getApplication(), models, recordings) else emptyList()
        player.stop()
        detected = null
        stage = Stage.LISTENING
        error = null
        var spoken = choice
        dictation.start(
            choice,
            candidates,
            onLanguage = { found ->
                spoken = found
                recording.language(found.code)
                main.post { detected = found }
            },
            onAudio = recording::audio,
            onText = { said ->
                recording.text(said)
                main.post { text = listOf(before, said).filter { it.isNotEmpty() }.joinToString(" ") }
            },
            onEnd = { failure ->
                // Here and not on the main thread, so it is saved even when the screen has gone.
                val kept = try {
                    recording.finish()
                    null
                } catch (e: Exception) {
                    "Couldn't save the recording. ${e.message.orEmpty()}".trim()
                }
                main.post {
                    error = failure ?: kept
                        ?: if (spoken == null) "Couldn't tell the language: no clear speech was heard." else null
                    bytesNeeded = models.bytesNeeded(chosen())
                    stage = Stage.IDLE
                    refresh()
                }
            },
        )
    }

    fun stop() {
        if (stage != Stage.LISTENING) return
        stage = Stage.FINISHING
        dictation.stop()
    }

    override fun onCleared() {
        player.stop()
        dictation.close()
    }
}
