package com.agentdock.app.chat

import org.json.JSONObject

/** A changed line: '+' added, '-' removed, ' ' unchanged around it. */
class DiffLine(val sign: Char, val text: String)

/** What was done to one file. [whole]: written from start to end, so all of it counts as new. */
class FileChange(val path: String, val lines: List<DiffLine>, val whole: Boolean = false) {
    val added = lines.count { it.sign == '+' }
    val removed = lines.count { it.sign == '-' }
}

/** Says in plain words what Claude does, and picks out the part worth looking at. */
object Words {
    private fun file(input: JSONObject): String =
        input.str("file_path").ifEmpty { input.str("notebook_path").ifEmpty { input.str("path") } }.replace('\\', '/').trimEnd('/').substringAfterLast('/')

    private fun site(url: String) = url.substringAfter("://").substringBefore('/').removePrefix("www.")

    fun step(name: String, input: JSONObject, done: Boolean): String {
        fun say(past: String, now: String, rest: String) = "${if (done) past else now} $rest".trim()
        val f = file(input)
        return when (name) {
            "Read" -> say("Read", "Reading", f)
            "Write" -> say("Wrote", "Writing", f)
            "Edit", "MultiEdit", "NotebookEdit" -> say("Changed", "Changing", f)
            "Bash", "PowerShell" -> input.str("description").ifEmpty { say("Ran", "Running", "a command") }
            "Grep" -> say("Searched for", "Searching for", "\"${input.str("pattern").take(40)}\"")
            "Glob", "LS" -> say("Looked for", "Looking for", "files")
            "WebSearch" -> say("Searched the web for", "Searching the web for", "\"${input.str("query").take(60)}\"")
            "WebFetch" -> say("Read", "Reading", site(input.str("url")))
            "Task", "Agent" -> say("Helper finished:", "Helper working:", input.str("description"))
            "TodoWrite", "TaskCreate", "TaskUpdate", "TaskList", "TaskGet" -> say("Updated", "Updating", "the to-do list")
            "AskUserQuestion" -> say("Asked", "Asking", "you a question")
            "ExitPlanMode" -> say("Made", "Making", "a plan")
            "EnterPlanMode" -> say("Started", "Starting", "to plan")
            else -> say("Used", "Using", name.substringAfterLast("__").replace('_', ' '))
        }
    }

    /** The question on the permission card. */
    fun ask(a: Ask): String {
        val f = file(a.input)
        return when (a.tool) {
            "Bash", "PowerShell" -> "Run this command?"
            "Write" -> "Save $f?"
            "Edit", "MultiEdit", "NotebookEdit" -> "Change $f?"
            "Read" -> "Read $f?"
            "WebFetch" -> "Open ${site(a.input.str("url"))}?"
            "WebSearch" -> "Search the web?"
            "ExitPlanMode" -> "Ready to go with this plan?"
            "AskUserQuestion" -> "Claude has a question"
            else -> "Allow ${a.title.replace('_', ' ')}?"
        }
    }

    /** What a request does that can't be taken back. */
    fun risks(a: Ask): List<Risk> = if (a.tool == "Bash" || a.tool == "PowerShell") Risks.of(a.input.str("command")) else emptyList()

    /** What "always" would mean for a request: [covers] says it line by line, with commands and folders in backticks. */
    class Always(val title: String, val covers: List<String>)

    /** Null when it isn't offered: by Claude Code, or here because the request can't be taken back. [quick]: the chat has no project. */
    fun always(a: Ask, quick: Boolean = false): Always? {
        val all = a.suggestions?.objects().orEmpty()
        if (all.isEmpty() || risks(a).isNotEmpty()) return null
        val covers = all.flatMap { s ->
            when (s.str("type")) {
                "setMode" -> listOf("Switches this chat to \"${mode(s.str("mode"))}\"")
                "addRules", "replaceRules" -> s.optJSONArray("rules")?.objects().orEmpty().map { Rules.says(it.str("toolName"), it.str("ruleContent")) }
                "addDirectories" -> s.optJSONArray("directories")?.let { d -> (0 until d.length()).map { "Working in `${d.optString(it)}`" } }.orEmpty()
                else -> listOf(s.str("type"))
            }
        }.distinct()
        if (all.any { it.str("type") == "setMode" }) return Always(if (all.any { it.str("mode") == "acceptEdits" }) "Allow all edits" else "Always allow", covers)
        val where = when (all.first().str("destination")) {
            "localSettings", "projectSettings" -> if (quick) " in this chat" else " in this project"
            "userSettings" -> " everywhere"
            "session" -> " until this chat is closed"
            else -> ""
        }
        return Always("Always allow$where", covers)
    }

    private val MODEL = Regex("\\b(?:Fable|Opus|Sonnet|Haiku) \\d+(?:\\.\\d+)*")

    /** The model that answers. Claude Code calls its own choice "Default" and names the model only in the line about it. */
    fun model(s: ChatState): String {
        val c = s.models.firstOrNull { it.value == s.model } ?: return if (s.model == "default") "Default" else s.model.replaceFirstChar(Char::uppercase)
        return (if (s.model == "default") MODEL.find(c.hint)?.value else null) ?: c.name.substringBefore(" (")
    }

    /** The text behind a step: the command, address or search, without the parts already shown as a diff. */
    fun detail(name: String, input: JSONObject): String = when (name) {
        "Bash", "PowerShell" -> input.str("command")
        "WebFetch" -> input.str("url")
        "WebSearch" -> input.str("query")
        "Grep" -> input.str("pattern")
        "Glob" -> input.str("pattern")
        "Read" -> input.str("file_path")
        "Task", "Agent" -> input.str("prompt")
        "TodoWrite" -> input.optJSONArray("todos")?.objects().orEmpty().joinToString("\n") {
            val mark = when (it.str("status")) { "completed" -> "[x] "; "in_progress" -> "[>] "; else -> "[ ] " }
            mark + it.str("content")
        }
        "Write", "Edit", "MultiEdit", "NotebookEdit", "ExitPlanMode", "AskUserQuestion" -> ""
        else -> if (input.length() == 0) "" else input.toString(2)
    }

    fun diff(name: String, input: JSONObject): List<DiffLine> = when (name) {
        "Write" -> input.str("content").trimEnd('\n').split('\n').map { DiffLine('+', it) }
        "Edit" -> change(input.str("old_string"), input.str("new_string"))
        "MultiEdit" -> input.optJSONArray("edits")?.objects().orEmpty().flatMap { change(it.str("old_string"), it.str("new_string")) }
        "NotebookEdit" -> input.str("new_source").split('\n').map { DiffLine('+', it) }
        else -> emptyList()
    }

    private val EDITS = setOf("Write", "Edit", "MultiEdit", "NotebookEdit")
    private val GAP = DiffLine(' ', "\u2026")

    /** All changes Claude made to files with its own tools, by file. */
    fun changes(items: List<Item>): List<FileChange> = items.filterIsInstance<ToolItem>().filter { it.name in EDITS && it.result != null && !it.failed }
        .groupBy { t -> t.input.str("file_path").ifEmpty { t.input.str("notebook_path") } }.filterKeys { it.isNotEmpty() }
        .map { (path, all) -> FileChange(path, all.map { diff(it.name, it.input) }.reduce { a, b -> a + GAP + b }, all.any { it.name == "Write" }) }

    /** Reads the output of "git diff". */
    fun gitChanges(text: String): List<FileChange> {
        val out = ArrayList<FileChange>()
        var path = ""
        var inside = false
        var lines = ArrayList<DiffLine>()
        fun name(raw: String) = raw.trimEnd('\t').trim('"').drop(2)
        fun flush() { if (path.isNotEmpty()) out += FileChange(path, lines); path = ""; lines = ArrayList(); inside = false }
        for (l in text.split('\n')) when {
            l.startsWith("diff --git ") -> { flush(); path = l.substringAfterLast(" b/").trim('"') }
            l.startsWith("@@") -> { if (inside) lines += GAP; inside = true }
            !inside -> if ((l.startsWith("--- ") || l.startsWith("+++ ")) && l.drop(4) != "/dev/null") path = name(l.drop(4))
            l.isNotEmpty() && l[0] in "+- " -> lines += DiffLine(l[0], l.drop(1))
        }
        flush()
        return out
    }

    /** Keeps up to two unchanged lines on each side, so the change can be placed. */
    fun change(old: String, new: String): List<DiffLine> {
        val a = if (old.isEmpty()) emptyList() else old.trimEnd('\n').split('\n')
        val b = if (new.isEmpty()) emptyList() else new.trimEnd('\n').split('\n')
        var top = 0
        while (top < a.size && top < b.size && a[top] == b[top]) top++
        var end = 0
        while (end < a.size - top && end < b.size - top && a[a.size - 1 - end] == b[b.size - 1 - end]) end++
        return a.subList(maxOf(0, top - 2), top).map { DiffLine(' ', it) } +
            a.subList(top, a.size - end).map { DiffLine('-', it) } +
            b.subList(top, b.size - end).map { DiffLine('+', it) } +
            a.subList(a.size - end, minOf(a.size, a.size - end + 2)).map { DiffLine(' ', it) }
    }

    private val ATTACHED = Regex("(?:^|\\n\\n)Attached files:((?:\\n- attachments/[^\\n]+)+)$")

    /** Splits a message into what was typed and the files that went along. */
    fun attached(text: String): Pair<String, List<String>> {
        val m = ATTACHED.find(text) ?: return text to emptyList()
        return text.substring(0, m.range.first) to m.groupValues[1].trim().lines().map { it.removePrefix("- ") }
    }

    val EFFORTS = listOf("low", "medium", "high", "xhigh", "max")

    fun effort(value: String) = when (value) {
        "default" -> "Default"
        "xhigh" -> "Extra high"
        else -> value.replaceFirstChar(Char::uppercase)
    }

    fun mode(value: String) = when (value) {
        "acceptEdits" -> "Accept edits"
        "plan" -> "Plan"
        "auto" -> "Auto"
        "dontAsk" -> "Don't ask"
        "bypassPermissions" -> "Allow everything"
        else -> "Ask first"
    }
}
