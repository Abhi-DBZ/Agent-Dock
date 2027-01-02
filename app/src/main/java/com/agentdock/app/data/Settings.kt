package com.agentdock.app.data

import android.content.Context
import com.agentdock.app.chat.Limit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** App preferences, exposed as StateFlows for Compose. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun int(key: String, def: Int) = MutableStateFlow(prefs.getInt(key, def))
    private fun bool(key: String, def: Boolean) = MutableStateFlow(prefs.getBoolean(key, def))
    private fun put(key: String, v: Int) = prefs.edit().putInt(key, v).apply()
    private fun put(key: String, v: Boolean) = prefs.edit().putBoolean(key, v).apply()

    // Appearance (DESIGN-GUIDE.md)
    private val _themeMode = int("themeMode", MODE_SYSTEM)
    private val _pureBlack = bool("pureBlack", false)
    private val _dynamicColor = bool("dynamicColor", true)
    private val _seedColor = int("seedColor", DEFAULT_SEED)
    private val _direction = int("direction", PORTRAIT)
    /** Which way round the app is held: [PORTRAIT], [LANDSCAPE] or [TURNS]. */
    val direction: StateFlow<Int> = _direction
    fun setDirection(v: Int) { _direction.value = v; put("direction", v) }
    private val _look = int("look", 0)
    private val _moving = bool("moving", true)
    /** The theme, as its place in [com.agentdock.app.ui.Skin]. */
    val look: StateFlow<Int> = _look
    /** Whether the background of a theme may move. */
    val moving: StateFlow<Boolean> = _moving
    fun setLook(v: Int) { _look.value = v; put("look", v) }
    fun setMoving(v: Boolean) { _moving.value = v; put("moving", v) }
    val themeMode: StateFlow<Int> = _themeMode
    val pureBlack: StateFlow<Boolean> = _pureBlack
    val dynamicColor: StateFlow<Boolean> = _dynamicColor
    val seedColor: StateFlow<Int> = _seedColor
    fun setThemeMode(v: Int) { _themeMode.value = v; put("themeMode", v) }
    fun setPureBlack(v: Boolean) { _pureBlack.value = v; put("pureBlack", v) }
    fun setDynamicColor(v: Boolean) { _dynamicColor.value = v; put("dynamicColor", v) }
    fun setSeedColor(v: Int) { _seedColor.value = v; put("seedColor", v); setDynamicColor(false) }

    // Terminal
    private val _textSize = int("textSize", 12)
    private val _keepOn = bool("keepOn", true)
    /** Terminal text size in sp. */
    val textSize: StateFlow<Int> = _textSize
    val keepOn: StateFlow<Boolean> = _keepOn
    fun setTextSize(v: Int) { val s = v.coerceIn(TEXT_SIZES); _textSize.value = s; put("textSize", s) }
    fun setKeepOn(v: Boolean) { _keepOn.value = v; put("keepOn", v) }

    // Chat
    private val _chatTextSize = int("chatTextSize", CHAT_TEXT_SIZE)
    /** Size of the messages in a chat, in sp. */
    val chatTextSize: StateFlow<Int> = _chatTextSize
    fun setChatTextSize(v: Int) { val s = v.coerceIn(CHAT_TEXT_SIZES); _chatTextSize.value = s; put("chatTextSize", s) }

    private val _cleanDays = int("cleanDays", 7)
    /** How old files must be for "Clean up", as the user last chose. */
    val cleanDays: StateFlow<Int> = _cleanDays
    fun setCleanDays(v: Int) { val s = v.coerceIn(CLEAN_DAYS); _cleanDays.value = s; put("cleanDays", s) }

    // Spoken conversations
    private fun text(key: String) = MutableStateFlow(prefs.getString(key, null).orEmpty())
    private val _voiceLanguage = text("voiceLanguage")
    private val _voice = text("voice")
    private val _voiceLabel = text("voiceLabel")
    private val _voiceSpeed = int("voiceSpeed", 100)
    private val _voiceAgain = bool("voiceAgain", true)
    private val _voiceWhole = bool("voiceWhole", true)
    /** The language spoken, such as "en-IN", or empty for the phone's. */
    val voiceLanguage: StateFlow<String> = _voiceLanguage
    /** Android's name of the voice that reads aloud, or empty for the phone's own. */
    val voice: StateFlow<String> = _voice
    /** What [voice] is called in the app. */
    val voiceLabel: StateFlow<String> = _voiceLabel
    /** In percent of the usual speed. */
    val voiceSpeed: StateFlow<Int> = _voiceSpeed
    /** Listen again by itself after each answer. */
    val voiceAgain: StateFlow<Boolean> = _voiceAgain
    private val _voicePause = int("voicePause", 1800)
    /** How long the user has to be silent, in milliseconds, before what was said is sent. */
    val voicePause: StateFlow<Int> = _voicePause
    fun setVoicePause(v: Int) { _voicePause.value = v; put("voicePause", v) }
    /** The app's own voice was offered, and the user wanted the phone's. */
    var voiceOffered: Boolean
        get() = prefs.getBoolean("voiceOffered", false)
        set(v) = put("voiceOffered", v)
    /** Read answers to the end, not only their first part. */
    val voiceWhole: StateFlow<Boolean> = _voiceWhole
    /** The voice belongs to its language, so that starts over. */
    fun setVoiceLanguage(v: String) { _voiceLanguage.value = v; prefs.edit().putString("voiceLanguage", v).apply(); setVoice("", "") }
    fun setVoice(v: String, label: String) { _voice.value = v; _voiceLabel.value = label; prefs.edit().putString("voice", v).putString("voiceLabel", label).apply() }
    fun setVoiceSpeed(v: Int) { _voiceSpeed.value = v; put("voiceSpeed", v) }
    fun setVoiceAgain(v: Boolean) { _voiceAgain.value = v; put("voiceAgain", v) }
    fun setVoiceWhole(v: Boolean) { _voiceWhole.value = v; put("voiceWhole", v) }

    // What a new chat starts with
    /** "default" (ask first), "acceptEdits" or "plan". */
    var chatMode: String
        get() = prefs.getString("chatMode", null) ?: "default"
        set(v) = prefs.edit().putString("chatMode", v).apply()
    /** A model name Claude Code knows, or "default". */
    var chatModel: String
        get() = prefs.getString("chatModel", null) ?: "default"
        set(v) = prefs.edit().putString("chatModel", v).apply()
    /** How hard Claude thinks, or "default" to leave it to Claude Code. */
    var chatEffort: String
        get() = prefs.getString("chatEffort", null) ?: "default"
        set(v) = prefs.edit().putString("chatEffort", v).apply()

    /** Chats kept at the top of the list, by id. */
    private val _pinned = MutableStateFlow(prefs.getStringSet("pinned", null).orEmpty().toSet())
    val pinned: StateFlow<Set<String>> = _pinned
    fun setPinned(v: Set<String>) { _pinned.value = v; prefs.edit().putStringSet("pinned", v).apply() }

    /** Requests kept to use again, newest first. */
    private val _prompts = MutableStateFlow(prefs.getString("prompts", null)?.let { t ->
        runCatching { JSONArray(t).let { a -> (0 until a.length()).map(a::getString) } }.getOrNull()
    }.orEmpty())
    val prompts: StateFlow<List<String>> = _prompts
    fun setPrompts(v: List<String>) { _prompts.value = v; prefs.edit().putString("prompts", JSONArray(v).toString()).apply() }

    /** The new chat that has something typed in it but nothing sent yet, as "project/id". */
    var unsent: String
        get() = prefs.getString("unsent", null).orEmpty()
        set(v) = prefs.edit().putString("unsent", v).apply()

    /** The names of saved chats, as [com.agentdock.app.chat.Chats] left them. */
    var titles: String
        get() = prefs.getString("titles", null) ?: "{}"
        set(v) = prefs.edit().putString("titles", v).apply()

    /** The account's limits as they were last seen, to show until newer ones arrive. One that has started again since is left out. */
    private val _limits = MutableStateFlow(prefs.getString("limits", null)?.let { t ->
        runCatching { JSONArray(t).let { a -> (0 until a.length()).map(a::getJSONObject) }.map { Limit(it.getString("name"), it.getInt("percent"), if (it.has("resets")) it.getLong("resets") else null) } }.getOrNull()
    }.orEmpty().filter { it.resets == null || it.resets > System.currentTimeMillis() })
    val limits: StateFlow<List<Limit>> = _limits
    fun setLimits(v: List<Limit>) {
        _limits.value = v
        prefs.edit().putString("limits", JSONArray(v.map { JSONObject().put("name", it.name).put("percent", it.percent).put("resets", it.resets) }).toString()).apply()
    }

    // Privacy
    private val _lock = bool("lock", false)
    private val _phoneFiles = bool("phoneFiles", false)
    /** Ask for fingerprint or screen lock when the app opens. */
    val lock: StateFlow<Boolean> = _lock
    /** Let Claude reach the phone's shared storage at /sdcard. */
    val phoneFiles: StateFlow<Boolean> = _phoneFiles
    fun setLock(v: Boolean) { _lock.value = v; put("lock", v) }
    fun setPhoneFiles(v: Boolean) { _phoneFiles.value = v; put("phoneFiles", v) }

    companion object {
        /** Teal, matches the icon. */
        const val DEFAULT_SEED = 0xFF00897B.toInt()
        const val PORTRAIT = 0
        const val LANDSCAPE = 1
        /** Turns with the phone. */
        const val TURNS = 2
        const val MODE_SYSTEM = 0
        const val MODE_LIGHT = 1
        const val MODE_DARK = 2
        val TEXT_SIZES = 7..24
        /** The size messages have in the design; other sizes scale from it. */
        const val CHAT_TEXT_SIZE = 16
        val CHAT_TEXT_SIZES = 12..28
        val CLEAN_DAYS = 2..365
    }
}
