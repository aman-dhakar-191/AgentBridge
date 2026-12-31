package io.github.amandhakar.agentapp

import android.media.MediaPlayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Plays one recording at a time. Used from the main thread only. */
class Player {
    /** The id of the recording being played, or null. */
    var playing by mutableStateOf<String?>(null)
        private set

    private var player: MediaPlayer? = null

    /** False when the file can't be played. */
    fun play(id: String, file: File): Boolean {
        stop()
        val next = MediaPlayer()
        return try {
            next.setDataSource(file.path)
            next.setOnCompletionListener { stop() }
            next.prepare()
            next.start()
            player = next
            playing = id
            true
        } catch (_: Exception) {
            next.release()
            false
        }
    }

    fun stop() {
        player?.release()
        player = null
        playing = null
    }
}
