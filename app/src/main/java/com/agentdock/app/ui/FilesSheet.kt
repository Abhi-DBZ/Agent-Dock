package com.agentdock.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.agentdock.app.AgentApp
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.ToolItem
import com.agentdock.app.linux.Linux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val MOST = 300
private val SKIPPED = setOf("node_modules", "attachments", "__pycache__", "build", "dist", "venv")

/** What Claude wrote in this chat, newest first. A chat with a folder of its own shows everything in it. Reads the disk. */
internal fun filesOf(chat: Chat, linux: Linux): List<File> {
    val written = chat.state.value.items.filterIsInstance<ToolItem>().filter { it.name in setOf("Write", "Edit", "MultiEdit", "NotebookEdit") && !it.failed }
        .mapNotNull { t -> linux.file(chat.where(t.input.optString("file_path").ifEmpty { t.input.optString("notebook_path") }), chat.project) }
    val own = if (!Chats.isQuick(chat.project)) emptyList() else {
        val dir = File(linux.projects, chat.project)
        dir.walkTopDown().onEnter { it == dir || !it.name.startsWith(".") && it.name !in SKIPPED && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .filter { it.isFile && !it.name.startsWith(".") }.take(MOST * 4).toList()
    }
    return (written + own).distinctBy { it.path }.sortedByDescending { it.lastModified() }.take(MOST)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilesSheet(chat: Chat, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val files by produceState<List<File>?>(null, chat) { value = withContext(Dispatchers.IO) { runCatching { filesOf(chat, app.linux) }.getOrDefault(emptyList()) } }
    var picture by remember { mutableStateOf<File?>(null) }
    var text by remember { mutableStateOf<Pair<File, String>?>(null) }
    val dir = File(app.linux.projects, chat.project)
    fun open(f: File) {
        when {
            isPicture(f) -> picture = f
            f.extension.lowercase() in setOf("html", "htm") -> {
                val base = if (f.path.startsWith(dir.path + "/")) dir else f.parentFile!!
                onDismiss()
                app.page = AgentApp.Page.Web(base, f.relativeTo(base).path)
            }
            else -> scope.launch {
                val t = withContext(Dispatchers.IO) { runCatching { if (f.length() > 400_000) null else f.readText().takeIf { '\u0000' !in it } }.getOrNull() }
                if (t != null) text = f to t else ctx.share(f, open = true)
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Files", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        val list = files
        if (list == null || list.isEmpty()) Text(if (list == null) "Looking for files" else "Files Claude makes in this chat show up here.",
            color = cs.onSurfaceVariant, modifier = Modifier.padding(24.dp))
        else LazyColumn(Modifier.padding(horizontal = 12.dp)) {
            items(list, key = { it.path }) { f ->
                Row(Modifier.fillMaxWidth().clickable { open(f) }.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (isPicture(f)) Icons.Outlined.Image else if (f.extension.lowercase().startsWith("htm")) Icons.Outlined.Language else Icons.Outlined.Description, null, tint = cs.onSurfaceVariant)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(f.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val folder = f.parentFile?.takeIf { it.path.startsWith(dir.path + "/") }?.relativeTo(dir)?.path?.plus(", ").orEmpty()
                        Text(folder + Formatter.formatShortFileSize(ctx, f.length()) + ", " + DateUtils.getRelativeTimeSpanString(f.lastModified()),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { scope.launch { ctx.share(f) } }) { Icon(Icons.Outlined.Share, "Share ${f.name}", tint = cs.onSurfaceVariant) }
                }
            }
        }
    }
    picture?.let { p -> PictureView(p, files.orEmpty().filter(::isPicture)) { picture = null } }
    text?.let { (f, t) ->
        AlertDialog(
            onDismissRequest = { text = null }, title = { Text(f.name) },
            text = {
                SelectionContainer(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    if (f.extension.lowercase() == "md") MarkdownView(t.take(60_000), selectable = false)
                    else Text(t.take(60_000), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            },
            confirmButton = { TextButton(onClick = { text = null }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { ctx.copy(t) }) { Text("Copy") } },
        )
    }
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
