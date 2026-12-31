package com.agentdock.app.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.saveable.rememberSaveable
import com.agentdock.app.chat.Block
import com.agentdock.app.chat.FileNames
import com.agentdock.app.chat.Markdown
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentdock.app.AgentApp
import com.agentdock.app.app
import com.agentdock.app.chat.Ask
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.ChatState
import com.agentdock.app.chat.Choice
import com.agentdock.app.chat.DiffLine
import com.agentdock.app.chat.FileChange
import com.agentdock.app.chat.Doing
import com.agentdock.app.chat.Item
import com.agentdock.app.chat.NoticeItem
import com.agentdock.app.chat.PastChat
import com.agentdock.app.chat.Photo
import com.agentdock.app.chat.Place
import com.agentdock.app.chat.Steps
import com.agentdock.app.chat.TextItem
import com.agentdock.app.chat.ThoughtItem
import com.agentdock.app.chat.ToolItem
import com.agentdock.app.chat.UserItem
import com.agentdock.app.chat.Wait
import com.agentdock.app.chat.Words
import com.agentdock.app.data.Settings
import com.agentdock.app.data.VoiceFiles
import com.agentdock.app.linux.Session
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import androidx.core.content.FileProvider
import java.io.File

/** Shows [content] with the text size chosen for chats. Buttons and the rest of the app keep theirs. */
@Composable
internal fun ChatText(content: @Composable () -> Unit) {
    val size by LocalContext.current.app.settings.chatTextSize.collectAsState()
    val now = LocalDensity.current
    val scaled = if (size == Settings.CHAT_TEXT_SIZE) now else Density(now.density, now.fontScale * size / Settings.CHAT_TEXT_SIZE)
    CompositionLocalProvider(LocalDensity provides scaled, content = content)
}

/** [onMenu] is set for a chat without a project, which has the app's menu where others have the back arrow. */
@Composable
fun ChatScreen(chat: Chat, onSwitch: (Chat) -> Unit, onTerminal: (Session) -> Unit, onBack: () -> Unit, onMenu: (() -> Unit)? = null) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val state by chat.state.collectAsState()
    val quick = onMenu != null
    // On an empty new chat, Back leaves the app.
    BackHandler(enabled = !quick || state.items.isNotEmpty(), onBack = onBack)
    /** What is looked for in all chats, from the top bar of an empty new chat; null when the search is closed. */
    var search by remember(chat) { mutableStateOf<String?>(null) }
    val start = quick && !state.loading && state.items.isEmpty()
    BackHandler(enabled = start && search != null) { search = null }
    val typing = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var title by remember { mutableStateOf<String?>(null) }
    var renames by remember { mutableStateOf(0) }
    LaunchedEffect(chat, state.busy, renames) { title = withContext(Dispatchers.IO) { app.chats.title(chat) } }
    val files = remember(chat) { { path: String -> app.linux.file(chat.where(path), chat.project) } }
    var opened by remember(chat) { mutableStateOf<File?>(null) }
    val openIt = remember(chat) { { f: File -> opened = f } }
    val looked = remember(state.items) { Steps.pictures(state.items, "/root/projects/${chat.project}") }
    val made = remember(state.items) { Steps.files(state.items, "/root/projects/${chat.project}") }
    opened?.let { OpenFile(it, File(app.linux.projects, chat.project), picturesOf(state.items, looked, files)) { opened = null } }
    var held by remember { mutableStateOf<Item?>(null) }
    /** A spoken conversation is on. */
    var talking by remember(chat) { mutableStateOf(false) }
    /** The app's own voice is offered before the first conversation, and as long as it is being downloaded. */
    var offering by remember(chat) { mutableStateOf(false) }
    fun offers() = english(app.settings) && !app.voiceFiles.ready && (!app.settings.voiceOffered || app.voiceFiles.state.value !is VoiceFiles.State.None)
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { keyboard?.hide(); talking = true }
        else Toast.makeText(app, "Talking needs the microphone. You can allow it in the phone's settings for AgentDock.", Toast.LENGTH_LONG).show()
    }
    var insert by remember { mutableStateOf<String?>(null) }
    /** What is looked for in this chat; null when the search is closed. */
    var find by remember { mutableStateOf<String?>(null) }
    var at by remember { mutableStateOf(0) }
    /** The person came from a search: once all messages are there, the one it showed is brought up. */
    var landing by remember { mutableStateOf(false) }
    val look by chat.look.collectAsState()
    LaunchedEffect(look) { look?.let { find = it; at = 0; landing = true; chat.look.value = null } }
    val hits = remember(state.items, find) { find?.takeIf { it.isNotBlank() }?.let { q -> state.items.filter { written(it)?.contains(q, ignoreCase = true) == true }.map { it.key }.asReversed() }.orEmpty() }
    var sheet by remember { mutableStateOf("") }
    // Starts with what is known already, and is looked up again below.
    var saved by remember { mutableStateOf(app.chats.all.value.orEmpty().filter { it.id != chat.id && (quick || it.project == chat.project) }) }
    var reload by remember { mutableStateOf(0) }
    val list = rememberLazyListState()
    LaunchedEffect(chat) { chat.open() }
    val open by app.chats.open.collectAsState()
    val done by app.chats.done.collectAsState()
    val pinned by app.settings.pinned.collectAsState()
    LaunchedEffect(chat, reload, sheet, open, done, pinned) { saved = withContext(Dispatchers.IO) { if (quick) app.chats.recent(11, pinned) else app.chats.saved(chat.project) }.filter { it.id != chat.id || sheet.isNotEmpty() } }

    // The list is drawn from the bottom up, so index 0 is the newest message.
    val newest = state.items.size
    LaunchedEffect(newest) { if (list.firstVisibleItemIndex <= 2) list.scrollToItem(0) }
    /** Sends a message once more as it was, with its pictures. */
    fun sendAgain(m: UserItem) {
        scope.launch(Dispatchers.Main) {
            val photos = withContext(Dispatchers.IO) { m.pictures.mapNotNull { runCatching { File(it).readBytes() }.getOrNull() } }
            chat.send(m.text, photos)
            list.scrollToItem(0)
        }
    }

    /** Files Claude changed for the newest message, once it is done. */
    val turn = remember(state.items, state.busy) { if (state.busy) emptyList() else Words.changes(state.items.filterNot { it is UserItem && it.queued }.takeLastWhile { it !is UserItem }) }
    // The search shows the first place in a chat, and the hits begin with the newest.
    LaunchedEffect(landing, hits, state.loading, state.older) { if (landing && !state.loading && !state.older && hits.isNotEmpty()) { at = hits.lastIndex; landing = false } }
    LaunchedEffect(hits, at) {
        val i = Steps.places(state.items).asReversed().indexOfFirst { it.key == hits.getOrNull(at) }
        if (i >= 0) list.scrollToItem(i + if (state.busy && state.asks.isEmpty() || turn.isNotEmpty()) 1 else 0)
    }
    val places = remember(state.items) { Steps.places(state.items) }
    /** The steps Claude is taking now, if that is what it does. */
    val current = if (state.busy) places.lastOrNull { (it.items.last() as? UserItem)?.queued != true }?.takeIf { it.isGroup }?.key else null
    val answers = remember(state.items, state.busy) { finalTexts(state.items, state.busy) }
    val scrolledUp by remember { derivedStateOf { list.firstVisibleItemIndex > 2 } }

    // Until something was written there is nothing to name.
    val named = state.items.isNotEmpty()
    val name = title?.takeIf { named } ?: state.items.firstNotNullOfOrNull { it as? UserItem }?.let { it.text.lineSequence().first().ifEmpty { "Photo" } }
        ?: (if (state.loading) title ?: app.chats.all.value?.firstOrNull { it.id == chat.id }?.title else null) ?: if (quick) "New chat" else chat.project

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawing)) {
        find?.let { q ->
            BackHandler { find = null }
            FindBar(q, at, hits.size, onChange = { find = it; at = 0; landing = false }, onMove = { at = (at + it).mod(maxOf(1, hits.size)) }, onClose = { find = null })
        } ?: ChatTop(name, if (quick || !named) null else chat.project, state, onRename = if (named) ({ sheet = "rename" }) else null, onBack, onMenu = onMenu?.let { { search = null; it() } }, search = search.takeIf { start }, onSearch = if (start) ({ search = it }) else null, onNew = { if (quick) onSwitch(app.chats.quick()) else onSwitch(app.chats.fresh(chat.project)) }, onPast = { sheet = "past" },
            onTerminal = { onTerminal(app.sessions.shell(chat.project)) }, onFind = if (named) ({ find = ""; at = 0 }) else null,
            onFiles = { sheet = "files" }, onGitHub = { app.page = AgentApp.Page.GitHub(chat.project) },
            onChanges = { sheet = "changes" }, onSave = if (named && !state.older) ({ sheet = "save" }) else null, onMove = if (named && Chats.isQuick(chat.project)) ({ sheet = "move" }) else null, onClean = { sheet = "clean" })
        // The message box is measured first, so a request above it can never squeeze it: only what is in the request scrolls.
        Column(Modifier.weight(1f).fillMaxWidth()) {
        CompositionLocalProvider(LocalFile provides files, LocalPictures provides { picturesOf(chat.state.value.items, looked, files) }, LocalOpen provides openIt, LocalLooked provides looked) { Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.loading) Waiting() else if (state.items.isEmpty()) Welcome(chat, saved.sortedByDescending { it.id in pinned }.take(10), search, onSwitch, onChanged = { reload++ })
            else ChatText { LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), list, contentPadding = PaddingValues(top = 16.dp), reverseLayout = true) {
                if (state.busy && state.asks.isEmpty()) item("busy") { Working(state, current != null) }
                if (turn.isNotEmpty()) item("changed") { Changed(turn) { sheet = "changes" } }
                items(places.asReversed(), key = { it.key }) { place ->
                    val item = place.items.first()
                    // Only new messages fade in. Growing text must not make the others slide about.
                    Box(if (find != null && item.key == hits.getOrNull(at)) Modifier.background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f), RoundedCornerShape(14.dp)) else Modifier.animateItem(tween(220), null, null)) {
                        // Steps fold away, but not the pictures and files that came of them.
                        Column {
                            if (place.isGroup) StepGroup(place, place.key == current)
                            else Message(item, onSignIn = { app.settings.setLimits(emptyList()); onTerminal(app.sessions.login()) }, onActions = { held = item }, chat, answer = item.key in answers,
                                onAgain = if (state.busy || item !== state.items.last()) null else state.items.lastOrNull { it is UserItem && !it.queued }?.let { u -> { sendAgain(u as UserItem) } })
                            place.items.flatMap { looked[it.key].orEmpty() }.distinct().takeIf { it.isNotEmpty() }?.let { Looked(it) }
                            place.items.mapNotNull { made[it.key] }.forEach { path -> remember(path) { files(path) }?.let { FileCard(it, Modifier.padding(vertical = 4.dp)) } }
                        }
                    }
                }
                if (state.older) item("older") { Box(Modifier.fillMaxWidth().padding(vertical = 16.dp).semantics { contentDescription = "Loading older messages" }, Alignment.Center) { Dots() } }
            } }
            // Whatever scrolls up fades out under the header instead of being cut off.
            val back = MaterialTheme.colorScheme.surface
            Box(Modifier.fillMaxWidth().height(20.dp).background(Brush.verticalGradient(listOf(back, back.copy(alpha = 0f)))))
            androidx.compose.animation.AnimatedVisibility(scrolledUp, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f)) {
                SmallFloatingActionButton(onClick = { scope.launch { list.animateScrollToItem(0) } }, shape = CircleShape) { Icon(Lucide.ArrowDownward, "Newest message") }
            }
        } }
        if (!talking) state.asks.firstOrNull()?.let { key(it.id) { Appear(grow = true) { ChatText { AskCard(it, chat) } } } }
        }
        // While a question waits, its own field is the only one. The message box keeps what is in it.
        val aside = !talking && state.asks.firstOrNull()?.isQuestion == true
        val focus = LocalFocusManager.current
        LaunchedEffect(aside) { if (aside) focus.clearFocus() }
        Box(if (aside) Modifier.layout { m, c -> m.measure(c); layout(0, 0) {} } else Modifier) { Composer(chat, state, typing, onMode = { sheet = "mode" }, onModel = { sheet = "model" }, onEffort = { sheet = "effort" }, onStop = chat::stop, insert, onInserted = { insert = null }, onPrompts = { sheet = "prompts" }, onTalk = { if (offers()) offering = true else askMic.launch(Manifest.permission.RECORD_AUDIO) }) { text, photos ->
            chat.send(text, photos.map { it.jpeg })
            scope.launch { list.scrollToItem(0) }
        } }
    }

    if (talking) VoicePage(chat, name) { talking = false }
    fun talk() { offering = false; askMic.launch(Manifest.permission.RECORD_AUDIO) }
    if (offering) PackDialog("Use the phone's voice", onLater = { app.settings.voiceOffered = true; talk() }, onClose = { offering = false }) { talk() }
    held?.let { item -> MessageSheet(item, onDismiss = { held = null }) { insert = it; typing.requestFocus(); keyboard?.show() } }
    when (sheet) {
        "files" -> FilesSheet(chat, all = start) { sheet = "" }
        "clean" -> CleanUpSheet(chat) { sheet = "" }
        "changes" -> ChangesSheet(chat.project, state.items) { sheet = "" }
        "save" -> SaveChatDialog(name, state.items, files) { sheet = "" }
        "move" -> MoveDialog(chat.project, name, onDismiss = { sheet = "" }) { to -> sheet = ""; onSwitch(app.chats.past(to, chat.id)) }
        "prompts" -> PromptsSheet(chat.draft, onDismiss = { sheet = "" }) { sheet = ""; insert = it }
        "mode" -> PickSheet("How should Claude work?", listOf(
            Choice("default", "Ask first", "Claude asks before it changes files or runs commands"),
            Choice("acceptEdits", "Accept edits", "Files are changed without asking. Most commands still ask"),
            Choice("plan", "Plan", "Claude looks around and shows you a plan before changing anything"),
            Choice("auto", "Auto", "Claude works on its own, and a safety check reviews what it does"),
            Choice("dontAsk", "Don't ask", "Claude never asks. Anything that needs permission is skipped"),
        ), state.mode, { sheet = "" }) { chat.setMode(it) }
        "model" -> PickSheet("Model", state.models.ifEmpty { listOf(Choice("default", "Default", "The list shows up once Claude has started")) },
            state.model, { sheet = "" }) { chat.setModel(it) }
        "effort" -> PickSheet("How hard should Claude think?", efforts(state).let { can ->
            listOf(Choice("default", "Default", "Claude Code picks what suits the model")) + listOf(
                Choice("low", "Low", "Fastest, and uses the least of your limit"),
                Choice("medium", "Medium", "For everyday tasks"),
                Choice("high", "High", "Thinks longer, for harder work"),
                Choice("xhigh", "Extra high", "For difficult problems. Slower, and uses more of your limit"),
                Choice("max", "Max", "Thinks the most. Slowest, and uses your limit fastest"),
            ).filter { it.value in can }
        }, state.effort, { sheet = "" }) { chat.setEffort(it) }
        "rename" -> RenameDialog(name, onDismiss = { sheet = "" }) { new ->
            sheet = ""
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { app.chats.rename(chat, new) }.isSuccess }
                if (!ok) Toast.makeText(app, "The name could not be saved", Toast.LENGTH_LONG).show()
                renames++
            }
        }
        "past" -> PastSheet(saved, chat.id, onDismiss = { sheet = "" }, onOpen = { sheet = ""; onSwitch(app.chats.past(chat.project, it.id)) }, onDelete = { p ->
            scope.launch {
                withContext(Dispatchers.IO) { app.chats.delete(chat.project, p.id) }
                if (p.id == chat.id) { sheet = ""; onSwitch(app.chats.fresh(chat.project)) } else reload++
            }
        })
    }
}

/** In the middle while a chat is read. Not for a moment only, which would just flicker. */
@Composable
private fun Waiting() {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300); long = true }
    if (long) Box(Modifier.fillMaxSize().semantics { contentDescription = "Loading chat" }, Alignment.Center) { Dots(Modifier.size(28.dp)) }
}

/** The levels the chosen model knows; empty when it has none. All of them until Claude has started and told. */
private fun efforts(state: ChatState) = if (state.models.isEmpty()) Words.EFFORTS else state.models.firstOrNull { it.value == state.model }?.efforts ?: Words.EFFORTS

@Composable
internal fun RenameDialog(name: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val field = remember { TextFieldState(name) }
    PopUp(
        onDismissRequest = onDismiss, title = { Text("Rename chat") },
        text = {
            OutlinedTextField(field, Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine, label = { Text("Name") },
                supportingText = { Text("Leave it empty to go back to the automatic title") })
        },
        confirmButton = { TextButton(onClick = { onSave(field.text.toString()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** [project] is shown under the chat's name when it belongs to one. Tapping the name renames the chat. */
@Composable
private fun ChatTop(name: String, project: String?, state: ChatState, onRename: (() -> Unit)?, onBack: () -> Unit, onMenu: (() -> Unit)?, search: String?, onSearch: ((String?) -> Unit)?, onNew: () -> Unit, onPast: () -> Unit, onTerminal: () -> Unit,
                    onFind: (() -> Unit)?, onFiles: () -> Unit, onGitHub: () -> Unit, onChanges: () -> Unit, onSave: (() -> Unit)?, onMove: (() -> Unit)?, onClean: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    // The same shape, width and colour as the message box at the bottom.
    Row(Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp).fillMaxWidth().height(60.dp).clip(RoundedCornerShape(26.dp)).background(cs.surfaceContainerHigh).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = onMenu ?: onBack, colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = cs.surfaceContainerHighest, contentColor = cs.onSurface)) {
            if (onMenu != null) Icon(Lucide.Menu, "Menu") else Icon(Lucide.ArrowBack, "Back")
        }
        // An empty new chat has no name and nothing to say, so there is room to look for another one.
        if (onSearch != null) Row(Modifier.weight(1f).padding(start = 4.dp, end = 4.dp).height(44.dp).clip(CircleShape).background(cs.surfaceContainerHighest)
            .clickable(enabled = search == null, role = Role.Button) { onSearch("") }.padding(start = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(Lucide.Search, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
            if (search == null) Text("Search chats", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
            else SearchField(search, onSearch, Modifier.weight(1f)) { onSearch(null) }
        }
        else Column(Modifier.weight(1f).padding(start = 4.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = onRename != null, onClickLabel = "Rename chat") { onRename?.invoke() }.padding(horizontal = 4.dp, vertical = 4.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val status = if (state.asks.isNotEmpty()) "Waiting for you" else if (state.busy) "Working" else "Ready"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Doing.of(state, false)?.let { Box(Modifier.padding(end = 6.dp).size(8.dp).background(Color(it.colour), CircleShape)) }
                Text(if (project == null) status else "$status, $project", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        if (onSearch == null) IconButton(onClick = onNew) { Icon(Lucide.AddComment, "New chat") }
        if (search == null) Box {
            IconButton(onClick = { menu = true }) { Icon(Lucide.MoreVert, "More") }
            Menu(menu, { menu = false }) {
                @Composable
                fun row(icon: ImageVector, text: String, enabled: Boolean = true, tint: Color = cs.onSurface, go: () -> Unit) = MenuRow(icon, text, enabled, tint, 40.dp) { menu = false; go() }
                @Composable
                fun line() = HorizontalDivider(Modifier.padding(horizontal = 18.dp, vertical = 3.dp), color = cs.outlineVariant.copy(alpha = 0.5f))
                state.used?.let { used ->
                    Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 8.dp).semantics(mergeDescendants = true) {}) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.SpaceBetween) {
                            Text("5-hour limit", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            Text("$used%", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                        }
                        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(cs.outline.copy(alpha = 0.4f))) {
                            Box(Modifier.fillMaxWidth((used / 100f).coerceIn(0.02f, 1f)).height(4.dp).background(if (used >= 90) cs.error else cs.primary, CircleShape))
                        }
                    }
                }
                if (onRename != null) row(Lucide.Edit, "Rename") { onRename() }
                if (onFind != null) row(Lucide.Search, "Find in chat") { onFind() }
                if (onMenu == null) row(Lucide.History, "Past chats") { onPast() }
                if (onRename != null || onFind != null || onMenu == null) line()
                row(Lucide.Description, "Files") { onFiles() }
                if (onSearch == null) row(Lucide.Difference, "What changed") { onChanges() }
                if (onSave != null) row(Lucide.SaveAlt, "Save or share") { onSave() }
                line()
                if (onMove != null) row(Lucide.DriveFileMove, "Move to project", enabled = !state.busy) { onMove() }
                row(Lucide.CloudUpload, "GitHub") { onGitHub() }
                row(Lucide.Terminal, "Terminal") { onTerminal() }
                // An empty new chat has nothing to clean. Not while Claude works either: it may need the files.
                if (onSearch == null) {
                    line()
                    row(Lucide.CleaningServices, "Clean up", enabled = !state.busy, tint = cs.primary) { onClean() }
                }
            }
        }
    }
}

@Composable
private fun Welcome(chat: Chat, saved: List<PastChat>, query: String?, onSwitch: (Chat) -> Unit, onChanged: () -> Unit) {
    val app = LocalContext.current.app
    val acting = remember { ChatActions() }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 16.dp)) {
        val quick = Chats.isQuick(chat.project)
        val all by app.chats.all.collectAsState()
        var found by remember { mutableStateOf<List<PastChat>?>(null) }
        LaunchedEffect(query, all) {
            if (query.isNullOrBlank()) { found = null; return@LaunchedEffect }
            delay(250) // Until the typing pauses.
            found = withContext(Dispatchers.IO) { app.chats.search(all ?: app.chats.recent(), query.trim()) }
        }
        if (found == null) Text("What should we work on?", style = MaterialTheme.typography.headlineSmall)
        if (!quick) Text("Claude can read, write and run files in ${chat.project}.", style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        val listed = found ?: saved
        if (found?.isEmpty() == true) Text("No chat has that in it", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        else if (listed.isNotEmpty()) Appear { Column {
            Text(if (found == null) "Recent chats" else "Found chats", style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(top = if (found == null) 24.dp else 0.dp, bottom = 10.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 4.dp)) {
                listed.forEachIndexed { n, p ->
                    if (n > 0) HorizontalDivider(Modifier.padding(horizontal = 8.dp), color = cs.outlineVariant.copy(alpha = 0.5f))
                    ChatRow(p, current = false, acting, dots = false, showProject = quick) { onSwitch(app.chats.past(p.project, p.id).also { it.look.value = p.found?.query }) }
                }
            }
        } }
    }
    ChatDialogs(acting, chat, onSwitch, onChanged)
}

@Composable
private fun Pill(text: String, icon: ImageVector? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.clip(CircleShape).background(cs.surfaceContainerHighest).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant); Spacer(Modifier.width(6.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- Messages ---------------------------------------------------------------------------------------

private fun written(item: Item): String? = when (item) { is UserItem -> item.text; is TextItem -> item.text; else -> null }

/** The keys of the texts that end what Claude had to say to a message. */
private fun finalTexts(items: List<Item>, busy: Boolean): Set<String> {
    val found = HashSet<String>()
    var last = !busy
    for (i in items.asReversed()) when (i) {
        is UserItem -> if (!i.queued) last = true
        is TextItem -> { if (last) found += i.key; last = false }
        is ToolItem -> last = false
        else -> Unit
    }
    return found
}

/** Holding text selects it. Tapping one's own message opens what can be done with it; [answer] has buttons for that below. */
@Composable
private fun Message(item: Item, onSignIn: () -> Unit, onActions: () -> Unit, chat: Chat, answer: Boolean, onAgain: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    when (item) {
        is UserItem -> Column(Modifier.fillMaxWidth().padding(start = 48.dp, top = 14.dp, bottom = 10.dp), Arrangement.spacedBy(6.dp), Alignment.End) {
            if (item.pictures.size <= 3) item.pictures.forEach { Picture(File(it), "Your picture", height = 200.dp) }
            else LazyRow(Modifier.height(140.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(item.pictures) { Picture(File(it), "Your picture", height = 140.dp, sharp = 500) } }
            if (item.text.isNotEmpty() || item.photos > item.pictures.size) Surface(shape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp), color = cs.primaryContainer.copy(alpha = if (item.queued) 0.55f else 1f),
                modifier = Modifier.clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp)).clickable(onClickLabel = "Message actions", onClick = onActions)) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (item.photos > item.pictures.size) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Lucide.Image, null, Modifier.size(16.dp), tint = cs.onPrimaryContainer)
                        Text(if (item.photos == 1) " 1 photo" else " ${item.photos} photos", style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer)
                    }
                    if (item.text.isNotEmpty()) SelectionContainer { Text(item.text, style = MaterialTheme.typography.bodyLarge, color = cs.onPrimaryContainer) }
                }
            }
            if (item.queued) Column(horizontalAlignment = Alignment.End) {
                Text(when (item.wait) {
                    Wait.NEXT -> "Claude reads this after the current step"
                    Wait.LATER -> "Waits until Claude is done"
                    Wait.NOW -> "Claude is about to read this"
                }, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                if (item.wait != Wait.NOW) Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { chat.readNow(item) }) { Text("Read now") }
                    if (item.wait == Wait.NEXT) TextButton(onClick = { chat.readLater(item) }) { Text("When done") }
                    TextButton(onClick = { chat.edit(item) }) { Text("Edit") }
                    TextButton(onClick = { chat.cancel(item) }) { Text("Cancel") }
                }
            }
        }
        is TextItem -> Column(Modifier.fillMaxWidth()) {
            MarkdownView(item.text, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = if (answer) 0.dp else 8.dp), card = if (!answer) null else remember(chat) { { f: File -> Chats.isQuick(chat.project) || !FileNames.isCode(f.name) } })
            if (answer) AnswerButtons(item.text, item.time, onAgain)
        }
        is ThoughtItem -> Thought(item)
        is ToolItem -> Step(item)
        is NoticeItem -> if (item.error) Surface(shape = RoundedCornerShape(18.dp), color = cs.errorContainer, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(Modifier.padding(16.dp)) {
                SelectionContainer { Text(item.text, color = cs.onErrorContainer, style = MaterialTheme.typography.bodyMedium) }
                if (item.signIn) Button(onClick = onSignIn, modifier = Modifier.padding(top = 10.dp)) { Text("Sign in") }
            }
        } else Text(item.text, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
    }
}

/** Copies or shares a whole answer, and says when it was given. [onAgain] is set for the newest one. */
@Composable
private fun AnswerButtons(text: String, time: Long, onAgain: (() -> Unit)?) {
    val ctx = LocalContext.current
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    // The first sign lines up with the text above it.
    Row(Modifier.offset(x = (-11).dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { ctx.copy(text); copied = true }, Modifier.size(40.dp)) { Icon(if (copied) Lucide.Check else Lucide.ContentCopy, if (copied) "Copied" else "Copy answer", Modifier.size(18.dp), tint = tint) }
        IconButton(onClick = { ctx.shareText(text) }, Modifier.size(40.dp)) { Icon(Lucide.Share, "Share answer", Modifier.size(18.dp), tint = tint) }
        if (onAgain != null) IconButton(onClick = onAgain, Modifier.size(40.dp)) { Icon(Lucide.Refresh, "Try again", Modifier.size(18.dp), tint = tint) }
        if (time > 0) Text(remember(time) { if (DateUtils.isToday(time)) clock(ctx, time) else DateUtils.formatDateTime(ctx, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL) },
            Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

private fun icon(tool: String) = when (tool) {
    "Read" -> Lucide.Description
    "Write", "Edit", "MultiEdit", "NotebookEdit" -> Lucide.Edit
    "Bash", "PowerShell" -> Lucide.Terminal
    "Grep", "Glob", "LS" -> Lucide.Search
    "WebSearch", "WebFetch" -> Lucide.Language
    "Task", "Agent" -> Lucide.SmartToy
    "TodoWrite", "TaskCreate", "TaskUpdate", "TaskList", "TaskGet", "ExitPlanMode" -> Lucide.Checklist
    else -> Lucide.Build
}

/** The pictures sent by either side, oldest first, to swipe through. [looked]: those of Claude's steps that are shown. */
private fun picturesOf(items: List<Item>, looked: Map<String, List<String>>, file: (String) -> File?): List<File> = items.flatMap { i ->
    when (i) {
        is UserItem -> i.pictures.map(::File)
        is ToolItem -> looked[i.key].orEmpty().map(::File)
        is TextItem -> if ("![" !in i.text) emptyList() else Markdown.parse(i.text).filterIsInstance<Block.Image>().filter { !it.src.startsWith("http") }.mapNotNull { file(it.src) }
        else -> emptyList()
    }
}.filterNot(::isVideo).distinctBy { it.path }

/** Pictures of steps that are shown under them, open for all to see: [Steps.pictures]. */
private val LocalLooked = compositionLocalOf { emptyMap<String, List<String>>() }

/** Pictures Claude looked at; many go side by side. */
@Composable
private fun Looked(pictures: List<String>) {
    if (pictures.size <= 2) pictures.forEach { Picture(File(it), "Picture Claude looked at", Modifier.padding(vertical = 6.dp), 200.dp) }
    else LazyRow(Modifier.padding(vertical = 6.dp).height(140.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(pictures) { Picture(File(it), "Picture Claude looked at", height = 140.dp, sharp = 500) } }
}

/** Everything Claude did between two texts, as one line; tap to see each step. [live]: it is still at it. */
@Composable
private fun StepGroup(place: Place, live: Boolean) {
    val cs = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    val tools = place.items.filterIsInstance<ToolItem>()
    val failed = tools.count { it.failed }
    val last = tools.lastOrNull()
    val title = if (live && last != null) Words.step(last.name, last.input, last.result != null) else if (live) "Thinking" else remember(place) { Steps.summary(place.items) }
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerLow).animateContentSize()) {
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide steps" else "Show steps") { open = !open }.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (live) Dots()
                else Icon(Lucide.DoneAll, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                Text(title, style = MaterialTheme.typography.bodyMedium, color = if (live || open) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                if (live) { if (tools.size > 1) Text("${tools.size}", style = MaterialTheme.typography.labelMedium, color = cs.outline) }
                else if (failed > 0) Text("$failed failed", style = MaterialTheme.typography.labelMedium, color = cs.error)
                val turned by animateFloatAsState(if (open) 180f else 0f, label = "arrow")
                Icon(Lucide.ExpandMore, null, Modifier.padding(start = 8.dp).size(18.dp).rotate(turned), tint = cs.outline)
            }
            if (open) Column(Modifier.padding(bottom = 6.dp)) {
                remember(place) { Steps.runs(place.items) }.forEach { run ->
                    val first = run.first()
                    key(first.key) {
                        if (first is ThoughtItem) Thought(first, plain = true)
                        else if (first is ToolItem && run.size == 1) Step(first, plain = true)
                        else if (first is ToolItem) Expandable(icon(first.name), Words.step(first.name, first.input, true) + "  ${run.size} times", false, first.failed, plain = true) {
                            Column { run.forEach { key(it.key) { Step(it as ToolItem, plain = true, apart = true) } } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Thought(t: ThoughtItem, plain: Boolean = false) = Expandable(Lucide.Lightbulb, if (t.live) "Thinking" else "Thought about it", t.live, false, plain) {
    SelectionContainer { Text(t.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** [plain]: inside a group. [apart]: among others with the same name, so it is called by what sets it apart. */
@Composable
private fun Step(t: ToolItem, plain: Boolean = false, apart: Boolean = false) {
    val done = t.result != null
    val diff = remember(t.input) { Words.diff(t.name, t.input) }
    val added = diff.count { it.sign == '+' }
    val removed = diff.count { it.sign == '-' }
    val extra = when {
        added + removed > 0 -> "  +$added" + if (removed > 0) " -$removed" else ""
        t.steps > 0 -> "  ${t.steps} steps"
        else -> ""
    }
    val own = if (apart) Words.detail(t.name, t.input).lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120) else null
    Expandable(icon(t.name), (own ?: Words.step(t.name, t.input, done)) + extra, !done, t.failed, plain) {
        if (t.name == "ExitPlanMode") MarkdownView(t.input.optString("plan"))
        Words.detail(t.name, t.input).takeIf { it.isNotBlank() }?.let { Mono(it.take(4000)) }
        if (diff.isNotEmpty()) DiffView(diff)
        // Only what isn't shown outside already.
        if (t.key !in LocalLooked.current) Looked(t.pictures)
        t.result?.takeIf { it.isNotBlank() && diff.isEmpty() || t.failed && !t.result.isNullOrBlank() }?.let { Mono(it) }
    }
}

/** One quiet line for something Claude did; tap to see the details. */
@Composable
private fun Expandable(icon: ImageVector, title: String, live: Boolean, failed: Boolean, plain: Boolean = false, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Column(if (plain) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerLow).animateContentSize()) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (live) Dots()
            else Icon(if (failed) Lucide.ErrorOutline else icon, if (failed) "Didn't work" else null, Modifier.size(18.dp), tint = if (failed) cs.error else cs.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
            val turned by animateFloatAsState(if (open) 180f else 0f, label = "arrow")
            Icon(Lucide.ExpandMore, null, Modifier.size(18.dp).rotate(turned), tint = cs.outline)
        }
        if (open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun Mono(text: String) = SelectionContainer {
    Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()))
}

/** Under the newest answer: how much was changed for it. */
@Composable
private fun Changed(files: List<FileChange>, onClick: () -> Unit) = Row(Modifier.padding(vertical = 8.dp)) { Pill(total(files), Lucide.Difference, onClick) }

@Composable
internal fun DiffView(lines: List<DiffLine>) {
    val cs = MaterialTheme.colorScheme
    val green = Color(0xFF2E9E5B)
    Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest).verticalScroll(rememberScrollState())) {
        lines.take(300).forEach { l ->
            val tint = when (l.sign) { '+' -> green.copy(alpha = 0.18f); '-' -> cs.error.copy(alpha = 0.16f); else -> Color.Transparent }
            Text("${l.sign} ${l.text}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().background(tint).padding(horizontal = 8.dp, vertical = 1.dp))
        }
        if (lines.size > 300) Text("${lines.size - 300} more lines", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
    }
}

@Composable
private fun Working(state: ChatState, grouped: Boolean) {
    // A running step already shows its own spinner, and so does a group of them.
    val last = state.items.lastOrNull()
    if (grouped || last is ToolItem && last.result == null || last is TextItem && last.live) { Spacer(Modifier.height(8.dp)); return }
    Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Dots()
        Text("Thinking", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp))
    }
}

// ---- Claude asks --------------------------------------------------------------------------------------

/** What Claude wants to do, and the answers to it. Only its middle scrolls: the buttons are always whole, however little room a keyboard leaves. */
@Composable
internal fun AskCard(ask: Ask, chat: Chat) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp)) {
            if (ask.isQuestion) { Questions(ask, chat); return@Column }
            val risks = remember(ask) { Words.risks(ask) }
            val always = remember(ask) { if (ask.isPlan) null else Words.always(ask, Chats.isQuick(chat.project)) }
            Text(Words.ask(ask), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.weight(1f, fill = false).heightIn(max = 260.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (ask.isPlan) MarkdownView(ask.input.optString("plan"))
                ask.input.optString("description").takeIf { it.isNotBlank() && ask.tool == "Bash" }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
                Words.detail(ask.tool, ask.input).takeIf { it.isNotBlank() }?.let { all ->
                    val shown = all.take(3000)
                    Text(buildAnnotatedString {
                        append(shown)
                        for (p in risks.flatMap { it.parts }) if (p.last < shown.length) addStyle(SpanStyle(color = cs.error, background = cs.error.copy(alpha = 0.18f), fontWeight = FontWeight.SemiBold), p.first, p.last + 1)
                    }, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHighest).padding(12.dp))
                }
                val diff = remember(ask) { Words.diff(ask.tool, ask.input) }
                if (diff.isNotEmpty()) DiffView(diff)
            }
            risks.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp)) {
                    Icon(Lucide.Warning, null, Modifier.size(20.dp), tint = cs.error)
                    Column {
                        Text(r.title, style = MaterialTheme.typography.labelLarge, color = cs.error)
                        if (r.about.isNotEmpty()) Text(r.about, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            var telling by remember(ask) { mutableStateOf(false) }
            val instead = remember(ask) { TextFieldState() }
            if (telling) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(instead, Modifier.fillMaxWidth().focusRequester(focus), placeholder = { Text(if (ask.isPlan) "What should be different?" else "What should Claude do instead?") }, shape = RoundedCornerShape(14.dp),
                    lineLimits = TextFieldLineLimits.MultiLine(1, 3), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { telling = false }, Modifier.weight(1f)) { Text("Back", maxLines = 1) }
                    Button(onClick = { chat.deny(ask, instead.text.toString()) }, Modifier.weight(1f), enabled = instead.text.isNotBlank()) { Text("Send", maxLines = 1) }
                }
                return@Column
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { chat.deny(ask) }, Modifier.weight(1f)) { Text(if (ask.isPlan) "Keep planning" else "Don't allow", maxLines = 1) }
                Button(onClick = { chat.allow(ask) }, Modifier.weight(1f)) { Text(if (ask.isPlan) "Go ahead" else "Allow once", maxLines = 1) }
            }
            if (always != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest).clickable(role = Role.Button) { chat.allow(ask, always = true) }
                .padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Lucide.Repeat, null, Modifier.size(18.dp), tint = cs.primary)
                Column(Modifier.weight(1f)) {
                    Text(always.title, style = MaterialTheme.typography.labelLarge)
                    Column(Modifier.heightIn(max = 88.dp).verticalScroll(rememberScrollState())) { always.covers.forEach { Marked(it, MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) } }
                }
            }
            TextButton(onClick = { telling = true }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (ask.isPlan) "Say what to change" else "Say what to do instead") }
        }
    }
}

/** What Claude Code gets for a question the person left out while answering others. */
private const val SKIPPED = "(The user skipped this question)"

/** Claude's questions, one after another. */
@Composable
private fun ColumnScope.Questions(ask: Ask, chat: Chat) {
    val cs = MaterialTheme.colorScheme
    val questions = remember(ask) { ask.input.optJSONArray("questions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty() }
    val picked = remember(ask) { mutableStateMapOf<String, List<String>>() }
    val typed = remember(ask) { mutableStateMapOf<String, String>() }
    var n by remember(ask) { mutableIntStateOf(0) }
    fun answer(q: String) = typed[q]?.trim().orEmpty().ifEmpty { picked[q].orEmpty().joinToString(", ") }
    val q = questions.getOrNull(n)
    val text = q?.optString("question").orEmpty()
    val last = n >= questions.lastIndex
    fun next() {
        if (!last) { n++; return }
        val all = questions.associate { it.optString("question").let { t -> t to answer(t) } }
        if (all.values.all { it.isEmpty() }) chat.deny(ask) else chat.answer(ask, all.mapValues { it.value.ifEmpty { SKIPPED } })
    }
    Row(Modifier.fillMaxWidth().heightIn(min = if (questions.size > 1) 40.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        if (n > 0) IconButton(onClick = { n-- }, Modifier.offset(x = (-8).dp).size(40.dp)) { Icon(Lucide.ArrowBack, "Earlier question", Modifier.size(20.dp)) }
        Text(Words.ask(ask), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (questions.size > 1) Text("${n + 1} of ${questions.size}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
    }
    Spacer(Modifier.height(6.dp))
    if (q != null) key(n) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 340.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            val multi = q.optBoolean("multiSelect")
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
            val options = q.optJSONArray("options")
            for (i in 0 until (options?.length() ?: 0)) {
                val o = options?.optJSONObject(i) ?: continue
                val label = o.optString("label")
                val now = picked[text].orEmpty()
                val on = label in now
                val toggle = {
                    typed.remove(text)
                    picked[text] = if (!multi) listOf(label) else if (on) now - label else now + label
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (on) cs.secondaryContainer else cs.surfaceContainerHighest)
                    .clickable(onClick = toggle).padding(end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (multi) Checkbox(on, { toggle() }) else RadioButton(on, toggle)
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        o.optString("description").takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        OutlinedTextField(typed[text].orEmpty(), { typed[text] = it; if (it.isNotBlank()) picked.remove(text) }, Modifier.fillMaxWidth().padding(top = 8.dp),
            placeholder = { Text("Or type your own answer") }, shape = RoundedCornerShape(14.dp), maxLines = 3)
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { typed.remove(text); picked.remove(text); next() }, Modifier.weight(1f)) { Text("Skip") }
        Button(onClick = { next() }, Modifier.weight(1f), enabled = answer(text).isNotEmpty()) { Text(if (last) "Send answer" else "Next") }
    }
}

// ---- Looking for something, and doing something with a message ---------------------------------------------

@Composable
private fun FindBar(query: String, at: Int, count: Int, onChange: (String) -> Unit, onMove: (Int) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, onChange, Modifier.weight(1f).focusRequester(focus), placeholder = { Text("Find in chat") }, singleLine = true, shape = CircleShape,
            trailingIcon = { if (query.isNotBlank()) Text(if (count == 0) "None" else "${at + 1}/$count", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 12.dp)) })
        IconButton(enabled = count > 1, onClick = { onMove(1) }) { Icon(Lucide.ArrowUpward, "Earlier") }
        IconButton(enabled = count > 1, onClick = { onMove(-1) }) { Icon(Lucide.ArrowDownward, "Later") }
        IconButton(onClick = onClose) { Icon(Lucide.Close, "Close search") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageSheet(item: Item, onDismiss: () -> Unit, onEdit: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val text = written(item) ?: return
    Sheet(onDismiss) {
        @Composable
        fun row(icon: ImageVector, label: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 24.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 18.dp))
        }
        Column(Modifier.padding(bottom = 24.dp)) {
            row(Lucide.ContentCopy, "Copy") { ctx.copy(text); onDismiss() }
            row(Lucide.Share, "Share") { ctx.shareText(text); onDismiss() }
            if (item is UserItem) {
                row(Lucide.Edit, "Edit and send again") { onDismiss(); onEdit(text) }
                row(Lucide.BookmarkAdd, "Save as prompt") { app.settings.setPrompts((listOf(text) + app.settings.prompts.value).distinct()); onDismiss() }
            }
        }
    }
}

/** Requests kept for next time. [draft] is what is in the message box now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromptsSheet(draft: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val s = LocalContext.current.app.settings
    val prompts by s.prompts.collectAsState()
    val cs = MaterialTheme.colorScheme
    /** The one just deleted, and where it was. */
    var gone by remember { mutableStateOf<Pair<String, Int>?>(null) }
    Sheet(onDismiss) {
        Text("Saved prompts", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        LazyColumn(Modifier.weight(1f, fill = false)) {
            if (draft.isNotBlank() && draft.trim() !in prompts) item { TextButton(onClick = { s.setPrompts(listOf(draft.trim()) + prompts) }, Modifier.padding(horizontal = 12.dp)) { Text("Save what you typed") } }
            if (prompts.isEmpty()) item { Text("Type a request you use often, then open this again to save it.", color = cs.onSurfaceVariant, modifier = Modifier.padding(24.dp)) }
            items(prompts, key = { it }) { p ->
                Row(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(start = 24.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { gone = p to prompts.indexOf(p); s.setPrompts(prompts - p) }) { Icon(Lucide.Delete, "Delete prompt", tint = cs.onSurfaceVariant) }
                }
            }
            if (gone == null) item { Spacer(Modifier.height(24.dp)) }
        }
        // About as high as the row that went, so nothing moves under the finger.
        gone?.let { g -> Undo("Deleted", g, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), onEnd = { gone = null }) {
            s.setPrompts((prompts - g.first).toMutableList().apply { add(g.second.coerceIn(0, size), g.first) }); gone = null
        } }
    }
}

// ---- Writing ----------------------------------------------------------------------------------------------

/** How many pictures of one message Claude sees at once. Any more go along as files, because too many at once are refused. */
private const val SEEN_AT_ONCE = 20

/** Loads a picked or pasted photo, made small enough for Claude (1568 pixels on the long side). */
private suspend fun loadPhoto(ctx: Context, uri: Uri): Photo? = withContext(Dispatchers.IO) {
    runCatching {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > 1568) d.setTargetSize((info.size.width * 1568L / long).toInt().coerceAtLeast(1), (info.size.height * 1568L / long).toInt().coerceAtLeast(1))
        }
        val small = 240f / maxOf(bmp.width, bmp.height)
        Photo(ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray(),
            if (small >= 1f) bmp else Bitmap.createScaledBitmap(bmp, (bmp.width * small).toInt().coerceAtLeast(1), (bmp.height * small).toInt().coerceAtLeast(1), true))
    }.getOrNull()
}

/** Copies a file into the project, where Claude can read it. Gives its path there, or null when that didn't work. */
private suspend fun attach(ctx: Context, project: String, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val named = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val name = (named ?: uri.lastPathSegment ?: "file").substringAfterLast('/').replace(Regex("[\\p{Cntrl}\\\\]"), "").trimStart('.').takeLast(100).ifBlank { "file" }
        keep(ctx, project, name) { o -> ctx.contentResolver.openInputStream(uri)!!.use { it.copyTo(o) } }
    }.getOrNull()
}

/** Writes a new file next to the ones already attached, and gives its path in the project. */
private fun keep(ctx: Context, project: String, name: String, write: (java.io.OutputStream) -> Unit): String {
    val dir = File(File(ctx.app.linux.projects, project), "attachments").apply { mkdirs() }
    val to = generateSequence(0) { it + 1 }.map { File(dir, if (it == 0) name else name.substringBeforeLast('.') + "-$it" + name.substringAfterLast('.', "").let { e -> if (e.isEmpty()) "" else ".$e" }) }.first { !it.exists() }
    try { to.outputStream().use(write) } catch (e: Exception) { to.delete(); throw e }
    return "attachments/${to.name}"
}

/** The image on the clipboard, if there is one. Only looks at its kind, so Android shows no "pasted" message yet. */
private fun clipboardHasImage(ctx: Context) = ctx.getSystemService(ClipboardManager::class.java).primaryClipDescription?.hasMimeType("image/*") == true

private fun clipboardImages(ctx: Context): List<Uri> = ctx.getSystemService(ClipboardManager::class.java).primaryClip
    ?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun Composer(chat: Chat, state: ChatState, typing: FocusRequester, onMode: () -> Unit, onModel: () -> Unit, onEffort: () -> Unit, onStop: () -> Unit,
                     insert: String?, onInserted: () -> Unit, onPrompts: () -> Unit, onTalk: () -> Unit, onSend: (String, List<Photo>) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val field = remember { TextFieldState(chat.draft) }
    val text = field.text.toString()
    LaunchedEffect(text) { chat.draft = text }
    var photos by remember { mutableStateOf(chat.draftPhotos) }
    LaunchedEffect(photos) { chat.draftPhotos = photos }
    var files by remember { mutableStateOf(chat.draftFiles) }
    LaunchedEffect(files) { chat.draftFiles = files }
    // Written down when the typing pauses, and when the chat is left, so Android closing the app loses nothing.
    LaunchedEffect(text, photos, files) { delay(400); chat.keepDraftSoon() }
    DisposableEffect(chat) { onDispose { chat.keepDraftSoon() } }
    LaunchedEffect(insert) { if (insert != null) { field.setTextAndPlaceCursorAtEnd(if (field.text.isBlank()) insert else "${field.text.trimEnd()}\n$insert"); onInserted() } }
    /** Stop comes to where Send was, so for a moment a second tap does nothing. */
    var justSent by remember { mutableStateOf(false) }
    LaunchedEffect(justSent) { if (justSent) { delay(1000); justSent = false } }
    var adding by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    // How many batches are still being read; the message waits for them.
    var coming by remember { mutableStateOf(0) }
    // Pictures from before the app was closed take a moment to be read.
    LaunchedEffect(Unit) {
        if (!chat.photosWait) return@LaunchedEffect
        coming++
        try { withContext(Dispatchers.IO) { chat.readPhotos() }; photos = (chat.draftPhotos + photos).distinct() } finally { coming-- }
    }
    fun add(uris: List<Uri>) {
        scope.launch {
            var failed = 0
            coming++
            // One after another, so many large pictures are never in memory together.
            try {
                for (uri in uris) {
                    val p = loadPhoto(ctx, uri)
                    if (p == null) failed++
                    else if (photos.size < SEEN_AT_ONCE) photos = photos + p
                    else withContext(Dispatchers.IO) { runCatching { keep(ctx, chat.project, "photo.jpg") { it.write(p.jpeg) } }.getOrNull() }?.let { files = files + it } ?: failed++
                }
            } finally { coming-- }
            if (failed > 0) Toast.makeText(ctx, if (failed == 1) "A picture could not be opened" else "$failed pictures could not be opened", Toast.LENGTH_LONG).show()
        }
    }
    fun addFiles(uris: List<Uri>) {
        scope.launch {
            coming++
            val got = try { uris.map { attach(ctx, chat.project, it) } } finally { coming-- }
            files = files + got.filterNotNull()
            if (null in got) Toast.makeText(ctx, "A file could not be added", Toast.LENGTH_LONG).show()
        }
    }
    // A waiting message that was taken back goes into the box as it was, with its pictures and files.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.returned) {
        val back = state.returned ?: return@LaunchedEffect
        chat.gotReturned()
        if (!back.inTime) { Toast.makeText(ctx, "Claude has already read this message", Toast.LENGTH_LONG).show(); return@LaunchedEffect }
        val (typed, along) = Words.attached(back.item.text)
        field.setTextAndPlaceCursorAtEnd(listOf(field.text.toString().trimEnd(), typed).filter { it.isNotBlank() }.joinToString("\n"))
        files = (files + along).distinct()
        if (back.item.pictures.isNotEmpty()) add(back.item.pictures.map { Uri.fromFile(File(it)) })
        typing.requestFocus(); keyboard?.show()
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { addFiles(it) }
    // Something shared by another app goes into the box, ready to be sent.
    val shared = ctx.app.shared
    LaunchedEffect(shared) {
        // Not for a chat that is just leaving the screen.
        if (shared == null || ctx.app.chat !== chat) return@LaunchedEffect
        ctx.app.shared = null
        if (shared.text.isNotBlank()) field.setTextAndPlaceCursorAtEnd(listOf(field.text.toString(), shared.text).filter { it.isNotBlank() }.joinToString("\n"))
        val (pictures, others) = shared.files.partition { ctx.contentResolver.getType(it)?.startsWith("image/") == true }
        if (pictures.isNotEmpty()) add(pictures)
        if (others.isNotEmpty()) addFiles(others)
    }
    /** Where the phone's camera app puts its picture. It outlives this app being closed in between. */
    var shot by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> shot?.let(::File)?.takeIf { ok }?.let { add(listOf(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", it))) } }
    fun shoot() {
        // Copies to share are cleared from there after a day, and so is this one.
        val f = File(ctx.cacheDir, "share/${System.nanoTime()}/photo.jpg").apply { parentFile!!.mkdirs() }
        shot = f.path
        runCatching { camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)) }.onFailure { Toast.makeText(ctx, "This phone has no camera app", Toast.LENGTH_LONG).show() }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { add(it) }
    // Pictures pasted into the text box, from its Paste button or from the keyboard. Text goes on as usual.
    val pasted = remember {
        ReceiveContentListener { content ->
            if (!content.hasMediaType(MediaType.Image)) content else {
                val uris = arrayListOf<Uri>()
                val rest = content.consume { item -> item.uri?.let(uris::add) == true }
                if (uris.isNotEmpty()) add(uris)
                rest
            }
        }
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (said.isNotEmpty()) field.setTextAndPlaceCursorAtEnd(if (field.text.isBlank()) said else "${field.text.trimEnd()} $said")
    }
    // The phone's own speech app listens and writes; only a spoken conversation uses the microphone here.
    fun speak() = runCatching {
        speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "What should Claude do?")
            .apply { ctx.app.settings.voiceLanguage.value.takeIf { it.isNotEmpty() }?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) } })
    }.onFailure { Toast.makeText(ctx, "This phone has no voice typing. The Google app adds it.", Toast.LENGTH_LONG).show() }
    val ready = text.isNotBlank() || photos.isNotEmpty() || files.isNotEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        if (text.startsWith("/") && ' ' !in text) {
            val hits = remember(text, state.commands) { state.commands.filter { it.value.startsWith(text.drop(1), ignoreCase = true) }.take(5) }
            if (hits.isNotEmpty()) Surface(shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Column {
                    hits.forEach { c ->
                        Column(Modifier.fillMaxWidth().clickable { field.setTextAndPlaceCursorAtEnd(c.name + " ") }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(c.name, style = MaterialTheme.typography.bodyMedium)
                            if (c.hint.isNotBlank()) Text(c.hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        Surface(shape = RoundedCornerShape(26.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(start = 6.dp, end = 6.dp, top = if (photos.isEmpty()) 6.dp else 12.dp, bottom = 4.dp)) {
                if (photos.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 8.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
                    photos.forEach { p ->
                        Box {
                            Image(p.preview.asImageBitmap(), "Picture to send", Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
                            Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).background(cs.surface, CircleShape).clip(CircleShape).clickable { photos = photos - p },
                                contentAlignment = Alignment.Center) { Icon(Lucide.Close, "Remove picture", Modifier.size(16.dp)) }
                        }
                    }
                }
                if (files.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 8.dp, top = 4.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
                    files.forEach { f ->
                        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Lucide.Description, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                            Text(f.substringAfterLast('/'), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).widthIn(max = 180.dp))
                            IconButton(onClick = { files = files - f; scope.launch(Dispatchers.IO) { File(File(ctx.app.linux.projects, chat.project), f).delete() } }) { Icon(Lucide.Close, "Remove file", Modifier.size(16.dp)) }
                        }
                    }
                }
                // The buttons stay at the bottom while a long message grows upwards.
                Row(verticalAlignment = Alignment.Bottom) {
                    Box {
                        FilledTonalIconButton(onClick = { copied = clipboardHasImage(ctx); adding = true },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = cs.surfaceContainerHighest, contentColor = cs.onSurface)) {
                            Icon(Lucide.Add, "Add")
                        }
                        Menu(adding, { adding = false }) {
                            MenuRow(Lucide.Camera, "Camera") { adding = false; shoot() }
                            MenuRow(Lucide.Image, "Photos") { adding = false; pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            MenuRow(Lucide.AttachFile, "Files") { adding = false; pickFiles.launch(arrayOf("*/*")) }
                            MenuRow(Lucide.ContentPaste, if (copied) "Paste image" else "No copied image", enabled = copied) { adding = false; add(clipboardImages(ctx)) }
                            MenuRow(Lucide.Bookmarks, "Saved prompts") { adding = false; onPrompts() }
                        }
                    }
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                        ChatText {
                            BasicTextField(
                                field, Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 160.dp).focusRequester(typing).contentReceiver(pasted),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.primary),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                decorator = { inner ->
                                    Box { if (text.isEmpty()) Text("Message Claude", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant); inner() }
                                },
                            )
                        }
                    }
                    IconButton(onClick = { speak() }) { Icon(Lucide.Mic, "Speak", tint = cs.onSurfaceVariant) }
                    // With nothing to send it stops Claude, or starts a spoken conversation. Never while somebody writes: then it only sends.
                    val writing = ready || coming > 0 || WindowInsets.isImeVisible
                    val idle = !writing && !state.busy
                    val stops = state.busy && !writing
                    FilledIconButton(onClick = if (stops) onStop else if (idle) onTalk else ({
                        val p = photos
                        val all = if (files.isEmpty()) text else (text.trim() + "\n\nAttached files:\n" + files.joinToString("\n") { "- $it" }).trim()
                        field.clearText(); photos = emptyList(); files = emptyList(); justSent = true; onSend(all, p)
                    }), enabled = if (stops) !justSent else idle || ready && coming == 0) {
                        Crossfade(if (stops) "Stop" else if (idle) "Talk with Claude" else "Send", animationSpec = tween(160), label = "send") {
                            Icon(when (it) { "Stop" -> Lucide.Stop; "Send" -> Lucide.ArrowUpward; else -> Lucide.Voice }, it)
                        }
                    }
                }
                Row(Modifier.padding(top = 6.dp).fillMaxWidth().height(40.dp).clip(CircleShape).background(cs.surfaceContainerHighest.copy(alpha = 0.6f)), verticalAlignment = Alignment.CenterVertically) {
                    val conf = LocalConfiguration.current
                    val room = conf.screenWidthDp / conf.fontScale >= 400
                    Setting(Lucide.Shield, Words.mode(state.mode), onMode)
                    VerticalDivider(Modifier.height(18.dp), color = cs.outlineVariant)
                    Setting(Lucide.AutoAwesome, Words.model(state), onModel)
                    if (efforts(state).isNotEmpty()) {
                        VerticalDivider(Modifier.height(18.dp), color = cs.outlineVariant)
                        Setting(Lucide.Speed, if (state.effort == "default") (if (room) "Default effort" else "Effort") else Words.effort(state.effort), onEffort)
                    }
                }
            }
        }
    }
}

/** One of the equal parts under the message box: what is set now, tap to change it. */
@Composable
private fun RowScope.Setting(icon: ImageVector, text: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 4.dp),
        Arrangement.Center, Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp), color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp))
    }
}

// ---- Sheets --------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickSheet(title: String, options: List<Choice>, selected: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    Sheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            options.forEach { o ->
                Row(Modifier.fillMaxWidth().clickable { onPick(o.value); onDismiss() }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(o.value == selected, { onPick(o.value); onDismiss() })
                    Column(Modifier.padding(start = 4.dp, end = 12.dp)) {
                        Text(o.name, style = MaterialTheme.typography.bodyLarge)
                        if (o.hint.isNotBlank()) Text(o.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PastSheet(chats: List<PastChat>, current: String, onDismiss: () -> Unit, onOpen: (PastChat) -> Unit, onDelete: (PastChat) -> Unit) {
    var deleting by remember { mutableStateOf<PastChat?>(null) }
    Sheet(onDismiss) {
        Text("Past chats", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (chats.isEmpty()) Text("Chats in this project show up here.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            items(chats, key = { it.id }) { p ->
                PastRow(p, current = p.id == current, showProject = false, onClick = { if (p.id == current) onDismiss() else onOpen(p) }, onDelete = { deleting = p })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    deleting?.let { p ->
        PopUp(
            onDismissRequest = { deleting = null }, title = { Text("Delete this chat?") },
            text = { Text("\"${p.title}\" is removed from this phone. Files Claude made stay.") },
            confirmButton = { TextButton(onClick = { deleting = null; onDelete(p) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun PastRow(p: PastChat, current: Boolean, showProject: Boolean = true, pinned: Boolean = false, dense: Boolean = false, dots: Boolean = true, onClick: () -> Unit,
                     onPin: (() -> Unit)? = null, onRename: (() -> Unit)? = null, onMove: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val chats = LocalContext.current.app.chats
    val open by chats.open.collectAsState()
    val done by chats.done.collectAsState()
    var menu by remember { mutableStateOf(false) }
    val doing = Doing.of(open[p.project]?.takeIf { it.id == p.id }?.state?.collectAsState()?.value, p.id in done)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable(onLongClickLabel = "Chat actions", onLongClick = if (onDelete != null) ({ menu = true }) else null, onClick = onClick)
        .padding(horizontal = 8.dp, vertical = if (dense) 3.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            p.found?.let { f ->
                Text(buildAnnotatedString { append(f.text); if (!f.at.isEmpty()) addStyle(SpanStyle(color = cs.primary, fontWeight = FontWeight.SemiBold), f.at.first, f.at.last + 1) },
                    Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val time = ago(p.time)
            val status = when (doing) { Doing.WORKING -> "Working"; Doing.WAITING -> "Waiting for you"; Doing.DONE -> "Finished, $time"; null -> null }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (doing != null) Box(Modifier.padding(end = 6.dp).size(10.dp).background(Color(doing.colour), CircleShape))
                Text(status ?: if (current) "Open now" else if (showProject && !Chats.isQuick(p.project)) "${p.project}, $time" else time, style = MaterialTheme.typography.bodySmall,
                    color = if (current || status != null) cs.primary else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (pinned) Icon(Lucide.PushPin, "Pinned", Modifier.size(16.dp), tint = cs.onSurfaceVariant)
        if (onDelete != null) Box {
            if (dots) IconButton(onClick = { menu = true }) { Icon(Lucide.MoreVert, "Chat actions", tint = cs.onSurfaceVariant) }
            Menu(menu, { menu = false }) {
                if (onPin != null) MenuRow(Lucide.PushPin, if (pinned) "Unpin" else "Pin to top") { menu = false; onPin() }
                if (onRename != null) MenuRow(Lucide.Edit, "Rename") { menu = false; onRename() }
                if (onMove != null) MenuRow(Lucide.DriveFileMove, "Move to a project", enabled = doing != Doing.WORKING && doing != Doing.WAITING) { menu = false; onMove() }
                MenuRow(Lucide.Delete, "Delete chat") { menu = false; onDelete() }
            }
        }
    }
}
