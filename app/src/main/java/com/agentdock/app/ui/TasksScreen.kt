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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.agentdock.app.app
import com.agentdock.app.chat.Words
import com.agentdock.app.data.LastRun
import com.agentdock.app.data.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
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
    val last by app.schedules.last.collectAsState()
    var editing by remember { mutableStateOf<Task?>(null) }
    var deleting by remember { mutableStateOf<Task?>(null) }
    val cs = MaterialTheme.colorScheme
    var batteryFree by remember { mutableStateOf(isBatteryFree(app)) }
    LifecycleResumeEffect(Unit) {
        batteryFree = isBatteryFree(app)
        onPauseOrDispose {}
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Scheduled tasks") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Lucide.ArrowBack, "Back") } }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { editing = Task(UUID.randomUUID().toString(), "", "", 9, 0, (1..7).toSet(), "auto") },
                icon = { Icon(Lucide.Add, "New task") }, text = { Text("New task") })
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tasks.isEmpty()) item {
                Text("Claude starts a new chat at the time you set. The phone must be on and online, and each run uses some of your limit.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            if (!batteryFree) item {
                Surface(shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Lucide.BatteryChargingFull, null, Modifier.size(20.dp), tint = cs.primary)
                        Text("Android may stop tasks to save battery", Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { openBattery(app, false) }) { Text("Allow") }
                    }
                }
            }
            items(tasks, key = { it.id }) { t ->
                Surface(shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    val run = last[t.id]
                    Column(Modifier.clickable { editing = t }.padding(top = 16.dp, bottom = if (run == null) 16.dp else 6.dp)) {
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.name, style = MaterialTheme.typography.bodyLarge)
                                Text("${days(t.days)}, ${time(t.hour, t.minute)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                val next = if (t.on) t.next(ZonedDateTime.now()) else null
                                Text(if (next == null) "Switched off" else "Next: " + dayAndTime(app, next.toInstant().toEpochMilli()), style = MaterialTheme.typography.bodySmall, color = if (next == null) cs.onSurfaceVariant else cs.primary)
                            }
                            Switch(t.on, { app.schedules.save(t.copy(on = it)) })
                        }
                        if (run != null) LastLine(t, run)
                    }
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
    editing?.let { t -> TaskDialog(t, known = tasks.any { it.id == t.id }, onDismiss = { editing = null }, onDelete = { deleting = t; editing = null }) { app.schedules.save(it); editing = null } }
    deleting?.let { t ->
        PopUp(
            onDismissRequest = { deleting = null }, title = { Text("Delete this task?") },
            text = { Text("\"${t.name}\" will not run any more. Chats it has made stay.") },
            confirmButton = { TextButton(onClick = { app.schedules.delete(t.id); deleting = null }) { Text("Delete", color = cs.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** How the last time went, and the way to its chat. One that was missed can be made up for. */
@Composable
private fun LastLine(t: Task, run: LastRun) {
    val app = LocalContext.current.app
    val cs = MaterialTheme.colorScheme
    val there by produceState(false, run) { value = !run.missed && withContext(Dispatchers.IO) { app.chats.isThere(run.project, run.chat) } }
    val tint = if (run.missed) cs.error else cs.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (run.missed) Lucide.ErrorOutline else Lucide.Check, null, Modifier.size(16.dp), tint = tint)
        Text((if (run.missed) "Missed " else "Last run ") + dayAndTime(app, run.time), Modifier.weight(1f).heightIn(min = 40.dp).wrapContentHeight().padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = tint)
        if (run.missed) TextButton(onClick = { app.runTask(t)?.let { app.show(it) } }) { Text("Run now") }
        else if (there) TextButton(onClick = { app.chats.find(run.project, run.chat)?.let { app.show(it) } }) { Text("Open chat") }
    }
}

@Composable
private fun TaskDialog(first: Task, known: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Task) -> Unit) {
    val ctx = LocalContext.current
    var t by remember { mutableStateOf(first) }
    val name = remember { TextFieldState(first.name) }
    val prompt = remember { TextFieldState(first.prompt) }
    PopUp(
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
