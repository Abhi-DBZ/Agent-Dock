package com.agentdock.app.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material.icons.outlined.Search
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import android.annotation.SuppressLint
import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.FileNames
import com.agentdock.app.chat.PastChat
import com.agentdock.app.chat.ToolItem
import com.agentdock.app.linux.Linux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val MOST = 2000
private val SKIPPED = setOf("node_modules", "attachments", "__pycache__", "build", "dist", "venv")

/** The files in a chat's own folder, without what the user sent, hidden ones and those that tools put there. Folders that [enter] refuses are left out. Reads the disk. */
internal fun madeIn(dir: File, enter: (File) -> Boolean = { true }): Sequence<File> =
    dir.walkTopDown().onEnter { enter(it) && (it == dir || !it.name.startsWith(".") && it.name !in SKIPPED && !java.nio.file.Files.isSymbolicLink(it.toPath())) }
        .filter { it.isFile && !it.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(it.toPath()) }

/** What Claude wrote in this chat, newest first. A chat with a folder of its own shows everything in it. Reads the disk. */
internal fun filesOf(chat: Chat, linux: Linux): List<File> {
    val written = chat.state.value.items.filterIsInstance<ToolItem>().filter { it.name in setOf("Write", "Edit", "MultiEdit", "NotebookEdit") && !it.failed }
        .mapNotNull { t -> linux.file(chat.where(t.input.optString("file_path").ifEmpty { t.input.optString("notebook_path") }), chat.project) }
    val own = if (!Chats.isQuick(chat.project)) emptyList() else {
        madeIn(File(linux.projects, chat.project)).take(MOST * 4).toList()
    }
    return (written + own).distinctBy { it.path }.sortedByDescending { it.lastModified() }.take(MOST)
}

/** A file and the folder it belongs to. [where] names its chat or project; empty in a list for a single chat. */
internal data class Found(val file: File, val dir: File, val where: String)

/** The files of every chat and project, newest first. No source code and no copied repositories, or they would bury the rest. Reads the disk. */
internal fun filesOfAll(chats: List<PastChat>, linux: Linux): List<Found> {
    val names = chats.filter { Chats.isQuick(it.project) }.associate { it.project to it.title }
    return linux.projects.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.flatMap { dir ->
        val where = if (Chats.isQuick(dir.name)) names[dir.name] ?: "Chat without a name" else dir.name
        madeIn(dir) { !File(it, ".git").exists() }.filter { !FileNames.isCode(it.name) }.map { it to it.lastModified() }.toList()
            .sortedByDescending { it.second }.take(MOST).map { (f, time) -> Triple(Found(f, dir, where), time, f.path) }
    }.sortedWith(compareByDescending<Triple<Found, Long, String>> { it.second }.thenBy { it.third }).take(MOST).map { it.first }
}

private val PAPERS = setOf("pdf", "doc", "docx", "odt", "rtf", "txt", "md", "xls", "xlsx", "ods", "csv", "tsv", "ppt", "pptx", "odp", "epub")

/** What the filter calls a file, in the order it offers them. */
internal enum class Kind(val label: String) {
    PICTURES("Pictures"), VIDEOS("Videos"), DOCUMENTS("Documents"), PAGES("Pages"), CODE("Code"), OTHER("Other");
    companion object {
        fun of(f: File): Kind = when {
            isPicture(f) || f.extension.lowercase() == "svg" -> PICTURES
            isVideo(f) -> VIDEOS
            f.extension.lowercase() in PAPERS -> DOCUMENTS
            f.extension.lowercase() in setOf("html", "htm") -> PAGES
            FileNames.isCode(f.name) -> CODE
            else -> OTHER
        }
    }
}

/** With [all] the files of every chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilesSheet(chat: Chat, all: Boolean = false, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val files by produceState<List<Found>?>(null, chat, all) {
        value = withContext(Dispatchers.IO) { runCatching {
            if (all) filesOfAll(app.chats.all.value ?: app.chats.recent(), app.linux)
            else File(app.linux.projects, chat.project).let { dir -> filesOf(chat, app.linux).map { Found(it, dir, "") } }
        }.getOrDefault(emptyList()) }
    }
    var opened by remember { mutableStateOf<Found?>(null) }
    var kind by remember { mutableStateOf<Kind?>(null) }
    /** What is looked for in the names of files and chats; null when the search is closed. */
    var query by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val every = files.orEmpty()
        // The search takes the title's place, as it does in the side menu.
        val q = query
        if (q != null) Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp).clip(CircleShape).background(cs.surfaceContainerHighest).padding(start = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
            SearchField(q, { query = it }, Modifier.weight(1f), "Search files") { query = null }
        }
        else Row(Modifier.padding(start = 24.dp, end = 16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (all) "Files from all chats" else "Files", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (every.isNotEmpty()) FilledTonalIconButton(onClick = { query = "" }, colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = cs.surfaceContainerHighest, contentColor = cs.onSurface)) {
                Icon(Icons.Outlined.Search, "Search files")
            }
        }
        // Only what there is; one kind alone needs no filter.
        val kinds = remember(files) { every.map { Kind.of(it.file) }.distinct().sorted() }
        if (kinds.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
            (listOf<Kind?>(null) + kinds).forEach { k ->
                Box(Modifier.heightIn(min = 34.dp).clip(CircleShape).background(if (kind == k) cs.primary else cs.surfaceContainerHighest).selectable(kind == k, role = Role.RadioButton) { kind = k }.padding(horizontal = 14.dp), Alignment.Center) {
                    Text(k?.label ?: "All", style = MaterialTheme.typography.labelLarge, color = if (kind == k) cs.onPrimary else cs.onSurface)
                }
            }
        }
        val list = remember(files, q, kind) { files?.filter { (kind == null || Kind.of(it.file) == kind) && (q.isNullOrBlank() || it.file.name.contains(q.trim(), true) || it.where.contains(q.trim(), true)) } }
        // Fewer results must not make the page shrink, or the filter would move away from the finger.
        val steady = if (every.size > 6 || q != null) Modifier.fillMaxSize() else Modifier
        if (list == null || list.isEmpty()) Text(if (list == null) "Looking for files" else if (every.isNotEmpty()) "No file like that" else "Files Claude makes in ${if (all) "your chats" else "this chat"} show up here.",
            color = cs.onSurfaceVariant, modifier = steady.padding(24.dp))
        else LazyColumn(steady.padding(horizontal = 12.dp)) {
            items(list, key = { it.file.path }) { found ->
                val f = found.file
                Row(Modifier.fillMaxWidth().clickable { opened = found }.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (isPicture(f)) Icons.Outlined.Image else if (f.extension.lowercase().startsWith("htm")) Icons.Outlined.Language else Icons.Outlined.Description, null, tint = cs.onSurfaceVariant)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge, maxLines = if (all) 2 else 1, overflow = TextOverflow.Ellipsis)
                            if (all) Text(found.where, Modifier.widthIn(max = 104.dp).background(cs.primary.copy(alpha = 0.2f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall, color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val dir = found.dir
                        val folder = if (all) "" else f.parentFile?.takeIf { it.path.startsWith(dir.path + "/") }?.relativeTo(dir)?.path?.plus(", ").orEmpty()
                        Text(folder + Formatter.formatShortFileSize(ctx, f.length()) + ", " + DateUtils.getRelativeTimeSpanString(f.lastModified()),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    SaveButton(f, cs.onSurfaceVariant)
                    IconButton(onClick = { scope.launch { ctx.share(f) } }) { Icon(Icons.Outlined.Share, "Share ${f.name}", tint = cs.onSurfaceVariant) }
                }
            }
        }
    }
    opened?.let { (f, dir) -> OpenFile(f, dir, files.orEmpty().map { it.file }.filter(::isPicture)) { opened = null; if (f.extension.lowercase().startsWith("htm")) onDismiss() } }
}

private const val HOST = "page.agentdock.invalid"

/** The file a page asks for, only from inside [dir]. */
internal fun pageFile(dir: File, path: String): File? {
    val f = File(dir, path.trimStart('/')).let { if (it.isDirectory) File(it, "index.html") else it }.canonicalFile
    return f.takeIf { it.isFile && it.path.startsWith(dir.canonicalPath + "/") }
}

/** Shows a web page Claude made. It gets the files of its own folder and the internet, but nothing else on the phone. */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebPage(dir: File, name: String, onBack: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    val back = { if (web?.canGoBack() == true) web?.goBack() else onBack() }
    BackHandler { back() }
    Scaffold(topBar = {
        TopAppBar(title = { Text(name.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } })
    }) { pad ->
        AndroidView(modifier = Modifier.fillMaxSize().padding(pad), factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
                        if (r.url.host != HOST) return null
                        val f = runCatching { pageFile(dir, r.url.path.orEmpty()) }.getOrNull()
                            ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "Not found".byteInputStream())
                        val type = when (f.extension.lowercase()) { "js", "mjs" -> "text/javascript"; "svg" -> "image/svg+xml"; "json" -> "application/json"; else -> mime(f.name) }
                        return WebResourceResponse(type, if (type.startsWith("text/") || "json" in type) "utf-8" else null, f.inputStream())
                    }
                    override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                        if (r.url.host == HOST) return false
                        if (r.hasGesture() && r.url.scheme in setOf("http", "https")) runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                        return true
                    }
                }
                loadUrl(android.net.Uri.Builder().scheme("https").authority(HOST).path(name).build().toString())
                web = this
            }
        }, onRelease = { it.destroy() })
    }
}
