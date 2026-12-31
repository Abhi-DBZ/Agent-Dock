package com.agentdock.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import com.agentdock.app.app
import com.agentdock.app.chat.Chat
import com.agentdock.app.chat.Spoken
import com.agentdock.app.chat.Words
import com.agentdock.app.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

private enum class Part(val text: String) { LISTENING("Listening"), WORKING("Working"), SPEAKING("Speaking"), PAUSED("Paused") }

/** A spoken conversation: listens, sends what was said, waits for Claude, reads the answer aloud and listens again. */
private class Talk(private val chat: Chat, val speech: Speech, private val settings: Settings) {
    var part by mutableStateOf(Part.LISTENING); private set
    /** What was said last, by either. */
    var words by mutableStateOf(""); private set
    var loud by mutableStateOf(0f); private set
    /** The microphone is off, because the user wants that or because nobody spoke. */
    var muted by mutableStateOf(false)
    /** Claude shall stop talking. */
    var hushed by mutableStateOf(false)

    suspend fun run() {
        var silent = 0
        var note = ""
        fun rest(why: String?) { note = why.orEmpty(); muted = true }
        while (true) {
            if (!chat.state.value.busy) {
                if (muted) {
                    part = Part.PAUSED; words = note
                    snapshotFlow { muted }.first { !it }
                    silent = 0; note = ""
                }
                part = Part.LISTENING; words = ""
                val said = try { unless({ muted }) { speech.listen({ words = it }, { loud = it }) } } catch (e: Trouble) { rest(e.message); continue } finally { loud = 0f }
                if (said == null) continue
                if (said.isBlank()) { if (++silent == 2) rest(null); continue }
                silent = 0; words = said
                chat.send(said, emptyList())
            }
            part = Part.WORKING
            val pieces = Spoken.of(Spoken.answer(chat.state.first { !it.busy }.items), settings.voiceWhole.value)
            if (pieces.isNotEmpty()) {
                part = Part.SPEAKING; hushed = false; words = pieces[0]
                try { unless({ hushed }) { speech.speak(pieces) { words = pieces[it] } } } catch (e: Trouble) { rest(e.message); continue }
            }
            if (!settings.voiceAgain.value) rest(null)
        }
    }

    /** Null when [stop] came true before the [work] was done. */
    private suspend fun <T> unless(stop: () -> Boolean, work: suspend () -> T): T? = coroutineScope {
        val job = async { work() }
        val watch = launch { snapshotFlow(stop).first { it }; job.cancel() }
        try { job.await() } catch (e: CancellationException) { ensureActive(); null } finally { watch.cancel() }
    }
}

/** The whole screen for talking with Claude. What both say is in the chat, too. */
@Composable
internal fun VoicePage(chat: Chat, name: String, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val talk = remember(chat) { Talk(chat, speechOf(ctx), ctx.app.settings) }
    LaunchedEffect(talk) { talk.run() }
    DisposableEffect(talk) { onDispose { talk.speech.close() } }
    // Android gives no app the microphone while it is out of sight.
    LifecycleStartEffect(talk) { onStopOrDispose { talk.muted = true } }
    val view = LocalView.current
    DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    val state by chat.state.collectAsState()
    val ask = state.asks.firstOrNull()
    LaunchedEffect(ask?.id) { if (ask != null) try { talk.speech.speak(listOf(Words.ask(ask))) {} } catch (_: Trouble) {} }

    Column(Modifier.fillMaxSize().background(cs.surface).safeDrawingPadding().padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (ask != null) "Waiting for you" else talk.part.text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = cs.primary)
        if (ask != null) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { ChatText { AskCard(ask, chat) } }
        else {
            val tap: Pair<String, () -> Unit>? = when (talk.part) {
                Part.SPEAKING -> "Stop talking" to { talk.hushed = true }
                Part.PAUSED -> "Tap to talk" to { talk.muted = false }
                else -> null
            }
            Box(Modifier.weight(1f), Alignment.Center) {
                Crossfade(talk.part, Modifier.size(240.dp).clip(CircleShape).then(if (tap == null) Modifier else Modifier.clickable(onClick = tap.second).semantics { contentDescription = tap.first }),
                    animationSpec = tween(220), label = "voice") { Figure(it, talk.loud) }
            }
            Column(Modifier.fillMaxWidth().heightIn(min = 150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(talk.words, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, maxLines = 6, overflow = TextOverflow.Ellipsis,
                    color = if (talk.part == Part.WORKING) cs.onSurfaceVariant else cs.onSurface)
                val hint = when (talk.part) { Part.SPEAKING -> "Tap the bars to stop"; Part.PAUSED -> "Tap the circle to talk"; else -> null }
                if (hint != null) Text(hint, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.SpaceEvenly) {
            RoundButton(if (talk.muted) Lucide.MicOff else Lucide.Mic, if (talk.muted) "Unmute" else "Mute", cs.surfaceContainerHigh, cs.onSurface) { talk.muted = !talk.muted }
            RoundButton(Lucide.Close, "End", cs.errorContainer, cs.onErrorContainer, onClose)
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, text: String, back: Color, ink: Color, onClick: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    FilledIconButton(onClick, Modifier.size(64.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = back, contentColor = ink)) { Icon(icon, text) }
    Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val BARS = listOf(0.47f, 0.25f, 0.68f, 0.6f, 0.5f, 1f, 0.5f, 0.6f, 0.68f, 0.25f, 0.47f)

/** A circle with rings that grow with the voice, three dots, or bars. */
@Composable
private fun Figure(part: Part, loud: Float) {
    val cs = MaterialTheme.colorScheme
    val time = rememberInfiniteTransition(label = "voice").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "voice")
    val level by animateFloatAsState(loud, tween(120), label = "loud")
    Canvas(Modifier.fillMaxSize()) {
        val turn = 2 * PI.toFloat()
        val r = size.width / 2
        when (part) {
            Part.LISTENING -> {
                val grow = 0.04f * sin(time.value * turn) + 0.2f * level
                drawCircle(cs.primary, r * (0.78f + grow), alpha = 0.12f)
                drawCircle(cs.primary, r * (0.66f + grow * 0.6f), alpha = 0.2f)
                drawCircle(cs.primary, r * 0.54f)
            }
            Part.PAUSED -> { drawCircle(cs.surfaceContainerHigh, r * 0.54f); drawCircle(cs.primary, r * 0.12f, alpha = 0.6f) }
            Part.WORKING -> {
                drawCircle(cs.surfaceContainerHigh, r * 0.54f)
                for (n in 0..2) {
                    val t = (time.value - n * 0.13f + 1f) % 1f
                    val up = if (t < 0.55f) sin(t / 0.55f * PI.toFloat()) else 0f
                    drawCircle(cs.primary, r * 0.06f, Offset(r + (n - 1) * r * 0.2f, size.height / 2 - up * r * 0.1f), alpha = 0.45f + 0.55f * up)
                }
            }
            Part.SPEAKING -> BARS.forEachIndexed { i, tall ->
                val h = size.height * 0.5f * tall * (0.7f + 0.3f * sin((time.value * 2 + i * 0.17f) * turn))
                val w = r * 0.08f
                drawRoundRect(cs.primary, Offset(r + (i - BARS.size / 2) * r * 0.15f - w / 2, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
            }
        }
    }
}

/** The phone's voices for the chosen language. Tapping one lets it speak. */
@Composable
internal fun VoiceDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val s = ctx.app.settings
    val speech = remember { speechOf(ctx) }
    DisposableEffect(Unit) { onDispose { speech.close() } }
    var voices by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    LaunchedEffect(Unit) { voices = speech.voices() }
    val chosen by s.voice.collectAsState()
    var tries by remember { mutableStateOf(0) }
    LaunchedEffect(tries) { if (tries > 0) try { speech.speak(listOf("Hello, this is how I sound.")) {} } catch (_: Trouble) {} }
    PopUp(
        onDismissRequest = onClose, title = { Text("Claude's voice") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val all = voices
                (listOf("" to "The phone's own") + all.orEmpty()).forEach { (id, label) ->
                    val pick: () -> Unit = { s.setVoice(id, if (id.isEmpty()) "" else label); tries++ }
                    Row(Modifier.fillMaxWidth().selectable(selected = id == chosen, onClick = pick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = id == chosen, onClick = pick)
                        Text(label, Modifier.padding(start = 8.dp))
                    }
                }
                if (all == null) Dots(Modifier.padding(12.dp))
                else Text(if (all.isEmpty()) "Your phone has no other voices for this language." else "Tap a voice to hear it.", Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}
