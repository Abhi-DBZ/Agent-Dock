package com.agentdock.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.PastChat
import com.agentdock.app.linux.Session
import kotlinx.coroutines.Dispatchers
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
    LaunchedEffect(showing, reload, open) { if (showing) chats = withContext(Dispatchers.IO) { app.chats.recent() } }
    fun close() { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Text("AgentDock", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 12.dp))
                Column(Modifier.padding(horizontal = 12.dp)) {
                    NavigationDrawerItem({ Text("New chat") }, false, { close(); onSwitch(app.chats.quick()) }, icon = { Icon(Icons.Outlined.EditNote, null) })
                    NavigationDrawerItem({ Text("New project") }, false, { close(); adding = true }, icon = { Icon(Icons.Outlined.CreateNewFolder, null) })
                    NavigationDrawerItem({ Text("Projects") }, false, onProjects, icon = { Icon(Icons.Outlined.Folder, null) })
                }
                HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
                    item {
                        Text(if (chats.isEmpty()) "Your chats show up here" else "Chats", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
                    }
                    items(chats, key = { it.project + "/" + it.id }) { p ->
                        val state = open[p.project]?.takeIf { it.id == p.id }?.state?.collectAsState()?.value
                        val current = p.id == chat.id
                        PastRow(p, current,
                            status = if (state?.asks?.isNotEmpty() == true) "Waiting for you" else if (state?.busy == true) "Working" else null,
                            onClick = { if (current) close() else onSwitch(app.chats.past(p.project, p.id)) }, onDelete = { deleting = p })
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 28.dp), color = MaterialTheme.colorScheme.outlineVariant)
                NavigationDrawerItem({ Text("Settings") }, false, onSettings, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), icon = { Icon(Icons.Outlined.Settings, null) })
                Spacer(Modifier.height(4.dp))
            }
        },
    ) {
        content({ scope.launch { drawer.open() } }, { adding = true })
        BackHandler(enabled = showing) { close() }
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
