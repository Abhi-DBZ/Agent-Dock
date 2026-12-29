package com.agentdock.app.ui

import android.os.Environment
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agentdock.app.AgentApp
import com.agentdock.app.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

// Files live in the app's private folder, where no other app can look. These are the ways out of it.

/** Opens a file named in the chat being shown. */
val LocalOpen = staticCompositionLocalOf<((File) -> Unit)?> { null }

/** Files copied to Downloads since the app started, as they were then. */
private val saved = mutableStateMapOf<String, Long>()
private fun stamp(f: File) = f.lastModified() * 31 + f.length()

/** Puts a copy in the phone's Downloads folder, for which Android asks no permission. A name that is taken gets a number. [folder] is one inside Downloads. */
internal fun toDownloads(ctx: Context, file: File, name: String = file.name, folder: String? = null): Boolean = runCatching {
    val all = ctx.contentResolver
    val uri = all.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime(name))
        if (folder != null) put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$folder")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    })!!
    try {
        all.openOutputStream(uri)!!.use { o: OutputStream -> file.inputStream().use { it.copyTo(o) } }
        all.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) { runCatching { all.delete(uri, null, null) }; throw e }
}.isSuccess

/** Pictures kept from a chat have no name of their own. */
private fun nameOf(f: File) = if (f.parentFile?.name == "pictures" && f.extension.isEmpty()) "picture.jpg" else f.name

/** An arrow that saves [file] to Downloads, and a tick once it is there. Where Android refuses, the person picks a place. */
@Composable
internal fun SaveButton(file: File, tint: Color = LocalContentColor.current) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(file) { mutableStateOf(false) }
    val done = saved[file.path] == stamp(file)
    val elsewhere = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { to: Uri? ->
        if (to != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(to)!!.use { o -> file.inputStream().use { it.copyTo(o) } } }.isSuccess }
            Toast.makeText(ctx, if (ok) "Saved" else "The file could not be saved", Toast.LENGTH_LONG).show()
        }
    }
    IconButton(enabled = !busy, onClick = {
        if (done) Toast.makeText(ctx, "Already in Downloads", Toast.LENGTH_SHORT).show()
        else scope.launch {
            busy = true
            val ok = withContext(Dispatchers.IO) { toDownloads(ctx, file, nameOf(file)) }
            busy = false
            if (ok) saved[file.path] = stamp(file)
            else runCatching { elsewhere.launch(nameOf(file)) }.onFailure { Toast.makeText(ctx, "The file could not be saved", Toast.LENGTH_LONG).show() }
        }
    }) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else Icon(if (done) Icons.Outlined.Check else Icons.Outlined.Download, if (done) "Saved in Downloads" else "Save to Downloads", tint = if (done) MaterialTheme.colorScheme.primary else tint)
    }
}

/** A file from an answer: tap to open, or save and share it. A video plays right above. */
@Composable
internal fun FileCard(file: File, modifier: Modifier = Modifier) {
    if (!isVideo(file)) Card(file, modifier)
    else Column(modifier, Arrangement.spacedBy(8.dp)) { Video(file); Card(file, Modifier) }
}

@Composable
private fun Card(file: File, modifier: Modifier) = DisableSelection {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val open = LocalOpen.current
    val kind = file.extension.uppercase()
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHigh).clickable(onClickLabel = "Open") { if (open != null) open(file) else scope.launch { ctx.share(file, open = true) } }
        .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.primaryContainer), Alignment.Center) {
            if (isPicture(file)) Icon(Icons.Outlined.Image, null, Modifier.size(20.dp), tint = cs.onPrimaryContainer)
            else if (kind.length in 1..4) Text(kind, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer, maxLines = 1)
            else Icon(Icons.Outlined.Description, null, Modifier.size(20.dp), tint = cs.onPrimaryContainer)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val there = saved[file.path] == stamp(file)
            Text(if (there) "Saved in Downloads" else Formatter.formatShortFileSize(ctx, file.length()) + ", tap to open", style = MaterialTheme.typography.bodySmall, color = if (there) cs.primary else cs.onSurfaceVariant)
        }
        SaveButton(file, cs.onSurfaceVariant)
        IconButton(onClick = { scope.launch { ctx.share(file) } }) { Icon(Icons.Outlined.Share, "Share ${file.name}", tint = cs.onSurfaceVariant) }
    }
}

/** Several files, the first few at once. */
@Composable
internal fun FileCards(files: List<File>) {
    var all by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        (if (all || files.size <= 4) files else files.take(3)).forEach { FileCard(it) }
        if (!all && files.size > 4) TextButton(onClick = { all = true }) { Text("Show ${files.size - 3} more files") }
    }
}

/** Shows [file] in the way that suits it: here when the app can, else in another app. [dir] is the project's folder, [among] what to swipe through. */
@Composable
internal fun OpenFile(file: File, dir: File, among: List<File> = emptyList(), onClose: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    if (isPicture(file)) { PictureView(file, among, onClose); return }
    if (isVideo(file)) { VideoView(file, onClose = onClose); return }
    if (file.extension.lowercase() == "pdf") { PdfView(file, onClose); return }
    var text by remember(file) { mutableStateOf<String?>(null) }
    LaunchedEffect(file) {
        if (file.extension.lowercase() in setOf("html", "htm")) {
            val base = if (file.path.startsWith(dir.path + "/")) dir else file.parentFile!!
            onClose()
            app.page = AgentApp.Page.Web(base, file.relativeTo(base).path)
            return@LaunchedEffect
        }
        val t = withContext(Dispatchers.IO) { runCatching { if (file.length() > 400_000) null else file.readText().takeIf { '\u0000' !in it && '\uFFFD' !in it } }.getOrNull() }
        if (t != null && file.extension.lowercase() !in OTHERS) text = t else { ctx.share(file, open = true); onClose() }
    }
    val t = text ?: return
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(file.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                SaveButton(file, MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            SelectionContainer(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (file.extension.lowercase() == "md") MarkdownView(t.take(60_000), selectable = false)
                else Text(t.take(60_000), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        dismissButton = { TextButton(onClick = { ctx.copy(t) }) { Text("Copy") } },
    )
}

/** Look like text inside, but are for other apps to open. */
private val OTHERS = setOf("svg", "rtf", "ics", "vcf", "eps", "ps")
