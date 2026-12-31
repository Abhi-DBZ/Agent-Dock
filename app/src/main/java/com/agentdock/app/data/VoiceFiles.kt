package com.agentdock.app.data

import android.content.Context
import com.agentdock.app.linux.Tar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** What the app's own speech engine needs for a conversation in English. Downloaded once, when the user wants it, from the engine's page on GitHub. */
class VoiceFiles(private val dir: File, private val scope: CoroutineScope, private val open: (String, Long) -> HttpURLConnection = { url, from -> connect(url, from) }) {
    constructor(ctx: Context, scope: CoroutineScope) : this(File(ctx.filesDir, "voice"), scope)

    sealed interface State {
        data object None : State
        /** 0 to 1. */
        data class Loading(val part: Float) : State
        data object Unpacking : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    /** [files] are those needed from an archive; without them [url] is the file itself. */
    internal class Source(val url: String, val size: Long, val sha256: String, val files: List<String> = emptyList())

    private val done = File(dir, "ready-$VERSION")
    private val _state = MutableStateFlow<State>(if (done.isFile) State.Ready else State.None)
    val state: StateFlow<State> = _state
    val ready get() = _state.value == State.Ready
    private var job: Job? = null

    fun path(name: String) = File(dir, name).path

    fun get() {
        if (ready || job?.isActive == true) return
        _state.value = State.Loading(0f)
        job = scope.launch(Dispatchers.IO) {
            try {
                dir.mkdirs()
                if (dir.usableSpace < SPACE) throw IOException("The phone needs 700 MB of free space for this")
                var before = 0L
                for (s in SOURCES) {
                    val f = File(dir, s.url.substringAfterLast('/'))
                    if (s.files.isEmpty() || s.files.any { !File(dir, it).isFile }) {
                        load(s, f) { ensureActive(); _state.value = State.Loading(((before + it).toFloat() / SIZE).coerceAtMost(1f)) }
                        if (s.files.isNotEmpty()) {
                            _state.value = State.Unpacking
                            f.inputStream().buffered(1 shl 16).use { unpack(it, s.files, dir) { ensureActive() } }
                            f.delete()
                        }
                    }
                    before += s.size
                }
                done.writeText("")
                _state.value = State.Ready
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = State.Failed(if (e is java.net.UnknownHostException || e is java.net.SocketException || e is java.net.SocketTimeoutException) "The connection was lost. What is here already stays, so you can go on." else e.message ?: "The download failed")
            }
        }
    }

    /** What was downloaded so far stays for the next time. */
    fun cancel() { job?.cancel(); if (!ready) _state.value = State.None }

    fun remove() {
        job?.cancel()
        _state.value = State.None
        scope.launch(Dispatchers.IO) { done.delete(); dir.deleteRecursively() }
    }

    /** Goes on where an earlier try stopped. */
    internal fun load(s: Source, to: File, progress: (Long) -> Unit) {
        val part = File(to.path + ".part")
        for (again in 0..1) {
            if (part.length() < s.size) {
                val c = open(s.url, part.length())
                try {
                    val more = c.responseCode == 206
                    if (!more && c.responseCode != 200) throw IOException("The download failed (${c.responseCode})")
                    var at = if (more) part.length() else 0L
                    c.inputStream.use { i -> FileOutputStream(part, more).use { o ->
                        val buf = ByteArray(1 shl 16)
                        while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); at += n; progress(at) }
                    } }
                } finally { c.disconnect() }
                if (part.length() < s.size) throw java.net.SocketException("cut off")
            }
            if (sum(part) == s.sha256) { if (!part.renameTo(to)) throw IOException("The file could not be saved"); return }
            part.delete()
        }
        throw IOException("The download was damaged. Try again.")
    }

    private fun sum(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(1 shl 16); while (true) { val n = i.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val VERSION = 1
        private const val SPACE = 700_000_000L
        private const val PAGE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/"

        internal val SOURCES = listOf(
            // Tells voices from other sound.
            Source(PAGE + "asr-models/silero_vad.int8.onnx", 212_860, "c36d490aff5ab924ca6c7aeec4d8f6bd3d22db6fa17611b9c5b17eae58ac3a20"),
            // Turns speech into text: NVIDIA Parakeet TDT, 110 million parameters.
            Source(PAGE + "asr-models/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8.tar.bz2", 108_035_095, "f628312e9fdf8686374cb01a69425c41732529d540860311f16f37cbc32cfe9b",
                listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")),
            // Speaks: Supertonic 3.
            Source(PAGE + "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2", 128_774_318, "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427",
                listOf("duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin")),
        )
        val SIZE = SOURCES.sumOf { it.size }

        /** Only the files with the names [wanted], whatever folder they are in. */
        internal fun unpack(input: InputStream, wanted: List<String>, to: File, each: () -> Unit = {}) {
            val missing = wanted.toMutableSet()
            Tar.read(BZip2CompressorInputStream(input).buffered(1 shl 16)) { e, body ->
                each()
                val name = e.name.substringAfterLast('/')
                if (e.type != '0' || name !in missing) return@read
                // Under its own name only once it is whole.
                val part = File(to, "$name.new")
                part.outputStream().use { o -> val buf = ByteArray(1 shl 16); while (true) { each(); val n = body.read(buf); if (n < 0) break; o.write(buf, 0, n) } }
                if (part.length() != e.size || !part.renameTo(File(to, name))) throw IOException("The voice files could not be unpacked")
                missing -= name
            }
            if (missing.isNotEmpty()) throw IOException("The voice files are not complete")
        }

        private fun connect(url: String, from: Long) = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "AgentDock")
            if (from > 0) setRequestProperty("Range", "bytes=$from-")
        }
    }
}
