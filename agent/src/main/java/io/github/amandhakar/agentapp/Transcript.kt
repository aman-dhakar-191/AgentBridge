package io.github.amandhakar.agentapp

import org.json.JSONArray
import org.json.JSONObject

/** Puts TinyASR's events together: committed words are final, partial ones are replaced by the next partial. */
class Transcript {
    private val committed = mutableListOf<String>()
    private var partial = emptyList<String>()

    val text: String get() = (committed + partial).joinToString(" ")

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

    private fun words(event: JSONObject, key: String): List<String> {
        val array = event.optJSONArray(key) ?: return emptyList()
        return List(array.length()) { array.getJSONObject(it).getString("text") }
    }
}
