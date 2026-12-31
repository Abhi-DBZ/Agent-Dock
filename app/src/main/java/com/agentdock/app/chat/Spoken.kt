package com.agentdock.app.chat

/** Claude's answers as they are read aloud: one piece for each paragraph, without what only makes sense to the eye. */
object Spoken {
    /** What Claude said last to the newest message, or what went wrong. */
    fun answer(items: List<Item>): String {
        val turn = items.filterNot { it is UserItem && it.queued }.takeLastWhile { it !is UserItem }
        return listOfNotNull((turn.lastOrNull { it is TextItem } as? TextItem)?.text, (turn.lastOrNull() as? NoticeItem)?.takeIf { it.error }?.text).joinToString("\n\n")
    }

    /** Not [whole]: the first part, and where the rest is. */
    fun of(text: String, whole: Boolean = true): List<String> {
        val all = ArrayList<String>()
        for (b in Markdown.parse(text)) {
            val said = when (b) {
                is Block.Heading -> plain(b.text)
                is Block.Para -> plain(b.text)
                is Block.Bullet -> plain(b.text)
                is Block.Quote -> plain(b.text)
                is Block.Code -> "There is some code in the chat."
                is Block.Table -> "There is a table in the chat."
                is Block.Image, Block.Rule -> ""
            }
            if (said.any(Char::isLetterOrDigit) && said != all.lastOrNull()) all += said.chunked(LONGEST)
        }
        if (whole) return all
        var length = 0
        val first = all.takeWhile { p -> (length < ENOUGH).also { length += p.length } }
        return if (first.size == all.size) all else first + "The rest is in the chat."
    }

    private fun plain(text: String) = Markdown.inline(text).joinToString("") { s ->
        when {
            s.url != null && s.url == s.text -> "a link"
            // Of a path only the name of the file.
            Markdown.Style.CODE in s.styles && ' ' !in s.text -> s.text.trimEnd('/').substringAfterLast('/')
            else -> s.text
        }
    }.replace(SIGNS, "").replace(SPACE, " ").trim()

    /** Emoji, which voices would read out by their names. */
    private val SIGNS = Regex("[\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{1F000}-\\x{1FAFF}\\x{FE0F}]")
    private val SPACE = Regex("\\s+")
    /** Android's voices take at most 4000 letters at once. */
    private const val LONGEST = 3500
    private const val ENOUGH = 200
}
