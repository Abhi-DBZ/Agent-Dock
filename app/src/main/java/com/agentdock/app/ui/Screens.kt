package com.agentdock.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.agentdock.app.AgentApp
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.linux.Kind
import com.agentdock.app.linux.Linux
import com.agentdock.app.linux.Session
import com.agentdock.app.linux.Setup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Decides which screen shows: setup until Claude Code is installed, then a new chat, with projects, terminals and settings a tap away. */
@Composable
fun AppScreen() {
    val app = LocalContext.current.app
    val setup by app.linux.setup.collectAsState()
    var crash by remember { mutableStateOf(app.takeCrash()) }

    // What to show is written down first, so a page that is leaving is still drawn as it was.
    val chosen: Showing = app.terminal?.let { Showing.Terminal(it) } ?: app.page?.let { Showing.Extra(it) } ?: if (app.inSettings) Showing.Settings
        else app.chat?.let { Showing.Talk(it) } ?: if (setup !is Setup.Ready) Showing.Install else if (app.inProjects) Showing.Projects else Showing.Start
    AnimatedContent(chosen, Modifier.fillMaxSize(), transitionSpec = {
        val from = initialState
        val to = targetState
        if (from is Showing.Terminal || to is Showing.Terminal || to == Showing.Start) AT_ONCE else turn(if (from.depth == to.depth) null else to.depth > from.depth)
    }, contentKey = { if (it is Showing.Terminal) "terminal" else it }, label = "screen") { Show(it) }

    val update by app.updates.state.collectAsState()
    val hidden by app.updates.hidden.collectAsState()
    val release = releaseOf(update)
    if (release != null && release.version != hidden && crash == null) UpdateDialog(update) { app.updates.hide(release.version) }

    crash?.let { text ->
        val ctx = LocalContext.current
        PopUp(
            onDismissRequest = { crash = null },
            title = { Text("AgentDock closed on an error") },
            text = { Text("Copy the details to get it fixed. They don't include your chats.") },
            confirmButton = { TextButton(onClick = { ctx.copy(text); crash = null }) { Text("Copy details") } },
            dismissButton = { TextButton(onClick = { crash = null }) { Text("Close") } },
        )
    }
}

/** One screen. [depth] tells whether going to it is a step forward or back. */
private sealed class Showing(val depth: Int) {
    /** Nothing yet: a new chat is about to open. */
    data object Start : Showing(0)
    data object Install : Showing(0)
    data class Talk(val chat: Chat) : Showing(if (Chats.isQuick(chat.project)) 0 else 2)
    data object Projects : Showing(1)
    data object Settings : Showing(3)
    data class Extra(val page: AgentApp.Page) : Showing(4)
    data class Terminal(val session: Session) : Showing(5)
}

@Composable
private fun Show(screen: Showing) {
    val app = LocalContext.current.app
    when (screen) {
        is Showing.Terminal -> TerminalScreen(screen.session, onSwitch = { app.terminal = it }, onBack = {
            if (screen.session.ended.value) app.sessions.close(screen.session)
            app.terminal = null
        })
        is Showing.Extra -> when (val p = screen.page) {
            AgentApp.Page.Tasks -> TasksScreen { app.page = null }
            AgentApp.Page.Allowed -> AllowedScreen { app.page = null }
            is AgentApp.Page.GitHub -> GitHubScreen(p.project) { app.page = null }
            is AgentApp.Page.Web -> WebPage(p.dir, p.name) { app.page = null }
        }
        Showing.Settings -> SettingsScreen(onBack = { app.inSettings = false }, onOpen = { app.terminal = it })
        is Showing.Talk -> {
            val chat = screen.chat
            val switch = { next: Chat -> if (next !== chat) { app.chats.leave(chat); app.chat = next } }
            val back = { app.chats.leave(chat); app.chat = null }
            if (!Chats.isQuick(chat.project)) ChatScreen(chat, switch, onTerminal = { app.terminal = it }, onBack = back)
            else HomeMenu(chat, switch, onProjects = { back(); app.inProjects = true },
                onSettings = { app.inSettings = true }) { menu ->
                ChatScreen(chat, switch, onTerminal = { app.terminal = it }, onBack = back, onMenu = menu)
            }
        }
        Showing.Projects -> ProjectsScreen(onChat = { app.chat = it }, onOpen = { app.terminal = it }, onBack = { app.inProjects = false })
        // Read again: a removal may have begun since this was drawn.
        Showing.Start -> LaunchedEffect(Unit) { if (app.linux.setup.value is Setup.Ready) app.chat = app.chats.quick() }
        Showing.Install -> {
            val now by app.linux.setup.collectAsState()
            var last by remember { mutableStateOf(now) }
            if (now !is Setup.Ready) last = now
            SetupScreen(last, onOpen = { app.terminal = it })
        }
    }
}

fun android.content.Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("AgentDock", text))
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        BigIcon(Lucide.Lock)
        Spacer(Modifier.height(20.dp))
        Text("AgentDock is locked", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text("Use your fingerprint or screen lock", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onUnlock) { Text("Unlock") }
    }
}

@Composable
private fun BigIcon(icon: ImageVector) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(72.dp).background(cs.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(34.dp))
    }
}

@Composable
private fun SetupScreen(setup: Setup, onOpen: (Session) -> Unit) {
    val app = LocalContext.current.app
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        BigIcon(Lucide.Terminal)
        Spacer(Modifier.height(20.dp))
        Text("Claude Code on this phone", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        val muted = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        val removing = setup is Setup.Working && setup.step == "Removing"
        if (!removing) {
            val at = if (setup is Setup.NeedsClaude) 1 else 0
            Spacer(Modifier.height(10.dp))
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                SetupStep(1, "Linux", if (at > 0) "Ready" else "About 30 MB", at)
                SetupStep(2, "Claude Code", "About 350 MB, use Wi-Fi", at)
                SetupStep(3, "Sign in", "With your own Claude account", at)
            }
            Spacer(Modifier.height(20.dp))
        }
        when (setup) {
            is Setup.Working -> {
                Text(setup.step, style = muted)
                Spacer(Modifier.height(20.dp))
                val p = setup.progress
                if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ p }, Modifier.fillMaxWidth())
            }
            is Setup.NeedsClaude -> {
                Button(onClick = { onOpen(app.sessions.setup()) }, Modifier.widthIn(max = 420.dp).fillMaxWidth()) { Text("Install Claude Code") }
                Spacer(Modifier.height(12.dp))
                Text("You can watch it work. If it stops, just start it again.", style = muted)
            }
            else -> {
                Text(
                    "Your chats and files are saved on this phone, not in your Claude account's chat list. " +
                        "What you write still goes to Anthropic to be answered.",
                    style = muted,
                )
                Spacer(Modifier.height(10.dp))
                Text("Setup downloads about 500 MB, so use Wi-Fi. Keep 2 GB free or more.", style = muted)
                if (setup is Setup.Failed) {
                    Spacer(Modifier.height(20.dp))
                    Surface(shape = RoundedCornerShape(18.dp), color = cs.errorContainer) {
                        Text(setup.message, color = cs.onErrorContainer, modifier = Modifier.padding(16.dp))
                    }
                }
                Spacer(Modifier.height(24.dp))
                Button(onClick = { app.linux.install() }, Modifier.widthIn(max = 420.dp).fillMaxWidth()) { Text(if (setup is Setup.Failed) "Try again" else "Set up") }
            }
        }
    }
}

/** One of the three steps, [n] counted from 1. [at] is how many are done: the next one stands out. */
@Composable
private fun SetupStep(n: Int, title: String, hint: String, at: Int) {
    val cs = MaterialTheme.colorScheme
    val done = n <= at
    val now = n == at + 1
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (now) cs.surfaceContainerHigh else Color.Transparent).semantics(mergeDescendants = true) { stateDescription = if (done) "Done" else if (now) "Next" else "Later" }
        .padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        val ring = if (now) Modifier.background(cs.primary, CircleShape) else Modifier.border(1.5.dp, if (done) cs.primary else cs.outline, CircleShape)
        Box(Modifier.size(30.dp).then(ring), Alignment.Center) {
            if (done) Icon(Lucide.Check, null, Modifier.size(16.dp), tint = cs.primary)
            else Text("$n", style = MaterialTheme.typography.labelLarge, color = if (now) cs.onPrimary else cs.onSurfaceVariant)
        }
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (done || now) cs.onSurface else cs.onSurfaceVariant)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

private class Project(val name: String, val changed: Long)

private fun listProjects(dir: File) =
    dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") && !Chats.isQuick(it.name) }.map { Project(it.name, it.lastModified()) }
        .sortedByDescending { it.changed }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectsScreen(onChat: (Chat) -> Unit, onOpen: (Session) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val app = ctx.app
    val scope = rememberCoroutineScope()
    val open by app.sessions.open.collectAsState()
    val chats by app.chats.open.collectAsState()
    var reload by remember { mutableIntStateOf(0) }
    var projects by remember { mutableStateOf<List<Project>?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reload, open, chats) { projects = withContext(Dispatchers.IO) { listProjects(app.linux.projects) } }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Projects") }, navigationIcon = {
                IconButton(onClick = onBack) { Icon(Lucide.ArrowBack, "Back") }
            })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { adding = true }, icon = { Icon(Lucide.Add, "New project") }, text = { Text("New project") })
        },
    ) { pad ->
        val list = projects
        if (list != null && list.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(pad).padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                BigIcon(Lucide.Folder)
                Spacer(Modifier.height(16.dp))
                Text("A project keeps its files and all chats about it together. For a quick question, just start a new chat.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list.orEmpty(), key = { it.name }) { p ->
                val state = chats[p.name]?.state?.collectAsState()?.value
                ProjectCard(
                    p.name,
                    status = if (state?.asks?.isNotEmpty() == true) "Claude is waiting for you" else if (state?.busy == true) "Claude is working" else null,
                    onClick = { onChat(app.chats.current(p.name)) },
                    onClaude = { onOpen(app.sessions.running(p.name, Kind.CLAUDE) ?: app.sessions.claude(p.name)) },
                    onShell = { onOpen(app.sessions.shell(p.name)) },
                    onDelete = { deleting = p.name },
                )
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }

    if (adding) NewProject(onDismiss = { adding = false }, onChat, onOpen)
    deleting?.let { name ->
        PopUp(
            onDismissRequest = { deleting = null },
            title = { Text("Delete $name?") },
            text = { Text("All files and chats in this project are deleted from the phone. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    app.chats.close(name)
                    open.filter { it.project == name }.forEach(app.sessions::close)
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { app.linux.deleteProject(name) }.isSuccess }
                        if (!ok) Toast.makeText(ctx, "Some files are still in use. Try again in a moment.", Toast.LENGTH_LONG).show()
                        reload++
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProjectCard(name: String, status: String?, onClick: () -> Unit, onClaude: () -> Unit, onShell: () -> Unit, onDelete: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(cs.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Lucide.Folder, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                Text(status ?: "Tap to chat", style = MaterialTheme.typography.bodySmall,
                    color = if (status != null) cs.primary else cs.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Lucide.MoreVert, "More for $name") }
                Menu(menu, { menu = false }) {
                    MenuRow(Lucide.Code, "Claude in the terminal") { menu = false; onClaude() }
                    MenuRow(Lucide.Terminal, "Open terminal") { menu = false; onShell() }
                    MenuRow(Lucide.Delete, "Delete") { menu = false; onDelete() }
                }
            }
        }
    }
}

/** Starts a project: an empty one opens as a chat, one from GitHub shows its download first. */
@Composable
fun NewProject(onDismiss: () -> Unit, onChat: (Chat) -> Unit, onOpen: (Session) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val taken = remember { app.linux.projects.list().orEmpty().toList() }
    NewProjectDialog(
        taken, onDismiss,
        onCreate = { name ->
            onDismiss()
            if (File(app.linux.projects, name).mkdirs()) onChat(app.chats.fresh(name))
            else Toast.makeText(ctx, "Could not create the folder", Toast.LENGTH_LONG).show()
        },
        onClone = { name, url -> onDismiss(); onOpen(app.sessions.clone(name, url)) },
    )
}

/** Asks for a name only, and even that may stay empty. Copying from GitHub is a second step for those who want it. */
@Composable
private fun NewProjectDialog(taken: List<String>, onDismiss: () -> Unit, onCreate: (String) -> Unit, onClone: (String, String) -> Unit) {
    val field = remember { TextFieldState() }
    val text = field.text.toString()
    var github by remember { mutableStateOf(false) }
    val suggested = remember(taken) { generateSequence(1) { it + 1 }.map { "project-$it" }.first { it !in taken } }
    val url = text.trim().takeIf { github && it.startsWith("https://") }
    val name = if (github) url?.let(Linux::nameFromRepo) else if (text.isBlank()) suggested else Linux.projectName(text)?.takeUnless(Chats::isQuick)
    val exists = name != null && name in taken
    PopUp(
        onDismissRequest = onDismiss,
        title = { Text(if (github) "Copy from GitHub" else "New project") },
        text = {
            Column {
                OutlinedTextField(
                    field, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth(), isError = exists,
                    label = { Text(if (github) "Link" else "Name") },
                    placeholder = { Text(if (github) "https://github.com/..." else suggested) },
                    supportingText = {
                        Text(when {
                            exists -> "You already have a project called $name"
                            github && name != null -> "Will be saved as $name"
                            github -> "Paste the link of the project's page"
                            name != null && text.isNotBlank() && name != text.trim() -> "Will be saved as $name"
                            else -> "You can leave this empty"
                        })
                    },
                )
                TextButton(onClick = { github = !github; field.clearText() }) { Text(if (github) "Start an empty one instead" else "Copy one from GitHub instead") }
            }
        },
        confirmButton = {
            TextButton(enabled = name != null && !exists, onClick = {
                if (name != null) if (url != null) onClone(name, url) else onCreate(name)
            }) { Text(if (github) "Download" else "Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
