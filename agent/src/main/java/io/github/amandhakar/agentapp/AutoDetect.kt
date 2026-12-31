package io.github.amandhakar.agentapp

import android.content.Context

/** Picking the language from what is heard, for when the user hasn't said which it is. */
object AutoDetect {
    /** What an agent passes as the language to have it detected. */
    const val CODE = "auto"

    /** Seconds of speech heard before a live recording's language is picked. */
    const val ENOUGH = 3.0

    private const val RATE = 16_000

    /**
     * The languages to choose between: Hindi, English and any other the user has recorded in by hand, as far as their
     * models are on the phone. Every downloaded language would be too many: several share one file, and ones nobody
     * speaks here (Urdu beside Hindi, say) get picked by mistake.
     */
    fun candidates(used: Collection<String>, ready: (VoiceLanguage) -> Boolean): List<VoiceLanguage> =
        (listOf(VoiceLanguage.HINDI, VoiceLanguage.ENGLISH) + used.mapNotNull(VoiceLanguage::of)).distinct().filter(ready)

    fun candidates(context: Context, models: VoiceModels, recordings: Recordings) = candidates(
        used(context) + recordings.all().filter { !it.detected }.map { it.language },
    ) { models.ready(it) }

    private fun prefs(context: Context) = context.getSharedPreferences("voice", Context.MODE_PRIVATE)

    fun used(context: Context): Set<String> = prefs(context).getStringSet("used", null).orEmpty()

    fun addUsed(context: Context, language: VoiceLanguage) =
        prefs(context).edit().putStringSet("used", used(context) + language.code).apply()

    /**
     * Holds the start of a recording until there is enough speech to tell the language from, so none of it is lost.
     * [speech] says how many seconds of the first samples are speech.
     */
    class Opening(private val speech: (FloatArray, Int) -> Double) {
        var samples = FloatArray(RATE * 8)
            private set
        var size = 0
            private set
        private var checked = 0

        /** True when what is held is worth detecting from. */
        fun add(more: FloatArray, count: Int): Boolean {
            if (size + count > samples.size) samples = samples.copyOf(maxOf(samples.size * 2, size + count))
            more.copyInto(samples, size, 0, count)
            size += count
            if (size - checked < RATE / 2) return false
            checked = size
            val heard = speech(samples, size)
            if (heard >= ENOUGH || (size >= RATE * 20 && heard >= 0.5)) return true
            // A long quiet start says nothing: keep only its end.
            if (size > RATE * 30) {
                samples.copyInto(samples, 0, size - RATE * 5, size)
                size = RATE * 5
                checked = size
            }
            return false
        }
    }
}

/** tinylid, loaded. Use and close it on one thread. */
class LanguageDetector(models: VoiceModels, private val candidates: List<VoiceLanguage>) : AutoCloseable {
    private var lid = try {
        TinyAsr.lidLoad(models.file(VoiceModels.LID).path, models.file(VoiceModels.VAD).path)
    } catch (e: IllegalStateException) {
        // A file that doesn't load is downloaded again next time.
        models.file(VoiceModels.LID).delete()
        models.file(VoiceModels.VAD).delete()
        throw e
    }

    fun speechSeconds(samples: FloatArray, count: Int): Double = TinyAsr.lidSpeech(lid, samples, count) / 16_000.0

    /** Null when nothing that sounds like speech was heard. */
    fun detect(samples: FloatArray, count: Int): VoiceLanguage? =
        TinyAsr.lidDetect(lid, samples, count, candidates.joinToString(",") { it.code })?.let(VoiceLanguage::of)

    override fun close() {
        if (lid != 0L) TinyAsr.lidFree(lid)
        lid = 0L
    }
}
