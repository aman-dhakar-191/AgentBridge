package io.github.amandhakar.agentapp

import org.json.JSONArray
import org.json.JSONObject

/** One word from TinyASR. [join] means no space before it, as between Chinese characters. */
data class Word(val text: String, val join: Boolean = false) {
    companion object {
        fun list(array: JSONArray?): List<Word> = if (array == null) emptyList() else List(array.length()) {
            val word = array.getJSONObject(it)
            Word(word.getString("text"), word.optBoolean("join"))
        }

        fun sentence(words: List<Word>): String = buildString {
            for (word in words) {
                if (isNotEmpty() && !word.join) append(' ')
                append(word.text)
            }
        }
    }
}

/** Puts TinyASR's events together: committed words are final, partial ones are replaced by the next partial. */
class Transcript {
    private val committed = mutableListOf<Word>()
    private var partial = emptyList<Word>()

    val text: String get() = Word.sentence(committed + partial)

    fun accept(events: String) {
        val array = JSONArray(events)
        for (i in 0 until array.length()) {
            val event = array.getJSONObject(i)
            when (event.optString("type")) {
                "commit" -> {
                    committed += words(event, "words")
                    partial = emptyList()
                }
                "replace" -> {
                    committed.clear()
                    committed += words(event, "words")
                    partial = emptyList()
                }
                "partial" -> partial = words(event, "open") + words(event, "tail")
            }
        }
    }

    private fun words(event: JSONObject, key: String) = Word.list(event.optJSONArray(key))
}
