package com.agentdock.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.content.Context
import android.text.format.DateUtils
import com.agentdock.app.AgentApp
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.Limit
import com.agentdock.app.chat.PastChat
import com.agentdock.app.linux.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the app opens: a new chat, with all chats, the projects and the settings in a menu at the side. */
@Composable
fun HomeMenu(
    chat: Chat, onSwitch: (Chat) -> Unit, onTerminal: (Session) -> Unit, onProjects: () -> Unit, onSettings: () -> Unit,
    content: @Composable (openMenu: () -> Unit, newProject: () -> Unit) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val open by app.chats.open.collectAsState()
    var chats by remember { mutableStateOf<List<PastChat>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<PastChat?>(null) }
    val showing = drawer.targetValue == DrawerValue.Open
    val state by chat.state.collectAsState()
    var usage by remember { mutableStateOf(false) }
    LaunchedEffect(showing, chat) { if (showing) chat.askUsage() }
    val done by app.chats.done.collectAsState()
    LaunchedEffect(showing, reload, open, done) { if (showing) chats = withContext(Dispatchers.IO) { app.chats.recent() } }
    val pinned by app.settings.pinned.collectAsState()
    var query by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<PastChat?>(null) }
    LaunchedEffect(showing) { if (!showing) query = "" }
    var found by remember { mutableStateOf<List<PastChat>?>(null) }
    LaunchedEffect(query, chats) {
        if (query.isBlank()) { found = null; return@LaunchedEffect }
        delay(250) // Until the typing pauses.
        found = withContext(Dispatchers.IO) { app.chats.search(chats, query.trim()) }
    }
    val listed = found ?: chats.sortedByDescending { it.id in pinned }
    fun close() { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Text("AgentDock", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 12.dp))
                Column(Modifier.padding(horizontal = 12.dp)) {
                    NavigationDrawerItem({ Text("New chat") }, false, { close(); onSwitch(app.chats.quick()) }, icon = { Icon(Icons.Outlined.AddComment, null) })
                    NavigationDrawerItem({ Text("New project") }, false, { close(); adding = true }, icon = { Icon(Icons.Outlined.CreateNewFolder, null) })
                    NavigationDrawerItem({ Text("Projects") }, false, onProjects, icon = { Icon(Icons.Outlined.Folder, null) })
                    NavigationDrawerItem({ Text("Scheduled tasks") }, false, { app.page = AgentApp.Page.Tasks }, icon = { Icon(Icons.Outlined.Schedule, null) })
                }
                HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                if (chats.size > 1 || query.isNotEmpty()) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp), placeholder = { Text("Search chats") },
                    singleLine = true, shape = RoundedCornerShape(24.dp), leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Clear search") } })
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
                    item {
                        Text(if (chats.isEmpty()) "Your chats show up here" else if (found?.isEmpty() == true) "No chat has that in it" else "Chats", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
                    }
                    items(listed, key = { it.project + "/" + it.id }) { p ->
                        val current = p.id == chat.id
                        PastRow(p, current, pinned = p.id in pinned, onPin = { app.settings.setPinned(if (p.id in pinned) pinned - p.id else pinned + p.id) }, onRename = { renaming = p },
                            onClick = { if (current) close() else onSwitch(app.chats.past(p.project, p.id)) }, onDelete = { deleting = p })
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 28.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp).clip(RoundedCornerShape(16.dp))
                    .clickable(onClickLabel = "Show all limits") { usage = true }.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp)) {
                    UsageList(state.limits, short = true)
                }
                NavigationDrawerItem({ Text("Settings") }, false, onSettings, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), icon = { Icon(Icons.Outlined.Settings, null) })
                Spacer(Modifier.height(4.dp))
            }
        },
    ) {
        content({ scope.launch { drawer.open() } }, { adding = true })
        BackHandler(enabled = showing) { close() }
    }

    if (usage) AlertDialog(
        onDismissRequest = { usage = false }, title = { Text("Usage") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp)) {
                UsageList(state.limits, short = false)
                Text("This is for your whole Claude account, so use on other devices counts too.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { usage = false }) { Text("Close") } },
        dismissButton = { TextButton(onClick = { chat.askUsage() }) { Text("Refresh") } },
    )
    renaming?.let { p ->
        RenameDialog(p.title, onDismiss = { renaming = null }) { new ->
            renaming = null
            scope.launch { withContext(Dispatchers.IO) { runCatching { app.chats.rename(p.project, p.id, new) } }; reload++ }
        }
    }
    if (adding) NewProject(onDismiss = { adding = false }, onSwitch, onTerminal)
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text("Delete this chat?") },
            text = {
                Text("\"${p.title}\" is removed from this phone. " + if (Chats.isQuick(p.project)) "Files Claude made in it are deleted too." else "Files in ${p.project} stay.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    if (Chats.isQuick(p.project)) app.sessions.open.value.filter { it.project == p.project }.forEach(app.sessions::close)
                    scope.launch {
                        app.chats.close(p.project, p.id)
                        withContext(Dispatchers.IO) { runCatching { app.chats.delete(p.project, p.id) } }
                        reload++
                        if (p.id == chat.id) onSwitch(app.chats.quick())
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private fun resets(ctx: Context, time: Long): String {
    val day = if (DateUtils.isToday(time)) 0 else DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
    return "Resets " + DateUtils.formatDateTime(ctx, time, DateUtils.FORMAT_SHOW_TIME or day)
}

/** The limits as bars. [short] leaves out those for a single model. */
@Composable
private fun UsageList(limits: List<Limit>?, short: Boolean) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    if (limits.isNullOrEmpty()) {
        Text(if (limits == null) "Loading usage" else "Usage can't be shown right now. Signing in or updating Claude Code in Settings may help.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        return
    }
    (if (short) limits.take(2) else limits).forEach { l ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(l.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text("${l.percent}% used", style = MaterialTheme.typography.labelLarge, color = if (l.percent >= 90) cs.error else cs.primary)
            }
            LinearProgressIndicator({ (l.percent / 100f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = if (l.percent >= 90) cs.error else cs.primary)
            l.resets?.let { Text(resets(ctx, it), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
        }
    }
}
