package io.github.amandhakar.agentapp

/** TinyASR's C API, through src/main/c/tinyasr_jni.c. Call everything from one thread. */
object TinyAsr {
    init {
        System.loadLibrary("tinyasr_jni")
    }

    external fun load(asr: String, vad: String): Long
    external fun free(model: Long)
    external fun newSession(model: Long, language: String): Long

    /** [count] samples of 16 kHz mono audio; answers the new events as UTF-8 JSON. */
    external fun push(session: Long, pcm: FloatArray, count: Int): ByteArray
    external fun finish(session: Long): ByteArray
    external fun freeSession(session: Long)
}
