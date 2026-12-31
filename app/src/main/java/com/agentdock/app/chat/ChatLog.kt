package com.agentdock.app.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime
import java.util.UUID

/** One thing shown in the chat. */
sealed interface Item { val key: String }
/** When Claude reads a waiting message: between two steps, once it is done with everything, or at once. */
enum class Wait { NEXT, LATER, NOW }
/** [pictures] are files to show. [queued] is a message Claude hasn't read yet; [uuid] is its name in Claude Code. One that waits for [Wait.LATER] is kept by the app. */
data class UserItem(
    override val key: String, val text: String, val photos: Int = 0, val pictures: List<String> = emptyList(),
    val queued: Boolean = false, val uuid: String = "", val wait: Wait = Wait.NEXT,
) : Item
/** [time] is when it was written (milliseconds), or 0 when that isn't known. */
data class TextItem(override val key: String, val text: String, val live: Boolean = false, val time: Long = 0) : Item
data class ThoughtItem(override val key: String, val text: String, val live: Boolean = false) : Item
/** Something Claude did. [result] stays null until it is finished; [steps] counts a helper agent's own steps. */
data class ToolItem(
    override val key: String, val name: String, val input: JSONObject, val result: String? = null, val failed: Boolean = false, val steps: Int = 0,
    val pictures: List<String> = emptyList(),
) : Item
data class NoticeItem(override val key: String, val text: String, val error: Boolean = false, val signIn: Boolean = false) : Item

/** Claude is waiting for an answer before it goes on. */
class Ask(val id: String, val tool: String, val input: JSONObject, val title: String, val suggestions: JSONArray?) {
    val isQuestion get() = tool == "AskUserQuestion"
    val isPlan get() = tool == "ExitPlanMode"
}

/** [efforts] is for models: how hard each can be told to think. */
class Choice(val value: String, val name: String, val hint: String, val efforts: List<String> = emptyList())

/** One of the account's usage limits. [percent] is how much is used, [resets] when it starts again (milliseconds), or null. */
data class Limit(val name: String, val percent: Int, val resets: Long?)

/** A message the person wants to write anew. Not [inTime]: Claude had read it already, so it stays. */
class Returned(val item: UserItem, val inTime: Boolean)

data class ChatState(
    val items: List<Item> = emptyList(),
    val asks: List<Ask> = emptyList(),
    val busy: Boolean = false,
    /** The saved messages are still being read. */
    val loading: Boolean = false,
    /** The newest messages are there; those before them are still being read. */
    val older: Boolean = false,
    val mode: String = "default",
    val model: String = "default",
    /** How hard Claude thinks: "default", or one of [Words.EFFORTS]. */
    val effort: String = "default",
    val models: List<Choice> = emptyList(),
    val commands: List<Choice> = emptyList(),
    /** Share of the 5-hour limit used, 0..100. The limit belongs to the account, so others count too. */
    val used: Int? = null,
    /** All limits, main ones first. Null until asked for, empty when there is nothing to show for this account. */
    val limits: List<Limit>? = null,
    /** Taken back to be changed, until the message box has it. */
    val returned: Returned? = null,
)

internal fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)
internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/**
 * Turns Claude Code's messages (stream-json, one JSON object per line) into what the chat shows.
 * Not thread safe: the owner guards it. [prefix] keeps the keys of a separately read chat apart.
 * [keep] stores a picture (base64) and gives its file.
 */
class ChatLog(private val prefix: String = "", private val keep: (String) -> String? = { null }) {
    private val items = ArrayList<Item>()
    private val asks = ArrayList<Ask>()
    private var next = 0
    private var messageId = ""
    /** Pieces that arrived bit by bit and still wait for their final version. */
    private val streaming = ArrayList<String>()
    var state = ChatState()
        private set

    fun update(change: (ChatState) -> ChatState) { state = change(state) }
    fun snapshot(): ChatState { state = state.copy(items = items.toList(), asks = asks.toList()); return state }

    /** How many of the first [items] came from [adopt]. */
    private var adopted = 0

    /** Puts the messages of a saved chat, read into [saved], before anything written since. Takes the place of what was adopted before. */
    fun adopt(saved: ChatLog) {
        items.subList(0, adopted).clear()
        items.addAll(0, saved.items)
        adopted = saved.items.size
        tools += saved.tools
    }

    /** The saved line being read: its pieces get the same keys each time, so a chat stays where it is while older messages arrive. */
    private var line = ""
    private val used = HashSet<String>()
    private fun key(kind: String): String {
        if (line.isNotEmpty()) for (n in 0..99) "$prefix$kind$line-$n".let { if (n >= piece && used.add(it)) { piece = n + 1; return it } }
        return "$prefix$kind${next++}"
    }
    private var piece = 0
    /** Names of the steps shown so far. */
    private val tools = HashSet<String>()
    /** A picture that was kept is no longer there. */
    internal var lost = false
        private set
    /** Number of messages and texts. */
    internal fun said() = items.count { it is UserItem || it is TextItem }
    private fun replace(key: String, change: (Item) -> Item): Boolean {
        val i = items.indexOfLast { it.key == key }
        if (i >= 0) items[i] = change(items[i])
        return i >= 0
    }

    fun user(text: String, photos: Int = 0, pictures: List<String> = emptyList(), uuid: String = ""): UserItem {
        val item = UserItem(key("u"), text, photos, pictures, queued = state.busy && uuid.isNotEmpty(), uuid = uuid)
        items += item
        state = state.copy(busy = true)
        return item
    }

    fun notice(text: String, error: Boolean = false, signIn: Boolean = false) { items += NoticeItem(key("n"), text, error, signIn) }

    private val cancels = HashMap<String, String>()
    /** With [edit] the message comes back in [ChatState.returned]. */
    fun askCancel(requestId: String, uuid: String, edit: Boolean = false) { cancels[requestId] = uuid; if (edit) edits += uuid }
    private val edits = HashSet<String>()
    private fun remove(i: Int) { val item = items.removeAt(i) as UserItem; if (edits.remove(item.uuid)) state = state.copy(returned = Returned(item, true)) }
    fun gotReturned() { state = state.copy(returned = null) }

    private val holds = HashMap<String, String>()
    /** Claude Code is asked to give a message back, so it can wait here until everything else is done. */
    fun askHold(requestId: String, uuid: String) { holds[requestId] = uuid }

    private val due = ArrayList<UserItem>()
    /** Kept messages whose turn has come. The owner sends them. */
    fun takeDue(): List<UserItem> = due.toList().also { due.clear() }

    private fun waiting(uuid: String) = items.indexOfLast { it is UserItem && it.queued && it.uuid == uuid }

    /** Claude Code drops a message with a name it has seen before, so one that was given back gets a new name. */
    private fun again(item: UserItem) = item.copy(queued = false, wait = Wait.NEXT, uuid = UUID.randomUUID().toString())

    /** Claude is done: the first kept message starts the next turn. */
    private fun release(): Boolean {
        val i = items.indexOfFirst { it is UserItem && it.wait == Wait.LATER }
        if (i < 0) return false
        val item = again(items.removeAt(i) as UserItem)
        items += item
        due += item
        state = state.copy(busy = true)
        return true
    }

    /** Takes a kept message out; false when it isn't kept here. */
    fun drop(uuid: String, edit: Boolean = false): Boolean {
        val i = items.indexOfFirst { it is UserItem && it.wait == Wait.LATER && it.uuid == uuid }
        if (i < 0) return false
        if (edit) edits += uuid
        remove(i)
        return true
    }

    /** What to do so Claude reads a message at once: send [send] if there is one, then stop the running step if [stop]. */
    class Now(val send: UserItem?, val stop: Boolean)

    fun readNow(uuid: String): Now? {
        val i = waiting(uuid)
        if (i < 0) return null
        val item = items[i] as UserItem
        if (item.wait == Wait.NOW) return null
        val busy = state.busy
        if (item.wait != Wait.LATER) { items[i] = item.copy(wait = Wait.NOW); return Now(null, busy) }
        val fresh = again(item)
        if (busy) items[i] = fresh.copy(queued = true, wait = Wait.NOW)
        else { items.removeAt(i); items += fresh; state = state.copy(busy = true) }
        return Now(fresh, busy)
    }

    /** Claude has read a waiting message: it moves to where the conversation is now. */
    private fun read(uuid: String) {
        val i = waiting(uuid)
        if (i >= 0 && (items[i] as UserItem).wait != Wait.LATER) items += (items.removeAt(i) as UserItem).copy(queued = false, wait = Wait.NEXT)
    }

    private fun nothingWaits() = items.forEachIndexed { i, it -> if (it is UserItem && it.queued && it.wait != Wait.LATER) items[i] = it.copy(queued = false, wait = Wait.NEXT) }

    private val modesAsked = HashMap<String, String>()

    /** Shows the new mode at once; if Claude Code refuses it (see [accept]), the old one comes back. */
    fun askMode(requestId: String, mode: String) {
        modesAsked[requestId] = state.mode
        state = state.copy(mode = mode)
    }

    private var usageAsked = ""

    fun askUsage(requestId: String) { usageAsked = requestId }

    fun answered(id: String) { asks.removeAll { it.id == id } }

    /** The program ended: nothing is live any more. */
    fun ended() {
        settle()
        nothingWaits()
        state = state.copy(busy = false)
    }

    private fun settle() {
        asks.clear()
        streaming.clear()
        items.forEachIndexed { i, it ->
            items[i] = when {
                it is TextItem && it.live -> it.copy(live = false)
                it is ThoughtItem && it.live -> it.copy(live = false)
                it is ToolItem && it.result == null -> it.copy(result = "", failed = true)
                else -> it
            }
        }
    }

    /** Takes one message. Returns a reply when Claude Code needs one the user has no part in. */
    fun accept(m: JSONObject): JSONObject? {
        when (m.str("type")) {
            "stream_event" -> if (m.isNull("parent_tool_use_id")) stream(m.optJSONObject("event") ?: return null)
            "assistant" -> assistant(m)
            "user" -> if (m.optBoolean("isReplay")) read(m.str("uuid")) else user(m)
            "result" -> result(m)
            "system" -> when (m.str("subtype")) {
                "init", "status" -> m.str("permissionMode").takeIf { it.isNotEmpty() }?.let { state = state.copy(mode = it) }
                "compact_boundary" -> notice("Earlier messages were summarised to make room")
                "local_command_output" -> m.str("content").takeIf { it.isNotBlank() }?.let { items += TextItem(key("t"), it, time = System.currentTimeMillis()) }
            }
            "rate_limit_event" -> m.optJSONObject("rate_limit_info")?.optJSONObject("unifiedWindows")?.optJSONObject("five_hour")
                ?.optDouble("utilization", -1.0)?.takeIf { it >= 0 }?.let { state = state.copy(used = Math.round(it * 100).toInt()) }
            "control_request" -> return request(m)
            "control_cancel_request" -> answered(m.str("request_id"))
            "control_response" -> m.optJSONObject("response")?.let { r ->
                cancels.remove(r.str("request_id"))?.let { uuid ->
                    val i = items.indexOfFirst { it is UserItem && it.uuid == uuid }
                    if (r.optJSONObject("response")?.optBoolean("cancelled") == true) { if (i >= 0) remove(i) }
                    else if (!drop(uuid)) {
                        if (edits.remove(uuid) && i >= 0) state = state.copy(returned = Returned(items[i] as UserItem, false))
                        read(uuid)
                    }
                    return null
                }
                holds.remove(r.str("request_id"))?.let { uuid ->
                    val i = waiting(uuid)
                    if (r.optJSONObject("response")?.optBoolean("cancelled") != true) read(uuid)
                    else if (i >= 0) { items[i] = (items[i] as UserItem).copy(wait = Wait.LATER); if (!state.busy) release() }
                    return null
                }
                val before = modesAsked.remove(r.str("request_id"))
                if (before != null && r.str("subtype") == "error") {
                    notice("${Words.mode(state.mode)} mode isn't available with this model or account, so it's back to ${Words.mode(before)}.")
                    state = state.copy(mode = before)
                }
                if (usageAsked.isNotEmpty() && r.str("request_id") == usageAsked) {
                    usageAsked = ""
                    val got = limits(r.optJSONObject("response"))
                    // One failed look keeps the numbers from the last one.
                    state = state.copy(limits = got.ifEmpty { state.limits.orEmpty() },
                        used = got.firstOrNull { it.name == FIVE_HOURS }?.percent ?: state.used)
                } else r.optJSONObject("response")?.let(::hello)
            }
        }
        return null
    }

    /** The answer to our "initialize": which models and /commands there are. */
    private fun hello(r: JSONObject) {
        // The mode it really started in: Auto, for one, falls back to asking where it isn't available.
        if (modesAsked.isEmpty()) r.str("current_permission_mode").takeIf { it.isNotEmpty() }?.let { state = state.copy(mode = it) }
        r.optJSONArray("models")?.objects()?.let { l ->
            state = state.copy(models = l.map { Choice(it.str("value"), it.str("displayName"), it.str("description"),
                it.optJSONArray("supportedEffortLevels")?.let { e -> (0 until e.length()).map(e::optString) }.orEmpty()) })
        }
        r.optJSONArray("commands")?.objects()?.let { l ->
            state = state.copy(commands = l.map { Choice(it.str("name"), "/" + it.str("name"), it.str("description")) })
        }
    }

    private fun request(m: JSONObject): JSONObject? {
        val r = m.optJSONObject("request") ?: return null
        val id = m.str("request_id")
        if (r.str("subtype") != "can_use_tool") {
            return JSONObject().put("type", "control_response")
                .put("response", JSONObject().put("subtype", "error").put("request_id", id).put("error", "Not supported by this app"))
        }
        val suggestions = if (r.optBoolean("suppress_always_allow_rule")) null else r.optJSONArray("permission_suggestions")
        asks += Ask(id, r.str("tool_name"), r.optJSONObject("input") ?: JSONObject(),
            r.str("title").ifEmpty { r.str("display_name").ifEmpty { r.str("tool_name") } }, suggestions?.takeIf { it.length() > 0 })
        return null
    }

    private fun stream(e: JSONObject) {
        val k = "$messageId:${e.optInt("index")}"
        when (e.str("type")) {
            "message_start" -> messageId = e.optJSONObject("message")?.str("id").orEmpty()
            "content_block_start" -> {
                val b = e.optJSONObject("content_block") ?: return
                if (b.str("type") == "tool_use") tool(b)
            }
            "content_block_delta" -> {
                val d = e.optJSONObject("delta") ?: return
                val text = d.str("text")
                val thought = d.str("thinking")
                if (text.isNotEmpty()) grow(k, { TextItem(k, text, live = true) }) { (it as TextItem).copy(text = it.text + text) }
                if (thought.isNotEmpty()) grow(k, { ThoughtItem(k, thought, live = true) }) { (it as ThoughtItem).copy(text = it.text + thought) }
            }
        }
    }

    private fun grow(key: String, first: () -> Item, more: (Item) -> Item) {
        if (key in streaming) replace(key, more) else { items += first(); streaming += key }
    }

    private fun tool(b: JSONObject) {
        val id = b.str("id")
        val input = b.optJSONObject("input") ?: JSONObject()
        // Looked for only when it is there: a long chat has thousands.
        if (tools.add(id) || !replace(id) { (it as ToolItem).copy(input = input) }) items += ToolItem(id, b.str("name"), input)
    }

    private fun assistant(m: JSONObject) {
        val content = m.optJSONObject("message")?.optJSONArray("content")?.objects().orEmpty()
        val parent = m.str("parent_tool_use_id")
        if (parent.isNotEmpty()) { // A helper agent's own step: only count it.
            val steps = content.count { it.str("type") == "tool_use" }
            replace(parent) { (it as? ToolItem)?.copy(steps = it.steps + steps) ?: it }
            return
        }
        val error = m.str("error")
        for (b in content) when (b.str("type")) {
            "text" -> {
                val text = b.str("text")
                if (error.isNotEmpty() || m.optBoolean("isApiErrorMessage")) {
                    val signIn = error == "authentication_failed"
                    notice(if (signIn) "You're not signed in to Claude yet." else text, error = true, signIn = signIn)
                } else finish(text, { it is TextItem }) { TextItem(it, text, time = time(m)) }
            }
            "thinking" -> finish(b.str("thinking"), { it is ThoughtItem }) { ThoughtItem(it, b.str("thinking")) }
            "tool_use" -> tool(b)
        }
    }

    /** Swaps a piece that was growing for its final version, or adds it when it wasn't shown yet. */
    private fun finish(text: String, same: (Item) -> Boolean, make: (String) -> Item) {
        val growing = streaming.firstOrNull { k -> items.lastOrNull { it.key == k }?.let(same) == true }
        if (growing != null) {
            streaming -= growing
            replace(growing) { old ->
                when {
                    text.isNotBlank() -> make(growing)
                    old is TextItem -> old.copy(live = false)
                    old is ThoughtItem -> old.copy(live = false)
                    else -> old
                }
            }
        } else if (text.isNotBlank()) items += make(key("t"))
    }

    private fun user(m: JSONObject) {
        if (m.str("parent_tool_use_id").isNotEmpty()) return
        val content = m.optJSONObject("message")?.optJSONArray("content")?.objects().orEmpty()
        for (b in content) when (b.str("type")) {
            "tool_result" -> {
                val result = plain(b.opt("content"))
                replace(b.str("tool_use_id")) {
                    (it as? ToolItem)?.copy(result = result, failed = b.optBoolean("is_error"),
                        pictures = (b.opt("content") as? JSONArray)?.let(::pictures).orEmpty()) ?: it
                }
                // What the person wrote with their no is a message like any other.
                if (b.optBoolean("is_error") && result.startsWith(NO)) items += UserItem(key("u"), result.removePrefix(NO))
            }
            "text" -> if (b.str("text").startsWith(INTERRUPTED)) notice("Stopped")
        }
    }

    private fun pictures(blocks: JSONArray) = blocks.objects().filter { it.str("type") == "image" }
        .mapNotNull { b ->
            b.str("kept").ifEmpty { null }?.also { if (!File(it).isFile) lost = true } ?: b.optJSONObject("source")?.str("data")?.takeIf { it.isNotEmpty() }?.let(keep)
        }

    private fun plain(c: Any?): String = when (c) {
        is String -> c
        is JSONArray -> c.objects().filter { it.str("type") != "image" }.joinToString("\n") { if (it.str("type") == "text") it.str("text") else "[${it.str("type")}]" }
        else -> ""
    }.take(MAX_RESULT)

    private fun result(m: JSONObject) {
        val turn = items.filterNot { it is UserItem && it.queued }.takeLastWhile { it !is UserItem }
        val aborted = m.str("terminal_reason").startsWith("aborted")
        if (m.optBoolean("is_error") && !aborted) {
            if (turn.none { it is NoticeItem && it.error }) {
                val why = m.optJSONArray("errors")?.let { e -> (0 until e.length()).joinToString("\n") { e.optString(it) } } ?: m.str("result")
                notice(why.ifBlank { "Something went wrong. Try sending it again." }, error = true)
            }
        } else if (!aborted && m.str("result").isNotBlank() && turn.none { it is TextItem }) {
            items += TextItem(key("t"), m.str("result"), time = System.currentTimeMillis()) // Answers to /commands come only here.
        }
        settle()
        // After a stop Claude Code counts none, but goes on with the messages that wait.
        val more = m.optInt("queued_turn_count") > 0 || aborted && items.any { it is UserItem && it.queued && it.wait != Wait.LATER }
        if (!more) nothingWaits()
        state = state.copy(busy = more)
        // After a stop or an error, kept messages stay for the person to decide.
        if (!more && !aborted && !m.optBoolean("is_error")) release()
    }

    /** Fills the chat from a saved one (Claude Code's own .jsonl file). */
    fun load(lines: Sequence<String>) {
        for (line in lines) take(line)
        done()
    }

    /** Takes one line of a saved chat. Returns what is needed to show it again, which can be taken in its place, or null when it shows nothing. */
    internal fun take(text: String): JSONObject? {
        if (!text.contains("\"message\"")) return null
        val whole = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (HIDDEN.any(whole::optBoolean)) return null
        val type = whole.str("type")
        if (type != "assistant" && type != "user") return null
        val m = shorter(whole)
        line = m.str("uuid"); piece = 0
        if (type == "assistant") assistant(m)
        else {
            user(m)
            typed(m)?.let { (text, photos) ->
                items += UserItem(key("u"), text, photos, if (photos == 0) emptyList() else m.optJSONObject("message")?.optJSONArray("content")?.let(::pictures).orEmpty())
            }
        }
        line = ""
        return m
    }

    /** After the last [take]. */
    internal fun done() {
        settle()
        state = state.copy(busy = false)
    }

    /** Only what the chat shows: pictures as files, results as short as they are shown, and nothing else Claude Code keeps for itself. */
    private fun shorter(m: JSONObject): JSONObject {
        fun JSONObject.only(vararg keys: String) = JSONObject().also { o -> keys.forEach { k -> if (!isNull(k)) o.put(k, get(k)) } }
        fun picture(b: JSONObject) = JSONObject().put("type", "image").put("kept", pictures(JSONArray().put(b)).firstOrNull())
        val content = m.optJSONObject("message")?.opt("content")
        val short = if (content !is JSONArray) content else JSONArray(content.objects().mapNotNull { b ->
            when (b.str("type")) {
                "text" -> b.only("type", "text")
                "thinking" -> b.only("type", "thinking")
                "tool_use" -> b.only("type", "id", "name", "input")
                "image" -> picture(b)
                "tool_result" -> {
                    val c = b.opt("content")
                    val all = JSONArray().put(JSONObject().put("type", "text").put("text", plain(c)))
                    if (c is JSONArray) c.objects().filter { it.str("type") == "image" }.forEach { all.put(picture(it)) }
                    b.only("type", "tool_use_id", "is_error").put("content", all)
                }
                else -> null
            }
        })
        return m.only("type", "uuid", "timestamp", "error", "isApiErrorMessage", "parent_tool_use_id").put("message", JSONObject().put("content", short))
    }

    companion object {
        /** Stands before what the person wrote when they said no to something. */
        internal const val NO = "The user said no to this and wrote: "
        /** Marks of saved lines that were never on the screen. */
        internal val HIDDEN = listOf("isSidechain", "isMeta", "isCompactSummary", "isVisibleInTranscriptOnly")
        private fun time(m: JSONObject) = runCatching { OffsetDateTime.parse(m.str("timestamp")).toInstant().toEpochMilli() }.getOrDefault(0L)
        private const val INTERRUPTED = "[Request interrupted by user"
        private const val MAX_RESULT = 6000
        private const val FIVE_HOURS = "5-hour limit"

        /** Reads the answer to "get_usage". */
        fun limits(r: JSONObject?): List<Limit> = r?.optJSONObject("rate_limits")?.optJSONArray("limits")?.objects().orEmpty().mapNotNull { l ->
            val percent = l.optDouble("percent", -1.0).takeIf { it >= 0 } ?: return@mapNotNull null
            val model = l.optJSONObject("scope")?.optJSONObject("model")?.str("display_name").orEmpty()
            val name = when (l.str("kind")) {
                "session" -> FIVE_HOURS
                "weekly_all" -> "Weekly limit"
                else -> (if (l.str("group") == "weekly") "Weekly limit" else "Limit") + if (model.isEmpty()) " (other)" else " for $model"
            }
            Limit(name, Math.round(percent).toInt(), runCatching { OffsetDateTime.parse(l.str("resets_at")).toInstant().toEpochMilli() }.getOrNull())
        }
        private val COMMAND = Regex("<command-name>(/?[^<]+)</command-name>")

        /** What the person typed in a saved user message, or null when the message was made by Claude Code itself. */
        fun typed(m: JSONObject): Pair<String, Int>? {
            val c = m.optJSONObject("message")?.opt("content")
            val blocks = (c as? JSONArray)?.objects().orEmpty()
            val text = if (c is String) c else blocks.filter { it.str("type") == "text" }.joinToString("\n") { it.str("text") }
            val photos = blocks.count { it.str("type") == "image" }
            COMMAND.find(text)?.let { return "/" + it.groupValues[1].trim().removePrefix("/") to 0 }
            val t = text.trim().removeSuffix(Spoken.TAG).trim()
            if (t.startsWith("<") && Regex("^<[a-z-]+>").containsMatchIn(t) || t.startsWith(INTERRUPTED)) return null
            return if (t.isEmpty() && photos == 0) null else t to photos
        }
    }
}
