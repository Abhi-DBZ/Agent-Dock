package com.agentdock.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import com.agentdock.app.chat.Chats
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
            File(home, "projects/chat-00000001").mkdirs() // Opened once, never written in.
            File(home, "projects/chat-00000002").mkdirs() // The same, but with a file in it.
            File(home, "projects/chat-00000002/keep.txt").writeText("x")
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
        val window = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
        val bmp = if (window == null) rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        else Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also { b -> rule.runOnUiThread { window.draw(android.graphics.Canvas(b)) } }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun menu(item: String) {
        shows("Just start typing")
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
        val first = app.chat!!
        assertTrue(Chats.isQuick(first.project))
        rule.onNodeWithContentDescription("New chat").performClick()
        shows("What should we work on?")
        assertTrue(app.chat !== first)
        assertTrue("both chats keep their own folder", quickFolders().containsAll(listOf(first.project, app.chat!!.project)))
    }

    @Test fun menuListsDeletesAndKeepsTheDraft() {
        val id = "0a1b2c3d-0000-4000-8000-000000000000"
        val name = "chat-0a1b2c3d"
        File(app.linux.projects, name).mkdirs()
        File(app.linux.projects, "$name/page.html").writeText("x")
        val saved = File(app.linux.chatFolder(name).apply { mkdirs() }, "$id.jsonl")
        saved.writeText(javaClass.getResource("/saved.jsonl")!!.readText().replace("Portfolio page", "Birthday card"))
        shows("Just start typing")
        rule.onNode(hasSetTextAction()).performTextInput("Half a thought")
        rule.onNodeWithContentDescription("Menu").performClick()
        shows("Birthday card"); shows("my-website, "); picture("4-menu")
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertFalse("Back only closes the menu", rule.activity.isFinishing)
        menu("Settings"); shows("App updates"); picture("9-settings")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Half a thought")
        val draft = app.chat
        rule.onNodeWithContentDescription("New chat").performClick()
        rule.waitForIdle()
        assertTrue("an unused chat is used again", app.chat === draft)
        rule.onNodeWithContentDescription("Menu").performClick()
        shows("Birthday card")
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Delete chat").fetchSemanticsNodes().size == 2 }
        rule.onAllNodesWithContentDescription("Delete chat").onFirst().performClick()
        shows("Files Claude made in it are deleted too.")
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
        shows("Explain this project to me")
        assertEquals("project-1", app.chat!!.project)
        rule.onNodeWithContentDescription("Back").performClick()
        shows("budget-app")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Just start typing")
    }

    @Test fun startsAProjectFromTheFirstScreen() {
        shows("Just start typing")
        rule.onNodeWithText("Keeps files and chats together").performClick()
        shows("You can leave this empty")
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextInput("budget-app")
        shows("You already have a project called budget-app")
        rule.onNodeWithText("Copy one from GitHub instead").performClick()
        shows("Copy from GitHub"); picture("6b-github")
        rule.onNodeWithText("Start an empty one instead").performClick()
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Holiday plans")
        shows("Will be saved as Holiday-plans")
        rule.onNodeWithText("Create").performClick()
        shows("Explain this project to me")
        assertEquals("Holiday-plans", app.chat!!.project)
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Just start typing")
    }

    @Test fun pastesAnImageAndPicksAMode() {
        shows("Just start typing")
        rule.onNodeWithContentDescription("Add pictures").performClick()
        shows("No copied image to paste")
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
        rule.onNodeWithContentDescription("Add pictures").performClick()
        shows("Paste image")
        rule.onNodeWithText("Paste image").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Picture to send").fetchSemanticsNodes().size == 1 }
        picture("11-pasted")
        rule.onNodeWithContentDescription("Remove picture").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Picture to send").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun looksRightInTheNewColours() {
        val claude = com.agentdock.app.ui.APP_COLOURS.first { it.first == "Claude" }.second
        val mono = com.agentdock.app.ui.APP_COLOURS.first { it.first == "Monochrome" }.second
        shows("Portfolio page")
        rule.onNodeWithText("Portfolio page").performClick()
        shows("Your page is ready")
        for ((name, colour, mode) in listOf(Triple("claude-light", claude, 1), Triple("claude-dark", claude, 2), Triple("mono-light", mono, 1), Triple("mono-dark", mono, 2))) {
            rule.runOnUiThread { app.settings.setSeedColor(colour); app.settings.setThemeMode(mode) }
            rule.waitForIdle(); picture("12-$name")
        }
        rule.runOnUiThread { app.inSettings = true }
        shows("Colour"); rule.onNodeWithText("Colour").performScrollTo().performClick()
        shows("Monochrome"); picture("13-colours")
    }

    @Test fun reopensAPastChat() {
        shows("Portfolio page")
        rule.onNodeWithText("Portfolio page").performClick()
        shows("Your page is ready"); picture("7-past-chat")
        rule.onNodeWithText("Changed style.css", substring = true).performClick()
        rule.waitForIdle(); picture("8-details")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Just start typing")
    }
}
