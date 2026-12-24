package com.agentdock.app.linux

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream

/** One entry of a tar archive. [type] is the raw tar type: '0' file, '5' folder, '2' symlink, '1' hard link. */
data class TarEntry(val name: String, val type: Char, val mode: Int, val size: Long, val link: String, val time: Long = 0)

/** Reads a (decompressed) tar stream; enough for the official Ubuntu base image (ustar, GNU and pax names). */
object Tar {
    private const val BLOCK = 512

    /** Calls [onEntry] for each entry; its InputStream gives that entry's bytes and may be left unread. */
    fun read(input: InputStream, onEntry: (TarEntry, InputStream) -> Unit) {
        val head = ByteArray(BLOCK)
        var longName: String? = null
        var longLink: String? = null
        while (true) {
            if (!fill(input, head)) return
            if (head.all { it == 0.toByte() }) return
            checkSum(head)
            val size = number(head, 124, 12)
            val type = head[156].toInt().toChar().let { if (it == '\u0000') '0' else it }
            val body = Limited(input, size)
            when (type) {
                'L' -> longName = body.readBytes().decodeToString().trimEnd('\u0000')
                'K' -> longLink = body.readBytes().decodeToString().trimEnd('\u0000')
                'x' -> pax(body.readBytes()).let { p ->
                    p["path"]?.let { longName = it }
                    p["linkpath"]?.let { longLink = it }
                }
                'g' -> Unit
                else -> {
                    val prefix = if (text(head, 257, 5) == "ustar" && head[262] == 0.toByte()) text(head, 345, 155) else ""
                    val short = text(head, 0, 100)
                    val name = longName ?: if (prefix.isEmpty()) short else "$prefix/$short"
                    val entry = TarEntry(name, type, number(head, 100, 8).toInt() and 0xFFF, size, longLink ?: text(head, 157, 100), number(head, 136, 12))
                    longName = null
                    longLink = null
                    onEntry(entry, body)
                }
            }
            body.drain()
            skip(input, (BLOCK - size % BLOCK) % BLOCK)
        }
    }

    /** Writes an archive [read] understands. [time] is in seconds. */
    class Writer(private val out: java.io.OutputStream) {
        fun add(name: String, type: Char, mode: Int, time: Long, size: Long = 0, link: String = "", body: InputStream? = null) {
            if (name.toByteArray().size > 100) long('L', name)
            if (link.toByteArray().size > 100) long('K', link)
            head(name, type, mode, time, size, link)
            if (size > 0) copy(body!!, size)
        }

        /** Two empty blocks end the archive. */
        fun end() { out.write(ByteArray(BLOCK * 2)); out.flush() }

        private fun long(type: Char, value: String) {
            val b = value.toByteArray() + 0
            head("././@LongLink", type, 0, 0, b.size.toLong(), "")
            copy(b.inputStream(), b.size.toLong())
        }

        private fun head(name: String, type: Char, mode: Int, time: Long, size: Long, link: String) {
            val h = ByteArray(BLOCK)
            fun put(off: Int, len: Int, b: ByteArray) = b.copyInto(h, off, 0, minOf(len, b.size))
            fun number(off: Int, len: Int, v: Long) = put(off, len, v.toString(8).padStart(len - 1, '0').toByteArray())
            put(0, 100, name.toByteArray()); number(100, 8, mode.toLong()); number(108, 8, 0); number(116, 8, 0)
            number(124, 12, size); number(136, 12, time.coerceAtLeast(0)); h[156] = type.code.toByte(); put(157, 100, link.toByteArray())
            put(257, 8, "ustar  ".toByteArray())
            put(148, 8, "        ".toByteArray())
            put(148, 7, (h.sumOf { it.toInt() and 0xFF }.toString(8).padStart(6, '0') + "\u0000").toByteArray())
            out.write(h)
        }

        /** Always exactly [size] bytes: a file Claude is still writing to may have changed since it was measured. */
        private fun copy(body: InputStream, size: Long) {
            val buf = ByteArray(64 * 1024)
            var left = size
            while (left > 0) {
                val n = body.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (n < 0) { buf.fill(0); while (left > 0) { val k = minOf(left, buf.size.toLong()).toInt(); out.write(buf, 0, k); left -= k }; break }
                out.write(buf, 0, n); left -= n
            }
            out.write(ByteArray(((BLOCK - size % BLOCK) % BLOCK).toInt()))
        }
    }

    /** Where [name] lands under [root], or an error if it would end up outside it. */
    fun target(root: File, name: String): File {
        val parts = name.split('/').filter { it.isNotEmpty() && it != "." }
        if (".." in parts) throw IOException("Unsafe path in archive: $name")
        return parts.fold(root) { dir, p -> File(dir, p) }
    }

    private fun checkSum(h: ByteArray) {
        val want = number(h, 148, 8)
        var sum = 0L
        for (i in h.indices) sum += if (i in 148..155) 32 else (h[i].toInt() and 0xFF)
        if (sum != want) throw IOException("The archive is damaged")
    }

    private fun text(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun number(b: ByteArray, off: Int, len: Int): Long {
        if (b[off].toInt() and 0x80 != 0) { // GNU base-256, for very large values
            var v = (b[off].toInt() and 0x7F).toLong()
            for (i in off + 1 until off + len) v = (v shl 8) or (b[i].toInt() and 0xFF).toLong()
            return v
        }
        return text(b, off, len).trim().ifEmpty { "0" }.toLong(8)
    }

    /** pax records: "<length> <key>=<value>\n", where length counts the whole record in bytes. */
    private fun pax(b: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < b.size) {
            var sp = i
            while (sp < b.size && b[sp] != ' '.code.toByte()) sp++
            val len = String(b, i, sp - i, Charsets.US_ASCII).toIntOrNull() ?: break
            if (len <= 0 || i + len > b.size) break
            val rec = String(b, sp + 1, i + len - sp - 2, Charsets.UTF_8)
            out[rec.substringBefore('=')] = rec.substringAfter('=')
            i += len
        }
        return out
    }

    private fun fill(input: InputStream, buf: ByteArray): Boolean {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) if (n == 0) return false else throw EOFException("The archive ends early")
            n += r
        }
        return true
    }

    private fun skip(input: InputStream, count: Long) {
        var left = count
        val buf = ByteArray(BLOCK)
        while (left > 0) {
            val r = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (r < 0) throw EOFException("The archive ends early")
            left -= r
        }
    }

    private class Limited(private val src: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0) return -1
            val r = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (r < 0) throw EOFException("The archive ends early")
            left -= r
            return r
        }

        fun drain() {
            skip(src, left)
            left = 0
        }
    }
}
