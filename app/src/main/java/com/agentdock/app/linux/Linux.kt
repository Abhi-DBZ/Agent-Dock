package com.agentdock.app.linux

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.system.Os
import com.agentdock.app.chat.Chats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.TimeZone
import java.util.zip.GZIPInputStream

sealed interface Setup {
    /** Nothing downloaded yet. */
    data object None : Setup
    /** [progress] 0..1, or null when it can't be measured. */
    data class Working(val step: String, val progress: Float?) : Setup
    data class Failed(val message: String) : Setup
    /** Linux is there; the tools and Claude Code still have to be installed (assets/setup.sh). */
    data object NeedsClaude : Setup
    data object Ready : Setup
}

/** What the app's storage is made of, as shown in Settings. Each part can be removed on its own; [LINUX] takes the rest with it. */
enum class Part { CHATS, PROJECTS, LEFTOVERS, OLD_VERSIONS, SIGN_IN, LINUX }

/** What to start in the terminal: a program with its arguments, seen from inside Linux. */
class Launch(val path: String, val args: Array<String>, val env: Array<String>)

/**
 * The small Ubuntu system Claude Code runs in. It lives in the app's private storage and is started
 * through proot, which makes a folder look like a whole Linux system without root.
 */
class Linux(private val ctx: Context, private val scope: CoroutineScope, private val phoneFiles: () -> Boolean) {
    private val files = ctx.filesDir
    private val root = File(files, "linux")
    private val part = File(files, "linux.part")
    private val libs = File(files, "lib")
    private val tmp = File(files, "tmp")
    private val proc = File(files, "proc")
    /** Shared with Linux as /run/agentdock: open-link.sh drops links here. */
    private val bridge = File(files, "bridge")
    private val home = File(root, "root")
    /** One folder of saved chats for each project. */
    val savedChats = File(home, ".claude/projects")
    val projects = File(home, "projects")

    private val _setup = MutableStateFlow(current())
    val setup: StateFlow<Setup> = _setup

    fun refresh() { _setup.value = current() }

    private fun current(): Setup = when {
        !root.isDirectory -> Setup.None
        !File(home, ".agentdock-ready").exists() -> Setup.NeedsClaude
        else -> Setup.Ready
    }

    // ---- Installing -------------------------------------------------------------------------

    fun install() {
        if (_setup.value is Setup.Working) return
        _setup.value = Setup.Working("Getting ready", null)
        scope.launch(Dispatchers.IO) {
            _setup.value = try {
                doInstall()
                current()
            } catch (e: Exception) {
                Setup.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun doInstall() {
        if (files.usableSpace < NEEDED_BYTES) throw IOException("Not enough free storage. Free up about 2 GB and try again.")
        delete(part)
        val archive = File(files, "ubuntu.tar.gz")
        try {
            download(archive)
            unpack(archive)
        } finally {
            archive.delete()
        }
        configure(part)
        if (!part.renameTo(root)) throw IOException("Could not finish the Linux folder")
    }

    private fun download(to: File) {
        val arch = if (Build.SUPPORTED_ABIS.first() == "x86_64") "amd64" else "arm64"
        var name = "ubuntu-base-$UBUNTU-base-$arch.tar.gz"
        var sum = if (arch == "arm64") SUM_ARM64 else SUM_AMD64
        var con = open("$MIRROR/$name")
        if (con.responseCode == 404) { // This point release was replaced: take the newest one in the list.
            con.disconnect()
            val list = open("$MIRROR/SHA256SUMS").run { inputStream.use { it.readBytes().decodeToString() } }
            val newest = newestRelease(list, arch) ?: throw IOException("Ubuntu's download page has changed")
            sum = newest.first
            name = newest.second
            con = open("$MIRROR/$name")
        }
        if (con.responseCode != 200) throw IOException("Ubuntu download failed (${con.responseCode})")
        val total = con.contentLengthLong
        val digest = MessageDigest.getInstance("SHA-256")
        con.inputStream.use { input ->
            to.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    done += n
                    _setup.value = Setup.Working("Downloading Linux", if (total > 0) done.toFloat() / total else null)
                }
            }
        }
        val got = digest.digest().joinToString("") { "%02x".format(it) }
        if (got != sum) throw IOException("The download was damaged. Try again.")
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
    }

    private fun unpack(archive: File) {
        part.mkdirs()
        val total = archive.length().toFloat()
        val counted = Counting(archive.inputStream())
        GZIPInputStream(counted, 64 * 1024).buffered(64 * 1024).use { input ->
            Tar.read(input) { e, body ->
                val f = Tar.target(part, e.name)
                when (e.type) {
                    '5' -> { f.mkdirs(); Os.chmod(f.path, e.mode or 0b111_000_000) }
                    '0' -> {
                        f.parentFile?.mkdirs()
                        f.outputStream().use { body.copyTo(it) }
                        // The app itself must always be able to read and replace the file.
                        Os.chmod(f.path, e.mode or 0b110_000_000)
                    }
                    '2' -> { f.parentFile?.mkdirs(); Os.symlink(e.link, f.path) }
                    // Android doesn't let apps make hard links, so a copy stands in.
                    '1' -> { Tar.target(part, e.link).copyTo(f, overwrite = true); Os.chmod(f.path, e.mode or 0b110_000_000) }
                }
                _setup.value = Setup.Working("Unpacking Linux", (counted.count / total).coerceIn(0f, 1f))
            }
        }
    }

    private fun configure(dir: File) {
        fun write(path: String, text: String, exec: Boolean = false) {
            val f = File(dir, path)
            f.parentFile?.mkdirs()
            Files.deleteIfExists(f.toPath())
            f.writeText(text)
            Os.chmod(f.path, if (exec) 0b111_101_101 else 0b110_100_100)
        }
        write("etc/hosts", "127.0.0.1 localhost\n::1 localhost\n")
        write("etc/hostname", "phone\n")
        // apt normally switches to another user to download, which isn't possible here.
        write("etc/apt/apt.conf.d/99agentdock", "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n")
        write("usr/local/bin/xdg-open", asset("open-link.sh"), exec = true)
        // Privacy: nothing from these chats may show up in the claude.ai account. Managed settings
        // can't be undone by accident from inside Claude Code.
        write("etc/claude-code/managed-settings.json", MANAGED_SETTINGS)
        write("root/.claude/settings.json", USER_SETTINGS)
        File(dir, "root/projects").mkdirs()
        File(dir, "tmp").mkdirs()
    }

    private fun asset(name: String) = ctx.assets.open(name).use { it.readBytes().decodeToString() }

    /** Tests put a stand-in for Claude Code here; always null in the app. */
    internal var stand: (() -> Process)? = null

    // ---- Starting programs --------------------------------------------------------------------

    /** Files every program needs. Several may start at the same time while others run, so nothing is ever missing or half written. */
    @Synchronized
    private fun prepare(native: String): List<Pair<String, File>> {
        listOf(libs, tmp, proc, bridge, File(root, "run/agentdock")).forEach { it.mkdirs() }
        // proot asks for "libtalloc.so.2", a name an APK can't carry. The app's folder moves on every update, and the link with it.
        keepLink(File(libs, "libtalloc.so.2"), "$native/libtalloc.so")
        keepText(File(root, "etc/resolv.conf"), dns().joinToString("") { "nameserver $it\n" })
        return hiddenProcFiles()
    }

    /** Starts [command] inside Linux, in folder [cwd] (a Linux path). */
    fun launch(cwd: String, vararg command: String): Launch {
        val native = ctx.applicationInfo.nativeLibraryDir
        val hidden = prepare(native)
        val args = arrayListOf(
            "proot", "--kill-on-exit", "--link2symlink", "--sysvipc", "--kernel-release=6.17.0-agentdock", "-L", "-0",
            "-r", root.path, "-w", cwd,
            "-b", "/dev", "-b", "/dev/urandom:/dev/random", "-b", "/proc", "-b", "/proc/self/fd:/dev/fd", "-b", "/sys",
            "-b", "${File(root, "tmp").path}:/dev/shm",
            "-b", "${bridge.path}:/run/agentdock",
        )
        hidden.forEach { (path, stand) -> args += listOf("-b", "${stand.path}:$path") }
        if (phoneFiles()) args += listOf("-b", "${Environment.getExternalStorageDirectory().path}:/sdcard")
        args += listOf(
            "/usr/bin/env", "-i", "HOME=/root", "USER=root", "SHELL=/bin/bash", "LANG=C.UTF-8", "TERM=xterm-256color",
            "COLORTERM=truecolor", "TMPDIR=/tmp", "BROWSER=/usr/local/bin/xdg-open", "TZ=${TimeZone.getDefault().id}",
            "PATH=/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        )
        args += command
        val env = arrayOf(
            "PROOT_LOADER=$native/libproot-loader.so", "PROOT_TMP_DIR=${tmp.path}", "LD_LIBRARY_PATH=${libs.path}:$native",
            "HOME=${files.path}", "PATH=/system/bin", "ANDROID_ROOT=/system", "ANDROID_DATA=/data",
        )
        return Launch("$native/libproot.so", args.toTypedArray(), env)
    }

    /** Starts [command] without a terminal; its input and output are read by the chat. */
    fun process(cwd: String, vararg command: String): Process {
        stand?.let { return it() }
        val l = launch(cwd, *command)
        return ProcessBuilder(listOf(l.path) + l.args.drop(1)).directory(files).apply {
            environment().clear()
            l.env.forEach { environment()[it.substringBefore('=')] = it.substringAfter('=') }
        }.start()
    }

    /** The phone's own path of a file Claude names; a short name is looked up in [project]. Null when there is no such file. */
    fun file(path: String, project: String): File? {
        val full = path.removePrefix("file://").let { if (it.startsWith("/")) it else "/root/projects/$project/$it" }
        val p = java.nio.file.Paths.get(full).normalize().toString()
        val f = if (p.startsWith("/sdcard/")) { if (!phoneFiles()) return null; File(Environment.getExternalStorageDirectory(), p.removePrefix("/sdcard/")) } else File(root, p)
        return f.takeIf { it.isFile }
    }

    /** Keeps a picture from a chat (base64) as a file, so it doesn't stay in memory. The same picture is kept once. */
    fun keepPicture(base64: String): String? = runCatching {
        val name = MessageDigest.getInstance("SHA-1").digest(base64.toByteArray()).joinToString("") { "%02x".format(it) }
        val f = File(File(ctx.cacheDir, "pictures").apply { mkdirs() }, name)
        if (!f.isFile) f.writeBytes(java.util.Base64.getMimeDecoder().decode(base64))
        f.path
    }.getOrNull()

    /** Where Claude Code saves a project's chats: the folder's path with everything but letters and digits as "-". */
    fun chatFolder(project: String) = File(home, ".claude/projects/" + "/root/projects/$project".replace(Regex("[^A-Za-z0-9]"), "-"))

    /** The command that installs the tools and Claude Code. */
    fun setupCommand(): Array<String> {
        File(root, "usr/local/bin/agentdock-setup").writeText(asset("setup.sh"))
        return arrayOf("/bin/bash", "/usr/local/bin/agentdock-setup")
    }

    private fun dns(): List<String> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val own = runCatching { cm.getLinkProperties(cm.activeNetwork)?.dnsServers }.getOrNull().orEmpty()
            .filter { !it.isLinkLocalAddress && !it.isLoopbackAddress }.mapNotNull { it.hostAddress }
        return (own.take(2) + listOf("1.1.1.1", "8.8.8.8")).distinct().take(3) // Linux reads at most three.
    }

    /** Android hides some system files that Linux programs expect; harmless stand-ins take their place. */
    private fun hiddenProcFiles(): List<Pair<String, File>> = PROC_STANDINS.mapNotNull { (path, text) ->
        if (runCatching { File(path).inputStream().use { it.read() } }.getOrDefault(-1) >= 0) return@mapNotNull null
        path to File(proc, path.removePrefix("/proc/").replace('/', '_')).also { keepText(it, text) }
    }

    // ---- Links from Linux to the phone ----------------------------------------------------------

    private var observer: FileObserver? = null

    /** Calls [onLink] (on a background thread) each time a program inside Linux opens a web page. */
    fun watchLinks(onLink: (String) -> Unit) {
        bridge.mkdirs()
        bridge.listFiles()?.forEach { it.delete() }
        observer = object : FileObserver(bridge, MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null || !path.endsWith(".open")) return
                val f = File(bridge, path)
                val link = runCatching { f.readText().trim() }.getOrNull()
                f.delete()
                if (link != null && (link.startsWith("https://") || link.startsWith("http://"))) onLink(link)
            }
        }.also { it.startWatching() }
    }

    // ---- Housekeeping -----------------------------------------------------------------------------

    /** Every part with its size in bytes. Reads the whole system: not for the main thread. */
    fun storage(): Map<Part, Long> {
        val sizes = Part.entries.filter { it != Part.LINUX }.associateWith { p -> filesOf(p).sumOf(::size) }
        return sizes + (Part.LINUX to (size(root) - sizes.values.sum()).coerceAtLeast(0))
    }

    /** The files that make up a part. [Part.LINUX] is everything, so it has no list. */
    internal fun filesOf(part: Part): List<File> = when (part) {
        Part.CHATS -> projectFolders().filter { Chats.isQuick(it.name) }.flatMap { listOf(it, chatFolder(it.name)) }
        Part.PROJECTS -> projectFolders().filterNot { Chats.isQuick(it.name) }.flatMap { listOf(it, chatFolder(it.name)) }
        Part.LEFTOVERS -> (listOf("tmp", "root/.cache").flatMap { File(root, it).listFiles().orEmpty().toList() } +
            File(root, "var/cache/apt/archives").listFiles().orEmpty().filter { it.name.endsWith(".deb") }).filterNot(::isShared)
        Part.OLD_VERSIONS -> oldVersions()
        Part.SIGN_IN -> listOf(File(home, ".claude/.credentials.json"))
        Part.LINUX -> emptyList()
    }.filter { Files.exists(it.toPath(), LinkOption.NOFOLLOW_LINKS) }.distinct()

    private fun projectFolders() = projects.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }

    /** Claude Code keeps earlier versions after an update. When it isn't clear which one is in use, none counts as old. */
    private fun oldVersions(): List<File> {
        val used = runCatching { Files.readSymbolicLink(File(home, ".local/bin/claude").toPath()).fileName.toString() }.getOrNull()
        val all = File(home, ".local/share/claude/versions").listFiles().orEmpty().toList()
        return if (all.none { it.name == used }) emptyList() else all.filter { it.name != used }
    }

    /** proot stands in for hard links with a hidden ".l2s." file that links elsewhere, maybe in a project, still point to. */
    private fun isShared(f: File): Boolean {
        var found = false
        Files.walkFileTree(f.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                found = file.fileName.toString().startsWith(".l2s.")
                return if (found) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        return found
    }

    private fun size(f: File): Long {
        var sum = 0L
        if (Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) Files.walkFileTree(f.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes) = FileVisitResult.CONTINUE.also { sum += attrs.size() }
            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        return sum
    }

    /** Removes Linux, Claude Code, its sign-in, all chats and all projects. */
    fun removeAll() {
        _setup.value = Setup.Working("Removing", null)
        scope.launch(Dispatchers.IO) {
            delay(2500) // Sessions that were just closed need a moment to stop writing files.
            _setup.value = try {
                delete(root)
                delete(part)
                current()
            } catch (e: Exception) {
                Setup.Failed("Could not remove everything: ${e.message}")
            }
        }
    }

    /** Removes only the chosen [parts]. Everything that runs must have been closed. [onDone] hears whether all of it is gone. */
    fun remove(parts: Set<Part>, onDone: (Boolean) -> Unit) {
        if (Part.LINUX in parts) { removeAll(); return }
        _setup.value = Setup.Working("Removing", null)
        scope.launch(Dispatchers.IO) {
            delay(CLOSING_MS) // Claude may still be saving; a chat is stopped for good after 4 seconds.
            val ok = runCatching { parts.flatMap(::filesOf) }.getOrNull()?.map { runCatching { delete(it) }.isSuccess }?.all { it } ?: false
            _setup.value = current()
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** Removes a project's files and its chats. */
    fun deleteProject(name: String) {
        delete(File(projects, name))
        delete(chatFolder(name))
    }

    /**
     * Moves a project's folder to [to], a new path inside the projects folder. Links that hold the full old path are
     * written again: proot stands in for hard links with such links, so without this git and others would lose files.
     */
    fun moveFolder(from: String, to: String) {
        val new = File(projects, to)
        if (Files.exists(new.toPath(), LinkOption.NOFOLLOW_LINKS)) throw IOException("There is already a folder called ${new.name}")
        new.parentFile?.mkdirs()
        Files.move(File(projects, from).toPath(), new.toPath())
        val links = ArrayList<Pair<Path, String>>()
        Files.walkFileTree(new.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink) {
                    val old = Files.readSymbolicLink(file).toString()
                    val fixed = "$old/".replace("/root/projects/$from/", "/root/projects/$to/").dropLast(1)
                    if (fixed != old) links += file to fixed
                }
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        for ((link, target) in links) { Files.delete(link); Files.createSymbolicLink(link, java.nio.file.Paths.get(target)) }
    }

    /** Deletes a folder without ever following a link out of it. */
    fun delete(dir: File) {
        if (!Files.exists(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(d: Path, attrs: BasicFileAttributes): FileVisitResult {
                d.toFile().run { setReadable(true); setWritable(true); setExecutable(true) }
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(d: Path, exc: IOException?): FileVisitResult {
                Files.delete(d)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private class Counting(private val src: InputStream) : InputStream() {
        var count = 0L
        override fun read() = src.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int) = src.read(b, off, len).also { if (it > 0) count += it }
        override fun close() = src.close()
    }

    companion object {
        private const val MIRROR = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release"
        private const val UBUNTU = "24.04.5"
        private const val SUM_ARM64 = "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"
        private const val SUM_AMD64 = "e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86"
        private const val CLOSING_MS = 4500L
        private const val NEEDED_BYTES = 2_000_000_000L

        const val MANAGED_SETTINGS = "{\n  \"disableRemoteControl\": true,\n  \"enableArtifact\": false\n}\n"
        /** Chats are kept for ten years (Claude Code's own default deletes them after 30 days). */
        const val USER_SETTINGS = "{\n  \"cleanupPeriodDays\": 3650,\n  \"preferredNotifChannel\": \"terminal_bell\"\n}\n"

        private val PROC_STANDINS = listOf(
            "/proc/loadavg" to "0.12 0.07 0.02 2/165 765\n",
            "/proc/uptime" to "4124.08 9932.80\n",
            "/proc/version" to "Linux version 6.17.0-agentdock (builder@agentdock) #1 SMP PREEMPT\n",
            "/proc/stat" to buildString {
                append("cpu  1957 0 2877 93280 262 342 254 87 0 0\n")
                repeat(8) { append("cpu$it 244 0 359 11660 32 42 31 10 0 0\n") }
                append("intr 63361 124\nctxt 140223\nbtime 1700000000\nprocesses 772\nprocs_running 2\nprocs_blocked 0\n")
            },
            "/proc/sys/kernel/cap_last_cap" to "40\n",
            "/proc/sys/crypto/fips_enabled" to "0\n",
        )

        /** Makes [link] lead to [target]. Whoever looks at it meanwhile finds the old one or the new one. */
        @Synchronized
        internal fun keepLink(link: File, target: String) {
            if (runCatching { Files.readSymbolicLink(link.toPath()).toString() }.getOrNull() == target) return
            val new = File(link.parentFile, ".${link.name}.new").toPath()
            Files.deleteIfExists(new)
            Files.createSymbolicLink(new, java.nio.file.Paths.get(target))
            Files.move(new, link.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }

        /** The same for a file with [text] in it. */
        @Synchronized
        internal fun keepText(f: File, text: String) {
            if (!Files.isSymbolicLink(f.toPath()) && runCatching { f.readText() }.getOrNull() == text) return
            val new = File(f.parentFile, ".${f.name}.new")
            Files.deleteIfExists(new.toPath())
            new.writeText(text)
            Files.move(new.toPath(), f.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }

        /** Newest "ubuntu-base-24.04.N-base-<arch>.tar.gz" in a SHA256SUMS list, as (checksum, file name). */
        fun newestRelease(sums: String, arch: String): Pair<String, String>? =
            Regex("([0-9a-f]{64}) [ *](ubuntu-base-24\\.04(?:\\.(\\d+))?-base-$arch\\.tar\\.gz)").findAll(sums)
                .maxByOrNull { it.groupValues[3].toIntOrNull() ?: 0 }?.let { it.groupValues[1] to it.groupValues[2] }

        /** A folder name safe to use in Linux, or null if nothing usable is left. */
        fun projectName(raw: String): String? =
            raw.trim().replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.').take(60).ifEmpty { null }

        /** Folder name for a repository address: https://github.com/a/my-app.git -> my-app. */
        fun nameFromRepo(url: String): String? = projectName(url.trim().trimEnd('/').substringAfterLast('/').removeSuffix(".git"))
    }
}
