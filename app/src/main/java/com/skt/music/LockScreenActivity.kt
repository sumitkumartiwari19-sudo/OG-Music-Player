package com.skt.music

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.skt.music.redesign.FluidBackground
import com.skt.music.redesign.PlayerScreen
import com.skt.music.redesign.PlaylistPickerSheet
import com.skt.music.redesign.SK
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.SktTheme
import com.skt.music.redesign.SongMenuSheet
import com.skt.music.redesign.SongUi
import com.skt.music.redesign.collectSettings
import com.skt.music.di.ServiceLocator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class LockScreenActivity : ComponentActivity() {

    private var receiverRegistered = false
    private var autoCloseJob: Job? = null
    @Volatile
    private var isCurrentlyPlaying: Boolean = true
    @Volatile
    private var autoCloseSeconds: Int = 5

    private val systemEventsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT -> {
                    ServiceLocator.provideLockScreenLauncher(applicationContext)
                        .cancelFullScreenNotification()
                    closeLockScreen()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    closeLockScreen()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockScreenWindow()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onCreate(savedInstanceState)
        ServiceLocator.provideLockScreenLauncher(applicationContext)
            .cancelFullScreenNotification()
        enableEdgeToEdge()

        registerSystemReceivers()

        val bridge = ServiceLocator.providePlayerBridge(applicationContext)
        val songActions = ServiceLocator.provideSongActions(applicationContext)
        val store = SktSettingsStore(this)

        setContent {
            val settings by store.collectSettings()
            val player by bridge.state.collectAsState()
            val scope = rememberCoroutineScope()
            var menuSong by remember { mutableStateOf<SongUi?>(null) }
            var playlistPickerFor by remember { mutableStateOf<SongUi?>(null) }
            var sleepTimerOpen by remember { mutableStateOf(false) }

            DisposableEffect(Unit) {
                val previous = ServiceLocator.onAddToPlaylist
                val previousSleep = ServiceLocator.onOpenSleepTimer
                val cb: (SongUi) -> Unit = { playlistPickerFor = it }
                val sleepCb: () -> Unit = { sleepTimerOpen = true }
                ServiceLocator.onAddToPlaylist = cb
                ServiceLocator.onOpenSleepTimer = sleepCb
                onDispose {
                    if (ServiceLocator.onAddToPlaylist === cb) {
                        ServiceLocator.onAddToPlaylist = previous
                    }
                    if (ServiceLocator.onOpenSleepTimer === sleepCb) {
                        ServiceLocator.onOpenSleepTimer = previousSleep
                    }
                }
            }

            LaunchedEffect(settings.lockScreenEnabled) {
                if (!settings.lockScreenEnabled) {
                    closeLockScreen()
                }
            }

            LaunchedEffect(settings.lockScreenAutoCloseSeconds) {
                autoCloseSeconds = settings.lockScreenAutoCloseSeconds.coerceIn(5, 30)
                if (!isCurrentlyPlaying) {
                    restartAutoCloseTimer()
                }
            }

            LaunchedEffect(player.isPlaying) {
                isCurrentlyPlaying = player.isPlaying
                if (player.isPlaying) {
                    cancelAutoCloseTimer()
                } else {
                    restartAutoCloseTimer()
                }
            }

            SktTheme(settings, player.song?.artUri, fallbackPaletteSeed = player.song?.let { "${it.id}_${it.title}" }) {
                BackHandler { closeLockScreen() }
                // Double tap anywhere closes immediately without blocking single taps on buttons/seekbar/lyrics
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(settings.haptics) {
                            detectTapGestures(onDoubleTap = {
                                com.skt.music.redesign.SktHaptics.perform(
                                    this@LockScreenActivity,
                                    window.decorView,
                                    settings.haptics
                                )
                                closeLockScreen()
                            })
                        }
                ) {
                    FluidBackground(player.song?.artUri, settings.darknessFor("songs"))

                    PlayerScreen(
                        state = player,
                        actions = bridge.actions,
                        layout = settings.playerLayout,
                        progressStyle = settings.progressStyle,
                        onCollapse = { closeLockScreen() },
                        onPickLayout = { l -> scope.launch { store.set(SK.playerLayout, l.name) } },
                        showChrome = true,
                        onMoreOptions = { menuSong = player.song }
                    )

                    menuSong?.let { song ->
                        SongMenuSheet(
                            song = song,
                            isCurrent = song.id == player.song?.id,
                            actions = songActions,
                            lyricsStatus = if (song.id == player.song?.id) (player.lyrics?.source ?: "None") else "Not loaded",
                            onDismiss = { menuSong = null }
                        )
                    }

                    playlistPickerFor?.let { song ->
                        PlaylistPickerSheet(
                            song = song,
                            playlists = null,
                            onDismiss = { playlistPickerFor = null }
                        )
                    }

                    if (sleepTimerOpen) {
                        com.skt.music.redesign.SleepTimerSheet(
                            sleepState = player.sleepTimer,
                            actions = bridge.actions,
                            onDismiss = { sleepTimerOpen = false }
                        )
                    }
                }
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (!isCurrentlyPlaying) {
            restartAutoCloseTimer()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ServiceLocator.provideLockScreenLauncher(applicationContext)
            .cancelFullScreenNotification()

        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguardManager?.isKeyguardLocked == false) {
            closeLockScreen()
        }
    }

    override fun onPause() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    override fun onDestroy() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cancelAutoCloseTimer()
        ServiceLocator.provideLockScreenLauncher(applicationContext)
            .cancelFullScreenNotification()
        unregisterSystemReceivers()
        super.onDestroy()
    }

    private fun restartAutoCloseTimer() {
        autoCloseJob?.cancel()
        val delayMs = autoCloseSeconds.coerceIn(5, 30) * 1000L
        autoCloseJob = lifecycleScope.launch {
            delay(delayMs)
            if (!isCurrentlyPlaying && !isFinishing) {
                closeLockScreen()
            }
        }
    }

    private fun cancelAutoCloseTimer() {
        autoCloseJob?.cancel()
        autoCloseJob = null
    }

    private fun closeLockScreen() {
        cancelAutoCloseTimer()
        finish()
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    @Suppress("DEPRECATION")
    private fun configureLockScreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun registerSystemReceivers() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(
            this,
            systemEventsReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun unregisterSystemReceivers() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(systemEventsReceiver)
        } catch (_: Exception) {
        }
        receiverRegistered = false
    }
}
