package com.agentdock.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Runs the real screens on the PC, with a stand-in for Claude Code that plays back a recorded exchange. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-420dpi")
class ScreensTest {
    /** Answers like Claude Code did, waiting where it waited: for the message and for the permission. */
    private class Fake(private val lines: List<String>) : Process() {
        private val toApp = PipedOutputStream()
        private val fromApp = PipedInputStream(1 shl 16)
        private val input = PipedInputStream(toApp, 1 shl 16)
        private val output = PipedOutputStream(fromApp)
        private val got = LinkedBlockingQueue<JSONObject>()
        private val done = CountDownLatch(1)
        init {
            thread(isDaemon = true) { runCatching { fromApp.bufferedReader().forEachLine { got.put(JSONObject(it)) } }; done.countDown() }
            thread(isDaemon = true) {
                runCatching {
                    fun waitFor(type: String) { while (got.take().getString("type") != type) Unit }
                    val w = toApp.bufferedWriter()
                    waitFor("control_request")
                    for ((i, l) in lines.withIndex()) {
                        if (i == 1) waitFor("user")
                        w.write(l + "\n"); w.flush()
                        if (JSONObject(l).getString("type") == "control_request") waitFor("control_response")
                    }
                }
            }
        }
        override fun getOutputStream(): OutputStream = output
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = "".byteInputStream()
        override fun waitFor(): Int { done.await(); return 0 }
        override fun exitValue(): Int = if (done.count == 0L) 0 else throw IllegalThreadStateException()
        override fun destroy() = done.countDown()
    }

    private val app get() = RuntimeEnvironment.getApplication() as AgentApp
    private val rule = createAndroidComposeRule<MainActivity>()

    private val phone = object : ExternalResource() {
        override fun before() {
            val home = File(app.filesDir, "linux/root")
            File(home, "projects/my-website").mkdirs()
            File(home, "projects/budget-app").mkdirs()
            File(home, ".agentdock-ready").writeText("")
            val chats = app.linux.chatFolder("my-website").apply { mkdirs() }
            File(chats, "old.jsonl").writeText(javaClass.getResource("/saved.jsonl")!!.readText())
            app.linux.refresh()
            app.settings.setDynamicColor(false)
            val lines = javaClass.getResource("/exchange.jsonl")!!.readText().trim().lines()
            app.linux.stand = { Fake(lines) }
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(phone).around(rule)

    private fun shows(text: String) {
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun picture(name: String) {
        val dir = File(System.getenv("SHOTS") ?: return).apply { mkdirs() }
        val bmp = rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun chatsAsksAndFinishes() {
        shows("my-website"); picture("1-projects")
        rule.onNodeWithText("my-website").performClick()
        shows("Recent chats"); shows("Portfolio page"); picture("2-new-chat")
        rule.onNodeWithText("Help me plan something new").performClick()
        shows("Save hello.txt?"); picture("3-permission")
        rule.onNodeWithText("Allow").performClick()
        shows("Done"); shows("Wrote hello.txt"); shows("Ready"); picture("4-finished")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("budget-app")
    }

    @Test fun reopensAPastChat() {
        rule.onNodeWithText("my-website").performClick()
        shows("Portfolio page")
        rule.onNodeWithText("Portfolio page").performClick()
        shows("Your page is ready"); picture("5-past-chat")
        rule.onNodeWithText("Changed style.css", substring = true).performClick()
        rule.waitForIdle(); picture("6-details")
    }

    @Test fun opensSettings() {
        rule.onNodeWithContentDescription("Settings").performClick()
        shows("App updates"); picture("7-settings")
    }
}
