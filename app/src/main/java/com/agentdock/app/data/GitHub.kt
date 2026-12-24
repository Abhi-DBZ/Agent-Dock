package com.agentdock.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.agentdock.app.linux.Linux
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

/** What git says about a folder. [ahead] counts commits that aren't on GitHub yet; null when that isn't known. */
class RepoState(val branch: String, val ahead: Int?, val behind: Int?, val changes: List<String>, val repo: String?, val head: String)

/** [state] is "running", "success", or how it failed. */
class Build(val name: String, val state: String, val url: String, val current: Boolean)

/**
 * Commit, push and build results for a project. The access token is locked with a key in the phone's keystore and is only
 * ever given to git for github.com itself, never saved in the project or in Linux. All of this blocks: not for the main thread.
 */
class GitHub(ctx: Context, private val linux: Linux) {
    private val prefs = ctx.getSharedPreferences("github", Context.MODE_PRIVATE)
    private val _login = MutableStateFlow(prefs.getString("login", null))
    /** The connected account's name, or null. */
    val login: StateFlow<String?> = _login

    /** Checks the token with GitHub and keeps it. */
    fun connect(token: String) {
        val t = token.trim()
        if (!Regex("[A-Za-z0-9_]{20,}").matches(t)) throw IOException("That doesn't look like a GitHub token")
        val me = api("user", t)
        val c = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val locked = c.doFinal(t.toByteArray())
        prefs.edit().putString("token", Base64.encodeToString(c.iv + locked, Base64.NO_WRAP)).putString("login", me.getString("login")).putLong("id", me.getLong("id")).apply()
        _login.value = me.getString("login")
    }

    fun disconnect() { prefs.edit().clear().apply(); _login.value = null }

    private fun token(): String? = runCatching {
        val b = Base64.decode(prefs.getString("token", null) ?: return null, Base64.NO_WRAP)
        String(Cipher.getInstance(AES).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }.doFinal(b, 12, b.size - 12))
    }.getOrNull()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("github", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("github", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun api(path: String, token: String?): JSONObject {
        val c = (URL("https://api.github.com/$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000
            setRequestProperty("User-Agent", "AgentDock-Android")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            when (val code = c.responseCode) {
                200 -> return JSONObject(c.inputStream.bufferedReader().readText())
                401 -> throw IOException("GitHub didn't accept the token. It may have expired")
                403, 404 -> throw IOException("GitHub says there's no access to this")
                else -> throw IOException("GitHub answered $code")
            }
        } finally { c.disconnect() }
    }

    /** Folders with a git repository: the project itself, or folders right inside it. Paths as seen in Linux. */
    fun repos(project: String): List<String> {
        val dir = File(linux.projects, project)
        return (listOf(dir) + dir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }).filter { File(it, ".git").exists() }
            .map { if (it == dir) "/root/projects/$project" else "/root/projects/$project/${it.name}" }
    }

    private fun git(cwd: String, vararg args: String, secret: String? = null): String {
        // Settings of the project itself could start programs or send the token elsewhere, so these are fixed here.
        val safe = arrayOf("git", "-c", "core.fsmonitor=false", "-c", "core.quotePath=false")
        val p = if (secret == null) linux.process(cwd, *safe, *args)
        else linux.process(cwd, "/bin/bash", "-c", "read -r AGENTDOCK_TOKEN; export AGENTDOCK_TOKEN GIT_TERMINAL_PROMPT=0; exec \"$@\"", "agentdock", *safe,
            "-c", "core.hooksPath=/dev/null", "-c", "http.sslVerify=true", "-c", "http.proxy=", "-c", "credential.helper=",
            "-c", "credential.https://github.com.helper=!f() { test \"$1\" = get && echo username=x-access-token && echo \"password=\$AGENTDOCK_TOKEN\"; }; f", *args)
        val err = StringBuilder()
        val reader = thread { runCatching { p.errorStream.bufferedReader().forEachLine { synchronized(err) { err.append(it).append('\n') } } } }
        val stop = thread { runCatching { if (!p.waitFor(3, TimeUnit.MINUTES)) p.destroyForcibly() } }
        runCatching { p.outputStream.use { if (secret != null) it.write((secret + "\n").toByteArray()) } }
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        reader.join(1000); stop.interrupt()
        if (code != 0) throw IOException(explain(synchronized(err) { err.toString() }.ifBlank { out }))
        return out
    }

    fun look(cwd: String): RepoState {
        val (branch, ahead, behind, changes) = status(git(cwd, "status", "--porcelain", "-b"))
        val url = runCatching { git(cwd, "config", "--get", "remote.origin.url").trim() }.getOrDefault("")
        return RepoState(branch, ahead, behind, changes, repo(url), runCatching { git(cwd, "rev-parse", "HEAD").trim() }.getOrDefault(""))
    }

    fun commit(cwd: String, message: String) {
        val name = login.value ?: throw IOException("Connect GitHub first")
        git(cwd, "add", "-A")
        git(cwd, "-c", "user.name=$name", "-c", "user.email=${prefs.getLong("id", 0)}+$name@users.noreply.github.com", "commit", "-m", message)
    }

    fun push(cwd: String, s: RepoState) {
        val t = token() ?: throw IOException("Connect GitHub first")
        git(cwd, "push", address(s), "HEAD:refs/heads/${s.branch}", secret = t)
        fetch(cwd, s)
    }

    /** Learns what is on GitHub; changes no files of the project. */
    fun fetch(cwd: String, s: RepoState) {
        git(cwd, "fetch", address(s), "+refs/heads/${s.branch}:refs/remotes/origin/${s.branch}", secret = token() ?: return)
    }

    /** Takes over newer commits, only when that can't clash with work here. */
    fun pull(cwd: String, s: RepoState) { fetch(cwd, s); git(cwd, "merge", "--ff-only", "refs/remotes/origin/${s.branch}") }

    private fun address(s: RepoState) = "https://github.com/${s.repo ?: throw IOException("This project isn't linked to GitHub")}.git"

    fun build(s: RepoState): Build? {
        val runs = api("repos/${s.repo ?: return null}/actions/runs?per_page=1&branch=${java.net.URLEncoder.encode(s.branch, "UTF-8")}", token()).optJSONArray("workflow_runs")
        val r = runs?.optJSONObject(0) ?: return null
        return Build(r.optString("name"), if (r.optString("status") != "completed") "running" else r.optString("conclusion"), r.optString("html_url"), r.optString("head_sha") == s.head)
    }

    data class Status(val branch: String, val ahead: Int?, val behind: Int?, val changes: List<String>)

    companion object {
        private const val AES = "AES/GCM/NoPadding"

        /** "owner/name" of a github.com address, or null. */
        fun repo(url: String): String? =
            Regex("^(?:https://(?:[^/@]+@)?github\\.com/|git@github\\.com:|ssh://git@github\\.com/)([\\w.-]+/[\\w.-]+?)(?:\\.git)?/?$").find(url.trim())?.groupValues?.get(1)

        /** Reads "git status --porcelain -b". */
        fun status(text: String): Status {
            val lines = text.lines().filter { it.isNotEmpty() }
            val head = lines.firstOrNull { it.startsWith("## ") }.orEmpty().removePrefix("## ").removePrefix("No commits yet on ")
            fun count(word: String) = Regex("$word (\\d+)").find(head.substringAfter(" [", ""))?.groupValues?.get(1)?.toInt() ?: 0
            val known = "..." in head && "[gone]" !in head
            return Status(head.substringBefore("...").substringBefore(" ["), if (known) count("ahead") else null, if (known) count("behind") else null,
                lines.filter { !it.startsWith("## ") }.map { it.drop(3) })
        }

        /** Files that often hold passwords or keys. */
        fun secret(path: String) = path.trim('"').substringAfterLast('/').lowercase().let { n ->
            n.startsWith(".env") && !n.endsWith("example") || n.endsWith(".pem") || n.endsWith(".keystore") || n.endsWith(".jks") || n.startsWith("id_") && "." !in n || "credentials" in n
        }

        private fun explain(why: String) = when {
            "non-fast-forward" in why || "fetch first" in why -> "GitHub has newer changes. Tap Get newest first."
            "Not possible to fast-forward" in why || "would be overwritten" in why -> "The newest changes clash with your work here. Ask Claude to combine them."
            "nothing to commit" in why -> "Nothing has changed since the last commit."
            "Authentication failed" in why || "403" in why || "Permission" in why -> "GitHub refused. The token needs write access to this repository."
            "Could not resolve host" in why -> "GitHub can't be reached. Are you online?"
            else -> why.trim().lines().takeLast(3).joinToString("\n").take(400)
        }
    }
}
