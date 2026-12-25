package com.agentdock.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.data.Build
import com.agentdock.app.data.GitHub
import com.agentdock.app.data.RepoState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Asks for an access token, with a way to get one. */
@Composable
internal fun ConnectGitHub(onDone: () -> Unit) {
    val app = LocalContext.current.app
    val web = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val token = remember { TextFieldState() }
    var error by remember { mutableStateOf<String?>(null) }
    var claude by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() }, title = { Text("Connect GitHub") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Text("1. Open GitHub's page for a new token.\n2. Choose \"All repositories\", or only the ones you want to use here.\n" +
                    "3. Under Permissions, give Contents and Workflows \"Read and write\" and Actions \"Read-only\".\n4. Copy the token and paste it here.")
                TextButton(onClick = { web.openUri("https://github.com/settings/personal-access-tokens/new") }) { Text("Open GitHub") }
                OutlinedSecureTextField(token, Modifier.fillMaxWidth(), label = { Text("Token") }, isError = error != null,
                    supportingText = { Text(error ?: "Stored encrypted on this phone") })
                Row(Modifier.fillMaxWidth().toggleable(claude, enabled = !busy, role = Role.Switch) { claude = it }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Let Claude use it")
                        Text("In any chat, Claude can then read, change and push every repository you choose for the token", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(claude, null, enabled = !busy)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && token.text.isNotBlank(), onClick = {
                busy = true; error = null
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { app.github.connect(token.text.toString(), claude) } }
                    busy = false
                    if (r.isSuccess) onDone() else error = r.exceptionOrNull()?.message ?: "GitHub can't be reached"
                }
            }) { Text(if (busy) "Checking" else "Connect") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDone) { Text("Cancel") } },
    )
}

/** What changed in a project, and buttons to commit it, push it and see whether the build passed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubScreen(project: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val app = LocalContext.current.app
    val hub = app.github
    val web = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val login by hub.login.collectAsState()
    var repos by remember { mutableStateOf<List<String>?>(null) }
    var cwd by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf<RepoState?>(null) }
    var build by remember { mutableStateOf<Build?>(null) }
    var doing by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var message by remember { mutableStateOf("") }
    var connecting by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var looking by remember { mutableStateOf(false) }
    var pushing by remember { mutableStateOf(false) }

    LaunchedEffect(project) { repos = withContext(Dispatchers.IO) { hub.repos(project) }; cwd = repos?.firstOrNull() }
    LaunchedEffect(cwd, reload, login) {
        val dir = cwd ?: return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { hub.look(dir) } }.onSuccess { state = it }.onFailure { note = (it.message ?: "Git didn't answer") to true }
        while (true) { // A running build is looked at again until it is done.
            val s = state ?: break
            build = withContext(Dispatchers.IO) { runCatching { hub.build(s) }.getOrNull() }
            // Right after a push the newest build may still be the one before.
            if (build?.state != "running" && build?.current != false) break
            delay(30_000)
        }
    }
    fun run(what: String, done: String, work: (String, RepoState) -> Unit) {
        val dir = cwd ?: return
        val s = state ?: return
        doing = what; note = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { work(dir, s) } }
            doing = null
            note = if (r.isSuccess) done to false else (r.exceptionOrNull()?.message ?: "That didn't work") to true
            if (r.isSuccess && what == "Committing") message = ""
            reload++
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("GitHub") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            actions = { IconButton(onClick = { reload++ }) { Icon(Icons.Outlined.Refresh, "Look again") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            val all = repos
            if (all != null && all.isEmpty()) {
                Text("There is no git repository in this chat's folder. Start a project with \"Copy from GitHub\", or ask Claude to set one up.", color = cs.onSurfaceVariant)
                return@Column
            }
            if (all != null && all.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                all.forEach { r -> FilterChip(r == cwd, { if (r != cwd) { state = null; build = null; cwd = r } }, { Text(r.substringAfterLast('/')) }) }
            }
            if (login == null) Button(onClick = { connecting = true }, Modifier.fillMaxWidth()) { Text("Connect GitHub") }
            val s = state
            if (doing != null || s == null) { Text(doing ?: "Looking at the project"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            note?.let { (t, bad) -> Text(t, color = if (bad) cs.error else cs.primary) }
            if (s == null) return@Column
            Card("Where", "${s.repo ?: "Not linked to GitHub"}, branch ${s.branch}")
            build?.let { b ->
                Surface(onClick = { if (b.url.startsWith("https://github.com/")) web.openUri(b.url) }, shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(when (b.state) { "running" -> "Build is running"; "success" -> "Build passed"; "cancelled" -> "Build was cancelled"; "skipped" -> "Build was skipped"; else -> "Build failed" },
                            style = MaterialTheme.typography.titleMedium, color = if (b.state in setOf("running", "success", "cancelled", "skipped")) cs.onSurface else cs.error)
                        Text(b.name + if (b.current) ". Tap for details" else ", for an earlier commit. Tap for details", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }
            val secrets = s.changes.filter(GitHub::secret)
            Card(if (s.changes.isEmpty()) "Nothing to commit" else if (s.changes.size == 1) "1 changed file" else "${s.changes.size} changed files",
                (s.changes.take(30) + if (s.changes.size > 30) listOf("and ${s.changes.size - 30} more") else emptyList()).joinToString("\n"))
            if (s.changes.isNotEmpty()) FilledTonalButton(onClick = { looking = true }, Modifier.fillMaxWidth()) { Text("See what changed") }
            if (secrets.isNotEmpty()) Text("These may hold passwords or keys: ${secrets.joinToString(", ")}. Check them before you commit.", color = cs.error)
            val free = doing == null && login != null
            if (s.changes.isNotEmpty()) {
                OutlinedTextField(message, { message = it }, Modifier.fillMaxWidth(), label = { Text("What did you change?") }, maxLines = 4)
                Button(enabled = free && message.isNotBlank(), onClick = { run("Committing", "Committed") { d, _ -> hub.commit(d, message.trim()) } }, modifier = Modifier.fillMaxWidth()) { Text("Commit all changes") }
            }
            if (s.repo != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(enabled = free, onClick = { run("Getting the newest version", "You have the newest version") { d, r -> hub.pull(d, r) } }, modifier = Modifier.weight(1f)) { Text("Get newest") }
                Button(enabled = free && s.ahead != 0, onClick = { pushing = true }, modifier = Modifier.weight(1f)) { Text(if ((s.ahead ?: 0) > 0) "Push (${s.ahead})" else "Push") }
            }
        }
    }
    if (looking) cwd?.let { ChangesSheet(project, null, it) { looking = false } }
    if (connecting) ConnectGitHub { connecting = false }
    if (pushing) state?.let { s ->
        AlertDialog(
            onDismissRequest = { pushing = false }, title = { Text("Push to GitHub?") },
            text = { Text("Your commits go to the branch ${s.branch} of ${s.repo}. If the project builds or releases from that branch, that may start too.") },
            confirmButton = { TextButton(onClick = { pushing = false; run("Pushing", "Pushed") { d, r -> hub.push(d, r); app.watchBuild { listOf(d) } } }) { Text("Push") } },
            dismissButton = { TextButton(onClick = { pushing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Card(title: String, text: String) = Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
