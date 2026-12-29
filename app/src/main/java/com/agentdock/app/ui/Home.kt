package com.agentdock.app.ui

import java.io.File
import androidx.compose.runtime.produceState
import androidx.compose.material3.FilledTonalButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.outlined.Download
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Context
import android.text.format.DateUtils
import com.agentdock.app.AgentApp
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.Limit
import com.agentdock.app.chat.PastChat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the app opens: a new chat, with all chats, the projects and the settings in a menu at the side. */
@Composable
fun HomeMenu(
    chat: Chat, onSwitch: (Chat) -> Unit, onProjects: () -> Unit, onSettings: () -> Unit,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val open by app.chats.open.collectAsState()
    val saved by app.chats.all.collectAsState()
    val chats = saved.orEmpty()
    var reload by remember { mutableIntStateOf(0) }
    val acting = remember { ChatActions() }
    val showing = drawer.targetValue == DrawerValue.Open
    val state by chat.state.collectAsState()
    var usage by remember { mutableStateOf(false) }
    // Asked for as soon as the chat is ready, and again whenever the menu opens. Until then it shows what was seen last.
    LaunchedEffect(showing, chat, state.loading) { if (!state.loading && (showing || state.limits == null)) chat.askUsage() }
    val seen by app.settings.limits.collectAsState()
    val limits = seen.ifEmpty { state.limits }
    val done by app.chats.done.collectAsState()
    LaunchedEffect(showing, reload, open, done, state.busy) { withContext(Dispatchers.IO) { app.chats.refresh() } } // Also before the menu opens, so it is never empty at first.
    val pinned by app.settings.pinned.collectAsState()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(showing) { if (!showing) { query = ""; searching = false } }
    val update by app.updates.state.collectAsState()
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
            val cs = MaterialTheme.colorScheme
            // A shade off the page, so the cards on it stand out, on pitch black too.
            ModalDrawerSheet(drawerContainerColor = lerp(cs.surface, cs.surfaceContainerLow, 0.4f)) {
                Text("AgentDock", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 12.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp)) {
                    MenuTile(Icons.Outlined.AddComment, "New chat", cs.primary) { close(); onSwitch(app.chats.quick()) }
                    MenuTile(Icons.Outlined.Folder, "Projects", onClick = onProjects)
                    MenuTile(Icons.Outlined.Schedule, "Tasks") { app.page = AgentApp.Page.Tasks }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (searching) SearchField(query, { query = it }, Modifier.weight(1f)) { query = ""; searching = false }
                    else {
                        Text(if (saved?.isEmpty() == true) "Your chats show up here" else "Chats", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                        if (chats.size > 1) IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Search chats", tint = cs.onSurfaceVariant) }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerLow), contentPadding = PaddingValues(6.dp)) {
                    if (found?.isEmpty() == true) item {
                        Text("No chat has that in it", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                    items(listed, key = { it.project + "/" + it.id }) { p ->
                        val current = p.id == chat.id
                        Box(Modifier.animateItem().clip(RoundedCornerShape(18.dp)).background(if (current) cs.primaryContainer.copy(alpha = 0.6f) else Color.Transparent).padding(start = 6.dp)) {
                            ChatRow(p, current, acting, dots = true) { if (current) close() else onSwitch(app.chats.past(p.project, p.id)) }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 10.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerLow)
                    .clickable(onClickLabel = "Show all limits") { usage = true }.padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                    UsageList(limits, short = true)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).clip(CircleShape).background(cs.surfaceContainerHigh).clickable(onClick = onSettings).height(52.dp).padding(start = 18.dp, end = 8.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Settings, null, tint = cs.onSurface)
                    Text("Settings", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (releaseOf(update) != null) Row(Modifier.height(36.dp).clip(CircleShape).background(cs.primary).clickable(role = Role.Button) { app.updates.show() }.padding(start = 12.dp, end = 16.dp),
                        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Download, null, Modifier.size(18.dp), tint = cs.onPrimary)
                        Text("Update", style = MaterialTheme.typography.labelLarge, color = cs.onPrimary)
                    }
                }
            }
        },
    ) {
        content({ scope.launch { drawer.open() } })
        BackHandler(enabled = showing) { close() }
    }

    if (usage) AlertDialog(
        onDismissRequest = { usage = false }, title = { Text("Usage") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp)) {
                UsageList(limits, short = false)
                Text("This is for your whole Claude account, so use on other devices counts too.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { usage = false }) { Text("Close") } },
        dismissButton = { TextButton(onClick = { chat.askUsage() }) { Text("Refresh") } },
    )
    ChatDialogs(acting, chat, onSwitch) { reload++ }
}

/** The chat of a list that is about to be renamed, moved or deleted. */
internal class ChatActions {
    var renaming by mutableStateOf<PastChat?>(null)
    var moving by mutableStateOf<PastChat?>(null)
    var deleting by mutableStateOf<PastChat?>(null)
}

/** A chat in a list, with everything that can be done with it: held, or with [dots] also behind a button. */
@Composable
internal fun ChatRow(p: PastChat, current: Boolean, acting: ChatActions, dots: Boolean, showProject: Boolean = true, onClick: () -> Unit) {
    val settings = LocalContext.current.app.settings
    val pinned by settings.pinned.collectAsState()
    val pin = p.id in pinned
    PastRow(p, current, showProject, pin, dense = dots, dots = dots, onPin = { settings.setPinned(if (pin) pinned - p.id else pinned + p.id) }, onRename = { acting.renaming = p },
        onMove = if (Chats.isQuick(p.project)) ({ acting.moving = p }) else null, onClick = onClick, onDelete = { acting.deleting = p })
}

/** A name for a folder in Downloads that every phone accepts. */
internal fun folderFor(title: String) = title.map { if (it.isISOControl() || it in "/\\:*?\"<>|") ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").take(60).trim(' ', '.').ifEmpty { "Chat" }

/** The questions that go with [ChatActions]. [chat] is the one on screen, [onChanged] reads the list again. */
@Composable
internal fun ChatDialogs(acting: ChatActions, chat: Chat, onSwitch: (Chat) -> Unit, onChanged: () -> Unit) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    acting.renaming?.let { p ->
        RenameDialog(p.title, onDismiss = { acting.renaming = null }) { new ->
            acting.renaming = null
            scope.launch { withContext(Dispatchers.IO) { runCatching { app.chats.rename(p.project, p.id, new) } }; onChanged() }
        }
    }
    acting.moving?.let { p ->
        MoveDialog(p.project, p.title, onDismiss = { acting.moving = null }) { to -> acting.moving = null; if (p.id == chat.id) onSwitch(app.chats.past(to, p.id)) else onChanged() }
    }
    acting.deleting?.let { p ->
        val ctx = LocalContext.current
        val own = Chats.isQuick(p.project)
        val dir = File(app.linux.projects, p.project)
        val files by produceState(emptyList<File>(), p.id) { if (own) value = withContext(Dispatchers.IO) { runCatching { madeIn(dir).toList() }.getOrDefault(emptyList()) } }
        /** Those that are in Downloads. */
        var kept by remember(p.id) { mutableStateOf(emptySet<File>()) }
        var asked by remember(p.id) { mutableStateOf(false) }
        var saving by remember(p.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!saving) acting.deleting = null }, title = { Text("Delete this chat?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("\"${p.title}\" is removed from this phone. " + if (own) "Files Claude made in it are deleted too." else "Files in ${p.project} stay.")
                    if (files.isNotEmpty()) FilledTonalButton(enabled = !saving && kept.size < files.size, modifier = Modifier.fillMaxWidth(), onClick = {
                        asked = true; saving = true
                        val into = folderFor(p.title)
                        scope.launch {
                            for (f in files - kept) {
                                val under = f.parentFile!!.relativeTo(dir).path
                                if (withContext(Dispatchers.IO) { toDownloads(ctx, f, folder = if (under.isEmpty()) into else "$into/$under") }) kept = kept + f
                            }
                            saving = false
                        }
                    }) {
                        val n = files.size
                        Text(if (!asked) "Save ${if (n == 1) "1 file" else "$n files"} to Downloads" else if (saving) "Saved ${kept.size} of $n" else if (kept.size < n) "${n - kept.size} not saved. Try again" else "Saved in Downloads")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !saving, onClick = {
                    acting.deleting = null
                    if (Chats.isQuick(p.project)) app.sessions.open.value.filter { it.project == p.project }.forEach(app.sessions::close)
                    scope.launch {
                        app.chats.close(p.project, p.id)
                        withContext(Dispatchers.IO) { runCatching { app.chats.delete(p.project, p.id) } }
                        onChanged()
                        if (p.id == chat.id) onSwitch(app.chats.quick())
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = { acting.deleting = null }) { Text("Cancel") } },
        )
    }
}

/** One of the three buttons at the top of the menu. */
@Composable
private fun RowScope.MenuTile(icon: ImageVector, text: String, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Column(Modifier.weight(1f).press(source).clip(RoundedCornerShape(20.dp)).background(cs.surfaceContainerHigh).clickable(source, LocalIndication.current, role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Icon(icon, null, tint = tint)
        Text(text, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Takes the place of the "Chats" line, so searching needs no room of its own. */
@Composable
internal fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier, hint: String = "Search chats", onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(modifier) {
        if (query.isEmpty()) Text(hint, style = style, color = cs.onSurfaceVariant)
        BasicTextField(query, onChange, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint }, singleLine = true,
            textStyle = style.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.primary))
    }
    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Clear search", tint = cs.onSurfaceVariant) }
}

private fun resets(ctx: Context, time: Long, short: Boolean): String {
    val day = if (DateUtils.isToday(time)) 0 else if (short) DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL else DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
    return "Resets " + DateUtils.formatDateTime(ctx, time, DateUtils.FORMAT_SHOW_TIME or day)
}

/** The limits as bars. [short] leaves out those for a single model, and keeps each to one line and its bar. */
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(l.name, style = MaterialTheme.typography.labelLarge)
                Text(if (short) l.resets?.let { resets(ctx, it, true) }.orEmpty() else "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${l.percent}% used", style = MaterialTheme.typography.labelLarge, color = if (l.percent >= 90) cs.error else cs.primary)
            }
            LinearProgressIndicator({ (l.percent / 100f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = if (l.percent >= 90) cs.error else cs.primary)
            if (!short) l.resets?.let { Text(resets(ctx, it, false), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
        }
    }
}
