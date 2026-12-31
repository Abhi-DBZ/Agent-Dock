package com.agentdock.app.chat

/** Something a command does that can't be taken back. [title] in plain words, [about] what it hits, [parts] the words of the command that do it. */
class Risk(val title: String, val about: String, val parts: List<IntRange>)

/**
 * Finds the parts of a command that delete, overwrite or run something unknown. It helps the person look twice; that it
 * finds nothing doesn't mean a command is harmless.
 */
object Risks {
    private class Word(val text: String, val at: IntRange)

    private val WORD = Regex("""[^\s"'<>]+""")
    /** Where one command ends and the next begins. A line that ends in a backslash goes on. */
    private val ENDS = Regex("""&&|\|\||\\\r?\n|[;|&()`\n]""")
    /** Words that only start another command, which then follows them. */
    private val RUNNERS = setOf("sudo", "env", "time", "nohup", "nice", "ionice", "timeout", "command", "exec", "eval", "xargs", "parallel", "watch", "find", "fd",
        "bash", "sh", "zsh", "dash", "su", "then", "do", "else", "if", "while", "until", "!", "{", "proot", "setsid", "stdbuf", "busybox")
    private val DELETES = setOf("rm", "rmdir", "unlink", "shred")
    private val SHELLS = setOf("sh", "bash", "zsh", "dash", "python", "python3", "node", "perl", "ruby")
    private val LOADS = setOf("curl", "wget")

    private fun name(w: Word) = w.text.substringAfterLast('/').removePrefix("\\")

    fun of(command: String): List<Risk> {
        val out = ArrayList<Risk>()
        // One entry for each kind, however often it comes.
        fun add(title: String, about: String, parts: List<Word>) {
            val old = out.firstOrNull { it.title == title }
            val all = (old?.about?.split(", ").orEmpty() + about.split(", ")).filter { it.isNotEmpty() }.distinct()
            out.remove(old)
            out += Risk(title, all.joinToString(", "), old?.parts.orEmpty() + parts.map { it.at })
        }
        val pieces = ArrayList<List<Word>>()
        /** What stands before each piece: "|" when it reads what the one before it writes. */
        val before = ArrayList<String>()
        var from = 0
        var sign = ""
        val joined = ArrayList<Word>()
        fun words(a: Int, b: Int) = WORD.findAll(command.substring(a, b)).map { Word(it.value, a + it.range.first..a + it.range.last) }
        fun close() { pieces += joined.toList(); before += sign; joined.clear() }
        for (m in ENDS.findAll(command)) {
            joined += words(from, m.range.first)
            from = m.range.last + 1
            if (m.value.startsWith("\\")) continue
            close(); sign = m.value
        }
        joined += words(from, command.length); close()

        for ((n, all) in pieces.withIndex()) {
            val start = all.indexOfFirst { '=' !in it.text || it.text.startsWith("-") }
            if (start < 0) continue
            val piece = all.drop(start)
            val anywhere = name(piece[0]) in RUNNERS
            fun first(names: Set<String>) = if (anywhere) piece.indexOfFirst { name(it) in names } else if (name(piece[0]) in names) 0 else -1
            fun flags(after: Int) = piece.drop(after + 1).takeWhile { it.text.startsWith("-") }
            fun targets(after: Int) = piece.drop(after + 1).map { it.text }.filter { !it.startsWith("-") && it != "{}" && it != "+" && it != "\\" }

            val rm = first(DELETES)
            if (rm >= 0) add("Deletes files", few(targets(rm)), listOf(piece[rm]) + flags(rm))
            piece.firstOrNull { it.text == "-delete" }?.let { if (first(setOf("find")) >= 0) add("Deletes files", few(targets(0).take(1)), listOf(it)) }
            piece.firstOrNull { "rmtree(" in it.text || "os.remove(" in it.text || "rmtree" == it.text }?.let { add("Deletes files", "", listOf(it)) }

            val git = first(setOf("git"))
            if (git >= 0) git(piece.drop(git), ::add)

            val gh = first(setOf("gh"))
            if (gh >= 0) piece.drop(gh + 1).firstOrNull { it.text == "delete" }?.let { add("Deletes on GitHub", few(piece.drop(gh + 1).map { w -> w.text }.filter { w -> !w.startsWith("-") && w != "delete" }), listOf(piece[gh], it)) }

            val shell = first(SHELLS)
            if (shell >= 0) {
                // "curl ... | bash", "bash <(curl ...)" and "sh -c "$(curl ...)"".
                val piped = generateSequence(n) { it - 1 }.takeWhile { it > 0 && before[it] == "|" }.map { it - 1 }.firstOrNull { p -> pieces[p].any { name(it) in LOADS } }
                val inner = pieces.getOrNull(n + 1)?.takeIf { before[n + 1] == "(" && it.firstOrNull()?.let(::name) in LOADS }
                val load = piped?.let(pieces::get) ?: inner
                if (load != null) add("Runs something from the internet", few(load.map { it.text }.filter { "://" in it }.map { it.substringAfter("://").substringBefore('/') }), listOf(load.first { name(it) in LOADS }, piece[shell]))
            }

            val disk = first(setOf("dd", "mkfs", "wipefs", "truncate"))
            if (disk >= 0) add("Overwrites a file or disk", few(piece.map { it.text }.filter { it.startsWith("of=") }.map { it.drop(3) }), listOf(piece[disk]))
        }
        return out
    }

    private fun git(words: List<Word>, add: (String, String, List<Word>) -> Unit) {
        // "git -C folder push" and the like: the settings come before what to do.
        var i = 1
        while (i < words.size && words[i].text.startsWith("-")) i += if (words[i].text in setOf("-C", "-c", "--git-dir", "--work-tree")) 2 else 1
        val what = words.getOrNull(i) ?: return
        val rest = words.drop(i + 1)
        val flags = rest.filter { it.text.startsWith("-") }
        val names = rest.filter { !it.text.startsWith("-") }
        fun short(c: Char) = flags.firstOrNull { !it.text.startsWith("--") && c in it.text }
        fun long(vararg f: String) = flags.firstOrNull { w -> f.any { w.text == it || w.text.startsWith("$it=") } }
        when (what.text) {
            "push" -> {
                val to = names.getOrNull(0)?.text.orEmpty()
                val branch = names.getOrNull(1)?.text?.trimStart('+', ':').orEmpty()
                val where = listOf(to, if (branch.isEmpty()) "" else "branch $branch").filter { it.isNotEmpty() }.joinToString(", ")
                (long("--force", "--force-with-lease", "--mirror") ?: short('f') ?: names.drop(1).firstOrNull { it.text.startsWith("+") })?.let { add("Overwrites the history online", where, listOf(it)) }
                (long("--delete") ?: short('d') ?: names.drop(1).firstOrNull { it.text.startsWith(":") })?.let { add("Deletes a branch online", where, listOf(it)) }
            }
            "reset" -> long("--hard")?.let { add(LOSES, few(names.map { it.text }), listOf(what, it)) }
            "clean" -> (short('f') ?: long("--force"))?.let { add("Deletes files", "everything git doesn't know", listOf(what, it)) }
            "restore" -> if (long("--staged") == null && short('S') == null) add(LOSES, few(names.map { it.text }), listOf(what))
            "checkout", "switch" -> (long("--force", "--discard-changes") ?: short('f') ?: rest.firstOrNull { it.text == "--" || it.text == "." })?.let { add(LOSES, few(names.map { w -> w.text }), listOf(what, it)) }
            "stash" -> names.firstOrNull()?.takeIf { it.text in setOf("drop", "clear") }?.let { add(LOSES, "kept in the stash", listOf(what, it)) }
            "branch" -> (short('D') ?: long("--delete")?.takeIf { long("--force") != null })?.let { add("Deletes a branch", few(names.map { w -> w.text }), listOf(what, it)) }
            "rm" -> if (long("--cached") == null) add("Deletes files", few(names.map { it.text }), listOf(what))
            "filter-branch", "filter-repo" -> add("Rewrites the history", "", listOf(what))
        }
    }

    private const val LOSES = "Throws away changes"

    private fun few(names: List<String>) = names.distinct().let { if (it.size <= 4) it.joinToString(", ") else it.take(3).joinToString(", ") + ", ${it.size - 3} more" }
}
