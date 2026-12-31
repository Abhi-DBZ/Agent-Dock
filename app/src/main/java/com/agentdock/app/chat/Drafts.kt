package com.agentdock.app.chat

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import com.agentdock.app.linux.Linux
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer

/**
 * What is in a chat's message box, kept beside the chat, so it is still there after Android closed the app. It goes
 * wherever the chat goes, and is deleted with it.
 */
internal class Drafts(private val dir: File) {
    private val note = File(dir, "draft.json")

    val exists get() = note.isFile

    /** The text and the files to send along. */
    fun read(): Pair<String, List<String>>? = if (!note.isFile) null else runCatching {
        val j = JSONObject(note.readText())
        j.getString("text") to j.getJSONArray("files").let { a -> (0 until a.length()).map(a::getString) }
    }.getOrNull()

    /** How many pictures wait in [photos]. */
    val pictures get() = runCatching { JSONObject(note.readText()).getJSONArray("photos").length() }.getOrDefault(0)

    /** The pictures to send. Takes a moment: not for the main thread. */
    fun photos(): List<Photo> = runCatching {
        val a = JSONObject(note.readText()).getJSONArray("photos")
        (0 until a.length()).mapNotNull { n -> File(dir, a.getString(n)).takeIf { it.isFile }?.let { f -> photo(f.readBytes(), f.name) } }
    }.getOrDefault(emptyList())

    fun write(text: String, photos: List<Photo>, files: List<String>) {
        if (text.isBlank() && photos.isEmpty() && files.isEmpty()) { dir.listFiles()?.forEach { it.delete() }; dir.delete(); return }
        dir.mkdirs()
        for (p in photos) File(dir, p.name).let { if (!it.isFile) it.writeBytes(p.jpeg) }
        Linux.keepText(note, JSONObject().put("text", text).put("files", JSONArray(files)).put("photos", JSONArray(photos.map { it.name })).toString())
        val used = photos.map { it.name }.toSet() + note.name
        dir.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
    }

    companion object {
        const val FOLDER = ".draft"

        /** Pictures with a small copy to show; null when they can't be read. */
        fun photo(jpeg: ByteArray, name: String): Photo? = runCatching {
            Photo(jpeg, ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(jpeg))) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val long = maxOf(info.size.width, info.size.height)
                if (long > 240) d.setTargetSize((info.size.width * 240L / long).toInt().coerceAtLeast(1), (info.size.height * 240L / long).toInt().coerceAtLeast(1))
            }.let { it as Bitmap }, name)
        }.getOrNull()
    }
}
