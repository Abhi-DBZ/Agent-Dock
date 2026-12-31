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
import androidx.compose.material3.LinearProgressIndicator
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
import com.agentdock.app.chat.ChatState
import com.agentdock.app.chat.Spoken
import com.agentdock.app.chat.Words
import com.agentdock.app.data.Settings
import com.agentdock.app.data.VoiceFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

internal enum class Part(val text: String) { PREPARING("Getting ready"), LISTENING("Listening"), WORKING("Working"), SPEAKING("Speaking"), PAUSED("Paused") }

/**
 * A spoken conversation. Two things go on side by side: one listens and sends what was said, the other reads aloud what Claude writes, while it is still writing.
 * It goes on until the page is closed; silence never ends it.
 */
internal class Talk(private val chat: Chat, val speech: Speech, private val settings: Settings) {
    private var state by mutableStateOf(chat.state.value)
    private var ready by mutableStateOf(false)
    /** What was said last, by either. */
    var words by mutableStateOf(""); private set
    var loud by mutableStateOf(0f); private set
    /** What the user is just saying. */
    private var hearing by mutableStateOf("")
    /** What Claude is saying, or is about to. */
    private var saying by mutableStateOf<String?>(null)
    /** The microphone is off, because the user wants that or because it doesn't work. */
    var muted by mutableStateOf(false)
    /** The app is out of sight, where Android gives it no microphone. */
    var away by mutableStateOf(false)

    val part get() = when {
        !ready -> Part.PREPARING
        saying != null -> Part.SPEAKING
        hearing.isNotEmpty() -> Part.LISTENING
        state.busy -> Part.WORKING
        muted -> Part.PAUSED
        else -> Part.LISTENING
    }
    /** Speaking up is enough to stop Claude talking. */
    val both get() = speech.both

    private var reader = Spoken.Reader(chat.state.value.items)
    private val line = Channel<String>(Channel.UNLIMITED)
    private var mouth: Job? = null
    /** What Claude said in the last moments, to tell it from the user's voice. */
    private var lately = ""
    private var asked: String? = null

    private val listens get() = ready && !muted && !away && state.asks.isEmpty() && (speech.both || saying == null && !state.busy)

    suspend fun run() = coroutineScope {
        // Older messages may still be coming in. They are not for reading aloud.
        val at = chat.state.first { !it.loading && !it.older }
        reader = Spoken.Reader(at.items) { settings.voiceWhole.value }
        try { speech.prepare() } catch (e: Trouble) { fail(e) }
        ready = true
        launch { chat.state.collect { follow(it) } }
        launch { talk() }
        listen()
    }

    private fun fail(e: Trouble) { words = e.message.orEmpty(); muted = true }

    private fun follow(s: ChatState) {
        state = s
        reader.next(s.items).forEach { line.trySend(it) }
        val ask = s.asks.firstOrNull()
        val question = ask?.let(Words::ask)
        if (ask != null && ask.id != askedId) { askedId = ask.id; asked = question; line.trySend(question!!) }
        // Answered with a tap: no need to read the question to the end.
        else if (ask == null && asked != null) { if (saying == asked) mouth?.cancel(); asked = null }
    }
    private var askedId = ""

    private suspend fun listen() {
        while (true) {
            snapshotFlow { listens }.first { it }
            overlaps = null; hushed = false
            val said = try { unless({ !listens }) { speech.listen(::heard) { loud = it } } } catch (e: Trouble) { fail(e); null } finally { loud = 0f; hearing = "" }
            if (said.isNullOrBlank() || overlaps == true && Spoken.echo(said, lately)) continue
            // A cough or a "hm" while Claude talks or works is not a message.
            if ((saying != null || state.busy) && !hushed && !Spoken.interrupts(said)) continue
            val stop = Spoken.onlyStop(said) && (saying != null || hushed)
            hush()
            if (stop) continue
            words = said
            reader.turn()
            chat.send(said, emptyList(), spoken = true)
            state = chat.state.value
        }
    }
    /** Claude was made to stop by the voice that is just heard. */
    private var hushed = false
    /** Whether the user began while Claude was still to be heard, so the words may be Claude's own. */
    private var overlaps: Boolean? = null
    private var spokeUntil = 0L

    private fun heard(text: String) {
        val may = overlaps ?: (speech.both && (saying != null || System.nanoTime() - spokeUntil < 900_000_000L)).also { overlaps = it }
        if (may && Spoken.echo(text, lately)) return
        if (saying != null) { if (!Spoken.interrupts(text)) return; hush(); hushed = true }
        hearing = text; words = text
    }

    /** Claude stops talking. The rest of what it is saying stays in the chat, unread. */
    fun hush() {
        reader.silence(chat.state.value.items)
        while (line.tryReceive().isSuccess) Unit
        mouth?.cancel()
        saying = null
    }

    private suspend fun talk() = coroutineScope {
        while (true) {
            val first = line.receive()
            val job = launch { say(first) }
            mouth = job
            job.join()
            saying = null
            if (!settings.voiceAgain.value && line.isEmpty && !state.busy && !job.isCancelled) muted = true
        }
    }

    private suspend fun say(first: String) = coroutineScope {
        saying = first
        val clips = Channel<Pair<String, Any>>(1)
        // The next sentence is made while this one is heard.
        launch {
            var next: String? = first
            try { while (next != null) { clips.send(next to speech.make(next)); next = line.tryReceive().getOrNull() }; clips.close() }
            catch (e: Trouble) { clips.close(e) }
        }
        try {
            for ((text, clip) in clips) {
                saying = text
                lately = (lately + " " + text).takeLast(400)
                if (hearing.isEmpty()) words = text
                try { speech.play(clip) } finally { spokeUntil = System.nanoTime() }
            }
        } catch (e: Trouble) { words = e.message.orEmpty() } finally { clips.cancel() }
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
    LifecycleStartEffect(talk) { talk.away = false; onStopOrDispose { talk.away = true } }
    val view = LocalView.current
    DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    val state by chat.state.collectAsState()
    val ask = state.asks.firstOrNull()

    Column(Modifier.fillMaxSize().background(cs.surface).safeDrawingPadding().padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (ask != null) "Waiting for you" else talk.part.text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = cs.primary)
        if (ask != null) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { ChatText { AskCard(ask, chat) } }
        else {
            val tap: Pair<String, () -> Unit>? = when (talk.part) {
                Part.SPEAKING -> "Stop talking" to { talk.hush() }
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
                val hint = when (talk.part) { Part.SPEAKING -> if (talk.both) "Just speak to interrupt, or tap the bars" else "Tap the bars to stop"; Part.PAUSED -> "Tap the circle to talk"; else -> null }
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
            Part.WORKING, Part.PREPARING -> {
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
    val own = speech.both
    DisposableEffect(Unit) { onDispose { speech.close() } }
    var voices by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    LaunchedEffect(Unit) { voices = speech.voices() }
    val chosen by s.voice.collectAsState()
    var tries by remember { mutableStateOf(0) }
    LaunchedEffect(tries) { if (tries > 0) try { speech.play(speech.make("Hello, this is how I sound.")) } catch (_: Trouble) {} }
    PopUp(
        onDismissRequest = onClose, title = { Text("Claude's voice") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val all = voices
                ((if (own) emptyList() else listOf("" to "The phone's own")) + all.orEmpty()).forEach { (id, label) ->
                    val pick: () -> Unit = { s.setVoice(id, if (id.isEmpty()) "" else label); tries++ }
                    Row(Modifier.fillMaxWidth().selectable(selected = id == chosen || own && chosen !in all.orEmpty().map { it.first } && id == all?.firstOrNull()?.first, onClick = pick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = id == chosen || own && chosen !in all.orEmpty().map { it.first } && id == all?.firstOrNull()?.first, onClick = pick)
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

private val PACK get() = "A natural voice, and you can interrupt Claude just by speaking. All of it works on your phone, so what you say is not sent to a speech service.\n\nIt is for English and downloads ${SIZE} once."
private val SIZE get() = "${VoiceFiles.SIZE / 1_000_000} MB"

/** Offers the app's own speech engine, and shows how far its download is. [later] is what else to do; [onReady] comes once everything is there. */
@Composable
internal fun PackDialog(later: String, onLater: () -> Unit, onClose: () -> Unit, onReady: () -> Unit) {
    val files = LocalContext.current.app.voiceFiles
    val state by files.state.collectAsState()
    LaunchedEffect(state) { if (state == VoiceFiles.State.Ready) onReady() }
    val busy = state is VoiceFiles.State.Loading || state == VoiceFiles.State.Unpacking
    PopUp(
        onDismissRequest = onClose, title = { Text("Talk like in the Claude app") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (val s = state) {
                    is VoiceFiles.State.Loading -> {
                        Text("Downloading, ${(s.part * 100).toInt()} % of $SIZE", Modifier.padding(bottom = 14.dp))
                        LinearProgressIndicator({ s.part }, Modifier.fillMaxWidth())
                        Text("You can close this. It goes on while the app is open.", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    VoiceFiles.State.Unpacking -> { Text("Unpacking", Modifier.padding(bottom = 14.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    is VoiceFiles.State.Failed -> Text(s.message)
                    else -> Text(PACK)
                }
            }
        },
        confirmButton = { if (busy) TextButton(onClick = onClose) { Text("Close") } else TextButton(onClick = files::get) { Text(if (state is VoiceFiles.State.Failed) "Go on" else "Download") } },
        dismissButton = { if (busy) TextButton(onClick = files::cancel) { Text("Stop") } else TextButton(onClick = onLater) { Text(later) } },
    )
}
