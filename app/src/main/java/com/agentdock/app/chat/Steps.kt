package com.agentdock.app.chat

/** One place in the chat: a single thing, or everything Claude did between two texts. */
data class Place(val items: List<Item>) {
    /** Stays the same while more steps are added. */
    val key get() = items.first().key
    val isGroup get() = items.size > 1
}

/** Puts steps together that follow each other. Plans and questions stay by themselves, because they are for the person to read. */
object Steps {
    private val ALONE = setOf("ExitPlanMode", "AskUserQuestion")
    private val COMMANDS = setOf("Bash", "PowerShell")
    private val EDITS = setOf("Write", "Edit", "MultiEdit", "NotebookEdit")
    private val SEARCHES = setOf("Grep", "Glob", "LS", "WebSearch")

    private fun joins(i: Item) = i is ThoughtItem || i is ToolItem && i.name !in ALONE

    fun places(items: List<Item>): List<Place> {
        val out = ArrayList<Place>()
        var steps = ArrayList<Item>()
        fun close() { if (steps.isNotEmpty()) { out += Place(steps); steps = ArrayList() } }
        for (i in items) if (joins(i)) steps.add(i) else { close(); out += Place(listOf(i)) }
        close()
        return out
    }

    private fun full(p: String, folder: String) = p.trim().removePrefix("file://").let { if (it.startsWith("/")) it else "$folder/${it.removePrefix("./")}" }

    /**
     * Files Claude wrote for the person to look at, such as a page or a list, by the key of their step. Not source code, nothing outside
     * [folder], and none that a text to the same message names: it has a card there.
     */
    fun files(items: List<Item>, folder: String): Map<String, String> {
        val out = HashMap<String, String>()
        val seen = HashSet<String>()
        val texts = ArrayList<String>()
        for (i in items.asReversed()) when {
            i is UserItem && !i.queued -> { seen.clear(); texts.clear() }
            i is TextItem -> texts += i.text
            i is ToolItem && i.name == "Write" && i.result != null && !i.failed -> {
                val path = full(i.input.str("file_path"), folder)
                val name = path.substringAfterLast('/')
                if (path.startsWith("$folder/") && "/." !in path && '.' in name && !FileNames.isCode(name) && seen.add(path) && texts.none { name in it }) out[i.key] = path
            }
        }
        return out
    }

    /** Not those on the web, which are only links here. */
    private val PICTURE = Regex("(?m)^\\s*!\\[[^\\]]*]\\(<?(?!http)[^)>]+>?\\)")

    /**
     * The pictures Claude looked at that the person should see right away, by the key of their step. None where a text to the same message
     * shows a picture itself: that one is for the person, and the others were Claude's own checks. Nor the person's own. Of one that was
     * made anew several times, only the last. [folder] is where short names belong.
     */
    fun pictures(items: List<Item>, folder: String): Map<String, List<String>> {
        val out = HashMap<String, List<String>>()
        var turn = HashMap<String, List<String>>()
        val seen = HashSet<String>()
        var answered = false
        fun close() { if (!answered) out += turn; turn = HashMap(); seen.clear(); answered = false }
        // From the end, so the newest one counts.
        for (i in items.asReversed()) when {
            i is UserItem && !i.queued -> close()
            i is TextItem && "![" in i.text -> if (PICTURE.containsMatchIn(i.text)) answered = true
            i is ToolItem && i.pictures.isNotEmpty() && !i.failed -> {
                val path = i.input.str("file_path")
                if (path.isEmpty() || "/attachments/" !in full(path, folder) && seen.add(full(path, folder))) turn[i.key] = i.pictures
            }
        }
        close()
        return out
    }

    /** Says what a group was about, such as "12 commands, 2 files changed". */
    fun summary(items: List<Item>): String {
        val tools = items.filterIsInstance<ToolItem>()
        if (tools.isEmpty()) return "Thought about it"
        val (edits, others) = tools.partition { it.name in EDITS }
        fun path(t: ToolItem) = t.input.str("file_path").ifEmpty { t.input.str("notebook_path") }
        val good = edits.filter { !it.failed }
        val counted = listOf(
            Triple(others.count { it.name in COMMANDS }, "command", "commands"),
            Triple(good.distinctBy(::path).size, "file changed", "files changed"),
            Triple(others.filter { it.name == "Read" }.distinctBy(::path).size, "file read", "files read"),
            Triple(others.count { it.name in SEARCHES }, "search", "searches"),
            Triple(others.count { it.name == "WebFetch" }, "page read", "pages read"),
            Triple(others.count { it.name == "Task" || it.name == "Agent" }, "helper", "helpers"),
        ).filter { it.first > 0 }.map { (n, one, more) -> "$n ${if (n == 1) one else more}" }
        return if (counted.isEmpty()) "${tools.size} ${if (tools.size == 1) "step" else "steps"}"
        else if (counted.size <= 3) counted.joinToString(", ") else counted.take(2).joinToString(", ") + " and more"
    }

    /** The same thing done several times in a row counts as one line. Failed ones stay visible by themselves. */
    fun runs(items: List<Item>): List<List<Item>> {
        val out = ArrayList<ArrayList<Item>>()
        for (i in items) {
            val last = out.lastOrNull()?.last()
            if (last is ToolItem && i is ToolItem && last.result != null && i.result != null && last.failed == i.failed && last.name == i.name &&
                Words.step(last.name, last.input, true) == Words.step(i.name, i.input, true)) out.last().add(i)
            else out.add(arrayListOf(i))
        }
        return out
    }
}
