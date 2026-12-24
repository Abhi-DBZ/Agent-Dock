package com.agentdock.app

import com.agentdock.app.chat.Block
import com.agentdock.app.chat.ChatLog
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.Doing
import com.agentdock.app.chat.ChatState
import com.agentdock.app.chat.Ask
import com.agentdock.app.chat.Markdown
import com.agentdock.app.chat.NoticeItem
import com.agentdock.app.chat.TextItem
import com.agentdock.app.chat.ToolItem
import com.agentdock.app.chat.UserItem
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
                assertEquals("Allow all edits", Words.always(a))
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
        assertEquals(TextItem(s.items[2].key, "Done", live = false), s.items[2])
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
}
