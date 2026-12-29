package com.agentdock.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

sealed interface Update {
    data object None : Update
    data object Checking : Update
    data object Latest : Update
    data class Available(val release: Release) : Update
    data class Downloading(val release: Release, val progress: Float) : Update
    /** [release] is set when the download can be tried again. */
    data class Failed(val message: String, val release: Release?) : Update
}

/** App updates from the project's GitHub releases. Android itself checks that the new APK has the same signing key. */
class Updates(private val ctx: Context, private val scope: CoroutineScope, private val current: String) {
    private val prefs = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<Update>(Update.None)
    val state: StateFlow<Update> = _state
    /** The version whose pop-up was closed with "Later"; Settings still offers it. */
    val hidden = MutableStateFlow(prefs.getString("hidden", null))

    fun hide(version: String) { hidden.value = version; prefs.edit().putString("hidden", version).apply() }

    /** Shows the pop-up again, also after "Later". */
    fun show() { hidden.value = null; prefs.edit().remove("hidden").apply() }

    /** A quiet look whenever the app is opened, but not again within a quarter of an hour. */
    fun checkIfStale() { if (System.currentTimeMillis() - prefs.getLong("checked", 0) !in 0..15 * 60 * 1000L) check(quiet = true) }

    fun check(quiet: Boolean = false) {
        if (_state.value is Update.Checking || _state.value is Update.Downloading) return
        val before = _state.value
        if (!quiet) _state.value = Update.Checking
        scope.launch {
            val found = try {
                val r = withContext(Dispatchers.IO) { latest() }
                prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
                if (r != null && isNewer(r.version, current)) Update.Available(r) else Update.Latest
            } catch (e: Exception) {
                if (quiet) before else Update.Failed("Could not check for updates. Are you online?", null)
            }
            // An update may have been started while this was looking.
            if (_state.value !is Update.Downloading) _state.value = found
        }
    }

    /** Set when the update should start by itself once Claude has nothing left to do. */
    val whenDone = MutableStateFlow<Release?>(null)

    fun install(r: Release) {
        whenDone.value = null
        if (_state.value is Update.Downloading) return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            _state.value = Update.Failed("Allow AgentDock to install apps, then tap Update again.", r)
            return
        }
        _state.value = Update.Downloading(r, 0f)
        scope.launch {
            _state.value = try {
                val apk = withContext(Dispatchers.IO) { download(r) }
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
                ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                Update.Available(r)
            } catch (e: Exception) {
                Update.Failed(e.message ?: "The download failed", r)
            }
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "AgentDock-Android")
    }

    /** GitHub's list has the notes too, but answers only 60 times an hour per address, which a mobile network shares. Its web page has no such limit. */
    private fun latest(): Release? = try { fromList() } catch (e: IOException) { fromPage() }

    private fun fromPage(): Release? {
        val c = open("$PAGE/releases/latest").apply { instanceFollowRedirects = false }
        try {
            if (c.responseCode !in 300..399) throw IOException("GitHub answered ${c.responseCode}")
            return fromLink(c.getHeaderField("Location").orEmpty())
        } finally { c.disconnect() }
    }

    private fun fromList(): Release? {
        val c = open("https://api.github.com/repos/$REPO/releases/latest")
        try {
            if (c.responseCode == 404) return null // Nothing released yet.
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            return parse(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }

    private fun download(r: Release): File {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "AgentDock-v${r.version}.apk")
        val c = open(r.url)
        try {
            if (c.responseCode != 200) throw IOException("The download failed (${c.responseCode})")
            val size = if (r.size > 0) r.size else c.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            c.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (size > 0) _state.value = Update.Downloading(r, (done.toFloat() / size).coerceAtMost(1f))
                    }
                }
            }
            val got = digest.digest().joinToString("") { "%02x".format(it) }
            if (r.sha256 != null && got != r.sha256 || size > 0 && done != size) throw IOException("The download was damaged. Try again.")
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally { c.disconnect() }
        return out
    }

    companion object {
        const val REPO = "Abhi-DBZ/Agent-Dock"
        const val PAGE = "https://github.com/$REPO"

        /** Reads GitHub's answer; null when the release has no APK from this project. */
        fun parse(json: String): Release? {
            val j = JSONObject(json)
            val assets = j.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val url = a.optString("browser_download_url")
                if (!a.optString("name").endsWith(".apk") || !url.startsWith("$PAGE/releases/download/", ignoreCase = true)) continue
                return Release(j.optString("tag_name").removePrefix("v"), if (j.isNull("body")) "" else j.optString("body"), url, a.optLong("size"),
                    a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"))
            }
            return null
        }

        /** The release a link like .../releases/tag/v0.7 is about; the file's name is the one build.yml gives it. */
        fun fromLink(link: String): Release? {
            val version = Regex(Regex.escape("$PAGE/releases/tag/v") + "([0-9]+(?:\\.[0-9]+)*)", RegexOption.IGNORE_CASE).matchEntire(link)?.groupValues?.get(1) ?: return null
            return Release(version, "", "$PAGE/releases/download/v$version/AgentDock-v$version.apk", 0, null)
        }

        fun isNewer(remote: String, local: String): Boolean {
            fun parts(v: String) = v.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            val r = parts(remote)
            val l = parts(local)
            for (i in 0 until maxOf(r.size, l.size)) {
                val d = r.getOrElse(i) { 0 } - l.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}
