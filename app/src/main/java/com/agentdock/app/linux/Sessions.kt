package com.agentdock.app.linux

import android.os.Handler
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import com.agentdock.app.chat.Chats
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Kind { SETUP, LOGIN, UPDATE, CLONE, CLAUDE, SHELL }

/** A terminal running in one project. [ended] turns true when its program stops. */
class Session(val project: String, val title: String, val kind: Kind, val term: TerminalSession) {
    val ended = MutableStateFlow(false)
}

/** What the screen showing a session wants to hear about. */
interface SessionScreen {
    fun onText(term: TerminalSession)
    fun onCopy(text: String)
    fun onPaste()
}

/** All open terminals. Lives with the app, not the screen, so sessions survive leaving the screen. */
class Sessions(private val linux: Linux, private val onBell: (Session) -> Unit, private val onChange: (List<Session>) -> Unit) {
    private val _open = MutableStateFlow<List<Session>>(emptyList())
    val open: StateFlow<List<Session>> = _open
    var screen: SessionScreen? = null
    private val main = Handler(Looper.getMainLooper())

    fun running(project: String, kind: Kind) = _open.value.firstOrNull { it.project == project && it.kind == kind && !it.ended.value }

    fun setup(): Session = running("", Kind.SETUP) ?: start("", "Installing", Kind.SETUP, "/root", *linux.setupCommand())

    fun claude(project: String, vararg options: String): Session =
        start(project, project, Kind.CLAUDE, "/root/projects/$project", "/root/.local/bin/claude", *options)

    /** Downloads a repository into a new project. The address is passed as data, never as shell text. */
    fun clone(project: String, url: String): Session = start(
        project, "Downloading $project", Kind.CLONE, "/root/projects", "/bin/bash", "-c",
        "git clone -- \"\$1\" \"\$2\" ", "agentdock", url, "/root/projects/$project",
    )

    fun update(): Session = start("", "Updating Claude Code", Kind.UPDATE, "/root", "/root/.local/bin/claude", "update")

    fun login(): Session = start("", "Sign in to Claude", Kind.LOGIN, "/root", "/root/.local/bin/claude", "auth", "login")

    fun shell(project: String): Session =
        running(project, Kind.SHELL) ?: start(project, if (Chats.isQuick(project)) "Terminal" else "$project (shell)", Kind.SHELL, "/root/projects/$project", "/bin/bash")

    private fun start(project: String, title: String, kind: Kind, cwd: String, vararg command: String): Session {
        val l = linux.launch(cwd, *command)
        val s = Session(project, title, kind, TerminalSession(l.path, "/", l.args, l.env, SCROLLBACK, client))
        change(_open.value.filterNot { it.ended.value && it.project == project && it.kind == kind } + s)
        return s
    }

    /** Stops the program and forgets the terminal. Claude has already saved the chat to its own files. */
    fun close(s: Session) {
        val pid = s.term.pid
        if (s.term.isRunning && pid > 0) {
            // SIGQUIT lets proot stop everything it started; the harder stop follows if needed.
            runCatching { Os.kill(pid, OsConstants.SIGQUIT) }
            main.postDelayed({ s.term.finishIfRunning() }, 1500)
        }
        change(_open.value - s)
    }

    fun closeAll() = _open.value.forEach { close(it) }

    private fun change(list: List<Session>) { _open.value = list; onChange(list) }

    private fun find(t: TerminalSession) = _open.value.firstOrNull { it.term === t }

    private val client = object : TerminalSessionClient {
        override fun onTextChanged(t: TerminalSession) { screen?.onText(t) }
        override fun onTitleChanged(t: TerminalSession) = Unit
        override fun onSessionFinished(t: TerminalSession) {
            val s = find(t) ?: return
            s.ended.value = true
            if (s.kind == Kind.SETUP) linux.refresh()
            onChange(_open.value)
        }
        override fun onCopyTextToClipboard(t: TerminalSession, text: String?) { if (!text.isNullOrEmpty()) screen?.onCopy(text) }
        override fun onPasteTextFromClipboard(t: TerminalSession) { screen?.onPaste() }
        override fun onBell(t: TerminalSession) { find(t)?.let(onBell) }
        override fun onColorsChanged(t: TerminalSession) { screen?.onText(t) }
        override fun onTerminalCursorStateChange(state: Boolean) = Unit
        override fun getTerminalCursorStyle(): Int? = null
        // The terminal's own log lines can hold what was typed, so they are dropped.
        override fun logError(tag: String?, message: String?) = Unit
        override fun logWarn(tag: String?, message: String?) = Unit
        override fun logInfo(tag: String?, message: String?) = Unit
        override fun logDebug(tag: String?, message: String?) = Unit
        override fun logVerbose(tag: String?, message: String?) = Unit
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: java.lang.Exception?) = Unit
        override fun logStackTrace(tag: String?, e: java.lang.Exception?) = Unit
    }

    private companion object { const val SCROLLBACK = 5000 }
}
