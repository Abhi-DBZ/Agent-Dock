package com.agentdock.app.ui

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.chat.Words
import com.agentdock.app.data.Task
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

private fun days(d: Set<Int>) = when (d) {
    (1..7).toSet() -> "Every day"
    (1..5).toSet() -> "Monday to Friday"
    else -> d.sorted().joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}

@Composable
private fun time(h: Int, m: Int) = LocalTime.of(h, m).format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"))

/** Requests Claude runs by itself at a set time, each in a new chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val app = LocalContext.current.app
    val tasks by app.schedules.tasks.collectAsState()
    var editing by remember { mutableStateOf<Task?>(null) }
    val cs = MaterialTheme.colorScheme
    Scaffold(
        topBar = { TopAppBar(title = { Text("Scheduled tasks") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { editing = Task(UUID.randomUUID().toString(), "", "", 9, 0, (1..7).toSet(), "auto") },
                icon = { Icon(Icons.Outlined.Add, "New task") }, text = { Text("New task") })
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Claude starts a new chat at the time you set. The phone must be on and online, and each run uses some of your limit. " +
                    "Allow unrestricted battery use in Settings so Android doesn't stop it.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            items(tasks, key = { it.id }) { t ->
                Surface(shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.clickable { editing = t }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, style = MaterialTheme.typography.bodyLarge)
                            Text("${days(t.days)}, ${time(t.hour, t.minute)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Switch(t.on, { app.schedules.save(t.copy(on = it)) })
                    }
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
    editing?.let { t -> TaskDialog(t, known = tasks.any { it.id == t.id }, onDismiss = { editing = null }, onDelete = { app.schedules.delete(t.id); editing = null }) { app.schedules.save(it); editing = null } }
}

@Composable
private fun TaskDialog(first: Task, known: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Task) -> Unit) {
    val ctx = LocalContext.current
    var t by remember { mutableStateOf(first) }
    val name = remember { TextFieldState(first.name) }
    val prompt = remember { TextFieldState(first.prompt) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(if (known) "Change task" else "New task") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, Modifier.fillMaxWidth(), label = { Text("Name") }, lineLimits = TextFieldLineLimits.SingleLine)
                OutlinedTextField(prompt, Modifier.fillMaxWidth(), label = { Text("What should Claude do?") }, lineLimits = TextFieldLineLimits.MultiLine(3, 6))
                OutlinedButton(onClick = {
                    TimePickerDialog(ctx, { _, h, m -> t = t.copy(hour = h, minute = m) }, t.hour, t.minute, DateFormat.is24HourFormat(ctx)).show()
                }) { Text("At ${time(t.hour, t.minute)}") }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..7).forEach { d ->
                        FilterChip(d in t.days, { t = t.copy(days = if (d in t.days) t.days - d else t.days + d) }, { Text(DayOfWeek.of(d).getDisplayName(TextStyle.SHORT, Locale.getDefault())) })
                    }
                }
                Text("How Claude works", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto", "acceptEdits", "default", "dontAsk").forEach { m -> FilterChip(t.mode == m, { t = t.copy(mode = m) }, { Text(Words.mode(m)) }) }
                }
                Text(when (t.mode) {
                    "auto" -> "Works on its own, and a safety check reviews what it does."
                    "acceptEdits" -> "Changes files by itself. For most commands you get a notification to answer."
                    "dontAsk" -> "Never asks. Anything that needs permission is skipped."
                    else -> "You get a notification to answer before it changes files or runs commands."
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = prompt.text.isNotBlank() && t.days.isNotEmpty(), onClick = {
                val what = prompt.text.trim().toString()
                onSave(t.copy(name = name.text.trim().toString().take(60).ifEmpty { what.lineSequence().first().take(40) }, prompt = what))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (known) TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
