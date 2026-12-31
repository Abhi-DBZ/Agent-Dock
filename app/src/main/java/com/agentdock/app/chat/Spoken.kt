package com.agentdock.app.chat

/** What is said aloud in a spoken conversation, without what only makes sense to the eye. */
object Spoken {
    /** Ends a message that was said, not typed. Claude knows what it means from [ABOUT]; nobody else gets to see it. */
    const val TAG = "<spoken/>"
    const val ABOUT = " A message that ends with $TAG was said aloud in a voice conversation, and your answer is read aloud while you write it. Talk like in a conversation then: " +
        "usually one to three short sentences, the most important first, without headings, lists, tables, code or links unless the user asks for them. " +
        "Before you do something that takes longer than a moment, say in a few words what you do. " +
        "Speech recognition may have got words wrong: go by what makes sense, and ask when it matters. Never mention the tag."

    /**
     * Finds what is new to say while Claude writes, sentence by sentence. What was there before, [items], stays unsaid.
     * Not [whole]: only the first part of each answer, and where the rest is.
     */
    class Reader(items: List<Item>, private val whole: () -> Boolean = { true }) {
        private val done = HashSet<String>()
        private val read = HashMap<String, Int>()
        private var length = 0
        private var cut = false

        init { silence(items) }

        /** Everything said so far is over with, and so is the rest of what Claude is just writing. */
        fun silence(items: List<Item>) { items.forEach { if (it is TextItem || it is NoticeItem) done += it.key } }

        /** The person said something new. */
        fun turn() { length = 0; cut = false }

        fun next(items: List<Item>): List<String> {
            val new = ArrayList<String>()
            for (i in items) {
                if (i.key in done) continue
                if (i is NoticeItem) { done += i.key; if (i.error) new += sentences(i.text) }
                if (i !is TextItem) continue
                val all = sentences(i.text, i.live)
                val n = read[i.key] ?: 0
                new += all.drop(n)
                read[i.key] = maxOf(n, all.size)
                if (!i.live) { done += i.key; read -= i.key }
            }
            if (whole()) return new
            return new.mapNotNull { s ->
                if (length < ENOUGH) s.also { length += s.length } else if (!cut) REST.also { cut = true } else null
            }
        }
    }

    /** [live]: more is to come, so what may still change is left out. */
    fun sentences(text: String, live: Boolean = false): List<String> {
        val all = ArrayList<String>()
        val blocks = Markdown.parse(text)
        blocks.forEachIndexed { n, b ->
            val open = live && n == blocks.lastIndex
            val said = when (b) {
                is Block.Heading -> b.text
                is Block.Para -> if (b.text.startsWith("|") && open) "" else b.text
                is Block.Bullet -> b.text
                is Block.Quote -> b.text
                is Block.Code -> { if (!open) all += "There is some code in the chat."; "" }
                is Block.Table -> { if (!open) all += "There is a table in the chat."; "" }
                is Block.Image, Block.Rule -> ""
            }
            val parts = split(plain(said))
            all += (if (open) parts.dropLast(1) else parts).filter { it.any(Char::isLetterOrDigit) }
        }
        return all
    }

    /** Into sentences. Very short ones go along with the next, very long ones are cut at a comma or a space. */
    private fun split(text: String): List<String> {
        val out = ArrayList<String>()
        val now = StringBuilder()
        for (s in text.split(END)) {
            if (now.isNotEmpty()) now.append(' ')
            now.append(s)
            if (now.length >= SHORT) { out += now.toString(); now.clear() }
        }
        if (now.isNotEmpty()) out += now.toString()
        return out.flatMap { s ->
            val parts = ArrayList<String>()
            var rest = s
            while (rest.length > LONGEST) {
                val at = rest.lastIndexOf(", ", LONGEST).takeIf { it > LONGEST / 2 }?.plus(1) ?: rest.lastIndexOf(' ', LONGEST).takeIf { it > 0 } ?: LONGEST
                parts += rest.take(at).trim(); rest = rest.drop(at).trim()
            }
            parts + rest
        }.filter { it.isNotBlank() }
    }

    private fun plain(text: String) = Markdown.inline(text).joinToString("") { s ->
        when {
            s.url != null && s.url == s.text -> "a link"
            // Of a path only the name of the file.
            Markdown.Style.CODE in s.styles && ' ' !in s.text -> s.text.trimEnd('/').substringAfterLast('/')
            else -> s.text
        }
    }.replace(SIGNS, "").replace("**", "").replace("`", "").replace(SPACE, " ").trim()

    private fun words(t: String) = t.lowercase().replace("'", "").replace("\u2019", "").split(NO_WORD).filter { it.isNotEmpty() }

    /** Whether the microphone only got what Claude is [saying] itself. */
    fun echo(heard: String, saying: String): Boolean {
        val said = words(saying).toSet()
        val h = words(heard)
        return h.isNotEmpty() && h.count { it in said } >= h.size * 0.7
    }

    /** Whether [heard] is enough to make Claude stop talking: more than a cough or a "hm". */
    fun interrupts(heard: String): Boolean = words(heard).filter { it !in NOISES }.let { it.size >= 2 || it.any(CALLS::contains) }

    /** Said only to make Claude stop talking; there is nothing to answer. */
    fun onlyStop(heard: String) = words(heard).filter { it !in NOISES }.joinToString(" ") in STOPS

    /** Emoji, which voices would read out by their names. */
    private val SIGNS = Regex("[\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{1F000}-\\x{1FAFF}\\x{FE0F}]")
    private val SPACE = Regex("\\s+")
    private val NO_WORD = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val END = Regex("(?<=[.!?\\x{2026}\\x{0964}])\\s+")
    private val NOISES = setOf("uh", "um", "hm", "hmm", "mm", "mhm", "ah", "oh", "er", "uhhuh")
    private val CALLS = setOf("stop", "wait", "no", "hey", "claude", "hold", "sorry", "actually", "what", "why")
    private val STOPS = setOf("stop", "stop it", "wait", "stop talking", "please stop", "okay stop", "ok stop", "be quiet", "quiet", "enough", "thats enough", "hold on", "hold on a second", "wait a second")
    private const val REST = "The rest is in the chat."
    private const val SHORT = 24
    private const val LONGEST = 280
    private const val ENOUGH = 200
}
