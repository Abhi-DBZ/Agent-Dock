package com.agentdock.app.chat

/** Finds what may be the name of a file in Claude's answers. Whether there is such a file is for the caller to check. */
object FileNames {
    private val NAME = Regex("[^\\n]*[^\\s/.][^\\n/]*\\.[A-Za-z0-9]{1,10}")
    private val PLAIN = Regex("(?<![\\w/.:~-])/(?:root|tmp|sdcard|home)/[^\\s`\"'<>|*)\\]]+")
    private val CODE = setOf("kt", "kts", "java", "py", "js", "mjs", "cjs", "ts", "tsx", "jsx", "vue", "svelte", "c", "h", "cc", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "swift", "dart", "lua",
        "sh", "bash", "ps1", "bat", "gradle", "toml", "yml", "yaml", "json", "jsonl", "xml", "css", "scss", "less", "sql", "properties", "ini", "cfg", "conf", "lock", "env", "pro", "map", "gitignore", "log")

    /** Source code is named all the time in a project, so there it gets no card. */
    fun isCode(name: String) = name.substringAfterLast('.', "").lowercase() in CODE

    private fun named(s: Markdown.Span): String? = s.text.trim().takeIf { Markdown.Style.CODE in s.styles && s.url == null && it.length < 400 && NAME.matches(it) }

    /** The one name a line consists of, if it is nothing else. */
    fun only(text: String): String? {
        val spans = Markdown.inline(text).filter { it.text.isNotBlank() }
        val s = spans.singleOrNull() ?: return null
        return named(s) ?: s.text.trim().takeIf { s.url == null && PLAIN.matches(it) }
    }

    /** Every name in a line, in order. */
    fun all(text: String): List<String> = Markdown.inline(text).flatMap { s ->
        named(s)?.let { listOf(it) } ?: if (s.url != null || Markdown.Style.CODE in s.styles) emptyList() else PLAIN.findAll(s.text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }.toList()
    }

    /** The lines of [blocks] that may name files. Not code, which is there to be read. */
    fun lines(blocks: List<Block>): List<String> = blocks.flatMap { b ->
        when (b) {
            is Block.Para -> listOf(b.text)
            is Block.Bullet -> listOf(b.text)
            is Block.Heading -> listOf(b.text)
            is Block.Quote -> listOf(b.text)
            is Block.Table -> b.rows.flatten()
            else -> emptyList()
        }
    }
}
