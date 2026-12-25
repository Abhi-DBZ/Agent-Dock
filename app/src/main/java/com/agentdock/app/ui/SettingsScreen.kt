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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material3.AlertDialog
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
import com.agentdock.app.linux.Part
import com.agentdock.app.linux.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun isBatteryFree(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

@SuppressLint("BatteryLife")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (Session) -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val app = ctx.app
    val s = app.settings
    val mode by s.themeMode.collectAsState()
    val direction by s.direction.collectAsState()
    val black by s.pureBlack.collectAsState()
    val dynamic by s.dynamicColor.collectAsState()
    val seed by s.seedColor.collectAsState()
    val chatTextSize by s.chatTextSize.collectAsState()
    val textSize by s.textSize.collectAsState()
    val keepOn by s.keepOn.collectAsState()
    val lock by s.lock.collectAsState()
    val phoneFiles by s.phoneFiles.collectAsState()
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

    val scroll = rememberScrollState()
    var storage by remember { mutableStateOf(false) }
    if (storage) { StorageScreen(used, onBack = { storage = false }, onRemoving = onBack); return }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(scroll).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Group("Privacy") {
                item(Icons.Outlined.CloudOff, "Chats stay on this phone",
                    "Remote Control and Artifacts are off, so chats don't appear in your Claude account", trailing = {}) { dialog = "privacy" }
                toggle(Icons.Outlined.Fingerprint, "App lock", "Ask for fingerprint or screen lock, and hide the app in recent apps", lock) { on ->
                    if (on && !ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure)
                        Toast.makeText(ctx, "Set a screen lock on the phone first", Toast.LENGTH_LONG).show()
                    else s.setLock(on)
                }
                toggle(Icons.Outlined.FolderOpen, "Phone files",
                    "Lets Claude read and change your downloads, photos and other files, at /sdcard. Applies to new sessions", phoneFiles) { on ->
                    if (!on) s.setPhoneFiles(false) else dialog = "files"
                }
            }
            Group("Chat") {
                slider(Icons.Outlined.FormatSize, "Chat text size", "$chatTextSize", chatTextSize, Settings.CHAT_TEXT_SIZES, 1, below = {
                    ChatText { Text("Messages will look like this", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 54.dp, bottom = 12.dp)) }
                }) { s.setChatTextSize(it) }
            }
            Group("Terminal") {
                slider(Icons.Outlined.FormatSize, "Terminal text size", "$textSize (or pinch in the terminal)", textSize, Settings.TEXT_SIZES, 1) { s.setTextSize(it) }
                toggle(Icons.Outlined.LightMode, "Keep screen on", "While a terminal is showing", keepOn) { s.setKeepOn(it) }
                item(Icons.Outlined.BatteryChargingFull, "Battery use",
                    if (batteryFree) "Unrestricted: Claude keeps working in the background" else "Tap to allow, or the phone may stop Claude in the background",
                    value = if (batteryFree) "Unrestricted" else "Optimised") {
                    val page = if (batteryFree) AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS else AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                    runCatching { ctx.startActivity(Intent(page, Uri.parse("package:${ctx.packageName}"))) }
                }
            }
            Group("Claude Code") {
                item(Icons.AutoMirrored.Outlined.Login, "Sign in", "Sign in to Claude, or switch to another account") { onOpen(app.sessions.login()) }
                item(Icons.Outlined.SystemUpdate, "Update Claude Code", "Gets the newest version from Anthropic") { onOpen(app.sessions.update()) }
                item(Icons.Outlined.Storage, "Storage", "See what the files are for and choose what to remove",
                    value = used?.let { Formatter.formatShortFileSize(ctx, it.values.sum()) } ?: "Counting") { storage = true }
            }
            Group("Backup") {
                item(Icons.Outlined.Backup, "Save a backup", "All chats and projects in one file, without your sign-in") { saveTo.launch("AgentDock-${java.time.LocalDate.now()}.tar.gz") }
                item(Icons.Outlined.Restore, "Restore a backup", "Adds what is missing. Nothing on the phone is replaced") { restoreFrom.launch(arrayOf("*/*")) }
            }
            Group("More") {
                item(Icons.Outlined.Schedule, "Scheduled tasks", "Let Claude do something at a set time") { app.page = AgentApp.Page.Tasks }
                item(Icons.Outlined.CloudUpload, "GitHub", if (login == null) "Work on your repositories, private ones too" else "Tap to disconnect", value = login ?: "Connect") { dialog = "github" }
                if (login != null) toggle(Icons.Outlined.SmartToy, "Claude can use GitHub", "Claude can read, change and push every repository your token covers", forClaude) { app.github.setForClaude(it) }
            }
            Group("Appearance") {
                item(Icons.Outlined.DarkMode, "Theme", null, value = when (mode) {
                    Settings.MODE_LIGHT -> "Light"; Settings.MODE_DARK -> "Dark"; else -> "Follow system"
                }) { dialog = "theme" }
                item(Icons.Outlined.ScreenRotation, "Screen direction", null, value = when (direction) {
                    Settings.LANDSCAPE -> "Landscape"; Settings.TURNS -> "Turn with phone"; else -> "Portrait"
                }) { dialog = "direction" }
                item(Icons.Outlined.Palette, "Colour", if (wallpaper) "From your wallpaper" else colourName(seed),
                    trailing = { ColourDot(if (wallpaper) MaterialTheme.colorScheme.primary else Color(seed)); Chevron() }) { dialog = "colour" }
                toggle(Icons.Outlined.Contrast, "Pure black dark theme", "True black backgrounds for AMOLED screens", black) { s.setPureBlack(it) }
            }
            Group("About") {
                item(Icons.Outlined.NewReleases, "App updates", when (val u = update) {
                    is Update.Checking -> "Checking"
                    is Update.Latest -> "You have the newest version"
                    is Update.Failed -> u.message
                    is Update.Available -> "Version ${u.release.version} is ready"
                    is Update.Downloading -> "Downloading"
                    Update.None -> "Tap to check"
                }) { if (releaseOf(update) != null) showUpdate = true else app.updates.check() }
                item(Icons.Outlined.Info, "AgentDock", "Version ${app.version()}. Not made by Anthropic", trailing = {}) { dialog = "about" }
            }
        }
    }

    when (val b = backup) {
        is Backup.State.Working -> AlertDialog(onDismissRequest = {}, title = { Text("Backup") }, confirmButton = {},
            text = { Column { Text(b.text, Modifier.padding(bottom = 14.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) } })
        is Backup.State.Done -> Info(if (b.failed) "Backup problem" else "Backup", b.text) { app.backup.close() }
        Backup.State.Idle -> Unit
    }
    when (dialog) {
        "github" -> if (login == null) ConnectGitHub { dialog = "" } else AlertDialog(
            onDismissRequest = { dialog = "" }, title = { Text("Disconnect GitHub?") },
            text = { Text("The token is removed from this phone. To end it everywhere, delete it on GitHub too.") },
            confirmButton = { TextButton(onClick = { dialog = ""; app.github.disconnect() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } },
        )
        "theme" -> ChoiceDialog("Theme", listOf(Settings.MODE_SYSTEM to "Follow system", Settings.MODE_LIGHT to "Light", Settings.MODE_DARK to "Dark"),
            selected = mode, onDismiss = { dialog = "" }) { s.setThemeMode(it); dialog = "" }
        "direction" -> ChoiceDialog("Screen direction", listOf(Settings.PORTRAIT to "Portrait", Settings.LANDSCAPE to "Landscape", Settings.TURNS to "Turn with phone"),
            selected = direction, onDismiss = { dialog = "" }) { dialog = ""; s.setDirection(it) }
        "colour" -> AlertDialog(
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
            "Chats are saved in this app's private storage. People who share your Claude account can't see them, but they can see " +
                "that some of the usage limit was used.\n\nWhat you write is still sent to Anthropic to be answered. On a company plan, " +
                "the plan's admins may have some access.\n\nUninstalling the app deletes the chats and projects.") { dialog = "" }
        "about" -> Info("About",
            "Runs Anthropic's own Claude Code inside Ubuntu, using proot (GPL 2.0, github.com/termux/proot), talloc (LGPL 3.0) and " +
                "the terminal from Termux (Apache 2.0). Claude Code is downloaded from claude.ai during setup.") { dialog = "" }
        "files" -> AlertDialog(
            onDismissRequest = { dialog = "" }, title = { Text("Let Claude use your phone files?") },
            text = { Text("Claude will be able to read, change and delete photos, downloads and other shared files. Leave this off if you only work inside projects.") },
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
private fun Info(title: String, text: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
)
