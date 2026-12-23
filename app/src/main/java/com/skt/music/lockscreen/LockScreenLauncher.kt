package com.skt.music.lockscreen

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.skt.music.LockScreenActivity
import com.skt.music.R
import com.skt.music.redesign.LockPerms
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.isExpanded
import com.skt.music.data.local.SettingsManager
import com.skt.music.player.PlayerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Monitors screen-on events (from MusicService & MusicApp) and opens [LockScreenActivity]
 * directly when:
 * - Custom lock screen player toggle is enabled
 * - Selected PlayerLayout supports full-screen lock mode
 * - Playback is currently active
 * - Keyguard is locked
 *
 * Uses a dedicated high-importance notification channel for Android 10+/14+ full-screen intent
 * delivery and immediately cancels the transient notification once the Activity opens so no
 * "new message" banner lingers. Standard Media3 notification (ID 1001) stays untouched.
 */
class LockScreenLauncher(
    private val context: Context,
    private val playerManager: PlayerManager,
    private val settingsManager: SettingsManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var lastLaunchAttemptMs = 0L

    init {
        ensureNotificationChannel()
    }

    fun onScreenOn() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLaunchAttemptMs < 600L) return

        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguardManager?.isKeyguardLocked != true) return
        if (!playerManager.isPlaying.value) return
        lastLaunchAttemptMs = now

        scope.launch {
            val redesignSettings = try {
                val store = SktSettingsStore(context)
                store.runLockScreenV7Migration()
                store.runPlayerLayoutV26Migration()
                store.flow.first()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read redesign lock screen setting", e)
                return@launch
            }
            if (!redesignSettings.lockScreenEnabled) return@launch
            if (!redesignSettings.playerLayout.isExpanded) return@launch
            if (LockPerms.neededPermissionsMissing(context)) return@launch

            val stillLocked = (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)
                ?.isKeyguardLocked == true
            if (!stillLocked || !playerManager.isPlaying.value) return@launch

            launchLockScreen()
        }
    }

    fun onUserUnlocked() {
        cancelFullScreenNotification()
    }

    fun launchLockScreen() {
        val activityIntent = Intent(context, LockScreenActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
        }

        // Post full-screen intent notification first so Android 10+/14+ wakes straight into
        // LockScreenActivity even when background activity starts are restricted.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canUseFullScreenIntent(context)) {
            postFullScreenNotification(activityIntent)
        }

        // Also attempt direct startActivity for immediate zero-delay launch when permitted.
        try {
            context.startActivity(activityIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Direct startActivity blocked; relying on full-screen intent", e)
        }
    }

    private fun postFullScreenNotification(activityIntent: Intent) {
        try {
            ensureNotificationChannel()
            val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val fullScreenPendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_REQUEST_CODE,
                activityIntent,
                pendingIntentFlags
            )

            val song = playerManager.currentSong.value
            val title = song?.title?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.lock_screen_notification_title)
            val text = song?.artist?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.lock_screen_notification_text)

            val notification = NotificationCompat.Builder(context, LOCK_SCREEN_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_music)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setSilent(true)
                .setAutoCancel(true)
                .setOngoing(false)
                .setTimeoutAfter(2_500L)
                .setContentIntent(fullScreenPendingIntent)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .build()

            NotificationManagerCompat.from(context).notify(LOCK_SCREEN_NOTIFICATION_ID, notification)
        } catch (se: SecurityException) {
            Log.w(TAG, "Missing notification permission for full-screen intent", se)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post lock screen full-screen intent notification", e)
        }
    }

    fun cancelFullScreenNotification() {
        try {
            NotificationManagerCompat.from(context).cancel(LOCK_SCREEN_NOTIFICATION_ID)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel lock screen notification", e)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val channel = NotificationChannel(
                    LOCK_SCREEN_CHANNEL_ID,
                    context.getString(R.string.lock_screen_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.lock_screen_channel_description)
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    setShowBadge(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                }
                manager.createNotificationChannel(channel)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to create lock screen notification channel", e)
            }
        }
    }

    fun release() {
        cancelFullScreenNotification()
        scope.cancel()
    }

    companion object {
        private const val TAG = "LockScreenLauncher"
        const val LOCK_SCREEN_CHANNEL_ID = "lock_screen_player_channel"
        const val LOCK_SCREEN_NOTIFICATION_ID = 4099
        private const val NOTIFICATION_REQUEST_CODE = 4098

        fun canUseFullScreenIntent(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            return nm.canUseFullScreenIntent()
        }

        fun canDrawOverlays(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Settings.canDrawOverlays(context)
            } else true
        }

        fun hasNotificationPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            return pm.isIgnoringBatteryOptimizations(context.packageName)
        }

        fun createFullScreenIntentSettingsIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                createAppDetailsSettingsIntent(context)
            }
        }

        fun createOverlaySettingsIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                createAppDetailsSettingsIntent(context)
            }
        }

        fun createNotificationSettingsIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                createAppDetailsSettingsIntent(context)
            }
        }

        @SuppressLint("BatteryLife")
        fun createBatteryOptimizationIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                createAppDetailsSettingsIntent(context)
            }
        }

        fun createAppDetailsSettingsIntent(context: Context): Intent {
            return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
