package com.agentdock.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.UserItem
import com.agentdock.app.chat.Words
import com.agentdock.app.data.Settings
import com.agentdock.app.linux.Linux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

private const val HOUR = 3_600_000L

/** Files of a chat that can go: those the user sent, pictures Claude made, and whatever else it made. */
internal class Leftovers(val sent: List<File>, val pictures: List<File>, val others: List<File>) {
    fun older(days: Int?, now: Long = System.currentTimeMillis()): Leftovers {
        fun List<File>.old() = if (days == null) this else filter { it.lastModified() < now - days * 24 * HOUR }
        return Leftovers(sent.old(), pictures.old(), others.old())
    }
}

/** A folder that may hold code: only what was sent in this chat is offered there, never the user's work. */
private fun isWork(project: String, dir: File) = !Chats.isQuick(project) || File(dir, ".git").exists()

/** Reads the disk. Hidden files, links and folders under git are left out. */
internal fun leftoversOf(chat: Chat, linux: Linux): Leftovers {
    val dir = File(linux.projects, chat.project)
    val attachments = File(dir, "attachments")
    fun link(f: File) = Files.isSymbolicLink(f.toPath())
    val named = chat.state.value.items.filterIsInstance<UserItem>().flatMap { Words.attached(it.text).second }.map { File(dir, it) }
        .filter { it.parentFile == attachments && it.isFile && !link(it) && !link(attachments) }.distinct()
    if (isWork(chat.project, dir)) return Leftovers(named, emptyList(), emptyList())
    val all = dir.walkTopDown().onEnter { it == dir || !it.name.startsWith(".") && !link(it) && !File(it, ".git").exists() }
        .filter { it.isFile && !it.name.startsWith(".") && !link(it) }.toList()
    val (sent, made) = all.partition { it.path.startsWith(attachments.path + "/") }
    val (pictures, others) = made.partition(::isPicture)
    // One that no message names and that is new may still wait in the message box.
    val waiting = System.currentTimeMillis() - HOUR
    return Leftovers(sent.filter { it in named || it.lastModified() < waiting }, pictures, others)
}

/** Deletes [files], and the folders inside [dir] that are empty after that. Returns how many files are gone. */
internal fun cleanUp(files: List<File>, dir: File): Int {
    val gone = files.filter { it.delete() }
    gone.mapNotNull { it.parentFile }.distinct().forEach { from ->
        var f: File? = from
        while (f != null && f.path.startsWith(dir.path + "/") && f.delete()) f = f.parentFile // A folder with something in it stays.
    }
    return gone.size
}

private fun count(n: Int) = if (n == 1) "1 file" else "$n files"

/** Deletes old files of a chat. The messages stay. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CleanUpSheet(chat: Chat, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val cs = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val scope = rememberCoroutineScope()
    val dir = File(app.linux.projects, chat.project)
    val days by app.settings.cleanDays.collectAsState()
    var pick by remember { mutableIntStateOf(1) } // 0 is one day, 1 the user's own number, 2 everything.
    var typing by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val work by produceState(!Chats.isQuick(chat.project), chat) { value = withContext(Dispatchers.IO) { isWork(chat.project, dir) } }
    var ticked by remember(work) { mutableStateOf(setOf(if (work) 0 else 1)) }
    val found by produceState<Leftovers?>(null, chat, round) {
        value = withContext(Dispatchers.IO) { runCatching { leftoversOf(chat, app.linux) }.getOrDefault(Leftovers(emptyList(), emptyList(), emptyList())) }
    }
    // Sizes are read off the main thread as well.
    val rows by produceState<List<Pair<List<File>, Long>>?>(null, found, pick, days) {
        val f = found ?: return@produceState
        value = withContext(Dispatchers.IO) { f.older(when (pick) { 0 -> 1; 1 -> days; else -> null }).let { listOf(it.sent, it.pictures, it.others) }.map { l -> l to l.sumOf(File::length) } }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
            Text("Clean up this chat", style = type.titleLarge, modifier = Modifier.padding(top = 8.dp))
            Text(if (work) "Your messages and your project's own files stay. Only files you sent in this chat can go." else "Your messages stay. Deleted files can't be brought back.",
                style = type.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            Text("Files older than", style = type.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            Row(Modifier.fillMaxWidth().height(44.dp), Arrangement.spacedBy(8.dp)) {
                @Composable
                fun pill(n: Int, weight: Float, content: @Composable () -> Unit) = Box(Modifier.weight(weight).fillMaxHeight().clip(CircleShape)
                    .background(if (pick == n) cs.primary else cs.surfaceContainerHighest).clickable(enabled = !busy) { typing = n == 1 && pick == 1; pick = n; result = null }, Alignment.Center) { content() }
                @Composable
                fun ink(n: Int) = if (pick == n) cs.onPrimary else cs.onSurface
                pill(0, 1f) { Text("1 day", style = type.labelLarge, color = ink(0)) }
                pill(1, 2.2f) {
                    fun set(v: Int) { app.settings.setCleanDays(v); pick = 1; typing = false; result = null }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        IconButton(onClick = { set(days - 1) }, enabled = !busy) { Icon(Icons.Outlined.Remove, "Fewer days", tint = ink(1)) }
                        if (typing) DaysField(days, ink(1), app.settings::setCleanDays) { typing = false }
                        else Text("$days days", style = type.labelLarge, color = ink(1), maxLines = 1)
                        IconButton(onClick = { set(days + 1) }, enabled = !busy) { Icon(Icons.Outlined.Add, "More days", tint = ink(1)) }
                    }
                }
                pill(2, 1f) { Text("All", style = type.labelLarge, color = ink(2)) }
            }
            Column(Modifier.padding(vertical = 12.dp)) {
                listOf(Icons.Outlined.AttachFile to "Files you sent", Icons.Outlined.Image to "Pictures Claude made", Icons.Outlined.Description to "Other files Claude made").forEachIndexed { n, (icon, name) ->
                    if (work && n > 0) return@forEachIndexed
                    val row = rows?.get(n)
                    val some = row?.first?.isNotEmpty() == true && !busy
                    fun turn() { ticked = if (n in ticked) ticked - n else ticked + n; result = null }
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(enabled = some, onClick = ::turn).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = cs.onSurfaceVariant)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(name, style = type.bodyLarge)
                            Text(if (row == null) "Counting" else if (row.first.isEmpty()) "None" else "${count(row.first.size)}, ${Formatter.formatShortFileSize(ctx, row.second)}", style = type.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Checkbox(some && n in ticked, { turn() }, enabled = some)
                    }
                }
            }
            val chosen = rows.orEmpty().filterIndexed { n, _ -> n in ticked }
            val files = chosen.flatMap { it.first }
            // The button also says how it went, until something else is chosen.
            Button(enabled = files.isNotEmpty() && !busy && result == null, modifier = Modifier.fillMaxWidth().height(50.dp), onClick = {
                busy = true
                scope.launch {
                    val gone = withContext(Dispatchers.IO) { runCatching { cleanUp(files, dir) }.getOrDefault(0) }
                    result = if (gone == files.size) "${count(gone)} deleted" else "${count(gone)} deleted, ${files.size - gone} could not be deleted"
                    busy = false; round++
                }
            }) { Text(if (busy) "Deleting" else result ?: if (files.isEmpty()) "Nothing to delete" else "Delete ${count(files.size)}, ${Formatter.formatShortFileSize(ctx, chosen.sumOf { it.second })}") }
        }
    }
}

/** The number of days, typed right where it is shown. What can't be used is left out. */
@Composable
private fun DaysField(days: Int, color: Color, onDays: (Int) -> Unit, onDone: () -> Unit) {
    var text by remember { mutableStateOf(days.toString().let { TextFieldValue(it, TextRange(0, it.length)) }) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(text, { t ->
        if (t.text.length <= 3 && t.text.all { it in '0'..'9' }) { text = t; t.text.toIntOrNull()?.takeIf { it in Settings.CLEAN_DAYS }?.let(onDays) }
    }, Modifier.width(44.dp).focusRequester(focus).semantics { contentDescription = "Number of days" }, singleLine = true,
        textStyle = MaterialTheme.typography.labelLarge.copy(color = color, textAlign = TextAlign.Center), cursorBrush = SolidColor(color),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() }))
}
