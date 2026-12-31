package com.agentdock.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import com.agentdock.app.app
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The app's own speech engine, sherpa-onnx, with the files of [com.agentdock.app.data.VoiceFiles]. All of it happens on the phone.
 * The microphone stays on while Claude talks, so the user can simply speak up.
 */
internal class OwnSpeech(private val ctx: Context) : Speech {
    override val both = true
    private val settings = ctx.app.settings
    private val files = ctx.app.voiceFiles
    private val quiet = Quiet(ctx)
    private val main = Handler(Looper.getMainLooper())

    // One thread for each, so nothing of the engine is ever used twice at once, or after it was given back.
    private val hearing = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val making = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val playing = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob())

    private var vad: Vad? = null
    private var words: OfflineRecognizer? = null
    private var voice: OfflineTts? = null
    private var mic: AudioRecord? = null
    private val effects = ArrayList<android.media.audiofx.AudioEffect>()
    private var speaker: AudioTrack? = null
    /** Samples given to [speaker] since it was last emptied. */
    private var written = 0
    private var off: Job? = null

    private fun <T> native(block: () -> T): T = try { block() } catch (e: Trouble) { throw e } catch (e: Throwable) {
        throw Trouble("The voice files don't work on this phone. Remove them in Settings, Voice, to use the phone's own voice.")
    }

    override suspend fun prepare() {
        val load = scope.launch(making) { runCatching { loadVoice() } }
        withContext(hearing) { loadEar() }
        load.join()
    }

    private fun loadEar() = native {
        if (vad == null) vad = Vad(null, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = files.path("silero_vad.int8.onnx"))))
        if (words == null) words = OfflineRecognizer(null, OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(files.path("encoder.int8.onnx"), files.path("decoder.int8.onnx"), files.path("joiner.int8.onnx")),
                tokens = files.path("tokens.txt"), modelType = "nemo_transducer", numThreads = 2)))
        Unit
    }

    private fun loadVoice(): OfflineTts = native {
        voice ?: OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(numThreads = 4, supertonic = OfflineTtsSupertonicModelConfig(
            durationPredictor = files.path("duration_predictor.int8.onnx"), textEncoder = files.path("text_encoder.int8.onnx"), vectorEstimator = files.path("vector_estimator.int8.onnx"),
            vocoder = files.path("vocoder.int8.onnx"), ttsJson = files.path("tts.json"), unicodeIndexer = files.path("unicode_indexer.bin"), voiceStyle = files.path("voice.bin"))))).also { voice = it }
    }

    @SuppressLint("MissingPermission") // Asked for before a conversation starts.
    private fun open(): AudioRecord {
        mic?.let { return it }
        val r = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(RATE * 2 * 4, AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)))
        }.getOrNull()
        if (r == null || r.state != AudioRecord.STATE_INITIALIZED) { r?.release(); throw Trouble("The microphone doesn't open. Another app may be using it.") }
        // Takes Claude's voice out of what the microphone gets, where the phone can.
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(r.audioSessionId)?.let { runCatching { it.enabled = true }; effects += it }
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.let { runCatching { it.enabled = true }; effects += it }
        r.startRecording()
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); throw Trouble("The microphone is in use by another app") }
        vad?.reset()
        mic = r
        return r
    }

    private fun shut() {
        effects.forEach { runCatching { it.release() } }; effects.clear()
        mic?.let { runCatching { it.stop() }; it.release() }
        mic = null
    }

    private fun text(sound: FloatArray): String {
        val w = words ?: return ""
        val s = w.createStream()
        try { s.acceptWaveform(sound, RATE); w.decode(s); return w.getResult(s).text.trim() } finally { s.release() }
    }

    override suspend fun listen(heard: (String) -> Unit, loud: (Float) -> Unit): String = withContext(hearing) {
        off?.cancel()
        loadEar()
        try {
            val r = open()
            val ear = Ear { settings.voicePause.value }
            val piece = ShortArray(512)
            val sound = FloatArray(512)
            var chunk = FloatArray(RATE * 4)
            var size = 0
            /** Up to where [chunk] was last put into words. */
            var known = 0
            var resting = false
            var all = ""
            fun with(more: String) = listOf(all, more).filter { it.isNotEmpty() }.joinToString(" ")
            fun keepLast() { val n = minOf(size, LEAD); chunk.copyInto(chunk, 0, size - n, size); size = n; known = n }
            fun settle() { all = with(text(chunk.copyOf(size))); keepLast(); resting = true; val t = all; if (t.isNotEmpty()) main.post { heard(t) } }
            while (true) {
                currentCoroutineContext().ensureActive()
                var n = 0
                while (n < piece.size) {
                    val got = r.read(piece, n, piece.size - n)
                    if (got <= 0) throw Trouble("The microphone stopped working")
                    n += got
                }
                var sum = 0f
                for (i in piece.indices) { val v = piece[i] / 32768f; sound[i] = v; sum += v * v }
                val how = native { vad!!.compute(sound) }
                val level = (sqrt(sum / sound.size) * 9f).coerceAtMost(1f)
                main.post { loud(level) }
                if (size + sound.size > chunk.size) chunk = chunk.copyOf(chunk.size * 2)
                sound.copyInto(chunk, size); size += sound.size
                when (ear.take(how)) {
                    Ear.Turn.START -> resting = false
                    Ear.Turn.PAUSE -> settle()
                    Ear.Turn.END -> { val said = all; all = ""; keepLast(); if (said.isNotEmpty()) return@withContext said }
                    Ear.Turn.NONE -> when {
                        !ear.speaking -> if (size > LEAD * 2) keepLast()
                        // After a pause only silence comes in, until the voice is back.
                        resting -> if (how >= 0.35f) resting = false else if (size > LEAD * 2) keepLast()
                        // Somebody who never pauses is put into words bit by bit.
                        size > RATE * 24 -> { settle(); size = 0; known = 0; resting = false }
                        size - known > RATE * 7 / 10 -> { known = size; val t = with(text(chunk.copyOf(size))); if (t.isNotEmpty()) main.post { heard(t) } }
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE") ""
        } finally {
            // Stays on between two sentences. When nobody listens any more it goes off, and with it Android's sign for it.
            off = scope.launch(hearing) { delay(400); shut() }
        }
    }

    private class Clip(val sound: FloatArray, val rate: Int)

    override suspend fun make(text: String): Any = withContext(making) {
        val v = loadVoice()
        val a = native {
            v.generateWithConfig(text, GenerationConfig(sid = settings.voice.value.removePrefix(OWN).toIntOrNull() ?: 0, speed = settings.voiceSpeed.value / 100f * 1.05f, numSteps = 5, extra = mapOf("lang" to "en")))
        }
        // The voices are not equally loud.
        val top = a.samples.maxOfOrNull { abs(it) } ?: 0f
        if (top > 0.01f) { val f = 0.75f / top; for (i in a.samples.indices) a.samples[i] *= f }
        Clip(a.samples, a.sampleRate)
    }

    override suspend fun play(clip: Any) { withContext(playing) { sound(clip as Clip) } }

    private suspend fun sound(clip: Clip) {
        val t = speaker?.takeIf { it.sampleRate == clip.rate } ?: AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(clip.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(clip.rate * 4 / 5, AudioTrack.getMinBufferSize(clip.rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)))
            .build().also { speaker?.release(); speaker = it; written = 0 }
        var whole = false
        try {
            t.play()
            var at = 0
            while (at < clip.sound.size) {
                currentCoroutineContext().ensureActive()
                val n = t.write(clip.sound, at, minOf(clip.rate / 20, clip.sound.size - at), AudioTrack.WRITE_BLOCKING)
                if (n <= 0) throw Trouble("The phone's speaker doesn't play")
                at += n; written += n
            }
            // Until all but the very end was heard, so the next sentence follows without a gap.
            var left = clip.rate
            while (written - t.playbackHeadPosition > clip.rate / 12 && left > 0) { delay(20); left -= clip.rate / 50 }
            whole = true
        } finally { if (!whole) { runCatching { t.pause(); t.flush() }; written = 0 } }
    }

    override suspend fun voices() = VOICES

    override fun close() {
        quiet.close()
        // Each part is given back on its own thread, after whatever it is still doing.
        scope.launch {
            withContext(hearing) { shut(); vad?.release(); words?.release(); vad = null; words = null }
            withContext(making) { voice?.release(); voice = null }
            withContext(playing) { speaker?.release(); speaker = null }
            scope.launch(Dispatchers.Default) { delay(1000); hearing.close(); making.close(); playing.close() }
        }
    }

    companion object {
        const val OWN = "own:"
        private const val RATE = 16000
        /** A little from before the voice was noticed, so the first word is whole. */
        private const val LEAD = RATE * 2 / 5
        /** The engine's voices, the higher ones first. */
        val VOICES = (0..9).map { "$OWN$it" to if (it < 5) "Higher voice ${it + 1}" else "Deeper voice ${it - 4}" }
    }
}
