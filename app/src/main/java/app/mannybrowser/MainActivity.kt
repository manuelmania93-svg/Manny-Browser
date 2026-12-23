package app.mannybrowser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.mannybrowser.ui.BrowserScreen
import app.mannybrowser.download.DownloadNotifications

class MainActivity : ComponentActivity() {
    private lateinit var state: BrowserState
    private val waitingDownloads = mutableListOf<() -> Unit>()
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        val ready = waitingDownloads.toList()
        waitingDownloads.clear()
        ready.forEach { it() }
    }

    private fun withDownloadNotifications(start: () -> Unit) {
        val promptState = getSharedPreferences("manny_notification_prompt", MODE_PRIVATE)
        if (waitingDownloads.isNotEmpty()) {
            waitingDownloads.add(start)
        } else if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !promptState.getBoolean("asked", false) && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            waitingDownloads.add(start)
            promptState.edit().putBoolean("asked", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        state = BrowserState(this, ::withDownloadNotifications)
        if (!state.restoreSession()) state.newTab()
        state.initAdBlock()
        handleIntent(intent)
        setContent {
            MannyTheme(darkOverride = state.darkModeOverride) {
                BrowserScreen(state)
            }
            // In-app update: one silent check per process start; offline or no manifest shows nothing.
            androidx.compose.runtime.LaunchedEffect(Unit) { state.checkForUpdateOnce(); state.initAdBlock() }
            val updateLifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(updateLifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) state.onResumeAfterGrant()
                    if (event == Lifecycle.Event.ON_STOP) state.persistSession()
                }
                updateLifecycleOwner.lifecycle.addObserver(observer)
                onDispose { updateLifecycleOwner.lifecycle.removeObserver(observer) }
            }
            androidx.compose.runtime.LaunchedEffect(state.fullscreen) {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                if (state.fullscreen) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::state.isInitialized && state.fullscreen && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) state.fullscreen = false
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let { state.openInNewTab(it) }
            DownloadNotifications.OPEN_DOWNLOADS -> state.overlay = Overlay.DOWNLOADS
        }
    }

    override fun onDestroy() {
        if (isFinishing) state.destroyAll()
        super.onDestroy()
    }
}
