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

    // A recorded file: push all of it, taking the text with fileNext as it gets ready.
    external fun newFile(model: Long, language: String): Long
    external fun filePush(file: Long, pcm: FloatArray, count: Int)
    external fun fileFinish(file: Long)

    /** The next words as UTF-8 JSON, or null when there are none until more audio or the end. */
    external fun fileNext(file: Long): ByteArray?
    external fun freeFile(file: Long)
}
