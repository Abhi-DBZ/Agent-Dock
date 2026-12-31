package com.agentdock.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import com.agentdock.app.chat.Chats
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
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
            thread(isDaemon = true) {
                runCatching {
                    fromApp.bufferedReader().forEachLine {
                        val m = JSONObject(it)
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
    private val fakes = java.util.concurrent.ConcurrentLinkedQueue<Fake>()

    private val app get() = RuntimeEnvironment.getApplication() as AgentApp
    private val rule = createAndroidComposeRule<MainActivity>()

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
            val lines = javaClass.getResource("/exchange.jsonl")!!.readText().trim().lines()
            app.linux.stand = { Fake(lines).also(fakes::add) }
        }
        override fun after() { app.chats.scope.cancel(); fakes.forEach { it.end() } }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(phone).around(rule)

    private fun shows(text: String) {
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    /** The one on the screen: the closed side menu has the same chats ready. */
    private fun seen(text: String): SemanticsNodeInteraction {
        val all = rule.onAllNodesWithText(text)
        fun here() = all.fetchSemanticsNodes().indices.filter { all[it].isDisplayed() }
        rule.waitUntil(10_000) { here().size == 1 }
        return all[here().single()]
    }

    /** With [menu] only the open menu, which has a window of its own. */
    private fun picture(name: String, menu: Boolean = false) {
        val dir = File(System.getenv("SHOTS") ?: return).apply { mkdirs() }
        val window = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
        val bmp = if (menu) rule.onNode(androidx.compose.ui.test.isPopup()).captureToImage().asAndroidBitmap()
        else if (window == null) rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        else Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also { b -> rule.runOnUiThread { window.draw(android.graphics.Canvas(b)) } }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun menu(item: String) {
        shows("What should we work on?")
        rule.onNodeWithContentDescription("Menu").performClick()
        shows(item)
        rule.onNodeWithText(item).performClick()
        rule.waitForIdle()
    }

    private fun quickFolders() = app.linux.projects.list().orEmpty().filter(Chats::isQuick)

    @Test fun startsAChatByJustTyping() {
        shows("What should we work on?"); shows("Portfolio page"); picture("1-home")
        rule.waitUntil(5_000) { "chat-00000001" !in quickFolders() }
        assertTrue("a folder with files must stay", "chat-00000002" in quickFolders())
        rule.onNode(hasSetTextAction()).performTextInput("Save a hello file")
        rule.onNodeWithContentDescription("Send").performClick()
        shows("Save hello.txt?"); picture("2-permission")
        rule.onNodeWithText("Allow").performClick()
        shows("Done"); shows("Ready"); picture("3-finished")
        rule.onNodeWithContentDescription("More").performClick(); shows("Clean up"); picture("50-menu", menu = true)
        rule.onNodeWithText("Find in chat").performClick(); rule.onNodeWithContentDescription("Close search").performClick()
        val first = app.chat!!
        assertTrue(Chats.isQuick(first.project))
        rule.onNodeWithContentDescription("New chat").performClick()
        shows("What should we work on?")
        assertTrue(app.chat !== first)
        assertTrue("both chats keep their own folder", quickFolders().containsAll(listOf(first.project, app.chat!!.project)))
    }

    @Test fun givesFilesInAnswersACard() {
        shows("What should we work on?")
        val dir = File(app.linux.projects, "my-website")
        File(dir, "Yearly Report - Some Long Name.pdf").writeBytes(ByteArray(114_000)); File(dir, "notes.txt").writeText("Buy milk"); File(dir, "main.kt").writeText("fun main() = Unit")
        fun line(type: String, t: String) = JSONObject().put("type", type).put("message", JSONObject().put("role", type).put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", t)))).toString()
        File(app.linux.chatFolder("my-website"), "files.jsonl").writeText(line("user", "Make the PDF") + "\n" +
            line("assistant", "The PDF is ready:\n\n- `/root/projects/my-website/Yearly Report - Some Long Name.pdf`\n\nI also wrote `notes.txt` and changed `main.kt`, but not `gone.pdf`.") + "\n")
        rule.runOnUiThread { app.show(app.chats.past("my-website", "files")) }
        shows("The PDF is ready"); shows("tap to open"); picture("52-files")
        assertEquals("the PDF and the notes, but no code and nothing that isn't there", 2, rule.onAllNodesWithText("tap to open", substring = true).fetchSemanticsNodes().size)
        assertTrue("the card stands in for the path", rule.onAllNodesWithText("/root/projects", substring = true).fetchSemanticsNodes().isEmpty())
        rule.onAllNodesWithContentDescription("Save to Downloads").onFirst().performClick()
        shows("Saved in Downloads"); rule.waitForIdle(); picture("53-saved")
        rule.onNode(hasText("notes.txt") and hasText("tap to open", substring = true)).performClick()
        shows("Buy milk"); picture("54-text"); rule.onNodeWithText("Close").performClick(); gone("Buy milk")
    }

    @Test fun opensPdfsAndMovingPictures() {
        shows("What should we work on?")
        val dir = File(app.linux.projects, "my-website")
        File(dir, "report.pdf").writeText("x"); File(dir, "clip.mp4").writeText("x")
        // Two frames of one pixel.
        File(dir, "wave.gif").writeBytes(java.util.Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAAAQABAAACAkQBACH5BAAKAAAALAAAAAABAAEAAAICTAEAOw=="))
        fun line(type: String, t: String) = JSONObject().put("type", type).put("message", JSONObject().put("role", type).put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", t)))).toString()
        File(app.linux.chatFolder("my-website"), "media.jsonl").writeText(line("user", "Show me") + "\n" + line("assistant", "Here:\n\n![Wave](wave.gif)\n\n![Clip](clip.mp4)\n\n`report.pdf`") + "\n")
        val real = com.agentdock.app.ui.readPdf
        var closed = false
        com.agentdock.app.ui.readPdf = { object : com.agentdock.app.ui.Pages {
            override val count = 3
            override fun draw(n: Int, long: Int) = Bitmap.createBitmap(200, 280, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
            override fun close() { closed = true }
        } }
        try {
            rule.runOnUiThread { app.show(app.chats.past("my-website", "media")) }
            shows("report.pdf")
            rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Wave").fetchSemanticsNodes().size == 1 && rule.onAllNodesWithContentDescription("Full screen").fetchSemanticsNodes().size == 1 }
            picture("60-media")
            rule.onNodeWithText("report.pdf").performClick()
            shows("1 of 3"); rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Page 1 of 3").fetchSemanticsNodes().isNotEmpty() }; picture("61-pdf")
            rule.onNodeWithContentDescription("Page 1 of 3").performTouchInput { swipeLeft() }
            shows("2 of 3")
            rule.onNodeWithContentDescription("Close").performClick(); gone("2 of 3")
            rule.waitUntil(5_000) { closed }
        } finally { com.agentdock.app.ui.readPdf = real }
    }

    @Test fun showsEachPictureOnce() {
        val png = java.io.ByteArrayOutputStream().also { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        shows("What should we work on?")
        for (n in listOf("a.png", "b.png")) File(app.linux.projects, "my-website/$n").writeBytes(png)
        fun line(type: String, vararg blocks: JSONObject) = JSONObject().put("type", type).put("message", JSONObject().put("role", type).put("content", org.json.JSONArray(blocks.toList()))).toString()
        fun text(t: String) = JSONObject().put("type", "text").put("text", t)
        fun look(n: String) = listOf(
            line("assistant", JSONObject().put("type", "tool_use").put("id", n).put("name", "Read").put("input", JSONObject().put("file_path", n))),
            line("user", JSONObject().put("type", "tool_result").put("tool_use_id", n).put("content", org.json.JSONArray().put(JSONObject().put("type", "image")
                .put("source", JSONObject().put("type", "base64").put("media_type", "image/png").put("data", java.util.Base64.getEncoder().encodeToString(png)))))))
        File(app.linux.chatFolder("my-website"), "pics.jsonl").writeText((listOf(line("user", text("Draw something"))) + look("a.png") + look("b.png") +
            line("assistant", text("Here it is:\n\n![Drawing](a.png)"))).joinToString("\n", postfix = "\n"))
        rule.runOnUiThread { app.show(app.chats.past("my-website", "pics")) }
        fun count(about: String) = rule.onAllNodesWithContentDescription(about).fetchSemanticsNodes().size
        rule.waitUntil(10_000) { count("Drawing") == 1 }
        assertEquals("only the one in the answer", 0, count("Picture Claude looked at")); picture("50-once")
        rule.onNodeWithText("2 files read").performClick()
        shows("Read a.png"); assertEquals(0, count("Picture Claude looked at"))
        rule.onNodeWithText("Read a.png").performClick()
        rule.waitUntil(10_000) { count("Picture Claude looked at") == 1 }
        rule.onNodeWithText("Read b.png").performClick()
        rule.waitUntil(10_000) { count("Picture Claude looked at") == 2 }; picture("51-step")
    }

    @Test fun menuListsDeletesAndKeepsTheDraft() {
        val id = "0a1b2c3d-0000-4000-8000-000000000000"
        val name = "chat-0a1b2c3d"
        File(app.linux.projects, name).mkdirs()
        File(app.linux.projects, "$name/page.html").writeText("x")
        val saved = File(app.linux.chatFolder(name).apply { mkdirs() }, "$id.jsonl")
        saved.writeText(javaClass.getResource("/saved.jsonl")!!.readText().replace("Portfolio page", "Birthday card"))
        shows("What should we work on?")
        rule.onNode(hasSetTextAction()).performTextInput("Half a thought")
        rule.onNodeWithContentDescription("Menu").performClick()
        shows("Birthday card"); shows("my-website, "); picture("4-menu")
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertFalse("Back only closes the menu", rule.activity.isFinishing)
        menu("Settings"); shows("About and updates"); picture("9-settings")
        rule.onNodeWithText("About and updates").performClick(); shows("App updates")
        rule.onNodeWithContentDescription("Back").performClick(); shows("Battery and screen")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Half a thought")
        val draft = app.chat
        menu("New chat")
        assertTrue("an unused chat is used again", app.chat === draft)
        rule.onNodeWithContentDescription("Menu").performClick()
        shows("Birthday card")
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Chat actions").fetchSemanticsNodes().size == 2 }
        rule.onAllNodesWithContentDescription("Chat actions").onFirst().performClick()
        rule.onNodeWithText("Delete chat").performClick()
        shows("Files Claude made in it are deleted too.")
        shows("Save 1 file to Downloads"); picture("59-delete"); rule.onNodeWithText("Save 1 file to Downloads").performClick(); shows("Saved in Downloads")
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(5_000) { !saved.exists() && name !in quickFolders() }
        assertTrue("other chats stay", File(app.linux.chatFolder("my-website"), "old.jsonl").isFile)
    }

    @Test fun projectsNeedNoNameOrLink() {
        menu("Projects")
        shows("budget-app"); picture("5-projects")
        assertTrue(rule.onAllNodesWithText("chat-0", substring = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescription("New project").performClick()
        shows("You can leave this empty"); picture("6-new-project")
        rule.onNodeWithText("Create").performClick()
        shows("Claude can read, write and run files in ")
        assertEquals("project-1", app.chat!!.project)
        rule.onNodeWithContentDescription("Back").performClick()
        shows("budget-app")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("What should we work on?")
    }

    @Test fun namesANewProject() {
        menu("Projects"); shows("budget-app")
        rule.onNodeWithContentDescription("New project").performClick()
        shows("You can leave this empty")
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextInput("budget-app")
        shows("You already have a project called budget-app")
        rule.onNodeWithText("Copy one from GitHub instead").performClick()
        shows("Copy from GitHub"); picture("6b-github")
        rule.onNodeWithText("Start an empty one instead").performClick()
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Holiday plans")
        shows("Will be saved as Holiday-plans")
        rule.onNodeWithText("Create").performClick()
        shows("Claude can read, write and run files in ")
        assertEquals("Holiday-plans", app.chat!!.project)
        rule.onNodeWithContentDescription("Back").performClick()
        shows("budget-app"); rule.onNodeWithContentDescription("Back").performClick()
        shows("What should we work on?")
    }

    @Test fun pastesAnImageAndPicksAMode() {
        shows("What should we work on?")
        rule.onNodeWithContentDescription("Add").performClick()
        shows("No copied image"); shows("Camera")
        rule.onNodeWithText("Message Claude").performClick() // Closes the menu.
        rule.waitForIdle()
        val png = File(app.cacheDir, "copied.png")
        png.outputStream().use { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        app.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData(ClipDescription("image", arrayOf("image/png")), ClipData.Item(Uri.fromFile(png))))
        rule.waitForIdle()
        rule.onNodeWithText("Ask first").performClick()
        shows("How should Claude work?"); shows("a safety check reviews"); shows("Claude never asks"); picture("10-modes")
        rule.onNodeWithText("Auto").performClick()
        rule.waitUntil(5_000) { app.chat!!.state.value.mode == "auto" }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Add").performClick()
        shows("Paste image")
        rule.onNodeWithText("Paste image").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Picture to send").fetchSemanticsNodes().size == 1 }
        picture("11-pasted")
        rule.onNodeWithContentDescription("Remove picture").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Picture to send").fetchSemanticsNodes().isEmpty() }

        // As many as you like: the first 20 as pictures, the others as files.
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData(ClipDescription("image", arrayOf("image/png")), ClipData.Item(Uri.fromFile(png))).apply {
            repeat(22) { n ->
                val f = File(app.cacheDir, "copied$n.png")
                f.outputStream().use { o -> Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() + n * 0x0A0B05); android.graphics.Canvas(this).drawCircle(60f, 60f, 30f, android.graphics.Paint().apply { color = -1 }) }.compress(Bitmap.CompressFormat.PNG, 100, o) }
                addItem(ClipData.Item(Uri.fromFile(f)))
            }
        })
        rule.onNodeWithContentDescription("Add").performClick()
        shows("Paste image"); rule.onNodeWithText("Paste image").performClick()
        rule.waitUntil(20_000) { app.chat!!.draftFiles.size == 3 }
        rule.waitForIdle(); picture("11-many")
        assertEquals(20, app.chat!!.draftPhotos.size)
        assertEquals(listOf("attachments/photo.jpg", "attachments/photo-1.jpg", "attachments/photo-2.jpg"), app.chat!!.draftFiles)
        for (f in app.chat!!.draftFiles) assertTrue(f, File(File(app.linux.projects, app.chat!!.project), f).length() > 0)
        rule.onNodeWithContentDescription("Send").performClick()
        shows("Attached files:"); picture("11-sent")
        assertEquals(20, app.chat!!.state.value.items.filterIsInstance<com.agentdock.app.chat.UserItem>().first().photos)

        // Swiping goes through all pictures of the chat, except while one is zoomed in.
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Your picture").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("Your picture").onFirst().performClick()
        fun open(n: Int) = rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Picture $n of 20").fetchSemanticsNodes().size == 1 && rule.onAllNodesWithText("$n of 20").fetchSemanticsNodes().size == 1 }
        fun zoomed() = rule.onAllNodes(hasStateDescription("Zoomed in")).fetchSemanticsNodes().isNotEmpty()
        fun viewer() = rule.onNode(hasStateDescription("Zoomed in") or hasStateDescription("Whole picture"))
        open(1); assertFalse(zoomed())
        viewer().performTouchInput { swipeLeft() }
        open(2); picture("47-swiped")
        viewer().performTouchInput { doubleClick(percentOffset(0.2f, 0.45f)) }
        rule.waitUntil(5_000) { zoomed() }; rule.waitForIdle(); picture("48-zoomed")
        viewer().performTouchInput { swipeLeft() }
        rule.waitForIdle(); open(2); assertTrue(zoomed())
        viewer().performTouchInput { doubleClick() }
        rule.waitUntil(5_000) { !zoomed() }; rule.waitForIdle()
        viewer().performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(200f, 0f), center + Offset(40f, 0f), center + Offset(200f, 0f)) }
        rule.waitUntil(5_000) { zoomed() }
        viewer().performTouchInput { doubleClick() }
        rule.waitUntil(5_000) { !zoomed() }; rule.waitForIdle()
        viewer().performTouchInput { swipeRight() }
        open(1)
        rule.onNodeWithContentDescription("Close").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("1 of 20").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun looksRightInTheNewColours() {
        val claude = com.agentdock.app.ui.APP_COLOURS.first { it.first == "Claude" }.second
        val mono = com.agentdock.app.ui.APP_COLOURS.first { it.first == "Monochrome" }.second
        shows("Portfolio page")
        seen("Portfolio page").performClick()
        shows("Your page is ready")
        for ((name, colour, mode) in listOf(Triple("claude-light", claude, 1), Triple("claude-dark", claude, 2), Triple("mono-light", mono, 1), Triple("mono-dark", mono, 2))) {
            rule.runOnUiThread { app.settings.setSeedColor(colour); app.settings.setThemeMode(mode) }
            rule.waitForIdle(); picture("12-$name")
            val bars = androidx.core.view.WindowCompat.getInsetsController(rule.activity.window, rule.activity.window.decorView)
            assertEquals("dark signs on a light app, light ones on a dark app", mode == 1, bars.isAppearanceLightStatusBars)
        }
        rule.runOnUiThread { app.settings.setSeedColor(claude); app.settings.setPureBlack(true) }
        rule.waitForIdle(); picture("12-claude-black")
        rule.runOnUiThread { app.inSettings = true }
        shows("Storage and backup"); picture("12-settings-black")
        rule.onNodeWithText("Look").performClick(); shows("Pitch black"); picture("12-settings-look")
        shows("Colour"); rule.onNodeWithText("Colour").performScrollTo().performClick()
        rule.waitForIdle(); rule.onNodeWithContentDescription("Monochrome").assertExists(); picture("13-colours")
    }

    @Test fun reopensAPastChat() {
        shows("Portfolio page")
        seen("Portfolio page").performClick()
        shows("Your page is ready"); picture("7-past-chat")
        gone("Changed style.css")
        rule.onNodeWithText("1 command, 2 files changed").performClick()
        shows("Start a small web server"); picture("8-steps")
        rule.onNodeWithText("Changed style.css", substring = true).performClick()
        rule.waitForIdle(); picture("8-details")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("What should we work on?")
    }

    private fun openStorage() {
        rule.runOnUiThread { app.inSettings = true }
        shows("Storage and backup"); rule.onNodeWithText("Storage and backup").performClick(); shows("Restore a backup"); picture("12-settings-storage")
        rule.onNodeWithText("Storage").performScrollTo().performClick()
        shows("Old Claude Code versions")
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Counting").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun removesOnlyWhatWasChosen() {
        val linux = File(app.filesDir, "linux")
        fun file(path: String) = File(linux, path).apply { parentFile!!.mkdirs(); writeText("x".repeat(2000)) }
        val junk = file("tmp/old/download.bin")
        val shared = file("root/.cache/uv/.l2s.wheel0001") // Links in a project may point here.
        val old = file("root/.local/share/claude/versions/1.0.0")
        val used = file("root/.local/share/claude/versions/2.0.0")
        val signIn = file("root/.claude/.credentials.json")
        val link = File(linux, "root/.local/bin/claude").apply { parentFile!!.mkdirs() }
        java.nio.file.Files.createSymbolicLink(link.toPath(), java.nio.file.Paths.get("/root/.local/share/claude/versions/2.0.0"))
        val quick = File(app.linux.projects, "chat-00000002")
        val saved = File(app.linux.chatFolder("my-website"), "old.jsonl")
        shows("What should we work on?")
        openStorage(); picture("14-storage")
        rule.onNodeWithText("Temporary files").performScrollTo().performClick()
        rule.onNodeWithText("Old Claude Code versions").performScrollTo().performClick()
        rule.onNodeWithText("Chats").performScrollTo().performClick()
        rule.onNodeWithText("Remove selected", substring = true).performClick()
        shows("Remove selected files?"); picture("15-remove")
        assertTrue("nothing goes before it is confirmed", junk.exists() && quick.exists())
        rule.onNodeWithText("Remove").performClick()
        rule.waitUntil(15_000) { !junk.exists() && !old.exists() && !quick.exists() }
        shows("What should we work on?")
        for (f in listOf(shared, used, signIn, saved, File(app.linux.projects, "budget-app"))) assertTrue("$f must stay", f.exists())
    }

    @Test fun removingLinuxTakesEverything() {
        shows("What should we work on?")
        openStorage()
        rule.onNodeWithText("Linux and Claude Code").performScrollTo().performClick()
        rule.onNodeWithText("Remove everything", substring = true).performClick()
        shows("Remove everything?")
        rule.onNodeWithText("Remove").performClick()
        rule.waitUntil(15_000) { !File(app.filesDir, "linux").exists() }
        shows("Set up")
    }

    @Test fun renamesAChatAndChangesItsTextSize() {
        shows("Portfolio page")
        seen("Portfolio page").performClick()
        shows("Your page is ready")
        val saved = File(app.linux.chatFolder("my-website"), "old.jsonl")
        val before = saved.readText()
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Rename").performClick()
        shows("Leave it empty"); picture("16-rename")
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("  My new\n name ")
        rule.onNodeWithText("Save").performClick()
        shows("My new name")
        assertEquals("Claude Code's own file is left alone", before, saved.readText())
        assertEquals("My new name", app.chats.saved("my-website").single().title)
        rule.onNodeWithText("My new name").performClick() // Tapping the name works too.
        shows("Leave it empty")
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("")
        rule.onNodeWithText("Save").performClick()
        shows("Portfolio page")

        fun height() = rule.onAllNodesWithText("Your page is ready", substring = true).onFirst().fetchSemanticsNode().size.height
        val normal = height()
        rule.runOnUiThread { app.settings.setChatTextSize(24) }
        rule.waitForIdle(); picture("17-big-text")
        assertTrue(height() > normal)
        rule.runOnUiThread { app.settings.setChatTextSize(99) }
        assertEquals(28, app.settings.chatTextSize.value)
        rule.runOnUiThread { app.inSettings = true }
        shows("Look"); rule.onNodeWithText("Look").performClick()
        shows("Messages look like this"); rule.onNodeWithText("Chat text size").performScrollTo(); picture("18-text-size")
        rule.onNodeWithContentDescription("Chat text size smaller").performClick()
        rule.waitUntil(5_000) { app.settings.chatTextSize.value == 27 }
        rule.onNodeWithContentDescription("Terminal text size larger").performScrollTo().performClick()
        rule.waitUntil(5_000) { app.settings.textSize.value == 13 }
    }

    @Test fun picksHowHardClaudeThinks() {
        shows("What should we work on?"); shows("Effort")
        rule.onNodeWithText("Effort").performClick()
        shows("How hard should Claude think?"); shows("Thinks the most"); picture("19-effort")
        rule.onNodeWithText("Extra high").performClick()
        rule.waitUntil(5_000) { app.chat!!.state.value.effort == "xhigh" }
        shows("Extra high")
        app.chat!!.setMode("acceptEdits")
        shows("Accept edits"); picture("20-effort-set")
        // Side by side, equally wide and inside the screen, however long the words are.
        val parts = listOf("Accept edits", "Default", "Extra high").map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        val width = rule.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().size.width
        parts.zipWithNext { a, b -> assertTrue(a.right <= b.left && a.top == b.top && Math.abs(a.width - b.width) < 3) }
        assertTrue(parts.last().right < width)
        assertEquals("the next chat starts with it", "xhigh", app.settings.chatEffort)
    }

    @Test fun hasTheMenuReadyBeforeItOpens() {
        shows("What should we work on?")
        rule.waitUntil(10_000) { app.chats.all.value?.map { it.title } == listOf("Portfolio page") && app.settings.limits.value.size == 3 }
        val later = System.currentTimeMillis() + 3_600_000
        app.settings.setLimits(listOf(com.agentdock.app.chat.Limit("5-hour limit", 9, later), com.agentdock.app.chat.Limit("Weekly limit", 5, later - 7_200_000), com.agentdock.app.chat.Limit("Other", 1, null)))
        val again = com.agentdock.app.data.Settings(app)
        assertEquals("one that has started again is not shown", listOf("5-hour limit", "Other"), again.limits.value.map { it.name })
        assertTrue("names are remembered", JSONObject(again.titles).let { o -> o.keys().asSequence().any { o.getJSONObject(it).getString("title") == "Portfolio page" } })
    }

    @Test fun showsUsageInTheSideMenu() {
        shows("What should we work on?")
        rule.onNodeWithContentDescription("Menu").performClick()
        shows("5-hour limit"); shows("9% used"); shows("92% used"); shows("Resets "); picture("21-usage")
        assertTrue(rule.onAllNodesWithText("Weekly limit for Fable").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("5-hour limit").performClick()
        shows("Weekly limit for Fable"); picture("22-all-limits")
    }

    @Test fun showsWhichChatsNeedALook() {
        shows("What should we work on?")
        rule.onNode(hasSetTextAction()).performTextInput("Save a hello file")
        rule.onNodeWithContentDescription("Send").performClick()
        shows("Save hello.txt?")
        val first = app.chat!!
        File(app.linux.chatFolder(first.project).apply { mkdirs() }, "${first.id}.jsonl")
            .writeText(javaClass.getResource("/saved.jsonl")!!.readText().replace("Portfolio page", "Hello file"))
        rule.onNodeWithContentDescription("New chat").performClick()
        shows("Hello file"); shows("Waiting for you"); picture("23-waiting")
        first.allow(first.state.value.asks.first())
        shows("Finished, "); picture("24-finished-dot")
        assertEquals(setOf(first.id), app.chats.done.value)
        seen("Hello file").performClick()
        shows("Your page is ready")
        rule.waitUntil(5_000) { app.chats.done.value.isEmpty() }
        rule.runOnUiThread { app.chats.close(app.chat!!.project) }
        assertTrue("closing is not finishing", app.chats.done.value.isEmpty())
    }

    @Test fun staysInPortraitUnlessChanged() {
        shows("What should we work on?")
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, rule.activity.requestedOrientation)
        rule.runOnUiThread { app.inSettings = true }
        shows("Battery and screen"); rule.onNodeWithText("Battery and screen").performClick(); shows("Screen direction")
        rule.onNodeWithText("Screen direction").performScrollTo().performClick()
        shows("Turn with phone"); picture("25-direction")
        rule.onNodeWithText("Turn with phone").performClick()
        rule.waitForIdle()
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, rule.activity.requestedOrientation)
        assertEquals(com.agentdock.app.data.Settings.TURNS, com.agentdock.app.data.Settings(app).direction.value)
        rule.runOnUiThread { app.settings.setDirection(com.agentdock.app.data.Settings.LANDSCAPE) }
        rule.waitForIdle()
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, rule.activity.requestedOrientation)
    }

    private fun gone(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty() }

    @Test fun closesAPageFromTheBottomWithOneBack() {
        for (n in 1..20) File(app.linux.projects, "my-website/note-$n.txt").writeText("x")
        shows("What should we work on?")
        rule.onNodeWithContentDescription("More").performClick(); rule.onNodeWithText("Files").performClick()
        shows("Files from all chats"); shows("note-")
        rule.runOnUiThread { (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        gone("Files from all chats")
        assertFalse(rule.activity.isFinishing)
    }

    @Test fun listsTheFilesOfAllChats() {
        val chat = File(app.linux.projects, "chat-33333333").apply { mkdirs() }
        File(app.linux.chatFolder("chat-33333333").apply { mkdirs() }, "33333333-0000-4000-8000-000000000000.jsonl").writeText(
            "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"Plan it\"}}\n{\"type\":\"ai-title\",\"aiTitle\":\"Trip to the sea\"}")
        fun put(f: File, age: Int) { f.parentFile!!.mkdirs(); f.writeText("Pack a towel"); f.setLastModified(1_700_000_000_000 - age * 60_000L) }
        put(File(chat, "packing.txt"), 0); put(File(chat, "helper.py"), 1); put(File(chat, "map.html"), 3); put(File(chat, "copied/.git/HEAD"), 1); put(File(chat, "copied/readme.txt"), 1)
        put(File(app.linux.projects, "my-website/plan.md"), 2)
        val all = com.agentdock.app.ui.filesOfAll(app.chats.recent(), app.linux)
        assertEquals("no code, and nothing from a copied repository", listOf("packing.txt" to "Trip to the sea", "plan.md" to "my-website", "map.html" to "Trip to the sea"),
            all.map { it.file.name to it.where }.filter { it.first != "keep.txt" })
        shows("What should we work on?")
        rule.onNodeWithContentDescription("More").performClick(); shows("GitHub"); shows("Terminal"); picture("62-start-menu", menu = true)
        rule.onNodeWithText("What changed").assertDoesNotExist(); rule.onNodeWithText("Clean up").assertDoesNotExist()
        rule.onNodeWithText("Files").performClick()
        shows("Files from all chats"); shows("packing.txt"); shows("plan.md"); picture("63-all-files")
        rule.onNodeWithContentDescription("Search files").performClick()
        rule.onNode(hasSetTextAction() and hasContentDescription("Search files")).performTextInput("WEBSITE"); gone("packing.txt"); shows("plan.md")
        rule.onNode(hasSetTextAction() and hasContentDescription("Search files")).performTextReplacement("nowhere"); shows("No file like that")
        rule.onNodeWithContentDescription("Clear search").performClick(); shows("packing.txt")
        rule.onNodeWithText("Pages").performClick(); gone("packing.txt"); shows("map.html"); picture("64-filter")
        rule.onNodeWithText("All").performClick(); shows("packing.txt")
        rule.onNodeWithText("packing.txt").performClick(); shows("Pack a towel")
    }

    @Test fun findsAndPinsChats() {
        for ((id, title) in listOf("11111111" to "Birthday card", "22222222" to "Tax letter")) {
            File(app.linux.projects, "chat-$id").mkdirs()
            File(app.linux.chatFolder("chat-$id").apply { mkdirs() }, "$id-0000-4000-8000-000000000000.jsonl").writeText(
                "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"About the ${if (id[0] == '1') "balloons" else "invoice"}\"}}\n{\"type\":\"ai-title\",\"aiTitle\":\"$title\"}")
            File(app.linux.chatFolder("chat-$id"), "$id-0000-4000-8000-000000000000.jsonl").setLastModified(1_700_000_000_000 + id[0].digitToInt() * 60_000)
        }
        shows("What should we work on?")
        // On the start page itself.
        rule.onNodeWithText("Search chats").performClick()
        rule.onNode(hasSetTextAction() and hasContentDescription("Search chats")).performTextInput("invoice")
        shows("Found chats"); seen("Tax letter"); rule.onNodeWithText("What should we work on?").assertDoesNotExist(); picture("57-found")
        rule.onNode(hasSetTextAction() and hasContentDescription("Search chats")).performTextReplacement("nowhere"); shows("No chat has that in it")
        rule.onNodeWithContentDescription("Clear search").performClick(); shows("What should we work on?"); shows("Recent chats"); picture("58-start")
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Search chats").fetchSemanticsNodes().size == 1 }
        shows("Tax letter"); picture("30-menu")
        rule.onNodeWithContentDescription("Search chats").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasContentDescription("Search chats")).performTextInput("BALLOON")
        // The list behind the menu still has it.
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Tax letter").fetchSemanticsNodes().size == 1 && rule.onAllNodesWithText("Birthday card").fetchSemanticsNodes().size == 2 }
        rule.onAllNodesWithContentDescription("Chat actions").onFirst().performClick()
        rule.onNodeWithText("Pin to top").performClick()
        rule.onNodeWithContentDescription("Clear search").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Tax letter").fetchSemanticsNodes().size == 2 }; picture("31-pinned")
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Pinned").fetchSemanticsNodes().size == 2 }
        // Only the menu's rows have these, not the list behind it. The older chat was pinned, and its row is now the first.
        val pins = rule.onAllNodesWithContentDescription("Pinned").fetchSemanticsNodes().map { it.boundsInRoot }
        val rows = rule.onAllNodesWithContentDescription("Chat actions").fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        assertEquals(3, rows.size)
        assertTrue(pins.any { it.center.y in rows[0].top..rows[0].bottom })
        assertEquals(setOf("11111111-0000-4000-8000-000000000000"), app.settings.pinned.value)
    }

    @Test fun holdsAChatOnTheFirstScreen() {
        shows("Portfolio page")
        seen("Portfolio page").performTouchInput { longClick() }
        shows("Pin to top"); picture("44-hold")
        rule.onNodeWithText("Pin to top").performClick()
        rule.waitUntil(5_000) { app.settings.pinned.value == setOf("old") }
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Pinned").fetchSemanticsNodes().isNotEmpty() }
        seen("Portfolio page").performTouchInput { longClick() }
        shows("Rename"); rule.onNodeWithText("Rename").performClick()
        shows("Leave it empty")
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("My site")
        rule.onNodeWithText("Save").performClick()
        shows("My site")
        seen("My site").performTouchInput { longClick() }
        shows("Delete chat"); rule.onNodeWithText("Delete chat").performClick()
        shows("Files in my-website stay."); rule.onNodeWithText("Delete").performClick()
        gone("My site")
        assertFalse(File(app.linux.chatFolder("my-website"), "old.jsonl").exists())
        assertTrue(File(app.linux.projects, "my-website").isDirectory)
    }

    @Test fun choosesWhenClaudeReadsAMessage() {
        shows("What should we work on?")
        rule.onNode(hasSetTextAction()).performTextInput("Save a hello file")
        rule.onNodeWithContentDescription("Send").performClick()
        shows("Save hello.txt?")
        val chat = app.chat!!
        chat.send("And a bye file", emptyList())
        shows("Claude reads this after the current step"); shows("When done"); picture("45-unread")
        rule.onNodeWithText("Edit").performClick()
        rule.waitUntil(5_000) { chat.draft == "And a bye file" }
        gone("Claude reads this after the current step")
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        // With a picture and a file.
        val jpeg = java.io.ByteArrayOutputStream().also { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        chat.send("Look at these\n\nAttached files:\n- attachments/a.txt", listOf(jpeg))
        shows("When done"); rule.onNodeWithText("Edit").performClick()
        rule.waitUntil(10_000) { chat.draft == "Look at these" && chat.draftPhotos.size == 1 && chat.draftFiles == listOf("attachments/a.txt") }
        rule.waitForIdle(); picture("49-edit")
        chat.send("And a bye file", emptyList())
        shows("When done")
        rule.onNodeWithText("Read now").performClick()
        shows("Claude is about to read this")
        assertTrue(rule.onAllNodesWithText("Read now").fetchSemanticsNodes().isEmpty())
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Config(shadows = [NoMagnifier::class])
    @Test fun findsInAChatAndActsOnAMessage() {
        shows("Portfolio page"); seen("Portfolio page").performClick()
        shows("Your page is ready")
        val mine = app.chat!!.state.value.items.filterIsInstance<com.agentdock.app.chat.UserItem>().last().text
        rule.onNodeWithContentDescription("More").performClick(); rule.onNodeWithText("Find in chat").performClick()
        rule.onNode(hasSetTextAction() and hasText("Find in chat")).performTextInput("page is READY")
        shows("1/1"); picture("32-find")
        rule.onNodeWithContentDescription("Close search").performClick()
        fun copied() = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        rule.onAllNodesWithContentDescription("Copy answer").onFirst().performClick()
        rule.waitUntil(5_000) { copied().contains("Your page is ready") }
        // Holding the text selects a word right there.
        rule.onAllNodesWithText("Your page is ready", substring = true).onFirst().performTouchInput { longClick(androidx.compose.ui.geometry.Offset(12f, 24f)) }
        rule.waitForIdle(); picture("33-select")
        rule.onAllNodes(isRoot()).onFirst().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        rule.waitUntil(5_000) { copied() == "Your" }
        rule.onAllNodesWithText(mine).onFirst().performClick()
        shows("Edit and send again"); picture("33-actions"); rule.onNodeWithText("Edit and send again").performClick()
        rule.waitUntil(5_000) { app.chat!!.draft == mine }
        rule.onNodeWithContentDescription("Add").performClick(); rule.onNodeWithText("Saved prompts").performClick()
        shows("Save what you typed"); rule.onNodeWithText("Save what you typed").performClick()
        rule.waitUntil(5_000) { app.settings.prompts.value == listOf(mine) }
        picture("34-prompts")
        assertEquals(listOf(mine), com.agentdock.app.data.Settings(app).prompts.value)
    }

    @Test fun listsFilesAndTakesWhatIsShared() {
        shows("What should we work on?")
        val old = app.chat!!
        File(app.linux.projects, "${old.project}/site/page.html").apply { parentFile!!.mkdirs(); writeText("<p>hi") }
        File(app.linux.projects, "${old.project}/node_modules/x.js").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals(listOf("page.html"), com.agentdock.app.ui.filesOf(old, app.linux).map { it.name })
        rule.onNodeWithContentDescription("More").performClick(); rule.onNodeWithText("Files").performClick()
        shows("page.html"); picture("35-files")
        rule.runOnUiThread { app.shared = AgentApp.Shared("Look at this", emptyList()); app.show(null) }
        rule.waitForIdle()
        runCatching { rule.waitUntil(5_000) { app.chat!!.draft == "Look at this" } }
        assertEquals("Look at this", "${app.chat!!.draft}${if (app.chat === old) "" else " other chat"}${if (app.shared == null) "" else " not taken"}")
    }

    @Test fun cleansUpOldFilesOnly() {
        shows("What should we work on?")
        File(app.linux.projects, "chat-44444444").mkdirs()
        File(app.linux.chatFolder("chat-44444444").apply { mkdirs() }, "44444444-0000-4000-8000-000000000000.jsonl").writeText(
            "{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"Draw some things\"}}\n")
        rule.runOnUiThread { app.show(app.chats.past("chat-44444444", "44444444-0000-4000-8000-000000000000")) }
        shows("Ready")
        val chat = app.chat!!
        val dir = File(app.linux.projects, chat.project)
        val day = 86_400_000L
        fun file(path: String, days: Int, root: File = dir) = File(root, path).apply { parentFile!!.mkdirs(); writeText("x".repeat(3000)); setLastModified(System.currentTimeMillis() - days * day - 60_000) }
        val old = file("shots/old.png", 9); val mid = file("shots/mid.png", 3); val note = file("notes.txt", 9); val sent = file("attachments/bill.pdf", 9)
        val waiting = file("attachments/new.pdf", 0); val code = file("repo/main.kt", 99); File(dir, "repo/.git").mkdirs(); val hidden = file(".keep/x.png", 99)
        java.nio.file.Files.createSymbolicLink(File(dir, "link.png").toPath(), code.toPath())
        waiting.setLastModified(System.currentTimeMillis())
        val all = com.agentdock.app.ui.leftoversOf(chat, app.linux)
        assertEquals(listOf(listOf(sent), listOf(mid, old), listOf(note)), listOf(all.sent, all.pictures.sortedBy { it.name }, all.others))

        rule.onNodeWithContentDescription("More").performClick(); shows("Clean up")
        rule.onNodeWithText("Clean up").performClick()
        shows("7 days"); shows("Delete 1 file,"); picture("51-clean")
        rule.onNodeWithContentDescription("More days").performClick(); shows("8 days")
        rule.onNodeWithText("8 days").performClick()
        rule.onNodeWithContentDescription("Number of days").performTextReplacement("12")
        shows("Nothing to delete"); picture("53-typed")
        rule.onNodeWithContentDescription("Number of days").performImeAction(); shows("12 days")
        assertEquals(12, com.agentdock.app.data.Settings(app).cleanDays.value)
        rule.onNodeWithText("1 day").performClick(); shows("Delete 2 files,")
        rule.onNodeWithText("Delete 2 files,", substring = true).performClick(); shows("2 files deleted"); picture("52-cleaned")
        assertFalse(old.exists() || mid.exists() || old.parentFile!!.exists())
        assertTrue("nothing else may go", listOf(note, sent, waiting, code, hidden).all { it.isFile })

        // A project's own files are never offered, only what was sent in this chat.
        val site = File(app.linux.projects, "my-website"); file("logo.png", 99, site); file("attachments/other.txt", 99, site)
        val work = com.agentdock.app.ui.leftoversOf(app.chats.fresh("my-website"), app.linux)
        assertEquals(0, work.sent.size + work.pictures.size + work.others.size)
    }

    @Test fun keepsScheduledTasks() {
        menu("Tasks")
        rule.onNodeWithContentDescription("New task").performClick()
        shows("What should Claude do?")
        rule.onNode(hasSetTextAction() and hasText("What should Claude do?")).performTextInput("Read me the news")
        picture("36-task")
        rule.onNodeWithText("Save").performClick()
        shows("Every day, "); picture("37-tasks")
        val task = app.schedules.tasks.value.single()
        assertEquals("Read me the news", task.name)
        assertEquals(1, org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.AlarmManager::class.java)).scheduledAlarms.size)
        rule.runOnUiThread { app.runTask(task) }
        val chat = app.chats.open.value.values.first { it !== app.chat && it.state.value.items.isNotEmpty() }
        assertEquals("auto", chat.state.value.mode)
        assertEquals("a task leaves the usual way of working alone", "default", app.settings.chatMode)
        rule.waitUntil(10_000) { chat.state.value.asks.isNotEmpty() }
        File(app.linux.chatFolder(chat.project).apply { mkdirs() }, "${chat.id}.jsonl").writeText("{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"hello\"}}")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Read me the news"); shows("Waiting for you")
    }

    @Test fun answersFromTheNotice() {
        shows("What should we work on?")
        rule.onNode(hasSetTextAction()).performTextInput("Save a hello file")
        rule.onNodeWithContentDescription("Send").performClick()
        shows("Save hello.txt?")
        val chat = app.chat!!
        val notices = org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        Notices.attention(app, chat, false)
        fun notice() = notices.getNotification(chat.id, 2)
        assertEquals("Save hello.txt?", notice().extras.getCharSequence("android.title").toString())
        assertEquals("a locked phone shows no details", "Claude is waiting for you", notice().publicVersion.extras.getCharSequence("android.title").toString())
        assertEquals("file contents can't be judged here, so no buttons", null, notice().actions)
        app.settings.setLock(true); Notices.attention(app, chat, false)
        assertEquals("Claude is waiting for you", notice().extras.getCharSequence("android.title").toString())
        app.settings.setLock(false)
        val ask = chat.state.value.asks.single()
        fun answer(id: String) = AnswerReceiver().onReceive(app, android.content.Intent().setData(Uri.fromParts("agentdock", "answer/${chat.id}/true", id)))
        answer("another-request")
        assertEquals("only the request that was shown is answered", 1, chat.state.value.asks.size)
        answer(ask.id)
        assertTrue(chat.state.value.asks.isEmpty())
        val v = ChatsWidget.views(app).apply(app, android.widget.FrameLayout(app))
        assertEquals("Portfolio page", v.findViewById<android.widget.TextView>(R.id.name1).text.toString())
    }

    @Test fun savesAndRestoresABackup() {
        val dir = File(app.linux.projects, "budget-app")
        File(dir, "deep/${"long-name-".repeat(14)}.txt").apply { parentFile!!.mkdirs(); writeText("long") }
        File(dir, "gradlew").apply { writeText("run"); setExecutable(true); setLastModified(1_700_000_000_000) }
        File(dir, "empty.txt").writeText("")
        java.nio.file.Files.createSymbolicLink(File(dir, "link").toPath(), java.nio.file.Paths.get("gradlew"))
        File(app.linux.projects.parentFile, ".claude/.credentials.json").writeText("SECRET")
        app.settings.setPinned(setOf("old"))
        val saved = java.io.ByteArrayOutputStream().also { app.backup.write(it) }.toByteArray()
        val names = ArrayList<String>()
        com.agentdock.app.linux.Tar.read(java.util.zip.GZIPInputStream(saved.inputStream())) { e, _ -> names += e.name }
        assertTrue(names.none { "credentials" in it }); assertTrue(names.any { it.endsWith("/old.jsonl") })

        app.linux.delete(dir); app.linux.delete(app.linux.chatFolder("my-website")); app.settings.setPinned(emptySet())
        File(app.linux.projects, "chat-00000002/keep.txt").writeText("newer")
        assertTrue(app.backup.read(saved.inputStream()) >= 4)
        assertEquals("long", File(dir, "deep/${"long-name-".repeat(14)}.txt").readText())
        assertTrue(File(dir, "gradlew").canExecute()); assertEquals(1_700_000_000_000, File(dir, "gradlew").lastModified())
        assertEquals("gradlew", java.nio.file.Files.readSymbolicLink(File(dir, "link").toPath()).toString())
        assertTrue(File(app.linux.chatFolder("my-website"), "old.jsonl").isFile)
        assertEquals("what is on the phone stays", "newer", File(app.linux.projects, "chat-00000002/keep.txt").readText())
        assertEquals(setOf("old"), app.settings.pinned.value)
        assertEquals("a second time adds nothing", 0, app.backup.read(saved.inputStream()))

        // A made-up backup must not write outside its folders, neither by name nor through a link.
        fun made(build: com.agentdock.app.linux.Tar.Writer.() -> Unit) = java.io.ByteArrayOutputStream().also { o ->
            java.util.zip.GZIPOutputStream(o).use { gz -> com.agentdock.app.linux.Tar.Writer(gz).apply { val a = "{\"agentdock\":1}".toByteArray(); add("agentdock.json", '0', 420, 0, a.size.toLong(), body = a.inputStream()); build(); end() } }
        }.toByteArray().inputStream()
        val out = File(app.filesDir, "outside").apply { mkdirs() }
        app.backup.read(made { add("projects/evil", '2', 511, 0, link = out.path); add("projects/evil/x", '0', 420, 0, 1, body = "x".byteInputStream()); add("etc/x", '0', 420, 0, 1, body = "x".byteInputStream()) })
        assertTrue(out.list()!!.isEmpty())
        assertTrue(runCatching { app.backup.read(made { add("projects/../../x", '0', 420, 0, 1, body = "x".byteInputStream()) }) }.isFailure)
        assertTrue(runCatching { app.backup.read("not a backup".byteInputStream()) }.isFailure)
    }

    @Test fun opensALongChatAndTheUpdate() {
        val f = File(app.linux.chatFolder("my-website"), "old.jsonl")
        val was = f.readText().trimEnd() + "\n"
        val first = """{"type":"user","uuid":"f1","message":{"role":"user","content":"The very first one"}}""" + "\n"
        f.writeText(first + """{"type":"user","message":{"content":[]},"toolUseResult":"${"x".repeat(3_000_000)}"}""" + "\n" +
            (1..10).joinToString("") { """{"type":"assistant","message":{"content":[{"type":"text","text":"Note $it"}]}}""" + "\n" } + was)
        shows("What should we work on?"); rule.waitUntil(10_000) { !app.chats.all.value.isNullOrEmpty() }
        rule.runOnUiThread { app.chat = app.chats.past("my-website", "old") }
        shows("Your page is ready")
        rule.waitUntil(10_000) { app.chat!!.state.value.let { s -> !s.older && s.items.any { it is com.agentdock.app.chat.UserItem && it.text == "The very first one" } } }
        val items = app.chat!!.state.value.items
        assertEquals(items.size, items.map { it.key }.toSet().size)
        assertTrue(File(f.parentFile, "old.short").length() in 1..50_000)
        rule.runOnUiThread { app.show(null) }

        shows("What should we work on?")
        rule.runOnUiThread { app.settings.setSeedColor(com.agentdock.app.ui.APP_COLOURS.first { it.first == "Claude" }.second); app.settings.setThemeMode(2); app.settings.setPureBlack(true) }
        rule.waitForIdle(); picture("56-home")
        app.updates.hide("9.9")
        @Suppress("UNCHECKED_CAST")
        rule.runOnUiThread { (app.updates.state as kotlinx.coroutines.flow.MutableStateFlow<com.agentdock.app.data.Update>).value =
            com.agentdock.app.data.Update.Available(com.agentdock.app.data.Release("9.9", "News", "https://example.invalid/a.apk", 1, null)) }
        rule.onNodeWithContentDescription("Menu").performClick()
        shows("Update"); rule.onNodeWithText("AgentDock 9.9").assertDoesNotExist(); picture("55-panel")
        rule.onNodeWithText("Update").performClick(); shows("AgentDock 9.9"); picture("54-update")
    }

    @Test fun waitsWithTheUpdateUntilClaudeIsDone() {
        shows("What should we work on?")
        val r = com.agentdock.app.data.Release("9.9", "News", "https://example.invalid/a.apk", 1, null)
        rule.onNode(hasSetTextAction()).performTextInput("Save a hello file")
        rule.onNodeWithContentDescription("Send").performClick()
        shows("Save hello.txt?")
        assertTrue(app.busy())
        rule.runOnUiThread { app.updates.whenDone.value = r; app.updateIfDone() }
        assertEquals(r, app.updates.whenDone.value)
        rule.onNodeWithText("Allow").performClick()
        shows("Done")
        rule.waitUntil(10_000) { app.updates.whenDone.value == null }
    }

    @Test fun findsASetting() {
        rule.runOnUiThread { app.inSettings = true }
        shows("Storage and backup")
        val search = rule.onNode(hasSetTextAction() and hasContentDescription("Search settings"))
        search.performTextInput("font")
        shows("Chat text size"); shows("Terminal text size"); picture("46-search")
        assertTrue(rule.onAllNodesWithText("Theme").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescription("Chat text size larger").performClick()
        rule.waitUntil(5_000) { app.settings.chatTextSize.value == 17 }
        search.performTextReplacement("PITCH black")
        shows("Black background when"); rule.onNodeWithText("Pitch black").performClick()
        rule.waitUntil(5_000) { app.settings.pureBlack.value }
        search.performTextReplacement("nothing like this")
        shows("No setting has that in it")
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        shows("Storage and backup") // Back ends the search first.
        search.performTextInput("space")
        shows("Storage"); rule.onNodeWithText("Storage").performClick()
        shows("Old Claude Code versions")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Storage")
        assertTrue(app.inSettings)
    }

    @Test fun offersToConnectGitHub() {
        rule.runOnUiThread { app.inSettings = true }
        shows("Not connected"); rule.onNodeWithText("GitHub").performClick()
        shows("Your account"); rule.onNodeWithText("Your account").performClick()
        shows("Open GitHub"); shows("Let Claude use it"); picture("38-github")
        assertEquals("without an account there is nothing to give", null, app.github.apply { setForClaude(true) }.access())
        app.github.disconnect()
        rule.onNode(hasSetTextAction() and hasText("Token")).performTextInput("not a token")
        rule.onNodeWithText("Connect GitHub").assertExists()
        assertEquals(null, app.github.login.value)
    }

    @Test fun movesAChatIntoAProject() {
        val id = "33333333-0000-4000-8000-000000000000"
        val old = "chat-33333333"
        fun make() {
            File(app.linux.projects, "$old/.git").mkdirs()
            File(app.linux.projects, "$old/page.html").writeText("x")
            java.nio.file.Files.createSymbolicLink(File(app.linux.projects, "$old/link").toPath(), File(app.linux.projects, "$old/page.html").toPath())
            File(app.linux.chatFolder(old).apply { mkdirs() }, "$id.jsonl").writeText("{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"Garden plan\"}}")
            File(app.linux.chatFolder(old), "memory").mkdirs(); File(app.linux.chatFolder(old), "memory/MEMORY.md").writeText("- likes roses")
        }
        make()
        shows("What should we work on?")
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Chat actions").fetchSemanticsNodes().size == 2 }
        rule.onAllNodesWithContentDescription("Chat actions").onFirst().performClick()
        rule.onNodeWithText("Move to a project").performClick()
        shows("New project"); shows("budget-app"); picture("40-move")
        rule.onNodeWithText("Move").performClick()
        rule.waitUntil(15_000) { File(app.linux.chatFolder("Garden-plan"), "$id.jsonl").isFile && !app.linux.chatFolder(old).exists() }
        val now = File(app.linux.projects, "Garden-plan")
        assertEquals("x", File(now, "link").readText())
        assertFalse(File(app.linux.projects, old).exists())
        val chat = app.chats.find("Garden-plan", id)!!
        assertEquals("/root/projects/Garden-plan/page.html", chat.where("/root/projects/$old/page.html"))
        assertEquals("/etc/hosts", chat.where("/etc/hosts"))

        // In a project that is there already, the files get a folder of their own.
        File(app.linux.projects, "budget-app/page.html").writeText("mine")
        File(app.linux.chatFolder("budget-app"), "memory").mkdirs(); File(app.linux.chatFolder("budget-app"), "memory/MEMORY.md").writeText("- saves money")
        make()
        app.chats.move(old, "budget-app", "Garden plan")
        assertEquals("mine", File(app.linux.projects, "budget-app/page.html").readText())
        assertEquals("x", File(app.linux.projects, "budget-app/Garden-plan/link").readText())
        assertEquals("- saves money\n- likes roses", File(app.linux.chatFolder("budget-app"), "memory/MEMORY.md").readText())
        assertFalse(app.linux.chatFolder(old).exists())
        assertTrue("a project's own chats stay where they are", runCatching { app.chats.move("budget-app", "x", "y") }.isFailure)
    }

    @Test fun showsWhatChangedAndSavesTheChat() {
        shows("What should we work on?")
        rule.onNodeWithContentDescription("Speak").assertExists()
        rule.onNode(hasSetTextAction()).performTextInput("Save a hello file")
        rule.onNodeWithContentDescription("Send").performClick()
        shows("Save hello.txt?"); rule.onNodeWithText("Allow").performClick()
        shows("1 file changed"); picture("41-changed")
        rule.onNodeWithText("1 file changed", substring = true).performClick()
        shows("What changed"); shows("written as a whole"); rule.onNodeWithText("hello.txt").performClick(); picture("42-changes")

        // Drawn on pictures here; on a phone the same goes onto the pages of a PDF.
        val pages = ArrayList<Bitmap>()
        val long = "# Title\n\nSome **bold** text and `code`.\n\n- one\n- two\n\n> said\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n---\n\n```\nfun x() = 1\n```\n\n" + "A long story that goes on. ".repeat(400)
        com.agentdock.app.chat.ChatFile.draw("Cake", listOf(com.agentdock.app.chat.UserItem("1", "How?"), com.agentdock.app.chat.TextItem("2", long)), { null }, object : com.agentdock.app.chat.ChatFile.Pages {
            override fun start() = android.graphics.Canvas(Bitmap.createBitmap(com.agentdock.app.chat.ChatFile.WIDTH, com.agentdock.app.chat.ChatFile.HEIGHT, Bitmap.Config.ARGB_8888).also { it.eraseColor(-1); pages += it })
            override fun end() = Unit
        })
        assertTrue("${pages.size} pages", pages.size in 2..6)
        for (p in pages) assertTrue("every page has text", (0 until p.height step 2).any { y -> (0 until p.width step 2).any { x -> p.getPixel(x, y) != -1 } })
        System.getenv("SHOTS")?.let { d -> pages.forEachIndexed { i, p -> File(d, "43-page$i.png").outputStream().use { o -> p.compress(Bitmap.CompressFormat.PNG, 100, o) } } }
    }

    /** Says [lines] one after another, then nothing more. What it is told to read, it reads until it is stopped. */
    private class FakeSpeech(vararg lines: String) : com.agentdock.app.ui.Speech {
        private val lines = ArrayDeque(lines.toList())
        val read = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun listen(heard: (String) -> Unit, loud: (Float) -> Unit): String { val l = lines.removeFirstOrNull() ?: kotlinx.coroutines.awaitCancellation(); heard(l); loud(0.5f); return l }
        override suspend fun speak(pieces: List<String>, at: (Int) -> Unit) { read += pieces; at(0); kotlinx.coroutines.awaitCancellation() }
        override suspend fun voices() = listOf("en-a" to "Voice 1, India", "en-b" to "Voice 2, India")
        override fun close() = Unit
    }

    @Test fun talksWithClaude() {
        val usual = com.agentdock.app.ui.speechOf
        val speech = FakeSpeech("Save a hello file")
        com.agentdock.app.ui.speechOf = { speech }
        try {
            org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
            shows("What should we work on?")
            rule.onNodeWithContentDescription("Talk with Claude").performClick()
            shows("Save hello.txt?"); shows("Waiting for you"); picture("60-voice-ask")
            rule.onNodeWithText("Allow").performClick()
            shows("Speaking"); picture("61-voice-speaking")
            assertEquals(listOf("Save hello.txt?", "Done"), speech.read.toList())
            rule.onNodeWithContentDescription("Stop talking").performClick()
            shows("Listening"); picture("62-voice-listening")
            rule.onNodeWithContentDescription("Mute").performClick()
            shows("Paused"); picture("63-voice-paused")
            rule.onNodeWithContentDescription("Tap to talk").performClick()
            shows("Listening")
            rule.onNodeWithContentDescription("End").performClick()
            gone("Listening"); shows("Save a hello file")
            rule.onNodeWithContentDescription("Talk with Claude").assertExists()
            rule.onNode(hasSetTextAction()).performTextInput("x")
            rule.onNodeWithContentDescription("Send").assertExists()
        } finally { com.agentdock.app.ui.speechOf = usual }
    }

    @Test fun choosesAVoice() {
        val usual = com.agentdock.app.ui.speechOf
        val speech = FakeSpeech()
        com.agentdock.app.ui.speechOf = { speech }
        try {
            menu("Settings")
            shows("Same as the phone, Normal speed"); rule.onNodeWithText("Same as the phone, Normal speed").performClick()
            shows("Language you speak"); picture("64-voice-settings")
            rule.onNodeWithText("Claude's voice").performClick()
            shows("Voice 2, India"); rule.onNodeWithText("Voice 2, India").performClick()
            rule.waitUntil(5_000) { speech.read.isNotEmpty() }
            assertEquals("en-b", app.settings.voice.value)
            rule.onNodeWithText("Done").performClick()
            rule.onNodeWithText("Speaking speed").performClick(); shows("Very fast"); rule.onNodeWithText("Very fast").performClick()
            assertEquals(150, app.settings.voiceSpeed.value)
            rule.onNodeWithText("Listen again by itself").performClick(); rule.waitForIdle()
            assertFalse(app.settings.voiceAgain.value)
            app.settings.setVoiceLanguage("hi-IN")
            assertEquals("another language starts with its own voice", "", app.settings.voice.value)
        } finally { com.agentdock.app.ui.speechOf = usual }
    }

    @Test fun offersShortcutsAndTellsAboutBuilds() {
        shows("What should we work on?")
        assertEquals(listOf("New chat", "Portfolio page"), Shortcuts.list(app).map { it.shortLabel.toString() })
        app.settings.setLock(true)
        assertEquals(listOf("New chat"), Shortcuts.list(app).map { it.shortLabel.toString() })
        app.settings.setLock(false)
        Notices.build(app, com.agentdock.app.data.GitHub.Outcome("me/app", "main", "failure", "https://github.com/me/app/actions/runs/1"))
        val n = org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).getNotification("me/app", 3)
        assertEquals("Build failed", n.extras.getCharSequence("android.title").toString())
        assertEquals("me/app, branch main. Tap for details", n.extras.getCharSequence("android.text").toString())
    }
}
