package com.agentdock.app.chat

import com.agentdock.app.linux.Linux
import org.json.JSONObject
import java.io.File

/** Something Claude may do without asking, as Claude Code keeps it in [file]. [folder]: it is a folder Claude may work in, not a rule. */
class Rule(val file: File, val where: String, val text: String, val folder: Boolean) {
    /** In plain words. The part in backticks is a command. */
    val says get() = if (folder) "Working in `$text`" else Rules.says(text.substringBefore('('), if ('(' in text) text.substringAfter('(').removeSuffix(")") else "")
}

/** What "always allow" stands for, and the list of what was allowed that way. */
object Rules {
    /** What a rule of Claude Code covers. [content] is the part in brackets. */
    fun says(tool: String, content: String): String {
        val c = content.trim()
        // "//folder" is a full path, a single "/" starts at the project.
        val path = if (c.startsWith("//")) c.drop(1) else c
        fun of(all: String, some: String) = if (c.isEmpty() || c == "*" || c == "**") all else "$some `$path`"
        return when (tool) {
            "Bash", "PowerShell" -> when {
                c.isEmpty() || c == "*" -> "Every command, without exception"
                c.endsWith(":*") -> "Every command that starts with `${c.dropLast(2)}`"
                c.endsWith(" *") && '*' !in c.dropLast(2) -> "Every command that starts with `${c.dropLast(2)}`"
                '*' in c -> "Every command like `$c`"
                else -> "Only the command `$c`"
            }
            "Edit", "Write", "MultiEdit", "NotebookEdit" -> of("Changing any file", "Changing files in")
            "Read" -> of("Reading any file", "Reading files in")
            "WebFetch" -> if (c.startsWith("domain:")) "Opening pages of `${c.removePrefix("domain:")}`" else of("Opening any web page", "Opening")
            "WebSearch" -> "Searching the web"
            else -> "Using " + tool.substringAfterLast("__").replace('_', ' ') + if (c.isEmpty()) "" else " with `$c`"
        }
    }

    private fun lists(j: JSONObject) = j.optJSONObject("permissions")?.let { p -> listOf(false to "allow", true to "additionalDirectories").map { (folder, k) -> Triple(folder, k, p.optJSONArray(k)) } }.orEmpty()

    /** Everything that was allowed for good, by project. Reads files: not for the main thread. */
    fun all(linux: Linux, name: (String) -> String): List<Rule> {
        val home = linux.projects.parentFile!!
        val files = listOf(File(home, ".claude/settings.json") to "Everywhere") + linux.projects.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }
            .flatMap { p -> listOf("settings.local.json", "settings.json").map { File(p, ".claude/$it") to name(p.name) } }
        return files.filter { it.first.isFile }.flatMap { (f, where) ->
            val j = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return@flatMap emptyList()
            lists(j).flatMap { (folder, _, a) -> (0 until (a?.length() ?: 0)).map { Rule(f, where, a!!.optString(it), folder) } }.filter { it.text.isNotBlank() }
        }
    }

    /** Takes one rule out; everything else in the file stays. False when that didn't work. */
    fun remove(r: Rule): Boolean = edit(r) { list -> list.filter { it != r.text } }
    fun restore(r: Rule): Boolean = edit(r) { list -> (list + r.text).distinct() }

    private fun edit(r: Rule, change: (List<String>) -> List<String>): Boolean = runCatching {
        val j = JSONObject(r.file.readText())
        val p = j.optJSONObject("permissions") ?: JSONObject().also { j.put("permissions", it) }
        val key = if (r.folder) "additionalDirectories" else "allow"
        val now = p.optJSONArray(key)?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
        p.put(key, org.json.JSONArray(change(now)))
        Linux.keepText(r.file, j.toString(2) + "\n")
        true
    }.getOrDefault(false)
}
