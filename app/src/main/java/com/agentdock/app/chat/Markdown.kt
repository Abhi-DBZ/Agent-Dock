package com.agentdock.app.chat

sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Para(val text: String) : Block
    data class Code(val lang: String, val text: String) : Block
    data class Bullet(val indent: Int, val marker: String, val text: String) : Block
    data class Quote(val text: String) : Block
    data class Table(val rows: List<List<String>>) : Block
    data object Rule : Block
    data class Image(val alt: String, val src: String) : Block
}

/** Splits Claude's replies (Markdown) into blocks. Copes with text that is still arriving. */
object Markdown {
    private val HEADING = Regex("^(#{1,6})\\s+(.*?)\\s*#*$")
    private val BULLET = Regex("^(\\s*)([-*+]|\\d{1,3}[.)])\\s+(.*)$")
    private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val FENCE = Regex("^\\s*(`{3,}|~{3,})\\s*([^`]*)$")
    private val TABLE_LINE = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

    private val IMAGE = Regex("^\\s*!\\[([^\\]]*)]\\(<?([^)>]+?)>?\\)\\s*$")

    fun parse(text: String): List<Block> {
        val out = ArrayList<Block>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += Block.Para(para.toString().trim())
            para.clear()
        }
        val lines = text.split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val fence = FENCE.find(line)
            if (fence != null) {
                flush()
                val mark = fence.groupValues[1]
                val indent = line.length - line.trimStart().length
                val body = ArrayList<String>()
                i++
                while (i < lines.size && !(lines[i].trim().startsWith(mark) && lines[i].trim().all { it == mark[0] })) {
                    val l = lines[i++]
                    body += l.drop(minOf(indent, l.length - l.trimStart().length))
                }
                i++
                out += Block.Code(fence.groupValues[2].trim(), body.joinToString("\n"))
                continue
            }
            val heading = HEADING.find(line)
            val bullet = BULLET.find(line)
            when {
                line.isBlank() -> flush()
                heading != null -> { flush(); out += Block.Heading(heading.groupValues[1].length, heading.groupValues[2]) }
                IMAGE.matches(line) -> { flush(); val (alt, src) = IMAGE.find(line)!!.destructured; out += Block.Image(alt, src) }
                RULE.matches(line) -> { flush(); out += Block.Rule }
                bullet != null -> {
                    flush()
                    val (space, mark, body) = bullet.destructured
                    out += Block.Bullet(minOf(space.replace("\t", "    ").length / 2, 4), if (mark[0].isDigit()) mark else "\u2022", body)
                }
                line.trimStart().startsWith(">") -> {
                    flush()
                    val t = line.trimStart().removePrefix(">").trim()
                    val last = out.lastOrNull()
                    if (last is Block.Quote && lines.getOrNull(i - 1)?.trimStart()?.startsWith(">") == true) out[out.lastIndex] = Block.Quote("${last.text}\n$t")
                    else out += Block.Quote(t)
                }
                '|' in line && lines.getOrNull(i + 1)?.let { '|' in it && TABLE_LINE.matches(it) } == true -> {
                    flush()
                    val rows = arrayListOf(cells(line))
                    i += 2
                    while (i < lines.size && '|' in lines[i]) rows += cells(lines[i++])
                    val width = rows[0].size
                    out += Block.Table(rows.map { r -> List(width) { r.getOrElse(it) { "" } } })
                    continue
                }
                // An indented line right after a list entry belongs to it.
                para.isEmpty() && line.startsWith("  ") && out.lastOrNull() is Block.Bullet && lines[i - 1].isNotBlank() -> {
                    val b = out.last() as Block.Bullet
                    out[out.lastIndex] = b.copy(text = "${b.text} ${line.trim()}")
                }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line) }
            }
            i++
        }
        flush()
        return out
    }

    private fun cells(line: String): List<String> {
        val t = line.trim().removePrefix("|").let { if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
        return t.split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }
    }

    enum class Style { PLAIN, BOLD, ITALIC, CODE, STRIKE, LINK }
    data class Span(val text: String, val styles: Set<Style>, val url: String? = null)

    private val INLINE = Regex(
        "(`+)(.+?)\\1" + "|\\[([^\\]\\n]+)\\]\\(([^)\\s]+)\\)" + "|\\*\\*(.+?)\\*\\*" + "|~~(.+?)~~" +
            "|(?<![*\\w])\\*([^*\\s](?:[^*]*[^*\\s])?)\\*(?![*\\w])" + "|(?<![_\\w])_([^_\\s](?:[^_]*[^_\\s])?)_(?![_\\w])" + "|(https?://[^\\s<>)\\]\"'`]+)",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** As it is read, without the signs for bold, links and the like. */
    fun plain(text: String) = inline(text).joinToString("") { if (it.url == null || it.url == it.text) it.text else "${it.text} (${it.url})" }

    fun inline(text: String, styles: Set<Style> = emptySet()): List<Span> {
        val out = ArrayList<Span>()
        var at = 0
        for (m in INLINE.findAll(text)) {
            if (m.range.first > at) out += Span(text.substring(at, m.range.first), styles)
            val g = m.groupValues
            when {
                g[2].isNotEmpty() -> out += Span(g[2], styles + Style.CODE)
                g[3].isNotEmpty() -> out += if (g[4].startsWith("http")) Span(g[3], styles + Style.LINK, g[4]) else Span(g[3], styles + Style.CODE)
                g[5].isNotEmpty() -> out += inline(g[5], styles + Style.BOLD)
                g[6].isNotEmpty() -> out += inline(g[6], styles + Style.STRIKE)
                g[7].isNotEmpty() -> out += inline(g[7], styles + Style.ITALIC)
                g[8].isNotEmpty() -> out += inline(g[8], styles + Style.ITALIC)
                else -> {
                    val url = g[9].trimEnd('.', ',', ';', ':', '!', '?', '*')
                    out += Span(url, styles + Style.LINK, url)
                    if (url.length < g[9].length) out += Span(g[9].substring(url.length), styles)
                }
            }
            at = m.range.last + 1
        }
        if (at < text.length) out += Span(text.substring(at), styles)
        return out
    }
}
