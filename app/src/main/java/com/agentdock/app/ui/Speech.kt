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
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/** Listening or speaking doesn't work; [message] tells the user why. */
internal class Trouble(message: String) : Exception(message)

/** What listens and speaks. Cancelling either ends it at once. */
internal interface Speech {
    /** Waits for the user to say something. Empty when nothing was said. [heard] gets the words so far, [loud] how loud it is, 0 to 1. */
    suspend fun listen(heard: (String) -> Unit, loud: (Float) -> Unit): String
    /** Reads the [pieces] aloud, one after another; [at] is told which one is next. */
    suspend fun speak(pieces: List<String>, at: (Int) -> Unit)
    /** The voices for the chosen language: their name for Android and one for people. */
    suspend fun voices(): List<Pair<String, String>>
    fun close()
}

/** The tests put another one here. */
internal var speechOf: (Context) -> Speech = ::PhoneSpeech

/** The phone's own speech recognition and voices. */
private class PhoneSpeech(private val ctx: Context) : Speech {
    private val settings = ctx.app.settings
    private val ready = CompletableDeferred<Boolean>()
    private val tts = TextToSpeech(ctx.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }
    private val audio = ctx.getSystemService(AudioManager::class.java)
    /** Music pauses meanwhile. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).build()
    private var turn = 0

    init { audio.requestAudioFocus(focus) }

    private fun language(): Locale = settings.voiceLanguage.value.takeIf { it.isNotEmpty() }?.let(Locale::forLanguageTag) ?: Locale.getDefault()

    override suspend fun listen(heard: (String) -> Unit, loud: (Float) -> Unit): String = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) throw Trouble("This phone has no speech recognition. The Google app adds it.")
        repeat(4) {
            val (said, error) = once(heard, loud)
            when (error) {
                null -> return@withContext said
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> return@withContext ""
                // It may still be putting the last time away. 11 is ERROR_SERVER_DISCONNECTED, new in Android 12.
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT, 11 -> delay(400)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> throw Trouble("The microphone is not allowed for AgentDock")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> throw Trouble("Your phone's speech recognition has no connection")
                12, 13 -> throw Trouble("Your phone can't listen in this language. Choose another in Settings, Voice.") // ERROR_LANGUAGE_NOT_SUPPORTED and _UNAVAILABLE, new in Android 12.
                else -> throw Trouble("Listening didn't work (error $error)")
            }
        }
        throw Trouble("Your phone's speech recognition is busy")
    }

    private suspend fun once(heard: (String) -> Unit, loud: (Float) -> Unit): Pair<String, Int?> {
        val ear = SpeechRecognizer.createSpeechRecognizer(ctx)
        try {
            return suspendCancellableCoroutine { c ->
                fun end(said: String, error: Int?) { if (c.isActive) c.resume(said to error) }
                fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                ear.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) = end(words(results), null)
                    override fun onError(error: Int) = end("", error)
                    override fun onPartialResults(partial: Bundle?) { words(partial).takeIf { it.isNotEmpty() && c.isActive }?.let(heard) }
                    override fun onRmsChanged(db: Float) { if (c.isActive) loud(((db + 2f) / 12f).coerceIn(0f, 1f)) }
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onEvent(type: Int, params: Bundle?) = Unit
                })
                ear.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language().toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
            }
        } finally { ear.destroy() }
    }

    override suspend fun speak(pieces: List<String>, at: (Int) -> Unit) {
        if (pieces.isEmpty()) return
        if (!ready.await()) throw Trouble("This phone has no voice to read aloud. Google's speech app adds one.")
        val voice = settings.voice.value.takeIf { it.isNotEmpty() }?.let { v -> runCatching { tts.voices.firstOrNull { it.name == v } }.getOrNull() }
        if (voice != null) tts.voice = voice
        else language().let { if (tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE) tts.language = it }
        tts.setSpeechRate(settings.voiceSpeed.value / 100f)
        val mine = "${++turn}:"
        try {
            suspendCancellableCoroutine { c: CancellableContinuation<Unit> ->
                fun end() = synchronized(mine) { if (c.isActive) c.resume(Unit) }
                fun ended(id: String?) { if (id == mine + pieces.lastIndex) end() }
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { if (id?.startsWith(mine) == true && c.isActive) at(id.substringAfter(':').toInt()) }
                    override fun onDone(id: String?) = ended(id)
                    @Deprecated("Android still asks for it") override fun onError(id: String?) = ended(id)
                    override fun onStop(id: String?, interrupted: Boolean) { if (id?.startsWith(mine) == true) end() }
                })
                pieces.forEachIndexed { i, p ->
                    if (tts.speak(p, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, mine + i) != TextToSpeech.SUCCESS) ended(mine + i)
                }
            }
        } finally { tts.stop() }
    }

    override suspend fun voices(): List<Pair<String, String>> {
        if (!ready.await()) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                tts.voices.filter { it.locale.language == language().language && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                    .groupBy { it.locale.displayCountry }.toSortedMap()
                    .flatMap { (country, all) -> all.sortedBy { it.name }.mapIndexed { i, v -> v.name to listOf("Voice ${i + 1}", country).filter { it.isNotEmpty() }.joinToString(", ") } }
            }.getOrDefault(emptyList())
        }
    }

    override fun close() { tts.shutdown(); audio.abandonAudioFocusRequest(focus) }
}
