package io.github.amandhakar.agentapp

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException

/**
 * The audio an agent may ask to have transcribed: files the user shared into this app, and, if they allowed it,
 * the audio files on the phone.
 */
class AudioLibrary(private val context: Context) {
    data class Item(val id: String, val name: String, val addedMillis: Long, val seconds: Double?)

    private val shared = File(context.filesDir, "shared")

    val phonePermission: String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun canSeePhoneAudio() = context.checkSelfPermission(phonePermission) == PackageManager.PERMISSION_GRANTED

    /** Newest first. */
    fun list(query: String, limit: Int): List<Item> {
        val fromShare = shared.listFiles().orEmpty()
            .filter { it.name.contains(query, ignoreCase = true) }
            .map { Item(SHARED + it.name, it.name, it.lastModified(), secondsOf(it)) }
        val fromPhone = if (canSeePhoneAudio()) phoneAudio(query, limit) else emptyList()
        return (fromShare + fromPhone).sortedByDescending { it.addedMillis }.take(limit)
    }

    /** Points [extractor] at the file [list] called [id]. */
    fun open(id: String, extractor: MediaExtractor) {
        val missing = "No audio with that id. Use list_audio to get one."
        when {
            id.startsWith(SHARED) -> {
                // Looked up in the folder's own list, so an id can't name a file anywhere else.
                val file = shared.listFiles().orEmpty().firstOrNull { SHARED + it.name == id }
                    ?: throw IllegalArgumentException(missing)
                extractor.setDataSource(file.path)
            }
            id.startsWith(PHONE) && canSeePhoneAudio() -> {
                val number = id.removePrefix(PHONE).toLongOrNull() ?: throw IllegalArgumentException(missing)
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, number)
                extractor.setDataSource(context, uri, null)
            }
            else -> throw IllegalArgumentException(missing)
        }
    }

    /** Keeps a copy of audio another app shared, and only the newest [KEEP] of them. Returns its name. */
    fun addShared(uri: Uri): String {
        // Only content: addresses from other apps; anything else could point at this app's own files.
        require(uri.scheme == "content" && uri.authority?.startsWith(context.packageName) != true) { "Can't read that" }
        val resolver = context.contentResolver
        val given = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val name = safeName(given)
        shared.mkdirs()
        val file = File(shared, name)
        val part = File(context.cacheDir, "incoming")
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("Can't read that file")
            input.use { from ->
                part.outputStream().use { to ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("That file is too big (over 200 MB)")
                        to.write(buffer, 0, n)
                    }
                }
            }
            if (!part.renameTo(file)) throw IOException("Could not save the file")
        } finally {
            part.delete()
        }
        file.setLastModified(System.currentTimeMillis())
        shared.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
        return name
    }

    private fun phoneAudio(query: String, limit: Int): List<Item> {
        val columns = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DURATION,
        )
        val found = mutableListOf<Item>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns, null, null,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC",
        )?.use {
            while (found.size < limit && it.moveToNext()) {
                val name = it.getString(1) ?: continue
                if (!name.contains(query, ignoreCase = true)) continue
                val millis = it.getLong(3)
                found += Item(PHONE + it.getLong(0), name, it.getLong(2) * 1000, if (millis > 0) millis / 1000.0 else null)
            }
        }
        return found
    }

    private fun secondsOf(file: File): Double? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { it / 1000.0 }
        } catch (_: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }

    companion object {
        private const val SHARED = "shared:"
        private const val PHONE = "phone:"
        private const val KEEP = 20
        private const val MAX_BYTES = 200L * 1024 * 1024

        /** A plain file name, never a path. */
        fun safeName(given: String?): String {
            val name = given.orEmpty().replace(Regex("[/\\\\\\p{Cntrl}]"), "_").trim().trim('.')
            return name.takeLast(100).ifEmpty { "audio" }
        }
    }
}
