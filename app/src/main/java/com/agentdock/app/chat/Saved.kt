package com.agentdock.app.chat

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32

/**
 * A saved chat, as far as it was written when this was made. Claude Code's file can be hundreds of megabytes long, nearly all of it
 * pictures and copies the app never shows. So [newest] reads only its end, and [all] keeps what is shown in a small file beside it
 * and reads only what was added since. Claude Code's own file is never changed.
 */
internal class Saved(private val raw: File, private val keep: (String) -> String? = { null }) {
    private val short = File(raw.parentFile, raw.name.removeSuffix(".jsonl") + SHORT)
    private val end = raw.length()

    private fun log() = ChatLog("s", keep)

    /** Enough of the end to fill the screen, and whether that is already the whole chat. [first] is how many bytes to try first. */
    fun newest(first: Long = 1L shl 21): Pair<ChatLog, Boolean> {
        var size = first
        while (true) {
            val log = log()
            val from = maxOf(0L, end - size)
            lines(raw, from, end) { l, _ -> log.take(l) }
            log.done()
            if (from == 0L || size >= MOST || log.said() >= SCREEN) return log to (from == 0L)
            size *= 4
        }
    }

    /** The whole chat. */
    fun all(): ChatLog = synchronized(locks.computeIfAbsent(raw.path) { Any() }) {
        val (log, at) = runCatching { known() }.getOrNull() ?: run { short.delete(); log() to 0L }
        add(log, at)
        log.done()
        log
    }

    /** What the small file has, and up to where it goes. Null when it doesn't belong to this chat as it is now, or a picture is gone. */
    private fun known(): Pair<ChatLog, Long>? {
        if (!short.isFile) return null
        val log = log()
        var mark: JSONObject? = null
        lines(short, 0, short.length()) { l, _ -> mark = if (l.startsWith(MARK)) JSONObject(l) else { log.take(l); null } }
        val m = mark ?: return null // Writing it was cut off.
        val at = m.getLong("at")
        return if (m.getInt("v") != VERSION || log.lost || at !in 1..end || sum(at) != m.getLong("sum")) null else log to at
    }

    private fun add(log: ChatLog, from: Long) {
        var at = from
        var out: OutputStream? = null
        val ok = runCatching {
            lines(raw, from, end) { l, next ->
                val kept = log.take(l)
                if (next < 0) return@lines // Still being written: shown, but read again the next time.
                at = next
                if (kept != null) {
                    val o = out ?: BufferedOutputStream(FileOutputStream(short, true), 1 shl 16).also { out = it }
                    // A full phone must not keep the chat from being shown.
                    runCatching { o.write((kept.toString() + "\n").toByteArray()) }.onFailure { full = true }
                }
            }
            if (at > from) (out ?: FileOutputStream(short, true).also { out = it }).write("$MARK$VERSION,\"at\":$at,\"sum\":${sum(at)}}\n".toByteArray())
        }.isSuccess
        val closed = runCatching { out?.close() }.isSuccess
        if (!ok || !closed || full) short.delete()
    }
    private var full = false

    /** Of the last bytes before [at], to notice when the file was written anew. */
    private fun sum(at: Long): Long = RandomAccessFile(raw, "r").use { f ->
        val part = ByteArray(minOf(at, 256L).toInt())
        f.seek(at - part.size); f.readFully(part)
        CRC32().apply { update(part) }.value
    }

    companion object {
        const val SHORT = ".short"
        private const val VERSION = 2
        private const val MARK = "{\"v\":"
        private const val MOST = 1L shl 25
        /** Messages and texts that surely fill a screen. */
        private const val SCREEN = 8
        private val locks = ConcurrentHashMap<String, Any>()

        /** Gives each line between [from] and [to] with where the next one starts, or -1 for a last line without an end. One that [from] cuts in two is left out. */
        fun lines(f: File, from: Long, to: Long, each: (String, Long) -> Unit) {
            if (!f.isFile) return
            RandomAccessFile(f, "r").use { file ->
                var at = maxOf(0L, from - 1)
                var skip = from > 0
                file.seek(at)
                val part = ByteArray(1 shl 16)
                val line = ByteArrayOutputStream()
                while (at < to) {
                    val n = file.read(part, 0, minOf(part.size.toLong(), to - at).toInt())
                    if (n < 0) break
                    var start = 0
                    for (i in 0 until n) if (part[i] == '\n'.code.toByte()) {
                        if (!skip) { line.write(part, start, i - start); each(line.toString("UTF-8"), at + i + 1); line.reset() }
                        skip = false
                        start = i + 1
                    }
                    if (!skip) line.write(part, start, n - start)
                    at += n
                }
                if (line.size() > 0) each(line.toString("UTF-8"), -1)
            }
        }
    }
}
