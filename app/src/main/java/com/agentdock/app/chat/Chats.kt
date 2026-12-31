package com.agentdock.app.chat

import android.graphics.Bitmap
import com.agentdock.app.data.GitHub
import com.agentdock.app.data.Settings
import com.agentdock.app.linux.Linux
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A photo to send: a JPEG file, and a small picture of it to show. [name] is what it is called while it waits in a draft. */
class Photo(val jpeg: ByteArray, val preview: Bitmap, val name: String = "${UUID.randomUUID()}.jpg")

/**
 * One conversation. Claude Code runs without a screen and talks in JSON lines; this class passes them to [ChatLog]
 * and sends back what the person types or taps. The program may stop at any time while idle: the next message
 * starts it again and carries on with the same conversation.
 */
class Chat(val project: String, val id: String, private val owner: Chats) {
    private val log = ChatLog(keep = owner.linux::keepPicture)
    private val _state = MutableStateFlow(ChatState(loading = true))
    val state: StateFlow<ChatState> = _state
    private var run: Run? = null
    private var loaded = false
    private val drafts = Drafts(File(owner.linux.chatFolder(project), id + Drafts.FOLDER))
    /** Typed but not sent yet; kept while another screen is open, and by [keepDraft] also when the app is closed. */
    var draft = ""
    var draftPhotos: List<Photo> = emptyList()
    /** Files copied into the project to send along, as paths inside it. */
    var draftFiles: List<String> = emptyList()
    /** Pictures of a draft from before the app was closed still have to be read: [readPhotos]. */
    @Volatile var photosWait = false
        private set
    init { drafts.read()?.let { (text, files) -> draft = text; draftFiles = files; photosWait = drafts.pictures > 0 } }

    /** Adds the pictures of a kept draft to [draftPhotos]. Not for the main thread. */
    @Synchronized fun readPhotos() {
        if (!photosWait) return
        draftPhotos = drafts.photos() + draftPhotos
        photosWait = false
    }

    /** Writes the draft down, or takes the last one away when nothing is left of it. Not for the main thread. */
    fun keepDraft() {
        if (photosWait || gone || id in owner.deleted) return
        // One at a time, each with what is there now: an older draft must never be written over a newer one.
        synchronized(drafts) {
            runCatching { drafts.write(draft, draftPhotos, draftFiles) }
            owner.kept(this, drafts.exists)
        }
    }

    /** The same, on the side. */
    fun keepDraftSoon() { owner.scope.launch(Dispatchers.IO) { keepDraft() } }

    /** What to look for as soon as the chat is on screen, because the person came from a search. */
    val look = MutableStateFlow<String?>(null)

    private class Run(val process: Process) { val out = Channel<String>(Channel.UNLIMITED) }

    internal val file get() = File(owner.linux.chatFolder(project), "$id.jsonl")

    /** Where this chat's files were before it was moved into a project, and where they are now. */
    private val moved: Pair<String, String>? by lazy {
        runCatching { JSONObject(File(owner.linux.chatFolder(project), "$id.moved").readText()).let { it.str("from") to it.str("to") } }.getOrNull()
    }

    /** Today's path of a file named in this chat, which may be from before it was moved. */
    fun where(path: String): String {
        val (from, to) = moved ?: return path
        val p = path.removePrefix("file://")
        return if (p.startsWith("$from/")) to + p.removePrefix(from) else if (p.startsWith("/") || owner.linux.file(p, project) != null) path else "$to/$p"
    }

    /** What Claude may use has changed, so the program starts anew once it is done. */
    internal var renew = false

    /** Moved or removed: must not start again under its old name. */
    private var gone = false

    /** Ends the program for good and waits until it can no longer write to its files. Not for the main thread. */
    internal fun end() {
        val p = synchronized(this) { gone = true; run?.process }
        sleep()
        runCatching { p?.waitFor(8, java.util.concurrent.TimeUnit.SECONDS) }
    }

    private fun <T> change(block: ChatLog.() -> T): T {
        val before = _state.value
        val r: T
        synchronized(log) { r = log.block(); _state.value = log.snapshot() }
        owner.changed(this, before, _state.value)
        return r
    }

    /** Shows the saved messages and gets Claude Code ready, so the first answer comes quickly. */
    fun open() {
        owner.seen(id)
        owner.scope.launch(Dispatchers.IO) {
            val first = synchronized(this@Chat) { !loaded.also { loaded = true } }
            if (first) {
                change { update { it.copy(mode = owner.settings.chatMode, model = owner.settings.chatModel, effort = owner.settings.chatEffort, loading = true) } }
                // The newest messages come at once. All others are read on the side, so a long chat never holds up the screen.
                runCatching {
                    val saved = Saved(file, owner.linux::keepPicture)
                    val (newest, whole) = saved.newest()
                    if (whole || newest.said() > 0) change { adopt(newest); update { it.copy(loading = false, older = !whole) } }
                    if (!whole) saved.all().let { all -> change { adopt(all) } }
                }
                change { update { it.copy(loading = false, older = false) } }
            }
            synchronized(this@Chat) { start() }
        }
    }

    private fun start(): Run? {
        run?.let { return it }
        if (gone) return null
        val s = _state.value
        if (Chats.isQuick(project)) File(owner.linux.projects, project).mkdirs()
        val args = arrayListOf(
            "/root/.local/bin/claude", "-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose",
            "--include-partial-messages", "--permission-prompt-tool", "stdio", "--permission-mode", s.mode,
            "--replay-user-messages", "--append-system-prompt",
            Chats.ABOUT_THIS_CHAT + Spoken.ABOUT + moved?.let { (from, to) -> " This chat was moved into a project: files that were in $from are now in $to." }.orEmpty(),
        )
        if (s.model != "default") args += listOf("--model", s.model)
        args += if (file.isFile) listOf("--resume", id) else listOf("--session-id", id)
        val access = owner.access()
        if (access != null) { args[args.indexOf("--append-system-prompt") + 1] += GitHub.about(access); args.addAll(0, GitHub.WITH_ACCESS) }
        val process = try {
            owner.linux.process("/root/projects/$project", *args.toTypedArray())
        } catch (e: Exception) {
            change { notice("Claude could not start: ${e.message}", error = true); ended() }
            return null
        }
        val r = Run(process)
        run = r
        if (access != null) r.out.trySend(access.token)
        r.out.trySend(control("initialize").toString())
        // Not a start option: "default" would then only lead back to the level it started with.
        if (s.effort != "default") r.out.trySend(effortRequest(s.effort).toString())
        owner.scope.launch(Dispatchers.IO) { // to Claude Code
            runCatching {
                process.outputStream.bufferedWriter().use { w -> for (line in r.out) { w.write(line); w.write("\n"); w.flush() } }
            }
        }
        val problems = StringBuilder()
        owner.scope.launch(Dispatchers.IO) {
            runCatching { process.errorStream.bufferedReader().forEachLine { l -> synchronized(problems) { problems.append(l).append('\n'); if (problems.length > 4000) problems.delete(0, 2000) } } }
        }
        val lines = Channel<String>(256)
        owner.scope.launch(Dispatchers.IO) { // from Claude Code
            runCatching { process.inputStream.bufferedReader().useLines { l -> for (line in l) lines.send(line) } }
            lines.close()
        }
        owner.scope.launch(Dispatchers.Default) {
            for (first in lines) {
                val batch = arrayListOf(first)
                while (batch.size < 200) batch += lines.tryReceive().getOrNull() ?: break
                change {
                    for (line in batch) {
                        val m = runCatching { JSONObject(line) }.getOrNull() ?: continue
                        accept(m)?.let { r.out.trySend(it.toString()) }
                    }
                }
                sendDue()
                delay(40) // Text arrives in many tiny pieces; this redraws the chat about 25 times a second at most.
            }
            val code = runCatching { process.waitFor() }.getOrDefault(0)
            synchronized(this@Chat) {
                if (run !== r) return@launch // Closed on purpose.
                run = null
            }
            r.out.close()
            change {
                if (state.busy || code != 0 && state.items.isEmpty()) {
                    val why = synchronized(problems) { problems.toString().trim().lines().lastOrNull().orEmpty() }
                    notice("Claude stopped unexpectedly. Send a message to carry on." + if (why.isEmpty()) "" else "\n$why", error = true)
                }
                ended()
            }
        }
        return r
    }

    private fun post(vararg o: JSONObject) {
        owner.scope.launch(Dispatchers.IO) { synchronized(this@Chat) { start()?.out?.let { out -> o.forEach { out.trySend(it.toString()) } } } }
    }

    /** What waiting messages say, by their key, in case they are sent once more. */
    private val waiting = ConcurrentHashMap<String, JSONArray>()

    private fun message(item: UserItem, content: JSONArray) = JSONObject().put("type", "user").put("uuid", item.uuid)
        .put("message", JSONObject().put("role", "user").put("content", content)).put("parent_tool_use_id", JSONObject.NULL)

    private fun content(item: UserItem) = waiting[item.key] ?: JSONArray().put(JSONObject().put("type", "text").put("text", item.text))

    private fun sendDue() {
        for (item in synchronized(log) { log.takeDue() }) post(message(item, content(item)))
        if (waiting.isNotEmpty()) waiting.keys.retainAll(_state.value.items.filter { it is UserItem && it.queued }.map { it.key }.toSet())
    }

    private fun control(kind: String) = JSONObject().put("type", "control_request").put("request_id", UUID.randomUUID().toString())
        .put("request", JSONObject().put("subtype", kind))

    /** [photos] are JPEG files as bytes. [spoken]: said in a conversation, so Claude answers like in one. */
    fun send(text: String, photos: List<ByteArray>, spoken: Boolean = false) {
        val uuid = UUID.randomUUID().toString()
        val coded = photos.map { java.util.Base64.getEncoder().encodeToString(it) }
        val item = change { user(text.trim(), photos.size, coded.mapNotNull(owner.linux::keepPicture), uuid) }
        owner.scope.launch(Dispatchers.Default) {
            val content = JSONArray()
            coded.forEach {
                content.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64")
                    .put("media_type", "image/jpeg").put("data", it)))
            }
            if (text.isNotBlank()) content.put(JSONObject().put("type", "text").put("text", text.trim() + if (spoken) "\n\n" + Spoken.TAG else ""))
            if (item.queued) waiting[item.key] = content
            post(message(item, content))
        }
    }

    /** Takes back a message Claude hasn't read yet. When it is too late, the message simply stays. */
    fun cancel(message: UserItem) = takeBack(message, false)

    /** Takes it back to be changed: it comes in [ChatState.returned]. */
    fun edit(message: UserItem) = takeBack(message, true)

    /** The message box has what came back. */
    fun gotReturned() = change { gotReturned() }

    private fun takeBack(message: UserItem, edit: Boolean) {
        if (change { drop(message.uuid, edit) }) return
        val request = control("cancel_async_message").apply { getJSONObject("request").put("message_uuid", message.uuid) }
        change { askCancel(request.getString("request_id"), message.uuid, edit) }
        post(request)
    }

    /** Keeps a message Claude hasn't read yet until it is done with everything else. */
    fun readLater(message: UserItem) {
        val request = control("cancel_async_message").apply { getJSONObject("request").put("message_uuid", message.uuid) }
        change { askHold(request.getString("request_id"), message.uuid) }
        post(request)
    }

    /** Stops the running step, so Claude reads a waiting message at once. */
    fun readNow(message: UserItem) {
        val now = change { readNow(message.uuid) } ?: return
        post(*listOfNotNull(now.send?.let { message(it, content(it)) }, if (now.stop) control("interrupt") else null).toTypedArray())
    }

    /** Starts a new chat by itself, without a screen, working in [mode]. */
    internal fun begin(text: String, mode: String) {
        synchronized(this) { loaded = true }
        change { update { it.copy(mode = mode, model = owner.settings.chatModel, effort = owner.settings.chatEffort, loading = false) } }
        send(text, emptyList())
    }

    private fun reply(ask: Ask, answer: JSONObject) {
        change { answered(ask.id) }
        post(JSONObject().put("type", "control_response")
            .put("response", JSONObject().put("subtype", "success").put("request_id", ask.id).put("response", answer)))
    }

    fun allow(ask: Ask, always: Boolean = false) {
        val answer = JSONObject().put("behavior", "allow").put("updatedInput", ask.input)
        if (always && ask.suggestions != null) {
            answer.put("updatedPermissions", ask.suggestions)
            ask.suggestions.objects().firstOrNull { it.str("type") == "setMode" }?.let { m -> change { update { it.copy(mode = m.str("mode")) } } }
        }
        reply(ask, answer)
    }

    /** [instead] is what the person wrote about it. */
    fun deny(ask: Ask, instead: String = "") = reply(ask, JSONObject().put("behavior", "deny")
        .put("message", if (instead.isNotBlank()) ChatLog.NO + instead.trim() else if (ask.isPlan) "The user wants to keep planning. Ask what to change." else "The user said no to this. Ask what they would like instead."))

    /** Answers Claude's questions: question text to the chosen label(s) or typed text. */
    fun answer(ask: Ask, answers: Map<String, String>) = reply(ask, JSONObject().put("behavior", "allow")
        .put("updatedInput", JSONObject(ask.input.toString()).put("answers", JSONObject(answers))))

    fun stop() = post(control("interrupt"))

    fun setMode(mode: String) {
        val request = control("set_permission_mode").apply { getJSONObject("request").put("mode", mode) }
        change { askMode(request.getString("request_id"), mode) }
        // Plan and Don't ask are for one chat; the others are also what the next chat starts with.
        if (mode != "plan" && mode != "dontAsk") owner.settings.chatMode = mode
        post(request)
    }

    fun setModel(model: String) {
        change { update { it.copy(model = model) } }
        owner.settings.chatModel = model
        post(control("set_model").apply { getJSONObject("request").put("model", if (model == "default") JSONObject.NULL else model) })
    }

    /** Works in the middle of a chat too, from the next step Claude takes. */
    fun setEffort(effort: String) {
        change { update { it.copy(effort = effort) } }
        owner.settings.chatEffort = effort
        post(effortRequest(effort))
    }

    private fun effortRequest(effort: String) = control("apply_flag_settings").apply {
        getJSONObject("request").put("settings", JSONObject().put("effortLevel", if (effort == "default") JSONObject.NULL else effort))
    }

    /** Looks up the account's limits; the answer comes in [ChatState.limits]. It costs none of the limit. */
    fun askUsage() {
        val request = control("get_usage")
        change { askUsage(request.getString("request_id")) }
        post(request)
    }

    /** Ends the program; the conversation stays and can be carried on. */
    fun sleep() {
        val r = synchronized(this) { run.also { run = null } } ?: return
        r.out.trySend(control("interrupt").toString())
        r.out.close() // Claude Code finishes by itself when nothing more can come.
        change { ended() }
        owner.scope.launch(Dispatchers.IO) {
            delay(3000)
            runCatching { r.process.exitValue() }.onFailure { r.process.destroy(); delay(1000); r.process.destroyForcibly() }
        }
    }
}

/** What a chat in a list is up to. [DONE] stays until the chat is opened. */
enum class Doing(val colour: Long) {
    WORKING(0xFF34B25F), WAITING(0xFF4A90F2), DONE(0xFFF28C28);
    companion object {
        fun of(state: ChatState?, done: Boolean): Doing? = when {
            state?.asks?.isNotEmpty() == true -> WAITING
            state?.busy == true -> WORKING
            done -> DONE
            else -> null
        }
    }
}

/** Where a search found something in a chat: a short piece of the text, with what was looked for at [at]. */
class Match(val text: String, val at: IntRange, val query: String)

/** [found] is set in the results of a search that found it in what was written, not in the name. */
class PastChat(val project: String, val id: String, val title: String, val time: Long, val found: Match? = null)

/** All conversations that are open. Lives with the app, so Claude keeps working when the screen is left. */
class Chats(
    val linux: Linux, val settings: Settings, val scope: CoroutineScope,
    private val onWaiting: (Chat, finished: Boolean) -> Unit, private val onBusy: () -> Unit,
    private val onScreen: () -> Chat?, private val onAnswered: (Chat) -> Unit = {}, private val onPushed: (Chat) -> Unit = {},
    internal val access: () -> GitHub.Access? = { null },
) {
    private val _open = MutableStateFlow<Map<String, Chat>>(emptyMap())
    /** The open conversation of each project. */
    val open: StateFlow<Map<String, Chat>> = _open

    private val _done = MutableStateFlow<Set<String>>(emptySet())
    /** Ids of chats Claude finished while another screen was open, and that nobody has looked at since. */
    val done: StateFlow<Set<String>> = _done
    internal fun seen(id: String) = _done.update { it - id }

    fun working() = _open.value.values.count { it.state.value.busy }

    fun current(project: String) = _open.value[project] ?: fresh(project)
    fun fresh(project: String) = put(Chat(project, UUID.randomUUID().toString(), this))
    fun past(project: String, id: String) = _open.value[project]?.takeIf { it.id == id } ?: put(Chat(project, id, this))

    /**
     * A chat that needs no project first. It gets a folder of its own, so several can work at the same time.
     * One that nobody has written in yet is used again.
     */
    fun quick(): Chat {
        _open.value.values.firstOrNull { isQuick(it.project) && it.state.value.items.isEmpty() && !it.file.isFile }?.let { return it }
        val chat = put(unsent() ?: UUID.randomUUID().toString().let { Chat(QUICK + it.take(8), it, this) })
        File(linux.projects, chat.project).mkdirs()
        if (!tidied) { tidied = true; scope.launch(Dispatchers.IO) { runCatching { tidy() } } }
        return chat
    }

    /** The new chat somebody was writing in when the app was closed. */
    private fun unsent(): Chat? {
        val (project, id) = settings.unsent.split('/').takeIf { it.size == 2 } ?: return null
        val folder = linux.chatFolder(project)
        return if (isQuick(project) && File(folder, id + Drafts.FOLDER).isDirectory && !File(folder, "$id.jsonl").isFile) Chat(project, id, this) else null
    }

    /** Remembers which new chat has a draft: until something is sent, no list has it. */
    internal fun kept(chat: Chat, some: Boolean) {
        if (!isQuick(chat.project)) return
        val name = "${chat.project}/${chat.id}"
        if (some && !chat.file.isFile) settings.unsent = name else if (settings.unsent == name) settings.unsent = ""
    }

    /** Ids of chats that were deleted: what was typed in them must not come back. */
    internal val deleted: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Runs a scheduled request in a chat of its own. */
    fun scheduled(name: String, prompt: String, mode: String): Chat {
        val id = UUID.randomUUID().toString()
        val chat = put(Chat(QUICK + id.take(8), id, this))
        File(linux.projects, chat.project).mkdirs()
        runCatching { rename(chat.project, id, name) }
        chat.begin(prompt, mode)
        return chat
    }

    /** An open or saved chat, or null when there is none by that name. */
    fun find(project: String, id: String): Chat? {
        _open.value[project]?.takeIf { it.id == id }?.let { return it }
        if (project !in linux.projects.list().orEmpty() || !Regex("[0-9A-Za-z-]+").matches(id)) return null
        return if (File(linux.chatFolder(project), "$id.jsonl").isFile) past(project, id) else null
    }

    /** Whether [find] would give a chat. Reads the disk. */
    fun isThere(project: String, id: String) = _open.value[project]?.id == id || Regex("[0-9A-Za-z-]+").matches(id) && File(linux.chatFolder(project), "$id.jsonl").isFile

    private var tidied = false

    /** Removes the empty folders of chats that were opened but never written in. A folder with files in it stays. */
    private fun tidy() = linux.projects.listFiles().orEmpty().filter { isQuick(it.name) }.forEach {
        if (it.name !in _open.value && chatFiles(it.name).isEmpty() && !settings.unsent.startsWith(it.name + "/")) it.delete()
    }

    private fun put(chat: Chat): Chat {
        close(chat.project)
        _open.value += chat.project to chat
        return chat
    }

    /** The screen was left: a chat with nothing to do gives its memory back. */
    fun leave(chat: Chat) {
        if (chat.state.value.busy) return
        chat.sleep()
        if (chat.state.value.items.any { it is UserItem && it.queued }) return // Its unsent messages are only here.
        if (isQuick(chat.project) && chat.state.value.items.isNotEmpty()) _open.update { if (it[chat.project] === chat) it - chat.project else it }
    }

    fun close(project: String) {
        val chat = _open.value[project]
        chat?.sleep()
        _open.value -= project
        chat?.let { seen(it.id) } // Stopped on purpose, not finished.
        onBusy()
    }

    fun close(project: String, id: String) { if (_open.value[project]?.id == id) close(project) }

    /** GitHub was connected, disconnected or switched for Claude: chats take that up with their next message. */
    fun renew() = _open.value.values.forEach { if (it.state.value.busy) it.renew = true else it.sleep() }

    fun closeAll() = _open.value.keys.toList().forEach(::close)

    internal fun changed(chat: Chat, before: ChatState, now: ChatState) {
        if (before.busy != now.busy) onBusy()
        if (_open.value[chat.project] !== chat) return
        if (pushed(before, now)) onPushed(chat)
        if (now.limits !== before.limits && !now.limits.isNullOrEmpty()) settings.setLimits(now.limits)
        val finished = before.busy && !now.busy
        if (now.busy && !before.busy) seen(chat.id)
        if (finished && onScreen() !== chat) { _done.update { it + chat.id }; leave(chat) }
        if (finished && chat.renew) { chat.renew = false; chat.sleep() }
        val ask = now.asks.firstOrNull()?.id
        val old = before.asks.firstOrNull()?.id
        if (old != null && ask != old) onAnswered(chat)
        if (ask != null && ask != old) onWaiting(chat, false)
        else if (finished && now.items.lastOrNull { it !is UserItem || !it.queued } !is UserItem) onWaiting(chat, true)
    }

    /**
     * Moves a chat that has no project into [target], with its files. A new project takes over the chat's folder; in one
     * that is there already the files get a folder of their own, so nothing is overwritten. Not for the main thread.
     */
    fun move(project: String, target: String, title: String) {
        if (!isQuick(project) || isQuick(target) || Linux.projectName(target) != target) throw IOException("This chat can't be moved there")
        val chat = _open.value[project]
        if (chat?.state?.value?.busy == true) throw IOException("Claude is still working in this chat")
        chat?.end()
        _open.update { it - project }
        val from = File(linux.projects, project)
        val into = File(linux.projects, target)
        var place = target
        if (into.exists() && from.list().isNullOrEmpty()) from.delete()
        else {
            if (into.exists()) {
                val name = Linux.projectName(title) ?: "chat"
                place = "$target/" + generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name-$it" }.first { it !in into.list().orEmpty() }
            }
            if (from.exists()) linux.moveFolder(project, place) else into.mkdirs()
        }
        val old = linux.chatFolder(project)
        val new = linux.chatFolder(target).apply { mkdirs() }
        val note = JSONObject().put("from", "/root/projects/$project").put("to", "/root/projects/$place").toString()
        for (f in old.listFiles().orEmpty()) {
            val to = File(new, f.name)
            if (f.name.endsWith(".jsonl")) File(new, f.name.removeSuffix(".jsonl") + ".moved").writeText(note)
            if (!to.exists()) Files.move(f.toPath(), to.toPath())
            else if (f.isDirectory) { // What Claude noted down for itself joins the project's own notes.
                for (m in f.listFiles().orEmpty()) {
                    val there = File(to, m.name)
                    if (!there.exists()) Files.move(m.toPath(), there.toPath())
                    else if (m.name == "MEMORY.md") { there.appendText("\n" + m.readText()); m.delete() }
                }
                f.delete()
            }
        }
        old.delete() // Only when it is empty.
    }

    /** Saved conversations of a project, newest first. Reads files: not for the main thread. */
    fun saved(project: String): List<PastChat> =
        list(chatFiles(project).map { project to it })

    /** Saved conversations of the whole app, newest first, but those in [first] before all others. Reads files: not for the main thread. */
    fun recent(limit: Int = Int.MAX_VALUE, first: Set<String> = emptySet()): List<PastChat> = list(linux.projects.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }
        .flatMap { p -> chatFiles(p.name).map { p.name to it } }.distinctBy { it.second.path }, limit, first)

    private fun chatFiles(project: String) = linux.chatFolder(project).listFiles().orEmpty().filter { it.name.endsWith(".jsonl") }

    private fun list(files: List<Pair<String, File>>, limit: Int = Int.MAX_VALUE, first: Set<String> = emptySet()) = files.map { Triple(it.first, it.second, it.second.lastModified()) }
        .sortedByDescending { it.third }.sortedByDescending { it.second.name.removeSuffix(".jsonl") in first }.asSequence()
        .mapNotNull { (project, f, time) -> titleOf(f)?.let { PastChat(project, f.name.removeSuffix(".jsonl"), renamed(f) ?: it, time) } }.take(limit).toList().also { keepTitles() }

    /** Chats among [from] with [query] in their name or in what was written. Reads files: not for the main thread. */
    fun search(from: List<PastChat>, query: String): List<PastChat> = from.mapNotNull { p ->
        if (p.title.contains(query, ignoreCase = true) || !isQuick(p.project) && p.project.contains(query, ignoreCase = true)) return@mapNotNull p
        if (query.length < 3) null else runCatching { mention(File(linux.chatFolder(p.project), "${p.id}.jsonl"), query) }.getOrNull()?.let { PastChat(p.project, p.id, p.title, p.time, it) }
    }

    private val titles by lazy {
        val known = ConcurrentHashMap<String, Heading>()
        runCatching { JSONObject(settings.titles).let { o -> o.keys().forEach { k -> known[k] = Heading.of(o.getJSONObject(k)) } } }
        known
    }
    @Volatile private var learned = false

    /** A saved chat's own title, or null when nobody wrote in it. Only what was added since the last look is read. */
    fun titleOf(f: File): String? {
        val time = f.lastModified()
        val size = f.length()
        val old = titles[f.path]
        if (old != null && old.time == time && old.size == size) return old.title
        return (runCatching { Heading.read(f, old, time, size) }.getOrNull() ?: return null).also { titles[f.path] = it; learned = true }.title
    }

    /** Remembers the titles for the next start of the app. */
    private fun keepTitles() {
        if (!learned) return
        learned = false
        settings.titles = JSONObject().apply { titles.forEach { (k, v) -> if (File(k).isFile) put(k, v.json()) else titles.remove(k) } }.toString()
    }

    private val _all = MutableStateFlow<List<PastChat>?>(null)
    /** Every saved chat, newest first, as of the last [refresh]; null before the first one. */
    val all: StateFlow<List<PastChat>?> = _all

    /** Brings [all] up to date. Reads files: not for the main thread. */
    @Synchronized fun refresh() { _all.value = recent() }

    fun title(chat: Chat): String? = renamed(chat.file) ?: chat.file.takeIf { it.isFile }?.let(::titleOf)

    /** Gives a chat a name of the person's own. An empty one brings the automatic title back. Writes a file: not for the main thread. */
    fun rename(chat: Chat, name: String) = rename(chat.project, chat.id, name)

    fun rename(project: String, id: String, name: String) {
        val f = nameFile(File(linux.chatFolder(project), "$id.jsonl"))
        val clean = name.replace(Regex("\\s+"), " ").trim().take(80)
        if (clean.isEmpty()) f.delete() else {
            f.parentFile?.mkdirs(); f.writeText(clean)
            _all.update { l -> l?.map { if (it.id == id) PastChat(it.project, id, clean, it.time) else it } }
        }
    }

    /** The name is kept beside the chat, because Claude Code may be writing to the chat's own file. */
    private fun nameFile(chat: File) = File(chat.parentFile, chat.name.removeSuffix(".jsonl") + ".title")

    private fun renamed(chat: File) = runCatching { nameFile(chat).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.ifEmpty { null }

    fun delete(project: String, id: String) {
        deleted += id
        close(project, id)
        _all.update { l -> l?.filterNot { it.id == id } }
        if (id in settings.pinned.value) settings.setPinned(settings.pinned.value - id)
        if (isQuick(project)) { linux.deleteProject(project); return }
        val dir = linux.chatFolder(project)
        File(dir, "$id.jsonl").delete()
        File(dir, "$id.title").delete()
        File(dir, "$id.moved").delete()
        File(dir, id + Saved.SHORT).delete()
        linux.delete(File(dir, id + Drafts.FOLDER))
        File(dir, id).takeIf { it.isDirectory }?.let(linux::delete)
    }

    companion object {
        private const val QUICK = "chat-"
        internal const val ABOUT_THIS_CHAT = "The user reads this in AgentDock, a chat app on an Android phone. It can show pictures: " +
            "put ![short description](/absolute/path/to/picture.png) on a line of its own. PNG, JPEG, WebP and GIF files work, SVG does not. MP4 and WebM videos play there the same way. Once an answer shows one, pictures you only looked at stay folded away, so show every one the user should see. " +
            "When the user should look at a picture or choose between some, show them that way as soon as they are ready, before you wait for anything else. " +
            "When your answer names a file you made by its full path in backticks, best on a line of its own, the user gets a card there to open it, save it to Downloads or share it. " +
            "So name each finished file that way, and don't copy it to the phone's folders or explain where to look for it. " +
            "New messages from the user reach you only between two steps. So run a command that may take longer than a minute, like a build, a download or " +
            "waiting for another service, in the background, and look at it again after waits of at most 30 seconds. Don't end your turn while you still need it, " +
            "because the app may then stop everything you started."

        private val PUSH = Regex("\\bgit\\b[^\\n;|&]*\\bpush\\b")

        /** Whether Claude has just finished a command that pushes with git. */
        internal fun pushed(before: ChatState, now: ChatState): Boolean = now.busy && now.items.takeLast(12).any { t ->
            t is ToolItem && t.name == "Bash" && t.result != null && !t.failed && PUSH.containsMatchIn(t.input.str("command")) &&
                before.items.any { it.key == t.key && it is ToolItem && it.result == null }
        }

        /** The first place where [query] is in something the person or Claude wrote, not only in a file or a command. */
        fun mention(f: File, query: String): Match? = f.useLines { lines ->
            lines.firstNotNullOfOrNull { l ->
                if (!l.contains(query, ignoreCase = true)) return@firstNotNullOfOrNull null
                val m = runCatching { JSONObject(l) }.getOrNull() ?: return@firstNotNullOfOrNull null
                val said = when {
                    ChatLog.HIDDEN.any(m::optBoolean) -> emptyList()
                    m.str("type") == "user" -> listOfNotNull(ChatLog.typed(m)?.first)
                    m.str("type") == "assistant" -> m.optJSONObject("message")?.optJSONArray("content")?.objects().orEmpty().filter { it.str("type") == "text" }.map { it.str("text") }
                    else -> emptyList()
                }
                said.firstOrNull { it.contains(query, ignoreCase = true) }?.let { around(it, query) }
            }
        }

        /** The words of [text] around [query], on one line and without the signs for bold and the like. */
        private fun around(text: String, query: String): Match {
            val at = text.indexOf(query, ignoreCase = true)
            var from = maxOf(0, at - 30)
            if (from > 0) text.indexOfAny(charArrayOf(' ', '\n'), from).let { if (it in from until at) from = it + 1 }
            val piece = text.substring(from, minOf(text.length, at + query.length + 90))
            fun plain(s: String) = s.replace(Regex("[*#`|]+"), "").replace(Regex("\\s+"), " ").trim()
            // Someone who looks for such a sign wants to see it.
            val clean = plain(piece).takeIf { it.contains(query, ignoreCase = true) } ?: piece.replace(Regex("\\s"), " ")
            val shown = if (from > 0) "\u2026$clean" else clean
            val i = shown.indexOf(query, ignoreCase = true)
            return Match(shown, if (i < 0) IntRange.EMPTY else i until i + query.length, query)
        }
        private val QUICK_NAME = Regex("chat-[0-9a-f]{8}")

        /** Whether a project folder belongs to a chat that was started without a project. */
        fun isQuick(project: String) = QUICK_NAME.matches(project)

        /** A saved chat's own title, else the start of its first message; null when nobody wrote in it. */
        fun title(f: File): String? = runCatching { Heading.read(f, null).title }.getOrNull()
    }
}
