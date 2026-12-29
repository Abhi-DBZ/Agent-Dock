package com.agentdock.app.data

import android.content.Context
import android.net.Uri
import com.agentdock.app.chat.Saved
import com.agentdock.app.linux.Linux
import com.agentdock.app.linux.Tar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Saves all chats and projects in one .tar.gz file and brings them back. The sign-in and Linux itself are left out:
 * the first is a secret, the second is downloaded again. Restoring only adds what is missing, so nothing on the phone is lost.
 */
class Backup(private val ctx: Context, private val scope: CoroutineScope, private val linux: Linux, private val extras: () -> JSONObject, private val useExtras: (JSONObject) -> Unit) {
    sealed interface State {
        data object Idle : State
        data class Working(val text: String) : State
        data class Done(val text: String, val failed: Boolean) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    fun close() { if (_state.value is State.Done) _state.value = State.Idle }

    fun save(to: Uri) = run("Saving") {
        val n = (ctx.contentResolver.openOutputStream(to, "wt") ?: throw IOException("The file could not be opened")).use { write(it) }
        "Saved $n files. Keep the backup somewhere safe: anyone who has it can read your chats."
    }

    fun restore(from: Uri) = run("Restoring") {
        val n = (ctx.contentResolver.openInputStream(from) ?: throw IOException("The file could not be opened")).use { read(it) }
        if (n == 0) "Everything in this backup is already on the phone." else "Brought back $n files. What was already on the phone is unchanged."
    }

    private fun run(what: String, work: () -> String) {
        if (_state.value is State.Working) return
        _state.value = State.Working(what)
        scope.launch(Dispatchers.IO) {
            _state.value = try { State.Done(work(), false) } catch (e: Exception) { State.Done("$what didn't work. ${e.message ?: "Try again."}", true) }
        }
    }

    internal fun write(out: OutputStream): Int {
        val gz = GZIPOutputStream(out, 64 * 1024)
        val tar = Tar.Writer(gz)
        val about = extras().put("agentdock", 1).toString().toByteArray()
        tar.add(ABOUT, '0', 420, System.currentTimeMillis() / 1000, about.size.toLong(), body = about.inputStream())
        var n = 0
        fun add(f: File, name: String) {
            if (f.name.startsWith(".l2s.")) return // Written where its link is.
            if (name.startsWith("chats/") && name.endsWith(Saved.SHORT)) return // Made anew from the chat.
            val path = f.toPath()
            val time = f.lastModified() / 1000
            if (Files.isSymbolicLink(path)) {
                val to = Files.readSymbolicLink(path).toString()
                if (!to.substringAfterLast('/').startsWith(".l2s.")) { tar.add(name, '2', 511, time, link = to); return }
            }
            if (f.isDirectory) {
                tar.add("$name/", '5', 493, time)
                f.listFiles().orEmpty().sortedBy { it.name }.forEach { add(it, "$name/${it.name}") }
            } else if (f.isFile && f.canRead()) {
                f.inputStream().use { tar.add(name, '0', if (f.canExecute()) 493 else 420, time, f.length(), body = it) }
                if (++n % 100 == 0) _state.value = State.Working("Saving: $n files")
            }
        }
        linux.projects.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.forEach { p ->
            add(p, "projects/${p.name}")
            linux.chatFolder(p.name).takeIf { it.isDirectory }?.let { add(it, "chats/${it.name}") }
        }
        tar.end()
        gz.finish()
        return n
    }

    internal fun read(input: InputStream): Int {
        var known = false
        var n = 0
        val folders = ArrayList<Pair<File, Long>>()
        try {
            Tar.read(GZIPInputStream(input, 64 * 1024).buffered(64 * 1024)) entry@{ e, body ->
                if (!known) {
                    val j = if (e.name == ABOUT) runCatching { JSONObject(body.readBytes().decodeToString()) }.getOrNull() else null
                    if (j?.has("agentdock") != true) throw IOException("This isn't an AgentDock backup.")
                    known = true
                    useExtras(j)
                    return@entry
                }
                val base = when (e.name.substringBefore('/')) { "projects" -> linux.projects; "chats" -> linux.savedChats; else -> return@entry }
                val f = Tar.target(base, e.name.substringAfter('/'))
                // A link in the archive must not lead a later file out of the folder.
                if (f == base || generateSequence(f.parentFile) { it.parentFile }.takeWhile { it != base }.any { Files.isSymbolicLink(it.toPath()) }) return@entry
                val there = Files.exists(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                when (e.type) {
                    '5' -> if (!there) { f.mkdirs(); folders += f to e.time }
                    '2' -> if (!there) { f.parentFile?.mkdirs(); Files.createSymbolicLink(f.toPath(), java.nio.file.Paths.get(e.link)) }
                    '0' -> if (!there) {
                        f.parentFile?.mkdirs()
                        val part = File(f.parentFile, ".restoring")
                        try {
                            part.outputStream().use { body.copyTo(it) }
                            if (e.mode and 64 != 0) part.setExecutable(true)
                            part.setLastModified(e.time * 1000)
                            if (!part.renameTo(f)) throw IOException("Could not save ${f.name}")
                        } finally { part.delete() }
                        if (++n % 100 == 0) _state.value = State.Working("Restoring: $n files")
                    }
                }
            }
        } catch (e: java.util.zip.ZipException) { throw IOException("This isn't an AgentDock backup.") }
        if (!known) throw IOException("This isn't an AgentDock backup.")
        folders.asReversed().forEach { (f, time) -> runCatching { Files.setLastModifiedTime(f.toPath(), FileTime.fromMillis(time * 1000)) } }
        return n
    }

    private companion object { const val ABOUT = "agentdock.json" }
}
