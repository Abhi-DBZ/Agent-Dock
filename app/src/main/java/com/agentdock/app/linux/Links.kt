package com.agentdock.app.linux

/** Finds web links in the terminal's text, joining the ones the narrow screen broke over several lines. */
object Links {
    private val START = Regex("https?://")
    /** Claude Code keeps a small margin, so a link that was cut may stop a little before the edge. */
    private const val MARGIN = 4

    /** Newest first, without repeats. */
    fun find(text: String, columns: Int): List<String> {
        val lines = text.split('\n').map { it.trimEnd() }
        val found = ArrayList<String>()
        lines.forEachIndexed { row, line ->
            for (m in START.findAll(line)) {
                var link = line.substring(m.range.first).takeWhile { !it.isWhitespace() }
                var atEnd = m.range.first + link.length == line.length
                var length = line.length
                var next = row + 1
                while (atEnd && length >= columns - MARGIN && next < lines.size) {
                    val more = lines[next]
                    val body = more.trimStart()
                    val part = body.takeWhile { !it.isWhitespace() }
                    if (part.isEmpty() || START.matchesAt(part, 0)) break
                    link += part
                    atEnd = part.length == body.length
                    length = more.length
                    next++
                }
                found += link.trimEnd('.', ',', ')', ']', '"', '\'', '>', ';', ':', '│', '|')
            }
        }
        return found.reversed().distinct()
    }
}
