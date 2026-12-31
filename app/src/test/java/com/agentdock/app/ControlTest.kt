package com.agentdock.app

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.Photo
import com.agentdock.app.data.LastRun
import com.agentdock.app.data.Schedules
import com.agentdock.app.data.Task
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.File
import java.time.ZonedDateTime

/** What keeps the person in control: requests, questions, what was allowed, drafts, tasks and searching. */
class ControlTest : PhoneTest() {
    /** What every conversation begins with, up to the first message. */
    private val start = listOf(script.first(), """{"type":"system","subtype":"init","session_id":"x","model":"m","permissionMode":"default"}""")
    private fun line(type: String, vararg content: JSONObject) = JSONObject().put("type", type).put("message", JSONObject().put("id", "m1").put("role", type).put("content", JSONArray(content.toList()))).toString()
    private fun words(t: String) = JSONObject().put("type", "text").put("text", t)
    private fun ask(tool: String, input: JSONObject, vararg always: JSONObject) = listOf(
        line("assistant", JSONObject().put("type", "tool_use").put("id", "t1").put("name", tool).put("input", input)),
        JSONObject().put("type", "control_request").put("request_id", "a1").put("request", JSONObject().put("subtype", "can_use_tool").put("tool_name", tool).put("display_name", tool)
            .put("input", input).put("permission_suggestions", JSONArray(always.toList())).put("tool_use_id", "t1")).toString())
    private fun command(c: String, about: String) = JSONObject().put("command", c).put("description", about)
    private fun rule(content: String) = JSONObject().put("type", "addRules").put("behavior", "allow").put("destination", "localSettings")
        .put("rules", JSONArray().put(JSONObject().put("toolName", "Bash").put("ruleContent", content)))

    private fun send(text: String) {
        shows("What should we work on?")
        rule.onNode(hasSetTextAction()).performTextInput(text)
        rule.onNodeWithContentDescription("Send").performClick()
    }
    /** What the app answered to the request. */
    private fun answer(): JSONObject {
        fun all() = fakes.flatMap { it.heard }.filter { it.optString("type") == "control_response" }
        rule.waitUntil(5_000) { all().isNotEmpty() }
        return all().single().getJSONObject("response").getJSONObject("response")
    }
    private fun dark(on: Boolean) { rule.runOnUiThread { app.settings.setThemeMode(if (on) 2 else 1); app.settings.setPureBlack(on) }; rule.waitForIdle() }
    /** In the light and in the pitch black theme. */
    private fun both(name: String, menu: Boolean = false) { dark(false); picture("$name-light", menu); dark(true); picture("$name-dark", menu) }
    private fun high(n: SemanticsNodeInteraction) = with(rule.density) { n.fetchSemanticsNode().boundsInRoot.height.toDp().value }

    @Test fun warnsBeforeSomethingIsDeleted() {
        script = start + ask("Bash", command("cd /root/projects/my-website && rm -rf node_modules dist && git push --force origin main", "Clean up and push the site"), rule("git push:*"))
        send("Clean the project and push it")
        shows("Run this command?"); shows("Deletes files"); shows("node_modules, dist"); shows("Overwrites the history online"); both("c1-risky")
        rule.onNodeWithText("Always allow", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Say what to do instead").performClick()
        rule.onNodeWithText("Send").assertIsNotEnabled()
        rule.onNode(hasSetTextAction() and hasText("What should Claude do instead?")).performTextInput("Keep dist, delete only node_modules"); both("c2-instead")
        rule.onNodeWithText("Send").performClick()
        val a = answer()
        assertEquals("deny", a.getString("behavior")); assertTrue(a.getString("message").endsWith("Keep dist, delete only node_modules"))
        gone("Run this command?")
    }

    @Test fun saysWhatAlwaysAllows() {
        script = start + ask("Bash", command("npm run build", "Build the site"), rule("npm run:*"))
        send("Build the site")
        shows("Always allow in this chat"); shows("Every command that starts with npm run"); both("c3-always")
        rule.onNodeWithText("Always allow in this chat").performClick()
        val a = answer()
        assertEquals("allow", a.getString("behavior")); assertEquals(1, a.getJSONArray("updatedPermissions").length())
    }

    private fun question(text: String, vararg options: Pair<String, String>) = JSONObject().put("question", text).put("header", "H").put("multiSelect", false)
        .put("options", JSONArray(options.map { JSONObject().put("label", it.first).put("description", it.second) }))
    private val two get() = JSONObject().put("questions", JSONArray(listOf(
        question("Which database should the budget app use?", "SQLite" to "One file on the phone, nothing to set up", "PostgreSQL" to "Needs a server, best for many users", "Firebase" to "Hosted by Google, syncs by itself", "Plain JSON file" to "Simplest, but slow with a lot of data"),
        question("Who will use the app?", "Only me" to "No sign-in needed", "My family" to "Shared, with a simple PIN"))))

    /** About the room that is left over an open keyboard. */
    @Config(sdk = [34], qualifiers = "w412dp-h540dp-420dpi")
    @Test fun asksOneQuestionAtATime() {
        script = start + ask("AskUserQuestion", two)
        send("Build a budget app")
        shows("Which database"); shows("1 of 2"); both("c4-question")
        rule.onNodeWithText("Who will use the app?").assertDoesNotExist()
        val bottom = rule.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().boundsInRoot.bottom
        fun whole(t: String) { val n = rule.onNodeWithText(t); assertTrue("$t is ${high(n)} dp high", high(n) >= 39.5f); assertTrue(n.fetchSemanticsNode().boundsInRoot.bottom <= bottom) }
        whole("Skip"); whole("Next"); rule.onNodeWithText("Next").assertIsNotEnabled()
        assertFalse("the message box is out of the way", rule.onNodeWithText("Message Claude").isDisplayed())
        rule.onNodeWithText("SQLite").performClick(); rule.onNodeWithText("Next").performClick()
        shows("Who will use the app?"); shows("2 of 2"); whole("Skip"); whole("Send answer"); picture("c5-question-2")
        rule.onNodeWithContentDescription("Earlier question").performClick(); shows("1 of 2"); rule.onNodeWithText("Next").performClick()
        rule.onNode(hasSetTextAction() and hasText("Or type your own answer")).performTextInput("My team")
        rule.onNodeWithText("Send answer").performClick()
        val a = answer().getJSONObject("updatedInput").getJSONObject("answers")
        assertEquals("SQLite", a.getString("Which database should the budget app use?")); assertEquals("My team", a.getString("Who will use the app?"))
        rule.waitUntil(5_000) { rule.onNodeWithText("Message Claude").isDisplayed() }
    }

    @Test fun skipsOneQuestionOnly() {
        script = start + ask("AskUserQuestion", two)
        send("Build a budget app")
        shows("1 of 2"); both("c6-question-tall"); rule.onNodeWithText("Skip").performClick()
        shows("2 of 2"); rule.onNodeWithText("Only me").performClick(); rule.onNodeWithText("Send answer").performClick()
        val a = answer().getJSONObject("updatedInput").getJSONObject("answers")
        assertTrue(a.getString("Which database should the budget app use?").contains("skipped")); assertEquals("Only me", a.getString("Who will use the app?"))
    }

    @Test fun stopsOnlyWhenNothingIsTyped() {
        script = start + line("assistant", JSONObject().put("type", "tool_use").put("id", "t1").put("name", "Bash").put("input", command("./gradlew build", "Build the app")))
        send("Build the app")
        fun stops() = rule.onAllNodesWithContentDescription("Stop").fetchSemanticsNodes().size
        rule.waitUntil(10_000) { stops() == 1 }
        rule.onNode(hasSetTextAction()).performTextInput("Also bump the version"); rule.waitForIdle(); both("c7-stop")
        assertEquals("the button only sends while somebody writes", 0, stops()); rule.onNodeWithContentDescription("Send").assertExists()
        rule.onNode(hasSetTextAction()).performTextReplacement(""); rule.waitForIdle(); assertEquals(1, stops())
        rule.mainClock.advanceTimeBy(1_500)
        rule.onNodeWithContentDescription("Stop").performClick()
        rule.waitUntil(5_000) { fakes.flatMap { it.heard }.any { it.optJSONObject("request")?.optString("subtype") == "interrupt" } }
        assertTrue(app.needsPower())
    }

    @Test fun staysAwakeAsLongAsClaudeWorks() {
        script = start + line("assistant", JSONObject().put("type", "tool_use").put("id", "t1").put("name", "Bash").put("input", command("./gradlew build", "Build the app")))
        send("Build the app")
        rule.waitUntil(10_000) { app.needsPower() }
        lateinit var service: org.robolectric.android.controller.ServiceController<KeepAliveService>
        rule.runOnUiThread { service = org.robolectric.Robolectric.buildService(KeepAliveService::class.java, android.content.Intent().putExtra("count", 1)).create().startCommand(0, 1) }
        val lock = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
        fun pass(hours: Int) = repeat(hours * 2) { rule.runOnUiThread { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(30)); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() } }
        pass(9); assertTrue("9 hours of work", lock.isHeld)
        app.chats.closeAll(); assertFalse(app.needsPower())
        pass(7); assertFalse("a forgotten session lets the phone sleep", lock.isHeld)
        rule.runOnUiThread { service.destroy() }
    }

    @Test fun keepsADraftWhenTheAppIsClosed() {
        shows("What should we work on?")
        val first = app.chat!!
        rule.onNode(hasSetTextAction()).performTextInput("Plan my trip")
        rule.waitUntil(5_000) { app.settings.unsent == "${first.project}/${first.id}" }
        val jpeg = java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(600, 400, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        first.draftPhotos = listOf(Photo(jpeg, android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888))); first.draftFiles = listOf("a.txt"); first.keepDraft()

        // As after a restart: nothing is open yet.
        fun again() = Chats(app.linux, app.settings, CoroutineScope(Dispatchers.Default), { _, _ -> }, {}, { null })
        val back = again().quick()
        assertEquals(first.id, back.id); assertEquals("Plan my trip", back.draft); assertEquals(listOf("a.txt"), back.draftFiles)
        assertTrue(back.photosWait); back.readPhotos(); assertTrue(jpeg.contentEquals(back.draftPhotos.single().jpeg))
        back.draft = ""; back.draftPhotos = emptyList(); back.draftFiles = emptyList(); back.keepDraft()
        assertEquals("", app.settings.unsent); assertTrue("an empty box leaves nothing behind", again().quick().id != first.id)

        // Also in a chat that is already going, until it is deleted.
        val old = again().past("my-website", "old").apply { draft = "And a footer"; keepDraft() }
        assertEquals("And a footer", again().past("my-website", "old").draft); assertEquals("", app.settings.unsent)
        val chats = again(); chats.past(old.project, old.id).also { chats.delete(old.project, old.id); it.keepDraft() }
        assertFalse(File(app.linux.chatFolder("my-website"), "old.draft").exists())
    }

    @Test fun showsWhereASearchFoundIt() {
        val id = "33333333-0000-4000-8000-000000000000"
        val long = (1..60).flatMap { listOf(line("user", words("Question $it")), line("assistant", words("Answer $it, with a few more words so it takes some room."))) }
        File(app.linux.projects, "chat-33333333").mkdirs()
        File(app.linux.chatFolder("chat-33333333").apply { mkdirs() }, "$id.jsonl").writeText((listOf(line("user", words("Plan a trip")), line("assistant", words("Take the early ferry to **Panjim** and stay near the river."))) + long).joinToString("\n") + "\n")
        shows("What should we work on?")
        rule.onNodeWithText("Search chats").performClick()
        rule.onNode(hasSetTextAction() and hasContentDescription("Search chats")).performTextInput("panjim")
        shows("early ferry to Panjim and stay"); both("c8-search")
        rule.onAllNodesWithText("early ferry to Panjim", substring = true).onFirst().performClick()
        rule.waitUntil(15_000) { app.chat?.id == id && rule.onAllNodesWithText("Take the early ferry", substring = true).fetchSemanticsNodes().isNotEmpty() && rule.onNodeWithText("Take the early ferry", substring = true).isDisplayed() }
        both("c9-landed")
    }

    @Test fun asksBeforeATaskIsDeleted() {
        shows("What should we work on?")
        val now = System.currentTimeMillis()
        rule.runOnUiThread {
            app.schedules.save(Task("1", "Morning news summary", "Summarise the news", 7, 30, (1..5).toSet(), "auto")); app.schedules.save(Task("2", "Weekly backup check", "Check", 21, 0, setOf(7), "default", on = false))
            app.schedules.save(Task("3", "Tidy up downloads", "Tidy", 9, 0, (1..7).toSet(), "auto"))
            app.schedules.ran("1", LastRun(now - 3_600_000, missed = false, "my-website", "old")); app.schedules.ran("3", LastRun(now - 7_200_000, missed = true))
            app.page = AgentApp.Page.Tasks
        }
        shows("Last run"); shows("Missed"); shows("Open chat"); shows("Next: "); shows("Switched off"); both("d1-tasks")
        rule.onNodeWithText("Morning news summary").performClick(); shows("How Claude works"); rule.onNodeWithText("Delete").performClick()
        shows("Delete this task?"); picture("d2-delete"); rule.onNodeWithText("Cancel").performClick()
        assertEquals(3, app.schedules.tasks.value.size)
        rule.onNodeWithText("Morning news summary").performClick(); shows("How Claude works"); rule.onNodeWithText("Delete").performClick()
        shows("Delete this task?"); rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(5_000) { app.schedules.tasks.value.map { it.id }.toSet() == setOf("2", "3") }; assertNull(app.schedules.last.value["1"])
        rule.onNodeWithText("Run now").performClick()
        rule.waitUntil(5_000) { app.page == null && app.chat!!.state.value.items.isNotEmpty() }
        assertFalse(app.schedules.last.value.getValue("3").missed)
    }

    @Test fun notesWhichTasksWereMissed() {
        val s = Schedules(app)
        // The next 9 o'clock, as saving a task goes by the real time: this has to work at any time of day.
        val nine = ZonedDateTime.now().withHour(9).withMinute(0).withSecond(0).withNano(0).let { if (it.isAfter(ZonedDateTime.now())) it else it.plusDays(1) }
        s.save(Task("n", "News", "Read", 9, 0, (1..7).toSet(), "auto"))
        s.arm(nine.minusHours(1)); val before = nine.minusMinutes(5).toInstant().toEpochMilli()
        assertNull("too early", s.claim("n", before))
        s.arm(nine.plusMinutes(3)); assertTrue("a little late is not missed", s.last.value.isEmpty())
        assertNotNull(s.claim("n", nine.plusMinutes(3).toInstant().toEpochMilli()))
        s.arm(nine.plusMinutes(3)); assertTrue(s.last.value.isEmpty()); assertNull("only once", s.claim("n", nine.plusMinutes(4).toInstant().toEpochMilli()))
        s.arm(nine.plusDays(2).plusHours(3))
        val missed = Schedules(app).last.value.getValue("n")
        assertTrue("the phone was off", missed.missed); assertEquals(nine.plusDays(1).toInstant().toEpochMilli(), missed.time)
        s.save(Task("n", "News", "Read", 10, 0, (1..7).toSet(), "auto")); assertEquals("a new time starts over", missed, s.last.value["n"])
    }

    @Test fun takesBackWhatWasAllowed() {
        shows("What should we work on?")
        val f = File(app.linux.projects, "my-website/.claude/settings.local.json").apply { parentFile!!.mkdirs() }
        f.writeText("""{"permissions":{"allow":["Bash(npm run:*)","WebFetch(domain:github.com)"],"additionalDirectories":["/root/shared"],"deny":["Read(.env)"]},"other":1}""")
        File(app.linux.projects.parentFile, ".claude").mkdirs(); File(app.linux.projects.parentFile, ".claude/settings.json").writeText("""{"permissions":{"allow":["WebSearch"]}}""")
        rule.runOnUiThread { app.inSettings = true }
        shows("Storage and backup"); rule.onNodeWithText("Claude").performClick()
        shows("Always allowed"); rule.onNodeWithText("Always allowed").performClick()
        shows("Everywhere"); shows("Searching the web"); shows("Every command that starts with npm run"); shows("Working in /root/shared"); both("d3-allowed")
        fun allowed() = JSONObject(f.readText()).getJSONObject("permissions").getJSONArray("allow").toString()
        rule.onNodeWithContentDescription("Delete Bash(npm run:*)").performClick()
        shows("Claude asks again"); gone("Every command that starts"); assertEquals("""["WebFetch(domain:github.com)"]""", allowed()); picture("d4-undo")
        assertEquals("the rest of the file stays", 1, JSONObject(f.readText()).getInt("other")); assertTrue(f.readText().contains(".env"))
        rule.onNodeWithText("Undo").performClick(); shows("Every command that starts with npm run"); assertTrue(allowed().contains("Bash(npm run:*)"))
    }

    @Test fun bringsBackASavedPrompt() {
        app.settings.setPrompts(listOf("Check my spelling", "Make it shorter"))
        shows("What should we work on?")
        rule.onNodeWithContentDescription("Add").performClick(); rule.onNodeWithText("Saved prompts").performClick()
        shows("Check my spelling"); rule.onAllNodesWithContentDescription("Delete prompt").onFirst().performClick()
        shows("Deleted"); assertEquals(listOf("Make it shorter"), app.settings.prompts.value); picture("d5-prompts")
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { app.settings.prompts.value == listOf("Check my spelling", "Make it shorter") }
    }

    @Test fun looksRightInAProject() {
        val saved = File(app.linux.chatFolder("budget-app").apply { mkdirs() }, "long.jsonl")
        fun at(l: String) = JSONObject(l).put("timestamp", "2026-12-24T10:15:00.000Z").toString()
        saved.writeText(at(line("user", words("Add a monthly spending chart to the overview page"))) + "\n" + at(line("assistant", words("The overview page has a **monthly spending chart** now.\n\n- It reads `data/months.json`\n- Tap a bar to see that month\n\nRun `./gradlew test` to check it. Want me to add a yearly view too?"))) + "\n")
        shows("What should we work on?"); rule.runOnUiThread { app.show(app.chats.past("budget-app", "long")) }
        shows("monthly spending chart"); shows("Opus 5.6"); both("e1-project")
        rule.onNodeWithContentDescription("Past chats").assertDoesNotExist()
        rule.onNodeWithContentDescription("More").performClick(); shows("Past chats"); picture("e2-project-menu", menu = true); rule.onNodeWithText("Find in chat").performClick(); rule.onNodeWithContentDescription("Close search").performClick()
        rule.onNodeWithContentDescription("Try again").performClick()
        shows("Save hello.txt?"); picture("e6-again")
        assertEquals(2, app.chat!!.state.value.items.count { it is com.agentdock.app.chat.UserItem })
    }

    @Test fun showsTheFilesByName() {
        for ((n, name) in listOf("goa-itinerary-final-version.pdf", "phone-comparison-table.html", "login-error-screenshot.png").withIndex()) {
            val p = "chat-0000001$n"
            File(app.linux.projects, p).mkdirs(); File(app.linux.projects, "$p/$name").writeText("x".repeat(48_000))
            File(app.linux.chatFolder(p).apply { mkdirs() }, "0000000$n-0000-4000-8000-000000000000.jsonl").writeText(line("user", words("Plan a 5 day trip to Goa with friends")) + "\n")
        }
        shows("What should we work on?"); rule.onNodeWithContentDescription("More").performClick(); shows("Terminal"); rule.onNodeWithText("Files").performClick()
        runCatching { shows("goa-itinerary") }.onFailure { picture("x-files"); throw it }; both("e3-files")
    }

    @Test fun showsTheStepsOfSettingUp() {
        shows("What should we work on?")
        val content = { c: @androidx.compose.runtime.Composable () -> Unit ->
            rule.runOnUiThread { (rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as androidx.compose.ui.platform.ComposeView)
                .setContent { com.agentdock.app.ui.AgentTheme(app.settings) { androidx.compose.material3.Surface { c() } } } }
        }
        content { com.agentdock.app.ui.LockScreen {} }; shows("AgentDock is locked"); both("e4-lock")
        File(app.filesDir, "linux/root/.agentdock-ready").delete(); app.linux.refresh()
        rule.runOnUiThread { app.chat = null }; content { com.agentdock.app.ui.AppScreen() }
        shows("Install Claude Code"); shows("Sign in"); both("e5-setup")
    }

    /** The pictures in the README: "SHOTS=folder ./gradlew :app:testDebugUnitTest --tests '*picturesForTheReadme'". */
    @Test fun picturesForTheReadme() {
        org.junit.Assume.assumeTrue(System.getenv("SHOTS") != null)
        val now = System.currentTimeMillis()
        fun chat(n: Int, title: String, vararg lines: String, hours: Int, folder: String = "chat-0000002$n") {
            File(app.linux.projects, folder).mkdirs()
            File(app.linux.chatFolder(folder).apply { mkdirs() }, "0000002$n-0000-4000-8000-000000000000.jsonl").apply {
                writeText((lines.toList() + JSONObject().put("type", "ai-title").put("aiTitle", title).toString()).joinToString("\n") + "\n"); setLastModified(now - hours * 3_600_000L) }
        }
        File(app.linux.chatFolder("my-website"), "old.jsonl").delete()
        chat(1, "Weekend in the mountains", line("user", words("Plan a weekend in the mountains")), line("assistant", words("Here is a plan.")), hours = 1)
        chat(2, "Monthly spending chart", JSONObject(line("user", words("Add a monthly spending chart to the overview page"))).toString(),
            JSONObject(line("assistant", words("The overview page has a **monthly spending chart** now.\n\n- It reads `data/months.json`\n- Tap a bar to see that month\n- Colours follow the phone's theme\n\n| Month | Spent |\n|---|---|\n| October | 412 |\n| November | 385 |\n\nWant me to add a yearly view too?")))
                .put("timestamp", java.time.Instant.ofEpochMilli(now).toString()).toString(), hours = 3, folder = "budget-app")
        chat(3, "Compare three phones", line("user", words("Compare three phones")), line("assistant", words("Done.")), hours = 7)
        chat(4, "Cover letter", line("user", words("Write a cover letter")), line("assistant", words("Done.")), hours = 30)
        chat(5, "New start page", line("user", words("Make a new start page")), line("assistant", words("Done.")), hours = 52, folder = "my-website")
        rule.runOnUiThread { app.settings.setSeedColor(com.agentdock.app.ui.APP_COLOURS.first { it.first == "Claude" }.second); app.chats.closeAll(); app.show(null) }
        dark(true)
        shows("What should we work on?"); shows("Cover letter"); picture("readme-new-chat")
        rule.onNodeWithContentDescription("Menu").performClick(); rule.waitForIdle(); picture("readme-menu")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle()
        rule.runOnUiThread { app.show(app.chats.past("budget-app", "00000022-0000-4000-8000-000000000000")) }; shows("yearly view"); picture("readme-past-chat")
        script = start + ask("Bash", command("cd /root/projects/my-website && rm -rf node_modules dist && git push --force origin main", "Clean up and push the site"))
        rule.runOnUiThread { app.show(null) }
        send("Clean the project and push it"); shows("Overwrites the history online"); picture("readme-permission")
    }
}
