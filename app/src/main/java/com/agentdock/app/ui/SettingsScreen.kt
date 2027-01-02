package com.agentdock.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.agentdock.app.AgentApp
import com.agentdock.app.app
import com.agentdock.app.data.Backup
import com.agentdock.app.data.Settings
import com.agentdock.app.data.Update
import com.agentdock.app.data.VoiceFiles
import com.agentdock.app.linux.Part
import com.agentdock.app.linux.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The parts of the settings, by the name on their page.
private const val LOOK = "Look"
private const val CLAUDE = "Claude"
private const val VOICE = "Voice"
private const val GITHUB = "GitHub"
private const val PRIVACY = "Privacy"
private const val STORAGE = "Storage and backup"
private const val BATTERY = "Battery and screen"
private const val ABOUT = "About and updates"
/** What takes up the space, a page behind [STORAGE]. */
private const val FILES = "Storage"

private val PAUSES = listOf(1000, 1800, 3000, 5000)
private fun pauseName(ms: Int) = when (ms) { 1000 -> "1 second"; 1800 -> "2 seconds"; else -> "${ms / 1000} seconds" }
private val SPEEDS = listOf(80 to "Slow", 100 to "Normal", 125 to "Fast", 150 to "Very fast")
private val LANGUAGES = listOf("", "en-US", "en-GB", "en-IN", "hi-IN", "bn-IN", "gu-IN", "kn-IN", "ml-IN", "mr-IN", "pa-IN", "ta-IN", "te-IN", "ur-IN", "ar-EG", "de-DE", "es-ES", "es-MX",
    "fr-FR", "id-ID", "it-IT", "ja-JP", "ko-KR", "nl-NL", "pl-PL", "pt-BR", "ru-RU", "tr-TR", "uk-UA", "vi-VN", "zh-CN")
private fun languageName(tag: String) = if (tag.isEmpty()) "Same as the phone" else java.util.Locale.forLanguageTag(tag).displayName

internal fun isBatteryFree(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

/** Android's question whether the app may work in the background, or its page to change that when it is [free] already. */
@SuppressLint("BatteryLife")
internal fun openBattery(ctx: Context, free: Boolean) {
    val android = if (free) AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS else AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
    runCatching { ctx.startActivity(Intent(android, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (Session) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.app
    val s = app.settings
    val mode by s.themeMode.collectAsState()
    val direction by s.direction.collectAsState()
    val black by s.pureBlack.collectAsState()
    val look = Skin.of(s.look.collectAsState().value)
    val moving by s.moving.collectAsState()
    val dynamic by s.dynamicColor.collectAsState()
    val seed by s.seedColor.collectAsState()
    val chatTextSize by s.chatTextSize.collectAsState()
    val textSize by s.textSize.collectAsState()
    val keepOn by s.keepOn.collectAsState()
    val lock by s.lock.collectAsState()
    val phoneFiles by s.phoneFiles.collectAsState()
    val voiceLanguage by s.voiceLanguage.collectAsState()
    val voiceLabel by s.voiceLabel.collectAsState()
    val voiceId by s.voice.collectAsState()
    val voicePause by s.voicePause.collectAsState()
    val pack by app.voiceFiles.state.collectAsState()
    val ownVoice = remember(pack, voiceLanguage) { pack == VoiceFiles.State.Ready && english(s) }
    val voiceSpeed by s.voiceSpeed.collectAsState()
    val voiceAgain by s.voiceAgain.collectAsState()
    val voiceWhole by s.voiceWhole.collectAsState()
    val speed = SPEEDS.firstOrNull { it.first == voiceSpeed }?.second ?: "$voiceSpeed %"
    val update by app.updates.state.collectAsState()
    var showUpdate by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.updates.check(quiet = true) }
    if (showUpdate) UpdateDialog(update) { showUpdate = false }
    var dialog by remember { mutableStateOf("") }
    var batteryFree by remember { mutableStateOf(isBatteryFree(ctx)) }
    LifecycleResumeEffect(Unit) {
        batteryFree = isBatteryFree(ctx)
        onPauseOrDispose {}
    }
    var used by remember { mutableStateOf<Map<Part, Long>?>(null) }
    LaunchedEffect(Unit) { used = withContext(Dispatchers.IO) { app.linux.storage() } }
    val askFiles = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        s.setPhoneFiles(app.hasPhoneFiles())
        if (!app.hasPhoneFiles()) Toast.makeText(ctx, "Android didn't allow it, so this stays off", Toast.LENGTH_LONG).show()
    }
    val login by app.github.login.collectAsState()
    val forClaude by app.github.forClaude.collectAsState()
    val backup by app.backup.state.collectAsState()
    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { if (it != null) app.backup.save(it) }
    val restoreFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) app.backup.restore(it) }
    val wallpaper = dynamic && Build.VERSION.SDK_INT >= 31

    // Kept in the app, so coming back from the sign-in or the tasks leads here again.
    val page = app.settingsPage
    var query by remember { mutableStateOf("") }
    fun close() { if (page.isNotEmpty()) app.settingsPage = "" else if (query.isNotEmpty()) query = "" else onBack() }
    BackHandler { close() }
    val scroll = rememberScrollState()
    var storage by remember { mutableStateOf(false) }

    /** What is on each page. The search looks through all of them. */
    fun GroupScope.fill(page: String) {
        when (page) {
            LOOK -> {
                item(Lucide.Wallpaper, "Theme", null, find = "style retro classic terminal pixel game matrix", value = look.title) { dialog = "look" }
                if (look.turnsLight) item(Lucide.DarkMode, "Light or dark", null, find = "theme mode night", value = when (mode) {
                    Settings.MODE_LIGHT -> "Light"; Settings.MODE_DARK -> "Dark"; else -> "Follow system"
                }) { dialog = "theme" }
                if (look == Skin.MATRIX) toggle(Lucide.Repeat, "Moving background", "Code falls on the start page, and while Claude works", moving, find = "animation rain battery") { s.setMoving(it) }
                else toggle(Lucide.Contrast, "Pitch black", "Black background when the app is dark", black, find = "amoled oled dark") { s.setPureBlack(it) }
                if (look == Skin.CLASSIC) item(Lucide.Palette, "Colour", null, find = "color accent", value = if (wallpaper) "Wallpaper" else colourName(seed),
                    trailing = { ColourDot(if (wallpaper) MaterialTheme.colorScheme.primary else Color(seed)) }) { dialog = "colour" }
                number(Lucide.FormatSize, "Chat text size", chatTextSize, Settings.CHAT_TEXT_SIZES, find = "font messages", sample = {
                    ChatText { Text("Messages look like this", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }) { s.setChatTextSize(it) }
                number(Lucide.Terminal, "Terminal text size", textSize, Settings.TEXT_SIZES, find = "font", sample = {
                    Text("For the full terminal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }) { s.setTextSize(it) }
            }
            CLAUDE -> {
                item(Lucide.Login, "Sign in or switch account", "The Claude account this app uses", find = "login log out") { s.setLimits(emptyList()); onOpen(app.sessions.login()) } // Maybe another account, with limits of its own.
                item(Lucide.Schedule, "Scheduled tasks", "Claude works at the times you set") { app.page = AgentApp.Page.Tasks }
                item(Lucide.Shield, "Always allowed", "What Claude may do without asking", find = "permission rules commands") { app.page = AgentApp.Page.Allowed }
                item(Lucide.SystemUpdate, "Update Claude Code", "Get its newest version") { onOpen(app.sessions.update()) }
            }
            VOICE -> {
                item(Lucide.Voice, "Natural voice", if (pack == VoiceFiles.State.Ready) (if (ownVoice) "Works on your phone. Tap to remove it" else "Only for English, so it is not used now") else "Speak to interrupt, and a better voice. For English", find = "download engine interrupt",
                    value = when (val p = pack) {
                        VoiceFiles.State.Ready -> "On"; is VoiceFiles.State.Loading -> "Downloading, ${(p.part * 100).toInt()} %"; VoiceFiles.State.Unpacking -> "Unpacking"; is VoiceFiles.State.Failed -> "Not finished"; else -> "${VoiceFiles.SIZE / 1_000_000} MB"
                    }) { dialog = if (pack == VoiceFiles.State.Ready) "unpack" else "pack" }
                item(Lucide.Language, "Language you speak", if (ownVoice) null else "Your phone's own speech recognition listens", value = languageName(voiceLanguage), find = "microphone talk conversation") { dialog = "language" }
                item(Lucide.Speaker, "Claude's voice", null, value = voiceLabel.takeIf { it.isNotEmpty() && voiceId.startsWith(OwnSpeech.OWN) == ownVoice } ?: if (ownVoice) OwnSpeech.VOICES[0].second else "The phone's own", find = "speak sound talk read aloud") { dialog = "voice" }
                item(Lucide.Speed, "Speaking speed", null, value = speed, find = "voice fast slow") { dialog = "speed" }
                item(Lucide.Schedule, "Send after a pause of", "Longer gives you time to think", value = pauseName(voicePause), find = "voice silence wait early") { dialog = "pause" }
                toggle(Lucide.Repeat, "Listen again by itself", "After each answer. When off, tap to talk", voiceAgain, find = "voice conversation") { s.setVoiceAgain(it) }
                toggle(Lucide.Description, "Read the whole answer", "When off, only the first part is read aloud", voiceWhole, find = "voice speak") { s.setVoiceWhole(it) }
            }
            GITHUB -> {
                item(Lucide.CloudUpload, "Your account", null, value = login ?: "Not connected", find = "github token repository") { dialog = "github" }
                if (login != null) toggle(Lucide.SmartToy, "Claude can use GitHub", "Read, change and push all repositories your token covers", forClaude) { app.github.setForClaude(it) }
            }
            PRIVACY -> {
                toggle(Lucide.Fingerprint, "App lock", "Open with your fingerprint or screen lock", lock, find = "password pin") { on ->
                    if (on && !ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure)
                        Toast.makeText(ctx, "Set a screen lock on the phone first", Toast.LENGTH_LONG).show()
                    else s.setLock(on)
                }
                toggle(Lucide.FolderOpen, "Phone files", "Let Claude use photos and downloads", phoneFiles) { on ->
                    if (!on) s.setPhoneFiles(false) else dialog = "files"
                }
                item(Lucide.CloudOff, "Chats stay on this phone", "How your chats are kept") { dialog = "privacy" }
            }
            STORAGE -> {
                item(Lucide.Storage, "Storage", null, value = used?.let { Formatter.formatShortFileSize(ctx, it.values.sum()) } ?: "Counting", find = "space delete remove clean") { storage = true }
                item(Lucide.Backup, "Save a backup", "All chats and projects in one file", find = "export") { saveTo.launch("AgentDock-${java.time.LocalDate.now()}.tar.gz") }
                item(Lucide.Restore, "Restore a backup", "Adds only what is missing", find = "import") { restoreFrom.launch(arrayOf("*/*")) }
            }
            BATTERY -> {
                item(Lucide.BatteryChargingFull, "Battery use", if (batteryFree) null else "Tap to allow, or the phone may stop Claude in the background",
                    value = if (batteryFree) "Unrestricted" else "Optimised", find = "background") { openBattery(ctx, batteryFree) }
                toggle(Lucide.LightMode, "Keep screen on", "While a terminal is showing", keepOn) { s.setKeepOn(it) }
                item(Lucide.ScreenRotation, "Screen direction", null, find = "rotate rotation landscape portrait orientation", value = when (direction) {
                    Settings.LANDSCAPE -> "Landscape"; Settings.TURNS -> "Turn with phone"; else -> "Portrait"
                }) { dialog = "direction" }
            }
            ABOUT -> {
                item(Lucide.NewReleases, "App updates", when (val u = update) {
                    is Update.Checking -> "Checking"
                    is Update.Latest -> "You have the newest version"
                    is Update.Failed -> u.message
                    is Update.Available -> "Version ${u.release.version} is ready"
                    is Update.Downloading -> "Downloading"
                    Update.None -> "Tap to check"
                }) { if (releaseOf(update) != null) showUpdate = true else app.updates.check() }
                item(Lucide.Info, "AgentDock", null, value = app.version()) { dialog = "about" }
            }
        }
    }

    AnimatedContent(if (storage) FILES else page, Modifier.fillMaxSize(), transitionSpec = {
        fun depth(page: String) = when (page) { "" -> 0; FILES -> 2; else -> 1 }
        turn(depth(targetState) > depth(initialState))
    }, label = "settings") { page ->
        if (page == FILES) StorageScreen(used, onBack = { storage = false }, onRemoving = { app.settingsPage = ""; onBack() })
        else Scaffold(topBar = {
            TopAppBar(title = { Text(page.ifEmpty { "Settings" }) }, navigationIcon = {
                IconButton(onClick = { close() }) { Icon(Lucide.ArrowBack, "Back") }
            })
        }) { pad ->
            val inside = Modifier.fillMaxSize().padding(pad).imePadding()
            if (page.isEmpty()) Column(inside.verticalScroll(scroll).padding(horizontal = 12.dp).padding(bottom = 24.dp)) {
                SearchBar(query, "Search settings") { query = it }
                if (query.isNotBlank()) {
                    val found = listOf(LOOK, CLAUDE, VOICE, GITHUB, PRIVACY, STORAGE, BATTERY, ABOUT).associateWith { p -> GroupScope().apply { fill(p) }.rows.filter { it.fits(query) } }.filterValues { it.isNotEmpty() }
                    if (found.isEmpty()) Text("No setting has that in it", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    found.forEach { (name, lines) ->
                        Text(name, Modifier.padding(start = 8.dp, top = 12.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        lines.forEach { key(it.title) { Appear { it.show() } } }
                    }
                    return@Column
                }
                val size = used?.let { Formatter.formatShortFileSize(ctx, it.values.sum()) + " used" } ?: "Counting"
                val theme = when (mode) { Settings.MODE_LIGHT -> "Light"; Settings.MODE_DARK -> "Dark"; else -> "Follows system" }
                PageRow(Lucide.Palette, LOOK, listOfNotNull(if (look == Skin.CLASSIC) null else look.title, if (look.turnsLight) theme else null, if (black && look != Skin.MATRIX && (mode != Settings.MODE_LIGHT || !look.turnsLight)) "pitch black" else null, "text size $chatTextSize").joinToString(", ")) { app.settingsPage = LOOK }
                PageRow(Lucide.SmartToy, CLAUDE, "Account, scheduled tasks, updates") { app.settingsPage = CLAUDE }
                PageRow(Lucide.Voice, VOICE, listOf(languageName(voiceLanguage), "$speed speed").joinToString(", ")) { app.settingsPage = VOICE }
                PageRow(Lucide.CloudUpload, GITHUB, if (login == null) "Not connected" else if (forClaude) "Connected, Claude can use it" else "Connected, off for Claude") { app.settingsPage = GITHUB }
                PageRow(Lucide.Lock, PRIVACY, "App lock ${if (lock) "on" else "off"}, phone files ${if (phoneFiles) "on" else "off"}") { app.settingsPage = PRIVACY }
                PageRow(Lucide.Storage, STORAGE, size) { app.settingsPage = STORAGE }
                PageRow(Lucide.BatteryChargingFull, BATTERY, if (batteryFree) "Unrestricted" else "The phone may stop Claude in the background") { app.settingsPage = BATTERY }
                PageRow(Lucide.Info, ABOUT, releaseOf(update)?.let { "Version ${it.version} is ready" } ?: (app.version() + if (update is Update.Latest) ", newest version" else "")) { app.settingsPage = ABOUT }
            }
            else Column(inside.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 24.dp)) {
                Group { fill(page) }
            }
        }
    }

    when (val b = backup) {
        is Backup.State.Working -> PopUp(onDismissRequest = {}, title = { Text("Backup") }, confirmButton = {},
            text = { Column { Text(b.text, Modifier.padding(bottom = 14.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) } })
        is Backup.State.Done -> Info(if (b.failed) "Backup problem" else "Backup", b.text) { app.backup.close() }
        Backup.State.Idle -> Unit
    }
    when (dialog) {
        "github" -> if (login == null) ConnectGitHub { dialog = "" } else PopUp(
            onDismissRequest = { dialog = "" }, title = { Text("Disconnect GitHub?") },
            text = { Text("The token is removed from this phone, and Claude can no longer use it. To end it everywhere, delete it on GitHub too.") },
            confirmButton = { TextButton(onClick = { dialog = ""; app.github.disconnect() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } },
        )
        "look" -> PopUp(onDismissRequest = { dialog = "" }, title = { Text("Theme") }, text = { LookPicker(s) { s.setLook(it.ordinal); dialog = "" } },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } })
        "theme" -> ChoiceDialog("Light or dark", listOf(Settings.MODE_SYSTEM to "Follow system", Settings.MODE_LIGHT to "Light", Settings.MODE_DARK to "Dark"),
            selected = mode, onDismiss = { dialog = "" }) { s.setThemeMode(it); dialog = "" }
        "language" -> ChoiceDialog("Language you speak", LANGUAGES.mapIndexed { i, l -> i to languageName(l) }, selected = LANGUAGES.indexOf(voiceLanguage), onDismiss = { dialog = "" }) { s.setVoiceLanguage(LANGUAGES[it]); dialog = "" }
        "pause" -> ChoiceDialog("Send after a pause of", PAUSES.map { it to pauseName(it) }, selected = voicePause, onDismiss = { dialog = "" }) { s.setVoicePause(it); dialog = "" }
        "pack" -> PackDialog("Not now", onLater = { dialog = "" }, onClose = { dialog = "" }) { dialog = "" }
        "unpack" -> PopUp(
            onDismissRequest = { dialog = "" }, title = { Text("Remove the natural voice?") },
            text = { Text("Conversations then use your phone's own voice again. You can download it again at any time.") },
            confirmButton = { TextButton(onClick = { dialog = ""; app.voiceFiles.remove() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } },
        )
        "voice" -> VoiceDialog { dialog = "" }
        "speed" -> ChoiceDialog("Speaking speed", SPEEDS, selected = voiceSpeed, onDismiss = { dialog = "" }) { s.setVoiceSpeed(it); dialog = "" }
        "direction" -> ChoiceDialog("Screen direction", listOf(Settings.PORTRAIT to "Portrait", Settings.LANDSCAPE to "Landscape", Settings.TURNS to "Turn with phone"),
            selected = direction, onDismiss = { dialog = "" }) { dialog = ""; s.setDirection(it) }
        "colour" -> PopUp(
            onDismissRequest = { dialog = "" }, title = { Text("Colour") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(if (wallpaper) "Wallpaper colours" else colourName(seed), Modifier.padding(bottom = 14.dp))
                    ColourPicker(wallpaper, seed, onWallpaper = { s.setDynamicColor(true) }, onColour = { s.setSeedColor(it) })
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Done") } },
        )
        "privacy" -> Info("Chats stay on this phone",
            "Remote Control and Artifacts are off, so chats don't appear in your Claude account. They are saved in this app's private storage. People who share your Claude account can't see them, but they can see " +
                "that some of the usage limit was used.\n\nWhat you write is still sent to Anthropic to be answered. On a company plan, " +
                "the plan's admins may have some access.\n\nWhen you talk, the natural voice understands you on the phone itself. Without it, your phone's own speech recognition does that, and may use the internet.\n\nUninstalling the app deletes the chats and projects.") { dialog = "" }
        "about" -> Info("About",
            "AgentDock is not made by Anthropic. It runs Anthropic's own Claude Code inside Ubuntu, using proot (GPL 2.0, github.com/termux/proot), talloc (LGPL 3.0) and " +
                "the terminal from Termux (Apache 2.0). Claude Code is downloaded from claude.ai during setup.") { dialog = "" }
        "files" -> PopUp(
            onDismissRequest = { dialog = "" }, title = { Text("Let Claude use your phone files?") },
            text = { Text("Claude will be able to read, change and delete photos, downloads and other shared files, at /sdcard. It applies from the next time a chat or terminal starts. Leave this off if you only work inside projects.") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = ""
                    askFiles.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Info(title: String, text: String, onClose: () -> Unit) = PopUp(
    onDismissRequest = onClose, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
)
