package com.agentdock.app

import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.agentdock.app.data.Settings
import com.agentdock.app.ui.AgentTheme
import com.agentdock.app.ui.scanlines
import com.agentdock.app.ui.AppScreen
import com.agentdock.app.ui.LockScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

class MainActivity : ComponentActivity() {
    private val locked = MutableStateFlow(false)
    private var leftAt = 0L
    private var asking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        locked.value = app.settings.lock.value
        if (savedInstanceState == null) take(intent)
        lifecycleScope.launch {
            app.settings.direction.collect {
                requestedOrientation = when (it) {
                    Settings.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    Settings.TURNS -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
            }
        }
        setContent {
            AgentTheme(app.settings) {
                Surface(Modifier.fillMaxSize().scanlines()) {
                    val isLocked by locked.collectAsState()
                    if (isLocked) LockScreen(onUnlock = ::unlock) else AppScreen()
                }
            }
        }
        lifecycleScope.launch {
            app.settings.lock.collect { on ->
                // With the lock on, the app's picture in the recent-apps list is blank too.
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                app.pendingLink.collect { link ->
                    if (link != null) {
                        app.pendingLink.value = null
                        openLink(link)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** A chat to show (from a notice or the widget), or something shared by another app. Nothing is sent without the person. */
    private fun take(i: Intent) {
        if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (i.action) {
            SHOW_CHAT -> {
                val parts = i.data?.schemeSpecificPart?.split('/') ?: return
                if (parts.size != 3) return
                if (parts[1] == "new") app.show(null) else app.chats.find(parts[1], parts[2])?.let(app::show)
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = if (i.action == Intent.ACTION_SEND) listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)) else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                // Only what another app really hands over, never a path into this app's own files.
                val files = uris.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
                val text = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                if (text.isBlank() && files.isEmpty()) return
                app.shared = AgentApp.Shared(text, files)
                app.show(null)
            }
        }
    }

    fun openLink(link: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)) }
            .onFailure { Toast.makeText(this, "No browser could open the link", Toast.LENGTH_LONG).show() }
    }

    override fun onStart() {
        super.onStart()
        app.visible = true
        Notices.clearAttention(this)
        app.updates.checkIfStale()
        app.updateIfDone()
        val away = SystemClock.elapsedRealtime() - leftAt
        // A short trip (browser sign-in, copying a code) doesn't lock the app again.
        if (app.settings.lock.value && leftAt > 0 && away > GRACE_MS) locked.value = true
    }

    override fun onResume() {
        super.onResume()
        if (locked.value) unlock()
    }

    override fun onStop() {
        app.visible = false
        Shortcuts.refresh(this)
        if (!locked.value) leftAt = SystemClock.elapsedRealtime()
        super.onStop()
    }

    private fun unlock() {
        if (asking) return
        // Without a screen lock there is nothing to check against; staying locked would shut the user out.
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) { locked.value = false; return }
        asking = true
        val prompt = BiometricPrompt.Builder(this).setTitle("Unlock AgentDock").apply {
            if (Build.VERSION.SDK_INT >= 30) {
                setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            } else {
                @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
            }
        }.build()
        prompt.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { asking = false; locked.value = false }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { asking = false }
        })
    }

    companion object {
        const val SHOW_CHAT = "com.agentdock.app.SHOW_CHAT"
        private const val GRACE_MS = 60_000L
    }
}
