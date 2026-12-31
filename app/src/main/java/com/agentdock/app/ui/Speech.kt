package com.agentdock.app.ui

import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.agentdock.app.app
import com.agentdock.app.data.Settings
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/** Listening or speaking doesn't work; [message] tells the user why. */
internal class Trouble(message: String) : Exception(message)

/** What listens and speaks. Cancelling either ends it at once. Called from the main thread, which it never holds up. */
internal interface Speech {
    /** It can listen while it speaks. */
    val both: Boolean
    /** Gets everything ready, so the first words aren't lost. */
    suspend fun prepare() = Unit
    /** Waits until the user has said something and paused for as long as chosen in the settings. [heard] gets the words so far, [loud] how loud it is, 0 to 1. */
    suspend fun listen(heard: (String) -> Unit, loud: (Float) -> Unit): String
    /** Gets [text] ready for [play], while something else may still be playing. */
    suspend fun make(text: String): Any
    suspend fun play(clip: Any)
    /** The voices for the chosen language: their id and what people call them. */
    suspend fun voices(): List<Pair<String, String>>
    fun close()
}

/** The tests put another one here. */
internal var speechOf: (Context) -> Speech = { if (it.app.voiceFiles.ready && english(it.app.settings)) OwnSpeech(it) else PhoneSpeech(it) }

internal fun spokenLanguage(s: Settings): Locale = s.voiceLanguage.value.takeIf { it.isNotEmpty() }?.let(Locale::forLanguageTag) ?: Locale.getDefault()

/** The app's own speech engine only knows English. */
internal fun english(s: Settings) = spokenLanguage(s).language == "en"

/** Other sound pauses while this is held. */
internal class Quiet(ctx: Context) {
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).build()
    init { audio.requestAudioFocus(focus) }
    fun close() { audio.abandonAudioFocusRequest(focus) }
}

/** The phone's own speech recognition and voices. */
private class PhoneSpeech(private val ctx: Context) : Speech {
    private val settings = ctx.app.settings
    private val ready = CompletableDeferred<Boolean>()
    private val tts = TextToSpeech(ctx.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }
    private val quiet = Quiet(ctx)
    private var turn = 0
    override val both = false

    /** The phone ends at every short pause, so this puts together what comes until the pause is long enough. */
    override suspend fun listen(heard: (String) -> Unit, loud: (Float) -> Unit): String = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) throw Trouble("This phone has no speech recognition. The Google app adds it.")
        var all = ""
        var offline = 0
        while (true) {
            fun with(more: String) = listOf(all, more).filter { it.isNotEmpty() }.joinToString(" ")
            val begun = CompletableDeferred<Unit>()
            val (said, error) = if (all.isEmpty()) once({ heard(it) }, loud, begun) else coroutineScope {
                val more = async { once({ heard(with(it)) }, loud, begun) }
                // Nothing more within that time: finished.
                if (withTimeoutOrNull(settings.voicePause.value.toLong()) { begun.await() } == null && !more.isCompleted) { more.cancel(); "" to DONE } else more.await()
            }
            if (said.isNotEmpty()) { all = with(said); heard(all); offline = 0; continue }
            when (error) {
                DONE -> return@withContext all
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> throw Trouble("The microphone is not allowed for AgentDock")
                12, 13 -> throw Trouble("Your phone can't listen in this language. Choose another in Settings, Voice.") // ERROR_LANGUAGE_NOT_SUPPORTED and _UNAVAILABLE, new in Android 12.
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> if (++offline == 4) throw Trouble("Your phone's speech recognition has no connection")
            }
            if (all.isNotEmpty()) return@withContext all
            // Nobody spoke, or the phone is still putting the last time away: simply once more.
            delay(if (error == null || error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 50 else 500)
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private suspend fun once(heard: (String) -> Unit, loud: (Float) -> Unit, begun: CompletableDeferred<Unit>): Pair<String, Int?> {
        val ear = SpeechRecognizer.createSpeechRecognizer(ctx)
        try {
            return suspendCancellableCoroutine { c ->
                fun end(said: String, error: Int?) { if (c.isActive) c.resume(said to error) }
                fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                ear.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) = end(words(results), null)
                    override fun onError(error: Int) = end("", error)
                    override fun onPartialResults(partial: Bundle?) { words(partial).takeIf { it.isNotEmpty() && c.isActive }?.let { begun.complete(Unit); heard(it) } }
                    override fun onRmsChanged(db: Float) { if (c.isActive) loud(((db + 2f) / 12f).coerceIn(0f, 1f)) }
                    override fun onBeginningOfSpeech() { begun.complete(Unit) }
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onEvent(type: Int, params: Bundle?) = Unit
                })
                ear.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, spokenLanguage(settings).toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
            }
        } finally { ear.destroy() }
    }

    override suspend fun make(text: String): Any = text

    override suspend fun play(clip: Any) {
        if (!ready.await()) throw Trouble("This phone has no voice to read aloud. Google's speech app adds one.")
        val voice = settings.voice.value.takeIf { it.isNotEmpty() }?.let { v -> runCatching { tts.voices.firstOrNull { it.name == v } }.getOrNull() }
        if (voice != null) tts.voice = voice
        else spokenLanguage(settings).let { if (tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE) tts.language = it }
        tts.setSpeechRate(settings.voiceSpeed.value / 100f)
        val mine = "${++turn}"
        var over = false
        try {
            suspendCancellableCoroutine { c: CancellableContinuation<Unit> ->
                fun end(id: String?) = synchronized(mine) { if (id == mine && c.isActive) { over = true; c.resume(Unit) } }
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) = end(id)
                    @Deprecated("Android still asks for it") override fun onError(id: String?) = end(id)
                    override fun onStop(id: String?, interrupted: Boolean) = end(id)
                })
                if (tts.speak(clip as String, TextToSpeech.QUEUE_FLUSH, null, mine) != TextToSpeech.SUCCESS) end(mine)
            }
        } finally { if (!over) tts.stop() }
    }

    override suspend fun voices(): List<Pair<String, String>> {
        if (!ready.await()) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                tts.voices.filter { it.locale.language == spokenLanguage(settings).language && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                    .groupBy { it.locale.displayCountry }.toSortedMap()
                    .flatMap { (country, all) ->
                        all.sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name })).mapIndexed { i, v ->
                            v.name to listOf("Voice ${i + 1}", country, if (v.isNetworkConnectionRequired) "online" else "").filter { it.isNotEmpty() }.joinToString(", ")
                        }
                    }
            }.getOrDefault(emptyList())
        }
    }

    override fun close() { tts.shutdown(); quiet.close() }

    private companion object { const val DONE = -100 }
}
