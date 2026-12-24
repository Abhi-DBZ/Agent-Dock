package com.agentdock.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.data.Release
import com.agentdock.app.data.Update

fun releaseOf(u: Update): Release? = when (u) {
    is Update.Available -> u.release
    is Update.Downloading -> u.release
    is Update.Failed -> u.release
    else -> null
}

@Composable
fun UpdateDialog(state: Update, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val r = releaseOf(state) ?: return
    val loading = state as? Update.Downloading
    AlertDialog(
        onDismissRequest = { if (loading == null) onClose() },
        title = { Text("AgentDock ${r.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (loading != null) {
                    Text("Downloading")
                    LinearProgressIndicator({ loading.progress }, Modifier.fillMaxWidth())
                } else {
                    (state as? Update.Failed)?.let { Text(it.message, color = MaterialTheme.colorScheme.error) }
                    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                        MarkdownView(r.notes.ifBlank { "A new version is ready." })
                    }
                    Text(
                        if (app.chats.working() > 0) "Claude is still working. Installing closes the app and stops it, so you may want to wait."
                        else "Your chats and projects stay.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { if (loading == null) Button(onClick = { app.updates.install(r) }) { Text("Update") } },
        dismissButton = { if (loading == null) TextButton(onClick = onClose) { Text("Later") } },
    )
}
