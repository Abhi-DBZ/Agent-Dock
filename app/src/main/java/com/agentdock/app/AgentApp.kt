package com.agentdock.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.data.Backup
import com.agentdock.app.data.GitHub
import com.agentdock.app.data.LastRun
import com.agentdock.app.data.Schedules
import com.agentdock.app.data.Settings
import com.agentdock.app.data.Task
import com.agentdock.app.data.Updates
import com.agentdock.app.linux.Linux
import com.agentdock.app.linux.Session
import com.agentdock.app.linux.Sessions
import com.agentdock.app.linux.Setup
import com.termux.terminal.TerminalColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Properties

class AgentApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val settings by lazy { Settings(this) }
    val voiceFiles by lazy { com.agentdock.app.data.VoiceFiles(this, scope) }
    val updates by lazy { Updates(this, scope, version()) }
    val linux by lazy { Linux(this, scope) { settings.phoneFiles.value && hasPhoneFiles() } }
    val sessions by lazy {
        Sessions(linux, onBell = { if (!visible) Notices.bell(this, it.title) }, onChange = { keepAlive() })
    }

    val chats: Chats by lazy {
        Chats(linux, settings, scope,
            onWaiting = { chat, finished -> if (!visible) Notices.attention(this, chat, finished) },
            onBusy = { scope.launch { keepAlive(); updateIfDone(); ChatsWidget.refresh(this@AgentApp); Shortcuts.refresh(this@AgentApp) } },
            onScreen = { chat }, onAnswered = { Notices.clear(this, it.id); scope.launch { keepAlive() } }, onPushed = { c -> watchBuild { github.repos(c.project) } }, access = { github.access() })
    }

    val schedules by lazy { Schedules(this) }
    val github: GitHub by lazy { GitHub(this, linux) { chats.renew() } }
    val backup by lazy {
        Backup(this, scope, linux,
            extras = { JSONObject().put("pinned", JSONArray(settings.pinned.value)).put("prompts", JSONArray(settings.prompts.value)).put("tasks", JSONArray(schedules.tasks.value.map { it.json() })) },
            useExtras = { j ->
                fun texts(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
                settings.setPinned(settings.pinned.value + texts("pinned"))
                settings.setPrompts((settings.prompts.value + texts("prompts")).distinct())
                // Tasks come back switched off, so nothing starts by itself without the person knowing.
                val known = schedules.tasks.value.map { it.id }
                schedules.store(schedules.tasks.value + Task.list(j.optJSONArray("tasks")?.toString()).filter { it.id !in known }.map { it.copy(on = false) })
            })
    }

    /** Whether closing the app now would interrupt something. */
    fun busy() = chats.working() > 0 || sessions.open.value.any { !it.ended.value } || backup.state.value is Backup.State.Working

    /** Starts an update that was waiting for Claude; Android only shows its installer while the app is on screen. */
    fun updateIfDone() { updates.whenDone.value?.let { if (visible && !busy()) updates.install(it) } }

    private val watching = MutableStateFlow(0)

    /** Something was pushed: says so when GitHub has finished building it. [repos] gives the folders, as seen in Linux. */
    fun watchBuild(repos: () -> List<String>) {
        val since = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            for (cwd in runCatching(repos).getOrDefault(emptyList()).take(3)) launch {
                watching.update { it + 1 }
                try { github.await(cwd, since)?.let { Notices.build(this@AgentApp, it) } }
                catch (e: Exception) { /* Only a notice is lost; the push itself has said what went wrong. */ }
                finally { watching.update { it - 1 } }
            }
        }
    }

    fun runTask(t: Task): Chat? {
        val now = System.currentTimeMillis()
        if (linux.setup.value !is Setup.Ready) { schedules.ran(t.id, LastRun(now, missed = true)); return null }
        val chat = chats.scheduled(t.name, t.prompt, t.mode)
        schedules.ran(t.id, LastRun(now, missed = false, chat.project, chat.id))
        keepAlive() // At once: the alarm only allows starting this for a moment.
        return chat
    }

    /** Whether the phone has to stay awake for something. A chat that waits for the person doesn't need that, nor does an open terminal. */
    fun needsPower() = chats.open.value.values.any { c -> c.state.value.let { it.busy && it.asks.isEmpty() } } || watching.value > 0 ||
        linux.setup.value is Setup.Working || backup.state.value is Backup.State.Working

    /** Something another app shared, waiting for the message box of a new chat. */
    class Shared(val text: String, val files: List<Uri>)
    var shared by mutableStateOf<Shared?>(null)

    /** Brings a chat on screen; null starts a new one. */
    fun show(next: Chat?) {
        if (linux.setup.value !is Setup.Ready) return
        val to = next ?: chats.quick()
        chat?.let { if (it !== to) chats.leave(it) }
        terminal = null; inSettings = false; settingsPage = ""; page = null; chat = to
    }

    /** Pages that open over a chat or the settings. */
    sealed interface Page {
        data object Tasks : Page
        /** What Claude may do without asking. */
        data object Allowed : Page
        class GitHub(val project: String) : Page
        class Web(val dir: File, val name: String) : Page
    }
    var page by mutableStateOf<Page?>(null)

    /** What is on screen. Kept here so locking the app doesn't lose the place. */
    var chat by mutableStateOf<Chat?>(null)
    var terminal by mutableStateOf<Session?>(null)
    var inSettings by mutableStateOf(false)
    /** The opened part of the settings, empty for the first page. */
    var settingsPage by mutableStateOf("")
    var inProjects by mutableStateOf(false)

    /** Whether the app is on screen (a bell then needs no notification). */
    var visible = false
    /** A web page Claude wants to open (the sign-in page); the activity opens it once it is on screen. */
    val pendingLink = MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        keepCrash()
        // The terminal is always dark, matching Claude Code's default colours.
        TerminalColors.COLOR_SCHEME.updateWith(Properties().apply {
            setProperty("foreground", "#E4E6EB")
            setProperty("background", "#0E0F12")
            setProperty("cursor", "#8FD3CB")
        })
        linux.watchLinks { pendingLink.value = it }
        scope.launch(Dispatchers.IO) { schedules.arm() }
        scope.launch { linux.setup.map { it is Setup.Working }.distinctUntilChanged().collect { keepAlive() } }
        scope.launch { watching.map { it > 0 }.distinctUntilChanged().collect { keepAlive() } }
        scope.launch { backup.state.map { it is Backup.State.Working }.distinctUntilChanged().collect { keepAlive() } }
    }

    private fun keepAlive() {
        val running = sessions.open.value.count { !it.ended.value } + chats.working()
        if (running > 0 || watching.value > 0 || linux.setup.value is Setup.Working || backup.state.value is Backup.State.Working) KeepAliveService.start(this, running, watching.value > 0) else KeepAliveService.stop(this)
    }

    fun hasPhoneFiles() = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** If the app closes on an error, the error is kept and shown the next time it opens. */
    private fun keepCrash() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                File(filesDir, CRASH_FILE).writeText("AgentDock ${version()}\n${java.util.Date()}\n\n${e.stackTraceToString()}".take(20_000))
            }
            previous?.uncaughtException(thread, e)
        }
    }

    fun takeCrash(): String? {
        val f = File(filesDir, CRASH_FILE)
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull().also { f.delete() }
    }

    fun version(): String = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"

    private companion object { const val CRASH_FILE = "last-crash.txt" }
}

val Context.app get() = applicationContext as AgentApp
