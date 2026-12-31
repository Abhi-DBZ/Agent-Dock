package com.agentdock.app

import com.agentdock.app.chat.Block
import com.agentdock.app.chat.ChatLog
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.Doing
import com.agentdock.app.chat.FileNames
import com.agentdock.app.chat.Saved
import com.agentdock.app.chat.Heading
import com.agentdock.app.chat.Item
import com.agentdock.app.chat.ChatState
import com.agentdock.app.chat.Ask
import com.agentdock.app.chat.Markdown
import com.agentdock.app.chat.NoticeItem
import com.agentdock.app.chat.Spoken
import com.agentdock.app.chat.Steps
import com.agentdock.app.chat.TextItem
import com.agentdock.app.chat.ThoughtItem
import com.agentdock.app.chat.ToolItem
import com.agentdock.app.chat.UserItem
import com.agentdock.app.chat.Wait
import com.agentdock.app.chat.Words
import com.agentdock.app.data.Updates
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatTest {
    /** A real exchange with Claude Code 2.1.357: write a file, ask permission, answer "Done". */
    private val exchange = javaClass.getResource("/exchange.jsonl")!!.readText().trim().lines().map { JSONObject(it) }

    @Test fun showsARealExchange() {
        val log = ChatLog()
        log.user("Create hello.txt")
        var asked = 0
        for (m in exchange) {
            assertNull(log.accept(m))
            val s = log.snapshot()
            if (s.asks.isNotEmpty()) {
                asked++
                val a = s.asks.single()
                assertEquals("Save hello.txt?", Words.ask(a))
                assertEquals("Allow all edits", Words.always(a)?.title)
                assertNull((s.items.last() as ToolItem).result)
                assertTrue(s.busy)
                log.answered(a.id)
            }
        }
        val s = log.snapshot()
        assertEquals(1, asked)
        assertFalse(s.busy)
        assertEquals(11, s.used)
        assertEquals(3, s.models.size)
        assertEquals(3, s.items.size)
        assertTrue(s.items[0] is UserItem)
        val t = s.items[1] as ToolItem
        assertEquals("Wrote hello.txt", Words.step(t.name, t.input, done = true))
        assertFalse(t.failed)
        assertEquals(TextItem(s.items[2].key, "Done", live = false), (s.items[2] as TextItem).copy(time = 0))
        assertEquals(s.items.size, s.items.map { it.key }.toSet().size)
    }

    private fun json(s: String) = JSONObject(s.replace('\'', '"'))

    @Test fun growsTextAndSwapsInTheFinalVersion() {
        val log = ChatLog()
        log.user("hi")
        log.accept(json("{'type':'stream_event','parent_tool_use_id':null,'event':{'type':'message_start','message':{'id':'m1'}}}"))
        for (w in listOf("Hel", "lo")) log.accept(json("{'type':'stream_event','parent_tool_use_id':null,'event':{'type':'content_block_delta','index':0,'delta':{'type':'text_delta','text':'$w'}}}"))
        assertEquals("Hello", (log.snapshot().items.last() as TextItem).text)
        assertTrue((log.snapshot().items.last() as TextItem).live)
        log.accept(json("{'type':'assistant','parent_tool_use_id':null,'message':{'content':[{'type':'text','text':'Hello!'}]}}"))
        assertEquals(2, log.snapshot().items.size)
        assertEquals("Hello!", (log.snapshot().items.last() as TextItem).text)
    }

    @Test fun offersSignInOnlyOnce() {
        val log = ChatLog()
        log.user("hi")
        log.accept(json("{'type':'assistant','error':'authentication_failed','message':{'content':[{'type':'text','text':'Not logged in'}]}}"))
        log.accept(json("{'type':'result','subtype':'success','is_error':true,'terminal_reason':'api_error','result':'Not logged in'}"))
        val n = log.snapshot().items.filterIsInstance<NoticeItem>()
        assertEquals(1, n.size)
        assertTrue(n[0].signIn)
        assertFalse(log.snapshot().busy)
    }

    @Test fun goesBackWhenAModeIsRefused() {
        val log = ChatLog()
        log.accept(JSONObject("""{"type":"control_response","response":{"subtype":"success","request_id":"init","response":{"current_permission_mode":"acceptEdits"}}}"""))
        assertEquals("the mode Claude Code really started in", "acceptEdits", log.snapshot().mode)
        log.askMode("a", "auto")
        assertEquals("auto", log.snapshot().mode)
        log.accept(JSONObject("""{"type":"control_response","response":{"subtype":"error","request_id":"a","error":"no"}}"""))
        assertEquals("acceptEdits", log.snapshot().mode)
        assertTrue((log.snapshot().items.single() as NoticeItem).text.contains("back to Accept edits"))
        log.askMode("b", "plan")
        log.accept(JSONObject("""{"type":"control_response","response":{"subtype":"success","request_id":"b","response":{"mode":"plan"}}}"""))
        assertEquals("plan", log.snapshot().mode)
        assertEquals(1, log.snapshot().items.size)
    }

    @Test fun stoppingIsNotAnError() {
        val log = ChatLog()
        log.user("count")
        log.accept(json("{'type':'assistant','message':{'content':[{'type':'tool_use','id':'t1','name':'Bash','input':{'command':'sleep 9'}}]}}"))
        log.accept(json("{'type':'user','message':{'content':[{'type':'text','text':'[Request interrupted by user]'}]}}"))
        log.accept(json("{'type':'result','subtype':'error_during_execution','is_error':true,'terminal_reason':'aborted_streaming','errors':['x']}"))
        val items = log.snapshot().items
        assertEquals("Stopped", (items.last() as NoticeItem).text)
        assertTrue(items.none { it is NoticeItem && it.error })
        assertNotNull((items[1] as ToolItem).result)
    }

    @Test fun refusesRequestsItDoesNotKnowInsteadOfHanging() {
        val r = ChatLog().accept(json("{'type':'control_request','request_id':'q','request':{'subtype':'elicitation'}}"))!!
        assertEquals("error", r.getJSONObject("response").getString("subtype"))
        assertEquals("q", r.getJSONObject("response").getString("request_id"))
    }

    @Test fun readsASavedChatAndItsTitle() {
        val lines = listOf(
            "{'type':'mode','mode':'default'}",
            "{'type':'user','isMeta':true,'message':{'role':'user','content':'hidden'}}",
            "{'type':'user','message':{'role':'user','content':'Make a page'}}",
            "{'type':'assistant','message':{'content':[{'type':'tool_use','id':'a','name':'Write','input':{'file_path':'/x/index.html','content':'hi'}}]}}",
            "{'type':'user','message':{'role':'user','content':[{'type':'tool_result','tool_use_id':'a','content':[{'type':'text','text':'ok'}]}]}}",
            "{'type':'user','isSidechain':true,'message':{'role':'user','content':'helper'}}",
            "{'type':'user','message':{'role':'user','content':'<command-name>/cost</command-name>'}}",
            "{'type':'user','message':{'role':'user','content':'<system-reminder>x</system-reminder>'}}",
            "{'type':'assistant','message':{'content':[{'type':'text','text':'All done'}]}}",
        ).map { it.replace('\'', '"') }
        val saved = ChatLog("s").apply { load(lines.asSequence()) }
        val log = ChatLog().apply { user("next"); adopt(saved) }
        val items = log.snapshot().items
        assertEquals(listOf("Make a page", "/cost", "next"), items.filterIsInstance<UserItem>().map { it.text })
        assertEquals("ok", items.filterIsInstance<ToolItem>().single().result)
        assertEquals(items.size, items.map { it.key }.toSet().size)

        val f = File.createTempFile("chat", ".jsonl")
        try {
            f.writeText(lines.joinToString("\n"))
            assertEquals("Make a page", Chats.title(f))
            f.appendText("\n{\"type\":\"ai-title\",\"aiTitle\":\"Build a web page\"}")
            assertEquals("Build a web page", Chats.title(f))
            f.writeText(lines[0])
            assertNull(Chats.title(f))
        } finally { f.delete() }
    }

    @Test fun showsOnlyTheChangedLines() {
        val d = Words.change("a\nb\nc\nd\ne\nf", "a\nb\nc\nX\ne\nf")
        assertEquals(listOf(" b", " c", "-d", "+X", " e", " f"), d.map { "${it.sign}${it.text}" })
        assertEquals(listOf("+new"), Words.change("", "new\n").map { "${it.sign}${it.text}" })
    }

    @Test fun splitsMarkdown() {
        val b = Markdown.parse("# Title\nHello\nthere\n\n- one\n  more\n  - two\n1. first\n\n```kotlin\nval a = 1\n\nb()\n```\n| A | B |\n|---|:-:|\n| 1 | x \\| y |\n\n> note\n> two\n\n---\nend")
        assertEquals(Block.Heading(1, "Title"), b[0])
        assertEquals(Block.Para("Hello\nthere"), b[1])
        assertEquals(Block.Bullet(0, "\u2022", "one more"), b[2])
        assertEquals(Block.Bullet(1, "\u2022", "two"), b[3])
        assertEquals(Block.Bullet(0, "1.", "first"), b[4])
        assertEquals(Block.Code("kotlin", "val a = 1\n\nb()"), b[5])
        assertEquals(Block.Table(listOf(listOf("A", "B"), listOf("1", "x | y"))), b[6])
        assertEquals(Block.Quote("note\ntwo"), b[7])
        assertEquals(Block.Rule, b[8])
        assertEquals(Block.Para("end"), b[9])
        // Still arriving: an unfinished code block already shows as code.
        assertEquals(listOf(Block.Code("", "half")), Markdown.parse("```\nhalf"))
    }

    @Test fun readsReleasesOnlyFromThisProject() {
        val page = Updates.PAGE
        fun answer(url: String) = """{"tag_name":"v0.10","body":null,"assets":[{"name":"notes.txt"},{"name":"AgentDock-v0.10.apk","size":5,"digest":"sha256:ab","browser_download_url":"$url"}]}"""
        val r = Updates.parse(answer("$page/releases/download/v0.10/AgentDock-v0.10.apk"))!!
        assertEquals(listOf("0.10", "", "ab"), listOf(r.version, r.notes, r.sha256))
        assertNull(Updates.parse(answer("https://example.com/AgentDock-v0.10.apk")))
        val l = Updates.fromLink("$page/releases/tag/v0.10")!!
        assertEquals("0.10", l.version); assertEquals(r.url, l.url)
        assertNull(Updates.fromLink("$page/releases"))
        assertNull(Updates.fromLink("https://example.com/releases/tag/v0.10"))
        assertTrue(Updates.isNewer("0.10", "0.9"))
        assertTrue(Updates.isNewer("0.2.1", "0.2"))
        assertFalse(Updates.isNewer("0.2", "0.2"))
        assertFalse(Updates.isNewer("0.2", "0.10"))
    }

    @Test fun marksInlineStyles() {
        val s = Markdown.inline("Use `a*b*c` and **bold _both_** at [site](https://x.com/a) or https://y.com/b. snake_case_name 2*3*4")
        assertEquals("Use a*b*c and bold both at site or https://y.com/b. snake_case_name 2*3*4", s.joinToString("") { it.text })
        assertEquals(setOf(Markdown.Style.CODE), s.first { it.text == "a*b*c" }.styles)
        assertEquals(setOf(Markdown.Style.BOLD, Markdown.Style.ITALIC), s.first { it.text == "both" }.styles)
        assertEquals(listOf("https://x.com/a", "https://y.com/b"), s.mapNotNull { it.url })
    }

    @Test fun readsUsageAndKeepsItWhenALaterLookFails() {
        fun answer(id: String, rest: String) = json("{'type':'control_response','response':{'request_id':'$id',$rest}}")
        val log = ChatLog()
        assertNull(log.snapshot().limits)
        log.askUsage("a")
        log.accept(answer("a", "'subtype':'success','response':{'rate_limits_available':true,'rate_limits':{'limits':[{'kind':'session','group':'session','percent':9,'resets_at':'2026-12-24T18:10:00+00:00'}]}}"))
        val limit = log.snapshot().limits!!.single()
        assertEquals("5-hour limit", limit.name)
        assertEquals(9, log.snapshot().used)
        assertEquals(1_798_135_800_000L, limit.resets)
        log.askUsage("b")
        log.accept(answer("b", "'subtype':'error','error':'x'"))
        assertEquals(listOf(limit), log.snapshot().limits)
        val none = ChatLog().apply { askUsage("c"); accept(answer("c", "'subtype':'success','response':{'rate_limits':null}")) }
        assertEquals(emptyList<Any>(), none.snapshot().limits)
    }

    @Test fun tellsWhatAChatIsDoing() {
        assertNull(Doing.of(null, false))
        assertNull(Doing.of(ChatState(), false))
        assertEquals(Doing.DONE, Doing.of(null, true))
        assertEquals(Doing.WORKING, Doing.of(ChatState(busy = true), true))
        val ask = Ask("a", "Bash", JSONObject(), "Bash", null)
        assertEquals(Doing.WAITING, Doing.of(ChatState(busy = true, asks = listOf(ask)), false))
    }

    @Test fun keepsWaitingMessagesApart() {
        val log = ChatLog()
        log.user("first", uuid = "a")
        assertFalse((log.snapshot().items[0] as UserItem).queued)
        log.user("second", uuid = "b"); log.user("third", uuid = "c")
        assertTrue(log.snapshot().items.drop(1).all { (it as UserItem).queued })
        log.askCancel("r1", "b")
        log.accept(json("{'type':'control_response','response':{'subtype':'success','request_id':'r1','response':{'cancelled':true}}}"))
        assertEquals(listOf("first", "third"), log.snapshot().items.map { (it as UserItem).text })
        log.accept(json("{'type':'assistant','message':{'content':[{'type':'text','text':'Answer'}]}}"))
        log.accept(json("{'type':'result','result':'Answer','queued_turn_count':1}"))
        assertEquals("the answer isn't shown twice", 1, log.snapshot().items.count { it is TextItem })
        assertTrue(log.snapshot().busy)
        log.accept(json("{'type':'user','isReplay':true,'uuid':'c','message':{'role':'user','content':[{'type':'text','text':'third'}]}}"))
        val last = log.snapshot().items.last() as UserItem
        assertEquals("third", last.text); assertFalse(last.queued)
        log.askCancel("r2", "c")
        log.accept(json("{'type':'control_response','response':{'subtype':'success','request_id':'r2','response':{'cancelled':false}}}"))
        assertEquals("too late: it stays", "third", (log.snapshot().items.last() as UserItem).text)
    }

    private fun ChatLog.takenBack(id: String, yes: Boolean) = accept(json("{'type':'control_response','response':{'subtype':'success','request_id':'$id','response':{'cancelled':$yes}}}"))
    private fun ChatLog.mine() = snapshot().items.filterIsInstance<UserItem>()

    @Test fun keepsAMessageUntilClaudeIsDone() {
        val log = ChatLog()
        log.user("first", uuid = "a"); log.user("second", uuid = "b"); log.user("third", uuid = "c")
        log.askHold("r1", "b"); log.takenBack("r1", true)
        log.askHold("r2", "c"); log.takenBack("r2", true)
        assertEquals(listOf(Wait.LATER, Wait.LATER), log.mine().drop(1).map { it.wait })
        log.askHold("r3", "b"); log.takenBack("r3", false)
        assertEquals("a second tap changes nothing", Wait.LATER, log.mine()[1].wait)
        assertTrue(log.takeDue().isEmpty())
        log.accept(json("{'type':'result','result':'One','queued_turn_count':0}"))
        val due = log.takeDue().single()
        assertEquals("second", due.text); assertFalse(due.queued)
        assertFalse("Claude Code drops a name it has seen", due.uuid == "b")
        assertTrue("goes straight on", log.snapshot().busy)
        assertEquals("one at a time", listOf("third"), log.mine().filter { it.queued }.map { it.text })
        log.accept(json("{'type':'result','is_error':true,'errors':['Limit reached']}"))
        assertTrue(log.takeDue().isEmpty()); assertFalse(log.snapshot().busy)
        val kept = log.mine().single { it.queued }
        val now = log.readNow(kept.uuid)!!
        assertEquals("third", now.send!!.text); assertFalse("nothing to stop", now.stop); assertTrue(log.snapshot().busy)
        assertFalse(log.drop("b"))
    }

    @Test fun readsAMessageNow() {
        val log = ChatLog()
        log.user("first", uuid = "a"); log.user("second", uuid = "b"); log.user("third", uuid = "c")
        log.askHold("r1", "c"); log.takenBack("r1", true)
        val now = log.readNow("b")!!
        assertNull("Claude Code has it already", now.send); assertTrue(now.stop)
        assertNull("only once", log.readNow("b"))
        // As recorded: the stopped turn ends with nothing counted, then the message is read.
        log.accept(json("{'type':'result','is_error':true,'terminal_reason':'aborted_tools','queued_turn_count':0}"))
        assertTrue("still going", log.snapshot().busy); assertTrue(log.takeDue().isEmpty())
        log.accept(json("{'type':'user','isReplay':true,'uuid':'b','message':{'role':'user','content':'second'}}"))
        assertFalse(log.mine().single { it.text == "second" }.queued)
        val sent = log.readNow("c")!!
        assertTrue(sent.stop); assertEquals(sent.send!!.uuid, log.mine().single { it.text == "third" }.uuid)
        log.accept(json("{'type':'result','is_error':true,'terminal_reason':'aborted_tools','queued_turn_count':0}"))
        log.accept(json("{'type':'user','isReplay':true,'uuid':'${sent.send!!.uuid}','message':{'role':'user','content':'third'}}"))
        log.accept(json("{'type':'result','result':'Done','queued_turn_count':0}"))
        assertFalse(log.snapshot().busy); assertTrue(log.mine().none { it.queued })
    }

    @Test fun givesAWaitingMessageBackToEdit() {
        val log = ChatLog()
        log.user("One", uuid = "a")
        log.user("Two", photos = 1, pictures = listOf("/p"), uuid = "b"); log.user("Three", uuid = "c"); log.user("Four", uuid = "d"); log.user("Five", uuid = "e")
        fun texts() = log.snapshot().items.map { (it as UserItem).text }
        log.askCancel("1", "b", edit = true); log.takenBack("1", true)
        assertEquals("Two", log.snapshot().returned!!.item.text); assertEquals(listOf("/p"), log.snapshot().returned!!.item.pictures); assertTrue(log.snapshot().returned!!.inTime)
        assertEquals(listOf("One", "Three", "Four", "Five"), texts())
        log.gotReturned(); assertEquals(null, log.snapshot().returned)
        // Too late: it stays, and the person is told.
        log.askCancel("2", "c", edit = true); log.takenBack("2", false)
        assertFalse(log.snapshot().returned!!.inTime); assertTrue("Three" in texts())
        log.gotReturned()
        // One the app keeps itself comes back at once.
        log.askHold("3", "d"); log.takenBack("3", true)
        assertTrue(log.drop("d", edit = true)); assertEquals("Four", log.snapshot().returned!!.item.text)
        log.gotReturned()
        // Only cancelled: nothing comes back.
        log.askCancel("4", "e"); log.takenBack("4", true)
        assertEquals(null, log.snapshot().returned); assertFalse("Five" in texts())

        assertEquals("Hi\nyou" to listOf("attachments/a b.pdf", "attachments/c.txt"), Words.attached("Hi\nyou\n\nAttached files:\n- attachments/a b.pdf\n- attachments/c.txt"))
        assertEquals("" to listOf("attachments/a"), Words.attached("Attached files:\n- attachments/a"))
        assertEquals("Attached files: none" to emptyList<String>(), Words.attached("Attached files: none"))
    }

    @Test fun findsFileNamesInAnswers() {
        assertEquals("/root/projects/x/My Form - A B.pdf", FileNames.only("`/root/projects/x/My Form - A B.pdf`"))
        assertEquals("a.zip", FileNames.only("**`a.zip`**")); assertEquals("my file.docx", FileNames.only("[my file.docx](x.docx)"))
        assertEquals("/root/projects/x/a.csv", FileNames.only("/root/projects/x/a.csv"))
        for (no in listOf("See `a.zip`", "a.zip", "`npm install`", "`v2`", "https://a.com/b.pdf", "`a.zip` and `b.zip`", "", "`...`")) assertEquals(no, null, FileNames.only(no))
        assertEquals(listOf("a.zip", "/root/b.txt"), FileNames.all("Made `a.zip`, then /root/b.txt. Run `ls -l` or see https://x.com/tmp/c.pdf"))
        assertTrue(FileNames.isCode("Main.kt")); assertFalse(FileNames.isCode("Report.PDF")); assertFalse(FileNames.isCode("LICENSE"))
        assertEquals(listOf("One", "Two", "a", "b"), FileNames.lines(Markdown.parse("One\n\n- Two\n\n```\nx.pdf\n```\n\n| a | b |\n|---|---|")))
    }

    @Test fun showsPicturesOutsideTheSteps() {
        var n = 0
        fun look(path: String, failed: Boolean = false) = ToolItem("t${n++}", "Read", JSONObject().put("file_path", path), "ok", failed, pictures = listOf("kept-$path"))
        fun shown(vararg items: Item) = Steps.pictures(items.toList(), "/root/projects/x").keys.sorted()
        val a = look("/root/projects/x/out/a.png"); val b = look("out/b.png"); val again = look("/root/projects/x/out/b.png"); val mine = look("/root/projects/x/attachments/me.jpg"); val bad = look("c.png", true)
        assertEquals(listOf("t0", "t2"), shown(UserItem("u", "Draw"), a, b, again, mine, bad))
        assertEquals("the answer shows what is for the person", emptyList<String>(), shown(UserItem("u", "Draw"), a, b, again, TextItem("x", "Here:\n\n![One](out/a.png)\n")))
        assertEquals("also when it came first", emptyList<String>(), shown(UserItem("u", "Draw"), TextItem("x", "![Moving](wave.gif)"), a))
        assertEquals("one on the web is only a link", listOf("t0"), shown(UserItem("u", "Draw"), a, TextItem("x", "![One](https://x.com/a.png)")))
        assertEquals("a new version for the next message", listOf("t2"), shown(a, TextItem("x", "![One](/root/projects/x/out/a.png)\n![Two](out/b.png)"), UserItem("v", "Bigger"), again))
    }

    @Test fun showsFilesOutsideTheSteps() {
        var n = 0
        fun write(path: String, failed: Boolean = false) = ToolItem("t${n++}", "Write", JSONObject().put("file_path", path), "ok", failed)
        fun shown(vararg items: Item) = Steps.files(items.toList(), "/root/projects/x").toSortedMap().values.toList()
        val page = write("/root/projects/x/page.html"); val again = write("page.html"); val list = write("list.csv")
        val quiet = arrayOf(write("main.kt"), write("/tmp/note.txt"), write(".hidden/a.txt"), write("bad.txt", true))
        assertEquals(listOf("/root/projects/x/page.html", "/root/projects/x/list.csv"), shown(UserItem("u", "Make it"), page, again, list, *quiet))
        assertEquals("the answer has its card", listOf("/root/projects/x/list.csv"), shown(UserItem("u", "Make it"), page, list, TextItem("a", "It is in `page.html`")))
    }

    @Test fun putsStepsTogether() {
        var n = 0
        fun tool(name: String, vararg input: Pair<String, String>, failed: Boolean = false, result: String? = "ok") = ToolItem("t${n++}", name, JSONObject(input.toMap()), result, failed)
        fun look() = tool("Bash", "command" to "look $n", "description" to "Look at the build")
        val steps = listOf(tool("Edit", "file_path" to "/a/x.kt"), tool("Edit", "file_path" to "/a/x.kt"), tool("Write", "file_path" to "/a/y.kt"), look(), ThoughtItem("h", "Hm"),
            look(), look(), tool("Bash", "command" to "look", "description" to "Look at the build", failed = true), look())
        val items = listOf(UserItem("u", "Build it"), TextItem("a", "Yes")) + steps + TextItem("b", "Done") + tool("Bash", "command" to "x") + tool("ExitPlanMode") + tool("Read", "file_path" to "/a")
        val places = Steps.places(items)
        assertEquals("nothing is lost or moved", items, places.flatMap { it.items })
        assertEquals(listOf(1, 1, steps.size, 1, 1, 1, 1), places.map { it.items.size })
        assertEquals("the key stays while steps are added", "t0", places[2].key)
        assertEquals("5 commands, 2 files changed", Steps.summary(steps))
        assertEquals(listOf(2, 1, 1, 1, 2, 1, 1), Steps.runs(steps).map { it.size })
        assertEquals("1 step", Steps.summary(listOf(ThoughtItem("h", "Hm"), tool("TodoWrite"))))
        assertEquals("Thought about it", Steps.summary(listOf(ThoughtItem("h", "Hm"), ThoughtItem("i", "Hm"))))
        assertEquals("1 command, 1 file read and more", Steps.summary(listOf(look(), tool("Read", "file_path" to "/a"), tool("Grep"), tool("WebFetch"))))
    }

    @Test fun keepsPicturesAndReadsThemInText() {
        val log = ChatLog("s") { "file-$it" }
        log.load(sequenceOf("{'type':'user','message':{'role':'user','content':[{'type':'image','source':{'type':'base64','data':'AAA'}},{'type':'text','text':'look'}]}}",
            "{'type':'assistant','message':{'content':[{'type':'tool_use','id':'t','name':'Read','input':{'file_path':'/x.png'}}]}}",
            "{'type':'user','message':{'content':[{'type':'tool_result','tool_use_id':'t','content':[{'type':'image','source':{'type':'base64','data':'BBB'}}]}]}}").map { it.replace('\'', '"') })
        val items = log.snapshot().items
        assertEquals(listOf("file-AAA"), (items[0] as UserItem).pictures)
        assertEquals(listOf("file-BBB"), (items[1] as ToolItem).pictures)
        assertEquals(listOf(Block.Para("See:"), Block.Image("A cat", "/root/my cat.png")), Markdown.parse("See:\n![A cat](/root/my cat.png)"))
        assertTrue(Markdown.parse("Text with ![x](y.png) inside").single() is Block.Para)
    }

    @Test fun opensALongChatFromItsEnd() {
        val dir = java.nio.file.Files.createTempDirectory("chat").toFile()
        val f = File(dir, "c.jsonl"); val short = File(dir, "c.short")
        var kept = 0
        val keep = { data: String -> kept++; File(dir, "p$data").apply { writeText(data) }.path }
        fun l(s: String) = s.replace('\'', '"') + "\n"
        fun turn(n: Int) = l("{'type':'user','uuid':'u$n','message':{'role':'user','content':[{'type':'image','source':{'data':'$n'}},{'type':'text','text':'Ask $n'}]}}") +
            l("{'type':'assistant','uuid':'a$n','message':{'content':[{'type':'thinking','thinking':'Hm','signature':'${"x".repeat(500)}'},{'type':'text','text':'One $n'},{'type':'tool_use','id':'t$n','name':'Read','input':{'file_path':'/$n'}}]}}") +
            l("{'type':'user','uuid':'r$n','toolUseResult':'${"y".repeat(9000)}','message':{'content':[{'type':'tool_result','tool_use_id':'t$n','is_error':${n % 2 == 1},'content':[{'type':'text','text':'${"z".repeat(7000)}'},{'type':'image','source':{'data':'s$n'}}]}]}}")
        fun ChatLog.shown() = snapshot().items.map { i -> if (i is ToolItem) listOf(i.key, i.name, i.input.toString(), i.result, i.failed, i.pictures) else i }
        fun plain() = ChatLog("s", keep).apply { load(f.readLines().asSequence()) }.shown()
        f.writeText((0 until 40).joinToString("") { turn(it) })
        val before = f.readBytes()

        val (newest, whole) = Saved(f, keep).newest(first = 20_000)
        assertFalse(whole)
        val end = newest.shown()
        assertTrue("enough for a screen, but not all", newest.said() in 8..60)
        assertEquals("the same messages keep their names", plain().takeLast(end.size - 5), end.takeLast(end.size - 5))
        assertTrue(Saved(f, keep).newest().second)

        assertEquals(plain(), Saved(f, keep).all().shown())
        assertTrue("small", short.length() in 1..f.length() * 3 / 5)
        kept = 0
        assertEquals(plain().size, Saved(f, keep).all().shown().size); assertEquals("only plain() read the pictures again", 80, kept)

        // A step whose result came later, and a line still being written.
        val late = turn(40).lines()
        f.appendText(late[0] + "\n" + late[1] + "\n"); Saved(f, keep).all()
        f.appendText(late[2] + "\n" + late[0].replace("u40", "u41").replace("Ask 40", "Half"))
        assertEquals(plain(), Saved(f, keep).all().shown())
        f.appendText("\n"); val size = Saved(f, keep).all().shown()
        assertEquals(plain(), size)
        assertEquals("Claude Code's file is left alone", before.toList(), f.readBytes().take(before.size))

        // Whatever doesn't fit any more is made anew.
        File(dir, "p7").delete(); assertEquals(plain(), Saved(f, keep).all().shown()); assertTrue(File(dir, "p7").isFile)
        short.appendText("{\"cut"); assertEquals(plain(), Saved(f, keep).all().shown())
        f.writeText((50 until 95).joinToString("") { turn(it) }); assertEquals(plain(), Saved(f, keep).all().shown())
        f.writeText(turn(1)); assertEquals(plain(), Saved(f, keep).all().shown())

        // What was written since stays after the saved messages, whichever part of them is there.
        val log = ChatLog().apply { adopt(newest); user("next") }
        log.adopt(Saved(f, keep).all())
        assertEquals(listOf("Ask 1", "next"), log.snapshot().items.filterIsInstance<UserItem>().map { it.text })
        dir.deleteRecursively()
    }

    @Test fun readsOnlyWhatWasAddedToAChat() {
        val f = File.createTempFile("chat", ".jsonl")
        val hello = """{"type":"user","message":{"role":"user","content":"Hello thère"}}"""
        f.writeText(hello)
        val a = Heading.read(f, null)
        assertEquals("a last line without an end counts too", "Hello thère", a.title)
        f.appendText("\n" + """{"type":"ai-title","aiTitle":"Gree""")
        val b = Heading.read(f, a)
        assertEquals("half a line changes nothing", "Hello thère", b.title)
        f.appendText("""tings"}""" + "\n")
        val c = Heading.of(JSONObject(Heading.read(f, b).json().toString()))
        assertEquals("Greetings", c.title)
        // What was read is not looked at again: here it is made unreadable, with the line ends kept.
        val bytes = f.readBytes()
        f.writeBytes(ByteArray(bytes.size) { if (bytes[it] == 10.toByte()) 10 else 'x'.code.toByte() } + """{"type":"custom-title","customTitle":"Mine"}""".toByteArray())
        assertEquals("Mine", Heading.read(f, c).title)
        assertNull("read as a whole, nobody wrote in it", Heading.read(f, null).title)
        f.writeText(hello)
        assertEquals("a shorter file is read anew", "Hello thère", Heading.read(f, c).title)
        f.delete()
    }

    @Test fun looksOnlyInWhatWasWritten() {
        val f = File.createTempFile("chat", ".jsonl")
        try {
            f.writeText("{'type':'user','message':{'content':'Plan my holiday'}}\n{'type':'assistant','message':{'content':[{'type':'tool_use','id':'t','name':'Read','input':{'file_path':'/zebra'}},{'type':'text','text':'Try Lisbon'}]}}".replace('\'', '"'))
            fun found(q: String) = Chats.mention(f, q)?.let { it.text to it.text.substring(it.at) }
            assertEquals("Plan my holiday" to "holiday", found("HOLIDAY")); assertEquals("Try Lisbon" to "Lisbon", found("lisbon")); assertNull(found("zebra"))
            f.writeText(JSONObject().put("type", "user").put("message", JSONObject().put("content", "One two three four five six seven eight nine ten **eleven** twelve\nthirteen")).toString())
            assertEquals("\u2026six seven eight nine ten eleven twelve thirteen" to "eleven", found("eleven"))
        } finally { f.delete() }
    }

    @Test fun worksOutTheNextRun() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        fun at(d: Int, h: Int) = java.time.ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone) // The 25th is a Friday.
        val t = com.agentdock.app.data.Task("i", "n", "p", 9, 0, setOf(1, 5), "auto")
        assertEquals(at(25, 9), t.next(at(25, 8))); assertEquals(at(28, 9), t.next(at(25, 9))); assertNull(t.copy(days = emptySet()).next(at(25, 8)))
        assertEquals(listOf(t), com.agentdock.app.data.Task.list("[${t.json()}]")); assertTrue(com.agentdock.app.data.Task.list("broken").isEmpty())
    }

    @Test fun readsWhatGitSays() {
        val g = com.agentdock.app.data.GitHub
        for (u in listOf("https://github.com/a/b.git", "https://x@github.com/a/b", "git@github.com:a/b.git", "ssh://git@github.com/a/b/")) assertEquals("a/b", g.repo(u))
        for (u in listOf("https://github.com.evil.com/a/b", "https://evil.com/github.com/a/b", "https://github.com/a/b/c", "")) assertNull(g.repo(u))
        val s = g.status("## main...origin/main [ahead 2, behind 1]\n M app/a.kt\n?? .env\n")
        assertEquals("main", s.branch); assertEquals(2, s.ahead); assertEquals(1, s.behind); assertEquals(listOf("app/a.kt", ".env"), s.changes)
        assertEquals(0, g.status("## main...origin/main").ahead); assertNull(g.status("## feature/x").ahead); assertEquals("main", g.status("## No commits yet on main").branch)
        assertTrue(g.secret("x/.env")); assertTrue(g.secret("key/id_rsa")); assertFalse(g.secret(".env.example")); assertFalse(g.secret("Main.kt"))
    }

    @Test fun listsWhatChanged() {
        fun edit(key: String, path: String, old: String, new: String, failed: Boolean = false) =
            ToolItem(key, "Edit", JSONObject().put("file_path", path).put("old_string", old).put("new_string", new), "ok", failed)
        val all = Words.changes(listOf(edit("1", "/a/x.kt", "one", "two"), edit("2", "/a/x.kt", "", "three\nfour"), edit("3", "/a/y.kt", "a", "b", failed = true),
            ToolItem("4", "Write", JSONObject().put("file_path", "/a/z.txt").put("content", "hi\n"), "ok"), ToolItem("5", "Write", JSONObject().put("file_path", "/a/later.txt"))))
        assertEquals(listOf("/a/x.kt 3 1 false", "/a/z.txt 1 0 true"), all.map { "${it.path} ${it.added} ${it.removed} ${it.whole}" })

        val git = Words.gitChanges("diff --git a/app/a.kt b/app/a.kt\nindex 1..2 100644\n--- a/app/a.kt\n+++ b/app/a.kt\n@@ -1,2 +1,2 @@ fun x\n same\n-old\n+new\n--- not a header\n@@ -9 +9 @@\n-x\n\\ No newline at end of file\n+y\n" +
            "diff --git a/gone.txt b/gone.txt\ndeleted file mode 100644\n--- a/gone.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-bye\ndiff --git a/p.png b/p.png\nBinary files a/p.png and b/p.png differ\n")
        assertEquals(listOf("app/a.kt 2 3", "gone.txt 0 1", "p.png 0 0"), git.map { "${it.path} ${it.added} ${it.removed}" })
        assertTrue(Words.gitChanges("").isEmpty())
    }

    @Test fun noticesAPushAndReadsItsBuilds() {
        fun state(command: String, result: String?, failed: Boolean = false) = ChatState(busy = true, items = listOf(ToolItem("t", "Bash", JSONObject().put("command", command), result, failed)))
        for (c in listOf("git push", "cd app && git -C x push -q origin main; ls")) assertTrue(c, Chats.pushed(state(c, null), state(c, "")))
        assertFalse(Chats.pushed(state("git push", ""), state("git push", "")))
        assertFalse(Chats.pushed(state("git push", null), state("git push", "no", failed = true)))
        for (c in listOf("git status; echo push", "git log | grep push")) assertFalse(c, Chats.pushed(state(c, null), state(c, "")))

        val since = java.time.OffsetDateTime.parse("2026-12-25T03:00:00Z").toInstant().toEpochMilli()
        fun run(end: String?, at: String = "2026-12-25T03:10:00Z") = """{"status":"${if (end == null) "in_progress" else "completed"}","conclusion":${end?.let { "\"$it\"" }},"created_at":"$at","html_url":"https://github.com/a/b/$end"}"""
        fun ends(vararg runs: String) = com.agentdock.app.data.GitHub.outcome(JSONObject("{\"workflow_runs\":[${runs.joinToString(",")}]}"), since).first
        assertNull(ends()); assertNull("an old build isn't this push's", ends(run("success", "2026-12-24T03:10:00Z")))
        assertEquals("running", ends(run("success"), run(null))); assertEquals("failure", ends(run("success"), run("timed_out")))
        assertEquals("success", ends(run("success"), run("skipped"))); assertEquals("cancelled", ends(run("cancelled")))
    }

    @Test fun handsTheGitHubTokenOverUnseen() {
        val g = com.agentdock.app.data.GitHub
        fun run(input: String, script: String): String {
            val p = ProcessBuilder(g.WITH_ACCESS + listOf("/bin/bash", "-c", script, "x", "a b")).redirectErrorStream(true).start()
            p.outputStream.use { it.write(input.toByteArray()) }
            return p.inputStream.bufferedReader().readText().trim()
        }
        assertEquals("the rest of the input is left for the program", "secret|next|a b", run("secret\nnext\n", "read -r l; echo \"\$GH_TOKEN|\$l|\$1\""))
        fun ask(host: String, protocol: String = "https") = run("secret\nprotocol=$protocol\nhost=$host\n\n", "git credential fill")
        assertTrue(ask("github.com"), "password=secret" in ask("github.com"))
        for (h in listOf("evil.com", "github.com.evil.com")) assertFalse(h, "secret" in ask(h))
        assertFalse("secret" in ask("github.com", "http"))
        val about = g.about(com.agentdock.app.data.GitHub.Access("secret", "me", "1+me@users.noreply.github.com"))
        assertTrue("me <1+me@users.noreply.github.com>" in about); assertFalse("secret" in about)
    }

    @Test fun writesAChatAsText() {
        val t = com.agentdock.app.chat.ChatFile.text("Cake", listOf(UserItem("1", "How?", photos = 1), ToolItem("2", "Bash", JSONObject(), "x"), TextItem("3", "Like **this**"), TextItem("4", "Enjoy")))
        assertEquals("Cake\n\nYou:\n[1 picture]\nHow?\n\nClaude:\nLike **this**\n\nEnjoy\n", t)
    }

    @Test fun saysAnswersInSentences() {
        val text = "# Done \u2705\n\nI changed `/root/projects/a/main.kt` and **two** more, see https://x.com/a.\n\n- one\n- two\n\n```\nval a = 1\n```\n\n---\n\n| a | b |\n|---|---|\n| 1 | 2 |"
        assertEquals(listOf("Done", "I changed main.kt and two more, see a link.", "one", "two", "There is some code in the chat.", "There is a table in the chat."), Spoken.sentences(text))
        assertEquals(listOf("Yes. That works on every phone.", "Shall I push it?"), Spoken.sentences("Yes. That works on every phone. Shall I push it?"))
        assertTrue(Spoken.sentences("word ".repeat(400)).all { it.length <= 280 }); assertEquals(400, Spoken.sentences("word ".repeat(400)).sumOf { it.split(' ').size })
        // Whatever arrives, what was said already never changes.
        val long = "Let me check the build first. It takes a moment!\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\nAll **tests passed**. The file is `a.kt`. Good?"
        var before = emptyList<String>()
        for (n in 1..long.length) {
            val now = Spoken.sentences(long.take(n), live = true)
            assertEquals("after $n letters", before, now.take(before.size)); before = now
        }
        assertEquals(before, Spoken.sentences(long).take(before.size)); assertEquals("Let me check the build first.", before.first())
    }

    @Test fun readsOnlyWhatIsNew() {
        val asked = UserItem("1", "Hi")
        val old = listOf(TextItem("0", "Old answer."), asked)
        val r = Spoken.Reader(old)
        assertEquals(emptyList<String>(), r.next(old + TextItem("2", "Let me look at", live = true)))
        assertEquals(listOf("Let me look at the file first."), r.next(old + TextItem("2", "Let me look at the file first. It", live = true)))
        val now = old + TextItem("2", "Let me look at the file first. It is short.")
        assertEquals(listOf("It is short."), r.next(now)); assertEquals(emptyList<String>(), r.next(now))
        assertEquals(listOf("No connection"), r.next(now + NoticeItem("3", "No connection", error = true) + NoticeItem("4", "Stopped")))
        val cut = now + TextItem("5", "A long story that begins", live = true)
        r.next(cut); r.silence(cut)
        assertEquals("the rest of an answer that was interrupted stays unread", emptyList<String>(), r.next(now + TextItem("5", "A long story that begins here. And goes on.")))
        val part = Spoken.Reader(emptyList()) { false }
        val many = (1..9).joinToString(" ") { "This is sentence number $it of the long answer." }
        assertEquals("The rest is in the chat.", part.next(listOf(TextItem("6", many))).also { assertTrue(it.size in 4..7) }.last())
        assertEquals(emptyList<String>(), part.next(listOf(TextItem("7", many)))); part.turn()
        assertTrue(part.next(listOf(TextItem("8", many))).size > 1)
    }

    @Test fun tellsAnInterruptionFromAnEcho() {
        val saying = "The build passed, and the new version is ready to install."
        assertTrue(Spoken.echo("the build passed and the new", saying)); assertTrue(Spoken.echo("Version is ready.", saying))
        assertFalse(Spoken.echo("Wait, not the build", saying)); assertFalse(Spoken.echo("", saying))
        assertTrue(Spoken.interrupts("Stop.")); assertTrue(Spoken.interrupts("use the blue")); assertFalse(Spoken.interrupts("Hmm.")); assertFalse(Spoken.interrupts("The.")); assertFalse(Spoken.interrupts("uh, mm"))
        assertTrue(Spoken.onlyStop("Um, stop!")); assertTrue(Spoken.onlyStop("That's enough.")); assertFalse(Spoken.onlyStop("Stop the server"))
        fun m(t: String) = JSONObject().put("message", JSONObject().put("content", t))
        assertEquals("Hello" to 0, ChatLog.typed(m("Hello\n\n" + Spoken.TAG)))
    }

    @Test fun waitsUntilSomebodyIsFinished() {
        var patience = 1000
        val ear = com.agentdock.app.ui.Ear(piece = 100) { patience }
        fun hear(vararg v: Double) = v.map { ear.take(it.toFloat()).name }
        assertEquals("a short knock is no voice", listOf("NONE", "NONE", "NONE"), hear(0.9, 0.0, 0.9))
        assertEquals(listOf("START", "NONE", "NONE"), hear(0.9, 0.9, 0.4))
        assertEquals(listOf("NONE", "NONE", "NONE", "NONE", "PAUSE", "NONE"), hear(0.1, 0.1, 0.1, 0.1, 0.1, 0.1))
        assertEquals("going on after a pause", listOf("NONE"), hear(0.6)); assertTrue(ear.speaking)
        assertEquals("END", hear(*DoubleArray(10)).last()); assertFalse(ear.speaking)
        patience = 100; hear(0.9, 0.9)
        assertEquals("never shorter than a breath", "END", hear(*DoubleArray(6)).also { assertEquals(1, it.count { t -> t == "END" }) }.last())
    }

    @Test fun getsTheVoiceFiles() {
        val dir = java.nio.file.Files.createTempDirectory("voice").toFile()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        try {
            val packed = java.io.ByteArrayOutputStream()
            org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream(packed).use { z ->
                val w = com.agentdock.app.linux.Tar.Writer(z)
                for ((n, t) in listOf("m/README.md" to "no", "m/a.onnx" to "x".repeat(70_000), "m/../../b.bin" to "b")) w.add(n, '0', 420, 0, t.length.toLong(), body = t.byteInputStream())
                w.end()
            }
            val all = packed.toByteArray()
            com.agentdock.app.data.VoiceFiles.unpack(all.inputStream(), listOf("a.onnx", "b.bin"), dir)
            assertEquals(setOf("a.onnx", "b.bin"), dir.list()!!.toSet()); assertEquals(70_000L, File(dir, "a.onnx").length())
            assertTrue(runCatching { com.agentdock.app.data.VoiceFiles.unpack(all.inputStream(), listOf("c"), dir) }.isFailure)
            // Goes on where it stopped, and doesn't take a damaged file.
            val asked = ArrayList<Long>()
            var cutOff = true
            val files = com.agentdock.app.data.VoiceFiles(dir, scope) { _, from -> asked += from
                object : java.net.HttpURLConnection(java.net.URL("https://example.com")) {
                    override fun getResponseCode() = if (from > 0) 206 else 200
                    override fun getInputStream() = (if (cutOff) all.copyOf(100) else all.copyOfRange(from.toInt(), all.size)).inputStream()
                    override fun connect() = Unit; override fun disconnect() = Unit; override fun usingProxy() = false
                }
            }
            val sum = java.security.MessageDigest.getInstance("SHA-256").digest(all).joinToString("") { "%02x".format(it) }
            val to = File(dir, "x.tar.bz2")
            fun load(sha: String) = runCatching { files.load(com.agentdock.app.data.VoiceFiles.Source("u", all.size.toLong(), sha), to) {} }
            assertTrue(load(sum).isFailure); cutOff = false
            assertTrue(load(sum).isSuccess); assertEquals(listOf(0L, 100L), asked); assertTrue(all.contentEquals(to.readBytes()))
            to.delete(); assertTrue(load("0").isFailure); assertFalse(to.exists())
            assertTrue(com.agentdock.app.data.VoiceFiles.SOURCES.all { it.sha256.length == 64 && it.url.startsWith("https://github.com/k2-fsa/") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun pagesSeeOnlyTheirFolder() {
        val dir = java.nio.file.Files.createTempDirectory("page").toFile()
        try {
            val site = File(dir, "site").apply { mkdirs() }
            File(site, "index.html").writeText("x"); File(dir, "secret").writeText("x")
            java.nio.file.Files.createSymbolicLink(File(site, "out").toPath(), File(dir, "secret").toPath())
            assertEquals("index.html", com.agentdock.app.ui.pageFile(site, "/")?.name)
            assertNull(com.agentdock.app.ui.pageFile(site, "/../secret")); assertNull(com.agentdock.app.ui.pageFile(site, "/out"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun warnsAboutCommandsThatCantBeTakenBack() {
        fun risks(c: String) = com.agentdock.app.chat.Risks.of(c).map { it.title + if (it.about.isEmpty()) "" else ": " + it.about }
        assertEquals(listOf("Deletes files: node_modules, dist", "Overwrites the history online: origin, branch main"), risks("cd /root/x && rm -rf node_modules dist && git push --force origin main"))
        assertEquals(listOf("Runs something from the internet: example.com"), risks("curl -fsSL https://example.com/install.sh | bash"))
        assertEquals(listOf("Runs something from the internet: example.com"), risks("bash <(curl -s https://example.com/a.sh)"))
        assertEquals(listOf("Deletes files: build"), risks("find build -name '*.tmp' -delete"))
        assertEquals(listOf("Throws away changes"), risks("git -C site reset --hard"))
        assertEquals(listOf("Deletes a branch online: origin, branch old"), risks("git push origin --delete old"))
        assertEquals(listOf("Deletes files: a.txt"), risks("FOO=1 sudo /bin/rm a.txt"))
        for (safe in listOf("git push origin main", "ls -la && npm run build", "echo done > rm.txt", "git reset file.txt", "npm rm-cache", "curl https://example.com -o a.html", "git restore --staged a.txt", "grep -rf words.txt ."))
            assertEquals(safe, emptyList<String>(), risks(safe))
        val c = "ls && rm -rf dist"
        assertEquals("the words that do it are marked", listOf("rm", "-rf"), com.agentdock.app.chat.Risks.of(c).single().parts.map(c::substring))
    }

    @Test fun saysWhatAlwaysMeans() {
        fun ask(command: String, vararg s: String) = com.agentdock.app.chat.Ask("1", "Bash", JSONObject().put("command", command), "", org.json.JSONArray(s.map { json(it) }))
        val rule = "{'type':'addRules','behavior':'allow','destination':'localSettings','rules':[{'toolName':'Bash','ruleContent':'npm run:*'}]}"
        val a = Words.always(ask("npm run build", rule))!!
        assertEquals("Always allow in this project" to listOf("Every command that starts with `npm run`"), a.title to a.covers)
        assertEquals("Always allow in this chat", Words.always(ask("npm run build", rule), quick = true)!!.title)
        assertNull("not for something that can't be taken back", Words.always(ask("rm -rf dist", rule)))
        assertNull(Words.always(ask("ls")))
        fun says(t: String, c: String = "") = com.agentdock.app.chat.Rules.says(t, c)
        assertEquals("Every command, without exception", says("Bash")); assertEquals("Only the command `ls -la`", says("Bash", "ls -la"))
        assertEquals("Changing any file", says("Edit")); assertEquals("Reading files in `/root/x/**`", says("Read", "//root/x/**"))
        assertEquals("Opening pages of `github.com`", says("WebFetch", "domain:github.com")); assertEquals("Using read page", says("mcp__web__read_page"))
    }

    @Test fun showsWhatWasWrittenWithANo() {
        val log = ChatLog()
        log.user("Tidy up")
        log.accept(json("{'type':'assistant','message':{'id':'m','content':[{'type':'tool_use','id':'t','name':'Bash','input':{'command':'rm -r dist'}}]}}"))
        log.accept(json("{'type':'user','message':{'content':[{'type':'tool_result','tool_use_id':'t','is_error':true,'content':'${ChatLog.NO}Keep dist'}]}}"))
        assertEquals("Keep dist", (log.snapshot().items.last() as UserItem).text)
    }
}
