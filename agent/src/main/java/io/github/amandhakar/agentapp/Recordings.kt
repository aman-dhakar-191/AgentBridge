package io.github.amandhakar.agentapp

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

/** A saved recording: its sound is `<id>.wav`, everything else `<id>.json`, both in the app's private storage. */
data class Recording(
    val id: String,
    val name: String,
    val createdMillis: Long,
    val language: String,
    val seconds: Double,
    val text: String,
    /** True when the language was picked by auto detect and not by the user. */
    val detected: Boolean = false,
) {
    /** [language] is empty when auto detect heard nothing to go on. */
    val languageLabel
        get() = if (language.isEmpty()) "Language not detected" else VoiceLanguage.of(language)?.label ?: language

    /** What a list shows: the language, and that it was picked for them. */
    val languageShown get() = if (detected && language.isNotEmpty()) "$languageLabel (auto)" else languageLabel

    fun date(zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(createdMillis).atZone(zone).toLocalDate()
}

/**
 * The recordings made in this app. Nothing here leaves the phone by itself. The screen and the agent tools each make
 * their own instance over the same folder.
 */
class Recordings(private val dir: File) {
    /** A recording being made. [audio] and [text] come from different threads; [finish] comes last. */
    inner class Live internal constructor(val id: String, private val output: FileOutputStream) {
        private var bytes = 0L
        private var said = ""

        fun audio(samples: FloatArray, count: Int) {
            val buffer = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) buffer.putShort((samples[i].coerceIn(-1f, 1f) * 32767).toInt().toShort())
            synchronized(this) {
                output.write(buffer.array())
                bytes += count * 2
            }
        }

        /** Kept as it arrives, so words aren't lost if the app is closed in the middle. */
        fun text(text: String) {
            synchronized(lock) {
                if (text != said) {
                    said = text
                    read(id)?.let { write(it.copy(text = text)) }
                }
            }
        }

        /** The language auto detect picked. */
        fun language(code: String) {
            synchronized(lock) { read(id)?.let { write(it.copy(language = code)) } }
        }

        /** Null when there was nothing worth keeping, such as a microphone that never started. */
        fun finish(): Recording? = synchronized(lock) {
            try {
                synchronized(this) { output.close() }
                repair(wav(id))
            } finally {
                active.remove(id)
            }
            val saved = read(id) ?: return@synchronized null
            if (saved.text.isBlank() && saved.seconds < SHORTEST) {
                remove(id)
                null
            } else {
                saved
            }
        }
    }

    /** With no [language] it is to be detected: [Live.language] says which. */
    fun start(language: VoiceLanguage?, now: Long = System.currentTimeMillis()): Live = synchronized(lock) {
        dir.mkdirs()
        var id = "r$now"
        var n = 1
        while (wav(id).exists() || json(id).exists()) id = "r$now-${++n}"
        active.add(id)
        val output = try {
            FileOutputStream(wav(id)).also { it.write(header(0)) }
        } catch (e: Exception) {
            active.remove(id)
            throw e
        }
        val name = "Recording " + NAME.format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
        write(Recording(id, name, now, language?.code.orEmpty(), 0.0, "", detected = language == null))
        Live(id, output)
    }

    /** Newest first, without the one being recorded. */
    fun all(): List<Recording> = synchronized(lock) {
        dir.listFiles().orEmpty()
            .filter { it.name.endsWith(".json") }
            .map { it.name.removeSuffix(".json") }
            .filter { it !in active }
            .mapNotNull { read(it) }
            .sortedByDescending { it.createdMillis }
    }

    /** Looked up in the list itself, so an id can't name a file anywhere else. */
    fun get(id: String): Recording? = all().firstOrNull { it.id == id }

    /** The sound file, ready to play, or null when there is no such recording. */
    fun audioFile(id: String): File? = synchronized(lock) {
        if (get(id) == null) return@synchronized null
        wav(id).takeIf { it.isFile }?.also { repair(it) }
    }

    fun rename(id: String, name: String) = synchronized(lock) {
        val clean = name.replace(Regex("\\p{Cntrl}"), " ").trim().take(100)
        val recording = get(id)
        if (clean.isNotEmpty() && recording != null) write(recording.copy(name = clean))
    }

    /** Removes the sound and the transcript for good. Returns how many there were. */
    fun delete(ids: Collection<String>): Int = synchronized(lock) {
        val known = all().map { it.id }.toSet()
        ids.toSet().filter { it in known }.onEach { remove(it) }.size
    }

    /** Recordings from [from] to [to] (both included) in which every word of [query] is found. */
    fun search(
        query: String,
        from: LocalDate? = null,
        to: LocalDate? = null,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): List<Recording> {
        val words = words(query)
        return all().filter { recording ->
            val date = recording.date(zone)
            (from == null || date >= from) && (to == null || date <= to) && run {
                val content = fold(recording.name + "\n" + recording.text)
                words.all { it in content || matchesDate(it, date, today) }
            }
        }
    }

    private fun wav(id: String) = File(dir, "$id.wav")
    private fun json(id: String) = File(dir, "$id.json")

    private fun read(id: String): Recording? = try {
        val saved = JSONObject(json(id).readText())
        Recording(
            id = id,
            name = saved.getString("name"),
            createdMillis = saved.getLong("created"),
            language = saved.getString("language"),
            seconds = (wav(id).length() - HEADER).coerceAtLeast(0) / BYTES_PER_SECOND.toDouble(),
            text = saved.getString("text"),
            detected = saved.optBoolean("detected"),
        )
    } catch (_: Exception) {
        null
    }

    private fun write(recording: Recording) {
        val saved = JSONObject()
            .put("name", recording.name)
            .put("created", recording.createdMillis)
            .put("language", recording.language)
            .put("text", recording.text)
            .put("detected", recording.detected)
        val part = File(dir, recording.id + ".json.part")
        part.writeText(saved.toString())
        part.renameTo(json(recording.id))
    }

    private fun remove(id: String) {
        wav(id).delete()
        json(id).delete()
    }

    companion object {
        private val lock = Any()
        private val active = mutableSetOf<String>()

        private const val RATE = 16_000
        private const val BYTES_PER_SECOND = RATE * 2
        private const val HEADER = 44
        private const val SHORTEST = 0.5

        private val NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.US)

        /** The header of a 16 kHz mono 16-bit WAV with [bytes] of sound. */
        private fun header(bytes: Long): ByteArray {
            val size = bytes.coerceIn(0, Int.MAX_VALUE - HEADER.toLong()).toInt()
            return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()).putInt(size + HEADER - 8).put("WAVE".toByteArray())
                put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                putInt(RATE).putInt(BYTES_PER_SECOND).putShort(2).putShort(16)
                put("data".toByteArray()).putInt(size)
            }.array()
        }

        /** Writes the sizes into the header. A recording cut off by the app closing gets them here. */
        private fun repair(file: File) {
            if (!file.isFile || file.length() < HEADER) return
            val wanted = header(file.length() - HEADER)
            RandomAccessFile(file, "rw").use {
                val found = ByteArray(HEADER)
                it.readFully(found)
                if (!found.contentEquals(wanted)) {
                    it.seek(0)
                    it.write(wanted)
                }
            }
        }

        /** Lower case, with letters that can be written two ways written one way. */
        private fun fold(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()

        private fun words(query: String) = fold(query).split(Regex("[\\s,]+")).filter { it.isNotEmpty() }

        /** "today", "31 dec", "2026-12", "thursday" and the like. */
        private fun matchesDate(word: String, date: LocalDate, today: LocalDate): Boolean {
            word.toIntOrNull()?.let { return it == date.dayOfMonth || it == date.year }
            if ('-' in word) return date.toString().startsWith(word)
            if (word == "today") return date == today
            if (word == "yesterday") return date == today.minusDays(1)
            if (word.length < 3) return false
            val month = date.month.name.lowercase()
            val weekday = date.dayOfWeek.name.lowercase()
            return month.startsWith(word) || weekday.startsWith(word)
        }

        /** The heading a day's recordings go under. */
        fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> DateTimeFormatter.ofPattern(if (date.year == today.year) "EEEE, d MMMM" else "d MMMM yyyy", Locale.US)
                .format(date)
        }

        fun length(seconds: Double): String {
            val total = seconds.toInt()
            return if (total >= 3600) "%d:%02d:%02d".format(Locale.US, total / 3600, total / 60 % 60, total % 60)
            else "%d:%02d".format(Locale.US, total / 60, total % 60)
        }

        /** A line of [text] around the first word of [query] found in it, for a list row. */
        fun snippet(text: String, query: String, width: Int = 90): String {
            if (text.isBlank()) return "No words heard"
            val folded = fold(text)
            val at = words(query).map { folded.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
            val from = if (folded.length == text.length) (at - width / 4).coerceAtLeast(0) else 0
            val cut = text.substring(from).take(width).replace('\n', ' ')
            return (if (from > 0) "…" else "") + cut + (if (from + width < text.length) "…" else "")
        }
    }
}
