package com.agentdock.app

import com.agentdock.app.linux.Links
import com.agentdock.app.linux.Linux
import com.agentdock.app.linux.Tar
import com.agentdock.app.linux.TarEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream

class LinuxTest {
    private fun block(name: String, type: Char, body: ByteArray, link: String = "", mode: String = "0000755"): ByteArray {
        val h = ByteArray(512)
        fun put(s: String, off: Int) = s.toByteArray().copyInto(h, off)
        put(name, 0); put(mode, 100); put("%011o".format(body.size), 124); h[156] = type.code.toByte(); put(link, 157)
        put("ustar", 257)
        var sum = 0
        for (i in h.indices) sum += if (i in 148..155) 32 else (h[i].toInt() and 0xFF)
        put("%06o".format(sum), 148); h[155] = 32
        return h + body + ByteArray((512 - body.size % 512) % 512)
    }

    private fun read(bytes: ByteArray): List<Pair<TarEntry, String>> {
        val out = ArrayList<Pair<TarEntry, String>>()
        Tar.read(bytes.inputStream()) { e, body -> out += e to body.readBytes().decodeToString() }
        return out
    }

    @Test fun readsFilesFoldersAndLinks() {
        val tar = block("a/", '5', ByteArray(0)) + block("a/x", '0', "hello".toByteArray(), mode = "0000644") +
            block("a/y", '2', ByteArray(0), "x") + block("a/z", '1', ByteArray(0), "a/x") + ByteArray(1024)
        val got = read(tar)
        assertEquals(listOf('5', '0', '2', '1'), got.map { it.first.type })
        assertEquals("hello", got[1].second)
        assertEquals(0b110_100_100, got[1].first.mode)
        assertEquals("x", got[2].first.link)
    }

    @Test fun manyProgramsCanStartAtOnce() {
        val dir = java.nio.file.Files.createTempDirectory("start").toFile()
        val link = File(dir, "lib.so.2")
        val conf = File(dir, "resolv.conf")
        java.nio.file.Files.createSymbolicLink(conf.toPath(), java.nio.file.Paths.get("/nowhere")) // As in a fresh Ubuntu.
        val problems = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        Linux.keepLink(link, "/app0/lib.so"); Linux.keepText(conf, "server 0")
        (1..8).map { n -> kotlin.concurrent.thread { repeat(200) { i ->
            runCatching {
                Linux.keepLink(link, "/app${(n + i) % 3}/lib.so"); Linux.keepText(conf, "server ${(n + i) % 3}")
                check(java.nio.file.Files.readSymbolicLink(link.toPath()).toString().endsWith("/lib.so")); check(conf.readText().length == 8)
            }.onFailure { problems += it }
        } } }.forEach { it.join() }
        assertEquals(emptyList<Throwable>(), problems)
        assertEquals(setOf("lib.so.2", "resolv.conf"), dir.list()!!.toSet())
        dir.deleteRecursively()
    }

    @Test fun readsLongNamesAndSkipsUnreadBodies() {
        val long = "d/".repeat(80) + "file"
        val rec = "path=$long\n".let { r -> var n = r.length + 4; "$n $r".also { check(it.length == n) } }
        val tar = block("././@LongLink", 'L', (long + "\u0000").toByteArray()) + block("cut", '0', ByteArray(700)) +
            block("pax", 'x', rec.toByteArray()) + block("cut2", '0', "ok".toByteArray()) + ByteArray(1024)
        val names = ArrayList<String>()
        Tar.read(tar.inputStream()) { e, _ -> names += e.name }
        assertEquals(listOf(long, long), names)
    }

    @Test fun refusesDamagedArchivesAndPathsOutsideTheFolder() {
        val bad = block("a", '0', ByteArray(0)).also { it[0] = 'b'.code.toByte() }
        assertThrows(IOException::class.java) { read(bad) }
        assertThrows(IOException::class.java) { Tar.target(File("r"), "a/../../b") }
        assertEquals(File(File(File("r"), "etc"), "hosts"), Tar.target(File("r"), "./etc//hosts"))
    }

    /** Checked against the real download when it is on this PC: -Dubuntu.tar=<path>, counts from Python's tarfile. */
    @Test fun readsTheRealUbuntuImage() {
        val f = File(System.getenv("UBUNTU_TAR") ?: "")
        assumeTrue(f.isFile)
        val kinds = HashMap<Char, Int>()
        var bytes = 0L
        GZIPInputStream(f.inputStream()).buffered().use { input ->
            Tar.read(input) { e, body ->
                kinds.merge(e.type, 1, Int::plus)
                Tar.target(File("r"), e.name)
                if (e.type == '0') bytes += ByteArrayOutputStream().also { body.copyTo(it) }.size()
            }
        }
        assertEquals(mapOf('0' to 2562, '5' to 655, '2' to 194, '1' to 2), kinds.toMap())
        assertEquals(100L, bytes / 1_000_000)
    }

    @Test fun findsPlainLinksNewestFirst() {
        assertEquals(listOf("https://b.com/2", "http://a.com/1"), Links.find("see http://a.com/1.\nand (https://b.com/2) ok", 60))
    }

    @Test fun joinsASignInLinkBrokenOverLines() {
        val link = "https://claude.ai/oauth/authorize?code=true&client_id=" + "abc123".repeat(20) + "&state=xyz"
        val broken = link.chunked(40).joinToString("\n")
        assertEquals(listOf(link), Links.find("Open this:\n$broken\n\nPaste code here", 40))
        val indented = link.chunked(38).joinToString("\n") { " $it" }
        assertEquals(listOf(link), Links.find("$indented\n\n Paste code here", 40))
    }

    @Test fun doesNotSwallowTheNextLineAfterAShortLink() {
        assertEquals(listOf("https://a.com/x"), Links.find("https://a.com/x\nnext words", 40))
    }

    @Test fun picksTheNewestUbuntu() {
        val a = "a".repeat(64); val b = "b".repeat(64)
        val list = "$a *ubuntu-base-24.04.5-base-arm64.tar.gz\n$b *ubuntu-base-24.04.12-base-arm64.tar.gz\n$a *ubuntu-base-24.04.13-base-amd64.tar.gz\n"
        assertEquals(b to "ubuntu-base-24.04.12-base-arm64.tar.gz", Linux.newestRelease(list, "arm64"))
        assertNull(Linux.newestRelease("nothing", "arm64"))
    }

    @Test fun makesSafeFolderNames() {
        assertEquals("My-app", Linux.projectName(" My app! "))
        assertEquals("etc", Linux.projectName("../../etc"))
        assertNull(Linux.projectName(" ../ "))
        assertEquals("my-app", Linux.nameFromRepo("https://github.com/a/my-app.git/"))
    }
}
