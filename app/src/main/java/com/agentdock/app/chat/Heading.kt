package com.agentdock.app.chat

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * What a saved chat is called, and how far its file was read to find out. Chats only ever grow at the end and can be a hundred
 * megabytes long, so [read] goes on where it stopped the last time.
 */
class Heading private constructor(
    val time: Long, val size: Long, private val at: Long,
    private val given: String?, private val made: String?, private val first: String?, val title: String?,
) {
    fun json(): JSONObject = JSONObject().put("time", time).put("size", size).put("at", at).put("given", given).put("made", made).put("first", first).put("title", title)

    /** Takes in one line after another. */
    private class Finder(var given: String?, var made: String?, var first: String?) {
        fun line(l: String) {
            runCatching {
                when {
                    l.contains("\"custom-title\"") -> JSONObject(l).let { if (it.str("type") == "custom-title") given = it.str("customTitle") }
                    l.contains("\"ai-title\"") -> JSONObject(l).let { if (it.str("type") == "ai-title") made = it.str("aiTitle") }
                    first == null && l.contains("\"user\"") -> JSONObject(l).let {
                        if (it.str("type") == "user" && !it.optBoolean("isMeta") && !it.optBoolean("isSidechain")) first = ChatLog.typed(it)?.let { (t, _) -> t.ifEmpty { "Photo" }.take(400) }
                    }
                }
            }
        }
        val title get() = if (first == null) null else (given?.ifBlank { null } ?: made?.ifBlank { null } ?: first)?.lineSequence()?.firstOrNull()?.take(80)
    }

    companion object {
        fun of(o: JSONObject): Heading {
            fun text(k: String) = if (o.has(k)) o.getString(k) else null
            return Heading(o.getLong("time"), o.getLong("size"), o.getLong("at"), text("given"), text("made"), text("first"), text("title"))
        }

        /** Reads what was added to [f] since [old], or all of it. */
        fun read(f: File, old: Heading?, time: Long = f.lastModified(), size: Long = f.length()): Heading = RandomAccessFile(f, "r").use { file ->
            fun continues(at: Long): Boolean { if (at !in 1..file.length()) return false; file.seek(at - 1); return file.read() == '\n'.code }
            val from = old?.takeIf { continues(it.at) }
            val found = Finder(from?.given, from?.made, from?.first)
            var at = from?.at ?: 0L
            file.seek(at)
            val part = ByteArray(1 shl 16)
            val line = ByteArrayOutputStream()
            while (true) {
                val n = file.read(part)
                if (n < 0) break
                var start = 0
                for (i in 0 until n) if (part[i] == '\n'.code.toByte()) {
                    line.write(part, start, i - start)
                    at += line.size() + 1
                    found.line(line.toString("UTF-8"))
                    line.reset()
                    start = i + 1
                }
                line.write(part, start, n - start)
            }
            // The last line may still be being written: it counts for now, and is read again the next time.
            val now = Finder(found.given, found.made, found.first).apply { if (line.size() > 0) line(line.toString("UTF-8")) }
            Heading(time, size, at, found.given, found.made, found.first, now.title)
        }
    }
}
