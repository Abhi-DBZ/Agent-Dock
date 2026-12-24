package com.agentdock.app.ui

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.agentdock.app.MainActivity
import com.agentdock.app.app
import com.agentdock.app.linux.Kind
import com.agentdock.app.linux.Links
import com.agentdock.app.linux.Session
import com.agentdock.app.linux.SessionScreen
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val TERMINAL_BG = Color(0xFF0E0F12)

/** The Ctrl key on the key bar: tap it, then the next key is sent with Ctrl held. */
private class Keys { var ctrl by mutableStateOf(false) }

@Composable
fun TerminalScreen(session: Session, onSwitch: (Session) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val app = ctx.app
    val activity = LocalActivity.current as? MainActivity
    val scope = rememberCoroutineScope()
    val ended by session.ended.collectAsState()
    val textSize by app.settings.textSize.collectAsState()
    val keepOn by app.settings.keepOn.collectAsState()
    val px = with(LocalDensity.current) { textSize.sp.roundToPx() }
    val keys = remember { Keys() }
    var writing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var links by remember { mutableStateOf<List<String>?>(null) }

    val view = remember {
        TerminalView(ctx, null).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setTerminalViewClient(ViewClient(this, keys) { app.settings.setTextSize(app.settings.textSize.value + it) })
            setTextSize(px)
            setTypeface(Typeface.MONOSPACE)
        }
    }
    val paste: () -> Unit = {
        val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
        if (text.isNullOrEmpty()) Toast.makeText(ctx, "Nothing to paste", Toast.LENGTH_SHORT).show()
        else session.term.emulator?.paste(text)
    }

    LaunchedEffect(px) { view.setTextSize(px) }
    LaunchedEffect(session) { view.attachSession(session.term); view.requestFocus() }
    DisposableEffect(session) {
        val screen = object : SessionScreen {
            override fun onText(term: TerminalSession) { if (term === session.term) view.onScreenUpdated() }
            override fun onCopy(text: String) { ctx.copy(text) }
            override fun onPaste() { paste() }
        }
        app.sessions.screen = screen
        onDispose { if (app.sessions.screen === screen) app.sessions.screen = null }
    }
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopRow(session, ended, onBack,
            onLinks = {
                val e = session.term.emulator
                links = if (e == null) emptyList() else Links.find(e.screen.transcriptTextWithoutJoinedLines, e.mColumns)
            },
            onNew = { app.sessions.close(session); onSwitch(app.sessions.claude(session.project)) },
            onPast = { app.sessions.close(session); onSwitch(app.sessions.claude(session.project, "--resume")) },
            onShell = { onSwitch(app.sessions.shell(session.project)) },
            onStop = { app.sessions.close(session); onBack() },
        )
        AndroidView({ view }, Modifier.weight(1f).fillMaxWidth().background(TERMINAL_BG).padding(horizontal = 4.dp))
        if (ended) EndedBar(session, onBack, onAgain = {
            onSwitch(when (session.kind) {
                Kind.SETUP -> app.sessions.setup()
                Kind.LOGIN -> app.sessions.login()
                Kind.UPDATE -> app.sessions.update()
                Kind.SHELL, Kind.CLONE -> app.sessions.shell(session.project)
                Kind.CLAUDE -> app.sessions.claude(session.project)
            })
        }) else {
            if (writing) WriteBox(draft, { draft = it }) {
                val text = draft
                draft = ""
                session.term.emulator?.paste(text)
                // Enter goes separately, or Claude Code would treat it as part of the pasted text.
                scope.launch { delay(120); session.term.write("\r") }
            }
            KeyBar(view, session.term, keys, writing, onWrite = { writing = !writing; if (!writing) view.requestFocus() }, onPaste = paste)
        }
    }

    links?.let { list ->
        AlertDialog(
            onDismissRequest = { links = null },
            title = { Text(if (list.isEmpty()) "No links on screen" else "Open a link") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                    list.take(12).forEach { link ->
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                            Text(link, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().clickable { links = null; activity?.openLink(link) }.padding(12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { links = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun TopRow(
    session: Session, ended: Boolean, onBack: () -> Unit, onLinks: () -> Unit, onNew: () -> Unit, onPast: () -> Unit,
    onShell: () -> Unit, onStop: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
        Text(session.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconButton(onClick = onLinks) { Icon(Icons.Outlined.Link, "Links on screen") }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                if (session.kind == Kind.CLAUDE) {
                    DropdownMenuItem({ Text("New chat") }, { menu = false; onNew() })
                    DropdownMenuItem({ Text("Past chats") }, { menu = false; onPast() })
                    DropdownMenuItem({ Text("Open terminal") }, { menu = false; onShell() })
                }
                DropdownMenuItem({ Text(if (ended) "Close" else "Stop") }, { menu = false; onStop() })
            }
        }
    }
}

@Composable
private fun EndedBar(session: Session, onBack: () -> Unit, onAgain: () -> Unit) {
    val failed = session.term.exitStatus != 0
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                session.kind == Kind.SETUP && !failed -> "Claude Code is installed"
                session.kind == Kind.LOGIN && !failed -> "You're signed in"
                session.kind == Kind.UPDATE && !failed -> "Up to date"
                session.kind == Kind.CLONE && !failed -> "Downloaded"
                failed -> "Stopped with an error"
                else -> "Finished"
            },
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
        )
        if (session.kind in listOf(Kind.SETUP, Kind.LOGIN, Kind.UPDATE, Kind.CLONE) && !failed) Button(onClick = onBack) { Text("Continue") }
        else {
            TextButton(onClick = onBack) { Text("Close") }
            Button(onClick = onAgain) { Text(if (failed) "Try again" else "Start again") }
        }
    }
}

/** A normal text box, so autocorrect, swipe typing and voice typing work; the terminal itself can't offer them. */
@Composable
private fun WriteBox(text: String, onText: (String) -> Unit, onSend: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, onText, Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 6, shape = RoundedCornerShape(20.dp))
        IconButton(onClick = onSend, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Outlined.Send, "Send") }
    }
}

@Composable
private fun KeyBar(view: TerminalView, term: TerminalSession, keys: Keys, writing: Boolean, onWrite: () -> Unit, onPaste: () -> Unit) {
    val ctx = LocalContext.current
    fun arrow(code: Int) { view.handleKeyCode(code, 0) }
    Column(Modifier.fillMaxWidth().padding(4.dp), Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            Key("Esc") { term.write("\u001b") }
            Key("Tab") { term.write("\t") }
            Key("Mode") { term.write("\u001b[Z") } // Shift+Tab: switches Claude Code's permission mode
            Key("\u2191") { arrow(KeyEvent.KEYCODE_DPAD_UP) }
            Key("Enter") { term.write("\r") }
            Key("Paste", onClick = onPaste)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            Key("Ctrl", on = keys.ctrl) { keys.ctrl = !keys.ctrl }
            Key("^C") { term.write("\u0003") }
            Key("\u2190") { arrow(KeyEvent.KEYCODE_DPAD_LEFT) }
            Key("\u2193") { arrow(KeyEvent.KEYCODE_DPAD_DOWN) }
            Key("\u2192") { arrow(KeyEvent.KEYCODE_DPAD_RIGHT) }
            KeyBox(writing, onWrite) { Icon(Icons.Outlined.EditNote, "Message box") }
            KeyBox(false, { view.requestFocus(); toggleKeyboard(ctx) }) { Icon(Icons.Outlined.Keyboard, "Keyboard") }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Key(label: String, on: Boolean = false, onClick: () -> Unit) =
    KeyBox(on, onClick) { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) }

@Composable
private fun androidx.compose.foundation.layout.RowScope.KeyBox(on: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) cs.primaryContainer else cs.surfaceContainerHigh).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Suppress("DEPRECATION")
private fun toggleKeyboard(ctx: Context) = ctx.getSystemService(InputMethodManager::class.java).toggleSoftInput(0, 0)

private class ViewClient(private val view: TerminalView, private val keys: Keys, private val onZoom: (Int) -> Unit) : TerminalViewClient {
    override fun onScale(scale: Float): Float {
        if (scale in 0.9f..1.1f) return scale
        onZoom(if (scale > 1f) 1 else -1)
        return 1f
    }

    override fun onSingleTapUp(e: MotionEvent?) {
        view.requestFocus()
        view.context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
    }

    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = true
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = true
    override fun copyModeChanged(copyMode: Boolean) = Unit
    // Once the program has ended, Enter would otherwise be sent to nothing.
    override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = session?.isRunning == false && keyCode == KeyEvent.KEYCODE_ENTER
    override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
    override fun onLongPress(event: MotionEvent?) = false

    // Read while a key is being handled; Ctrl lets go afterwards (posted, as it is read more than once per key).
    override fun readControlKey(): Boolean {
        val on = keys.ctrl
        if (on) view.post { keys.ctrl = false }
        return on
    }
    override fun readAltKey() = false
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false
    override fun onEmulatorSet() = Unit

    // The terminal's own log lines can hold what was typed, so they are dropped.
    override fun logError(tag: String?, message: String?) = Unit
    override fun logWarn(tag: String?, message: String?) = Unit
    override fun logInfo(tag: String?, message: String?) = Unit
    override fun logDebug(tag: String?, message: String?) = Unit
    override fun logVerbose(tag: String?, message: String?) = Unit
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: java.lang.Exception?) = Unit
    override fun logStackTrace(tag: String?, e: java.lang.Exception?) = Unit
}
