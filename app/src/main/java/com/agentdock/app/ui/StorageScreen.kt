package com.agentdock.app.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.linux.Part

/** [use] says what the files are for, [without] what happens once they are gone. */
private class About(val part: Part, val icon: ImageVector, val name: String, val use: String, val without: String)

private val PARTS = listOf(
    About(Part.LEFTOVERS, Icons.Outlined.CleaningServices, "Temporary files", "Downloads and caches left behind by programs.",
        "Not needed. Programs make them again if they have to."),
    About(Part.OLD_VERSIONS, Icons.Outlined.History, "Old Claude Code versions", "Earlier versions kept after an update.",
        "Not needed. The version you use stays."),
    About(Part.CHATS, Icons.AutoMirrored.Outlined.Chat, "Chats", "Chats without a project, and the files Claude made in them.",
        "Can't be brought back."),
    About(Part.PROJECTS, Icons.Outlined.Folder, "Projects", "All your project folders, and the chats in them.",
        "Can't be brought back. To delete just one, use the Projects page."),
    About(Part.SIGN_IN, Icons.AutoMirrored.Outlined.Login, "Sign-in", "Keeps you signed in to Claude.",
        "You have to sign in again before you can chat."),
    About(Part.LINUX, Icons.Outlined.Terminal, "Linux and Claude Code", "The system that runs Claude, with every tool installed in it. The app needs it.",
        "Removes everything above too, and the app has to be set up again."),
)

/** What the app keeps on the phone, what each part is for, and a way to remove only some of it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(sizes: Map<Part, Long>?, onBack: () -> Unit, onRemoving: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val app = ctx.app
    var picked by remember { mutableStateOf(emptySet<Part>()) }
    var asking by remember { mutableStateOf(false) }
    val all = Part.LINUX in picked
    fun format(bytes: Long) = Formatter.formatShortFileSize(ctx, bytes)
    val freed = sizes?.filterKeys { all || it in picked }?.values?.sum() ?: 0L

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Storage") }, navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
            })
        },
        bottomBar = {
            Button(onClick = { asking = true }, enabled = picked.isNotEmpty(), modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                Text(if (picked.isEmpty()) "Choose what to remove" else if (all) "Remove everything (${format(freed)})" else "Remove selected (${format(freed)})")
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(2.dp)) {
            PARTS.forEachIndexed { i, about ->
                val size = sizes?.get(about.part)
                val on = all || about.part in picked
                val enabled = size != null && (about.part == Part.LINUX || size > 0 && !all)
                val top = if (i == 0) 22.dp else 6.dp
                val bottom = if (i == PARTS.lastIndex) 22.dp else 6.dp
                val cs = MaterialTheme.colorScheme
                Surface(shape = RoundedCornerShape(top, top, bottom, bottom), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.toggleable(on, enabled, Role.Checkbox) { picked = if (it) picked + about.part else picked - about.part }
                        .padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        RowIcon(about.icon)
                        Column(Modifier.weight(1f)) {
                            Text(about.name, style = MaterialTheme.typography.bodyLarge)
                            Text(if (size == null) "Counting" else if (size == 0L) "Nothing here" else format(size),
                                style = MaterialTheme.typography.labelLarge, color = cs.primary)
                            Text(about.use, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            Text("If removed: " + about.without, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Checkbox(on, null, enabled = enabled)
                    }
                }
            }
        }
    }

    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(if (all) "Remove everything?" else "Remove selected files?") },
        text = {
            Text((if (all) "Linux, Claude Code, your sign-in, chats and projects are deleted."
            else PARTS.filter { it.part in picked }.joinToString("\n") { "• ${it.name}" }) +
                (if (all || Part.CHATS in picked || Part.PROJECTS in picked) "\n\nChats and projects exist only on this phone and can't be brought back." else "") +
                "\n\nAnything Claude is working on now is stopped.")
        },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                app.chats.closeAll(); app.sessions.closeAll()
                app.chat = null
                if (all) app.inProjects = false
                app.linux.remove(picked) { ok ->
                    Toast.makeText(app, if (ok) "Removed ${format(freed)}" else "Some files could not be removed. Try again in a moment.", Toast.LENGTH_LONG).show()
                }
                onRemoving()
            }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}
