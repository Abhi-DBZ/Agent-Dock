package com.agentdock.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.agentdock.app.chat.Chats
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** The magnifying glass over held text needs a real screen to draw on. */
@Implements(android.widget.Magnifier::class)
class NoMagnifier {
    @Implementation fun show(x: Float, y: Float) = Unit
    @Implementation fun show(x: Float, y: Float, atX: Float, atY: Float) = Unit
    @Implementation fun update() = Unit
    @Implementation fun dismiss() = Unit
}

/** Runs the real screens on the PC, with a stand-in for Claude Code that plays back [script]: a recorded exchange, unless a test sets another. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-420dpi")
abstract class PhoneTest {
    /** Answers like Claude Code did, waiting where it waited: for the message and for the permission. */
    protected class Fake(private val lines: List<String>) : Process() {
        private val toApp = PipedOutputStream()
        private val fromApp = PipedInputStream(1 shl 16)
        private val input = PipedInputStream(toApp, 1 shl 16)
        private val output = PipedOutputStream(fromApp)
        private val got = LinkedBlockingQueue<JSONObject>()
        /** Everything the app wrote to it. */
        val heard = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        private val done = CountDownLatch(1)
        init {
            thread(isDaemon = true) {
                runCatching {
                    fromApp.bufferedReader().forEachLine {
                        val m = JSONObject(it)
                        heard += m
                        if (m.optJSONObject("request")?.optString("subtype") == "get_usage") write(usage(m.getString("request_id")))
                        else if (m.optJSONObject("request")?.optString("subtype") == "cancel_async_message") write("""{"type":"control_response","response":{"subtype":"success","request_id":"${m.getString("request_id")}","response":{"cancelled":true}}}""")
                        else got.put(m)
                    }
                }
                done.countDown()
            }
            thread(isDaemon = true) {
                runCatching {
                    fun waitFor(type: String) { while (got.take().getString("type") != type) Unit }
                    waitFor("control_request")
                    for ((i, l) in lines.withIndex()) {
                        if (i == 1) waitFor("user")
                        write(l)
                        if (JSONObject(l).getString("type") == "control_request") waitFor("control_response")
                    }
                }
            }
        }
        private fun write(line: String) = synchronized(toApp) { toApp.write((line + "\n").toByteArray()); toApp.flush() }
        private fun usage(id: String) = """{"type":"control_response","response":{"subtype":"success","request_id":"$id","response":{"rate_limits":{"limits":[
            {"kind":"session","group":"session","percent":9,"resets_at":"2026-12-24T18:10:00+00:00","scope":null},
            {"kind":"weekly_all","group":"weekly","percent":92.4,"resets_at":"2026-12-30T00:00:00+00:00","scope":null},
            {"kind":"weekly_scoped","group":"weekly","percent":0,"resets_at":null,"scope":{"model":{"id":null,"display_name":"Fable"}}}]}}}}""".replace("\n", "")
        override fun getOutputStream(): OutputStream = output
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = "".byteInputStream()
        override fun waitFor(): Int { done.await(); return 0 }
        override fun exitValue(): Int = if (done.count == 0L) 0 else throw IllegalThreadStateException()
        override fun destroy() = done.countDown()
        /** Lets go of the app's threads that wait for it. All tests share them, and there are only 64. */
        fun end() { destroy(); runCatching { toApp.close() } }
    }
    protected var script = javaClass.getResource("/exchange.jsonl")!!.readText().trim().lines()
    protected val fakes = java.util.concurrent.ConcurrentLinkedQueue<Fake>()

    protected val app get() = RuntimeEnvironment.getApplication() as AgentApp
    protected val rule = createAndroidComposeRule<MainActivity>()

    private val phone = object : ExternalResource() {
        override fun before() {
            val home = File(app.filesDir, "linux/root")
            File(home, "projects/my-website").mkdirs()
            File(home, "projects/budget-app").mkdirs()
            File(home, ".agentdock-ready").writeText("")
            File(home, "projects/chat-00000001").mkdirs() // Opened once, never written in.
            File(home, "projects/chat-00000002").mkdirs() // The same, but with a file in it.
            File(home, "projects/chat-00000002/keep.txt").writeText("x")
            val chats = app.linux.chatFolder("my-website").apply { mkdirs() }
            File(chats, "old.jsonl").writeText(javaClass.getResource("/saved.jsonl")!!.readText())
            app.linux.refresh()
            app.settings.setDynamicColor(false)
            app.linux.stand = { Fake(script).also(fakes::add) }
        }
        override fun after() { app.chats.scope.cancel(); fakes.forEach { it.end() } }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(phone).around(rule)

    protected fun shows(text: String) {
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    /** The one on the screen: the closed side menu has the same chats ready. */
    protected fun seen(text: String): SemanticsNodeInteraction {
        val all = rule.onAllNodesWithText(text)
        fun here() = all.fetchSemanticsNodes().indices.filter { all[it].isDisplayed() }
        rule.waitUntil(10_000) { here().size == 1 }
        return all[here().single()]
    }

    /** With [menu] only the open menu, which has a window of its own. */
    protected fun picture(name: String, menu: Boolean = false) {
        val dir = File(System.getenv("SHOTS") ?: return).apply { mkdirs() }
        val window = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
        val bmp = if (menu) rule.onNode(androidx.compose.ui.test.isPopup()).captureToImage().asAndroidBitmap()
        else if (window == null) rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        else Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also { b -> rule.runOnUiThread { window.draw(android.graphics.Canvas(b)) } }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun menu(item: String) {
        shows("What should we work on?")
        rule.onNodeWithContentDescription("Menu").performClick()
        shows(item)
        rule.onNodeWithText(item).performClick()
        rule.waitForIdle()
    }

    protected fun quickFolders() = app.linux.projects.list().orEmpty().filter(Chats::isQuick)

    protected fun gone(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty() }
}
