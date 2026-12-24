package com.agentdock.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.data.Settings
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
import kotlinx.coroutines.launch
import java.io.File
import java.util.Properties

class AgentApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val settings by lazy { Settings(this) }
    val updates by lazy { Updates(this, scope, version()) }
    val linux by lazy { Linux(this, scope) { settings.phoneFiles.value && hasPhoneFiles() } }
    val sessions by lazy {
        Sessions(linux, onBell = { if (!visible) Notices.attention(this, it.title, false) }, onChange = { keepAlive() })
    }

    val chats by lazy {
        Chats(linux, settings, scope,
            onWaiting = { chat, finished -> if (!visible) Notices.attention(this, if (Chats.isQuick(chat.project)) "Tap to open the chat" else chat.project, finished) },
            onBusy = { scope.launch { keepAlive() } },
            onScreen = { chat })
    }

    /** What is on screen. Kept here so locking the app doesn't lose the place. */
    var chat by mutableStateOf<Chat?>(null)
    var terminal by mutableStateOf<Session?>(null)
    var inSettings by mutableStateOf(false)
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
        scope.launch { linux.setup.map { it is Setup.Working }.distinctUntilChanged().collect { keepAlive() } }
    }

    private fun keepAlive() {
        val running = sessions.open.value.count { !it.ended.value } + chats.working()
        if (running > 0 || linux.setup.value is Setup.Working) KeepAliveService.start(this, running) else KeepAliveService.stop(this)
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
