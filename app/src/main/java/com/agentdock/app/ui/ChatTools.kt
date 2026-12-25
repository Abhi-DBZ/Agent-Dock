package com.agentdock.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.chat.ChatFile
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.FileChange
import com.agentdock.app.chat.Item
import com.agentdock.app.chat.Words
import com.agentdock.app.linux.Linux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/**
 * Every changed file with its added and removed lines. [messages] are a chat's: what Claude changed in it is the first
 * tab. The others show what isn't committed yet in the project's repositories, or only in the one called [only].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChangesSheet(project: String, messages: List<Item>?, only: String? = null, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val cs = MaterialTheme.colorScheme
    val mine = remember(messages) { messages?.let(Words::changes) }
    var tab by remember { mutableStateOf(only) } // A repository's folder, or null for this chat.
    val repos by produceState(listOfNotNull(only), project) {
        if (only != null) return@produceState
        value = withContext(Dispatchers.IO) { runCatching { app.github.repos(project) }.getOrDefault(emptyList()) }
        if (mine.isNullOrEmpty()) tab = value.firstOrNull()
    }
    var git by remember { mutableStateOf<Map<String, Result<List<FileChange>>>>(emptyMap()) }
    LaunchedEffect(tab) {
        val cwd = tab ?: return@LaunchedEffect
        if (cwd !in git) git = git + (cwd to withContext(Dispatchers.IO) { runCatching { app.github.changes(cwd) } })
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("What changed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (messages != null && repos.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == null, { tab = null }, { Text("This chat") })
            repos.forEach { r -> FilterChip(tab == r, { tab = r }, { Text(if (repos.size == 1) "Not committed yet" else "Not committed: ${r.substringAfterLast('/')}") }) }
        }
        val got = tab?.let { git[it] }
        val list = if (tab == null) mine.orEmpty() else got?.getOrNull()
        when {
            got?.isFailure == true -> Text(got.exceptionOrNull()?.message ?: "Git didn't answer", color = cs.error, modifier = Modifier.padding(24.dp))
            list == null -> Text("Looking at the files", color = cs.onSurfaceVariant, modifier = Modifier.padding(24.dp))
            list.isEmpty() -> Text(if (tab == null) "Files Claude edits in this chat show up here. Changes made by a command only show up in projects that use git." else "Everything is committed.",
                color = cs.onSurfaceVariant, modifier = Modifier.padding(24.dp))
            else -> LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                item { Text(total(list), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
                items(list, key = { it.path }) { ChangeRow(it) }
            }
        }
    }
}

/** "2 files changed  +5  -1" */
internal fun total(l: List<FileChange>) = (if (l.size == 1) "1 file changed" else "${l.size} files changed") +
    listOf('+' to l.sumOf { it.added }, '-' to l.sumOf { it.removed }).filter { it.second > 0 }.joinToString("") { (sign, n) -> "  $sign$n" }

@Composable
private fun ChangeRow(c: FileChange) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.path.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val folder = c.path.substringBeforeLast('/', "").removePrefix("/root/projects/")
                val about = listOf(folder, if (c.whole) "written as a whole" else "").filter { it.isNotEmpty() }.joinToString(", ")
                if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (c.added > 0) Text("+${c.added}", style = MaterialTheme.typography.labelLarge, color = Color(0xFF2E9E5B))
            if (c.removed > 0) Text("-${c.removed}", style = MaterialTheme.typography.labelLarge, color = cs.error)
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = cs.outline)
        }
        if (open) {
            if (c.lines.isEmpty()) Text("Not a text file, or only its name or settings changed.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            else Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { DiffView(c.lines) }
        }
    }
}

/** Asks which project a chat should belong to, and moves it there. */
@Composable
internal fun MoveDialog(project: String, title: String, onDismiss: () -> Unit, onMoved: (String) -> Unit) {
    val app = LocalContext.current.app
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val projects by produceState<List<String>?>(null) {
        value = withContext(Dispatchers.IO) {
            app.linux.projects.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") && !Chats.isQuick(it.name) }.sortedByDescending { it.lastModified() }.map { it.name }
        }
    }
    val field = remember { TextFieldState(Linux.projectName(title).orEmpty()) }
    var pick by remember { mutableStateOf<String?>(null) } // Null for a new project.
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val fresh = Linux.projectName(field.text.toString())?.takeUnless(Chats::isQuick)
    val taken = fresh != null && fresh in projects.orEmpty()
    val target = pick ?: fresh?.takeUnless { taken }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() }, title = { Text("Move to a project") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text("The chat and its files go to the project, and you can carry on where you were.", color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                @Composable
                fun choice(name: String?, text: String) = Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { pick = name }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(pick == name, { pick = name }, enabled = !busy)
                    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                choice(null, "New project")
                if (pick == null) OutlinedTextField(field, Modifier.fillMaxWidth().padding(bottom = 8.dp), enabled = !busy, lineLimits = TextFieldLineLimits.SingleLine, label = { Text("Name") }, isError = taken,
                    supportingText = { Text(if (taken) "You already have a project called $fresh" else if (fresh != null && fresh != field.text.toString().trim()) "Will be saved as $fresh" else "") })
                projects.orEmpty().forEach { choice(it, it) }
                error?.let { Text(it, color = cs.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && target != null && projects != null, onClick = {
                val to = target ?: return@TextButton
                busy = true; error = null
                app.sessions.open.value.filter { it.project == project }.forEach(app.sessions::close)
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { app.chats.move(project, to, title) } }
                    busy = false
                    if (r.isSuccess) onMoved(to) else error = r.exceptionOrNull()?.message ?: "The chat could not be moved"
                }
            }) { Text(if (busy) "Moving" else "Move") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Saves what was said in a chat, or hands it to another app. [file] finds the pictures Claude shows. */
@Composable
internal fun SaveChatDialog(name: String, items: List<Item>, file: (String) -> File?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pdf by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val clean = name.replace(Regex("[\\p{Cntrl}/\\\\:*?\"<>|]+"), " ").trim().trimStart('.').take(60).ifBlank { "Chat" }
    fun write(out: OutputStream) = if (pdf) ChatFile.pdf(name, items, file, out) else out.write(ChatFile.text(name, items).toByteArray())
    fun make(work: suspend () -> Boolean) {
        busy = true
        scope.launch {
            val ok = work()
            busy = false
            if (!ok) Toast.makeText(ctx, "The chat could not be saved", Toast.LENGTH_LONG).show()
            onDismiss()
        }
    }
    fun save(to: android.net.Uri?) {
        if (to != null) make {
            withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(to, "wt")!!.use(::write) }.isSuccess }
                .also { if (it) Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show() }
        }
    }
    val asPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { save(it) }
    val asText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { save(it) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() }, title = { Text("Save chat") },
        text = {
            Column {
                Text("Your messages and Claude's answers, without the steps in between.", modifier = Modifier.padding(bottom = 8.dp))
                listOf(true to "PDF, with pictures", false to "Plain text").forEach { (v, label) ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { pdf = v }, verticalAlignment = Alignment.CenterVertically) { RadioButton(pdf == v, { pdf = v }, enabled = !busy); Text(label) }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(enabled = !busy, onClick = {
                    make {
                        val f = withContext(Dispatchers.IO) {
                            runCatching { File(File(ctx.cacheDir, "export").apply { mkdirs() }, clean + if (pdf) ".pdf" else ".txt").also { f -> f.outputStream().use(::write) } }.getOrNull()
                        }
                        if (f != null) { ctx.share(f); withContext(Dispatchers.IO) { f.delete() } }
                        f != null
                    }
                }) { Text("Share") }
                TextButton(enabled = !busy, onClick = { runCatching { if (pdf) asPdf.launch("$clean.pdf") else asText.launch("$clean.txt") } }) { Text(if (busy) "Saving" else "Save") }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
