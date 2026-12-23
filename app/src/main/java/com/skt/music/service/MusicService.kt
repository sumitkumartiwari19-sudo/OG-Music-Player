package com.skt.music.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.skt.music.MainActivity
import com.skt.music.di.ServiceLocator
import com.skt.music.player.PlayerManager

class MusicService : MediaSessionService() {

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "music_playback_channel"
        private const val TAG = "MusicService"
        private const val EMPTY_QUEUE_STOP_DELAY_MS = 6000L
        const val ACTION_PLAY = "com.skt.music.service.ACTION_PLAY"
        const val ACTION_RESUME = "com.skt.music.service.ACTION_RESUME"

        @Volatile
        var isRunning: Boolean = false
    }

    private var mediaSession: MediaSession? = null
    private lateinit var playerManager: PlayerManager

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var screenReceiverRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var stopIfEmptyRunnable: Runnable? = null

    private val lockScreenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val launcher = ServiceLocator.provideLockScreenLauncher(context.applicationContext)
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> launcher.onScreenOn()
                Intent.ACTION_USER_PRESENT -> launcher.onUserUnlocked()
            }
        }
    }

    private val wakeLockListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) acquireWakeLocks() else releaseWakeLocks()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                releaseWakeLocks()
            }
        }
    }

    private var hadMedia = false
    private var isForegroundStarted = false

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        getString(com.skt.music.R.string.playback_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "OG Music Playback Controls"
                        setShowBadge(false)
                    }
                    manager.createNotificationChannel(channel)
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Failed to create notification channel", e)
            }
        }
    }

    private fun ensureForeground() {
        if (isForegroundStarted) return
        // Never post the placeholder on top of the real Media3 notification when media is loaded
        if ((mediaSession?.player?.mediaItemCount ?: 0) > 0) return
        ensureNotificationChannel()
        try {
            val contentIntent = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(com.skt.music.R.drawable.ic_notification_music)
                .setContentTitle(getString(com.skt.music.R.string.app_name))
                .setContentText(getString(com.skt.music.R.string.notification_placeholder_text))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()

            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isForegroundStarted = true
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to start foreground service", e)
            stopSelf()
        }
    }

    private fun stopForegroundAndStopSelf() {
        cancelScheduledEmptyStop()
        hadMedia = false
        isForegroundStarted = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to stop foreground state", e)
        }
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    private fun scheduleEmptyQueueStop() {
        cancelScheduledEmptyStop()
        val runnable = Runnable {
            stopIfEmptyRunnable = null
            val player = mediaSession?.player
            val shouldStop = player == null ||
                (player.mediaItemCount == 0 && !player.playWhenReady && player.playbackState != Player.STATE_BUFFERING)
            if (shouldStop) {
                stopForegroundAndStopSelf()
            }
        }
        stopIfEmptyRunnable = runnable
        mainHandler.postDelayed(runnable, EMPTY_QUEUE_STOP_DELAY_MS)
    }

    private fun cancelScheduledEmptyStop() {
        stopIfEmptyRunnable?.let { mainHandler.removeCallbacks(it) }
        stopIfEmptyRunnable = null
    }

    private fun isExplicitPlayAction(intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        if (action == ACTION_PLAY || action == ACTION_RESUME) return true
        if (action == Intent.ACTION_MEDIA_BUTTON) {
            val keyEvent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            return keyEvent != null && (
                keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
                    keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                    keyEvent.keyCode == KeyEvent.KEYCODE_HEADSETHOOK
                )
        }
        return false
    }

    private fun acquireWakeLocks() {
        try {
            wakeLock?.let {
                if (!it.isHeld) {
                    it.acquire(30 * 60 * 1000L) // 30 mins safety timeout
                }
            }
            wifiLock?.let {
                if (!it.isHeld) {
                    it.acquire()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicService", "Failed to acquire wake/wifi locks", e)
        }
    }

    private fun releaseWakeLocks() {
        try {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
            wifiLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicService", "Failed to release wake/wifi locks", e)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        isRunning = true
        super.onCreate()
        ensureForeground()

        playerManager = ServiceLocator.providePlayerManager(this)
        ensureNotificationChannel()

        // Initialize PowerManager WakeLock
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SKTMusic::PlaybackWakeLock")
        } catch (e: Exception) {
            android.util.Log.e("MusicService", "Error creating WakeLock", e)
        }

        // Initialize WifiManager WifiLock
        try {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SKTMusic::PlaybackWifiLock")
        } catch (e: Exception) {
            android.util.Log.e("MusicService", "Error creating WifiLock", e)
        }

        // Register lightweight wake-lock listener (Media3 manages notifications automatically)
        playerManager.exoPlayer.addListener(wakeLockListener)

        // Session activity pending intent to open app when clicking notification
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        )

        // Custom BitmapLoader that falls back to the cached 512x512 SKT DefaultAlbumArt when missing/broken
        val defaultLoader = androidx.media3.session.CacheBitmapLoader(
            androidx.media3.datasource.DataSourceBitmapLoader(this)
        )
        val fallbackBitmapLoader = object : androidx.media3.common.util.BitmapLoader {
            override fun supportsMimeType(mimeType: String): Boolean = defaultLoader.supportsMimeType(mimeType)

            override fun decodeBitmap(data: ByteArray): com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap> =
                defaultLoader.decodeBitmap(data)

            override fun loadBitmap(uri: android.net.Uri): com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap> {
                val future = defaultLoader.loadBitmap(uri)
                val result = com.google.common.util.concurrent.SettableFuture.create<android.graphics.Bitmap>()
                com.google.common.util.concurrent.Futures.addCallback(
                    future,
                    object : com.google.common.util.concurrent.FutureCallback<android.graphics.Bitmap> {
                        override fun onSuccess(bmp: android.graphics.Bitmap?) {
                            if (bmp != null) {
                                result.set(bmp)
                            } else {
                                result.set(
                                    com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate(
                                        seed = uri.toString(),
                                        sizePx = com.skt.music.redesign.DefaultAlbumArtBitmaps.DEFAULT_SIZE_PX
                                    )
                                )
                            }
                        }

                        override fun onFailure(t: Throwable) {
                            result.set(
                                com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate(
                                    seed = uri.toString(),
                                    sizePx = com.skt.music.redesign.DefaultAlbumArtBitmaps.DEFAULT_SIZE_PX
                                )
                            )
                        }
                    },
                    com.google.common.util.concurrent.MoreExecutors.directExecutor()
                )
                return result
            }

            override fun loadBitmapFromMetadata(metadata: androidx.media3.common.MediaMetadata): com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap>? {
                val seed = listOfNotNull(
                    metadata.title?.toString(),
                    metadata.artist?.toString()
                ).joinToString("_").ifBlank { "default" }
                return when {
                    metadata.artworkData != null -> decodeBitmap(metadata.artworkData!!)
                    metadata.artworkUri != null -> {
                        val future = defaultLoader.loadBitmap(metadata.artworkUri!!)
                        val result = com.google.common.util.concurrent.SettableFuture.create<android.graphics.Bitmap>()
                        com.google.common.util.concurrent.Futures.addCallback(
                            future,
                            object : com.google.common.util.concurrent.FutureCallback<android.graphics.Bitmap> {
                                override fun onSuccess(bmp: android.graphics.Bitmap?) {
                                    result.set(
                                        bmp ?: com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate(seed)
                                    )
                                }

                                override fun onFailure(t: Throwable) {
                                    result.set(
                                        com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate(seed)
                                    )
                                }
                            },
                            com.google.common.util.concurrent.MoreExecutors.directExecutor()
                        )
                        result
                    }
                    else -> com.google.common.util.concurrent.Futures.immediateFuture(
                        com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate(seed)
                    )
                }
            }
        }

        // Build MediaSession linked on playerManager's exoPlayer
        val session = MediaSession.Builder(this, playerManager.exoPlayer)
            .setSessionActivity(openAppPendingIntent)
            .setBitmapLoader(fallbackBitmapLoader)
            .build()
        mediaSession = session

        // MANDATORY for Media3 MediaSessionService: register session with service
        addSession(session)

        // Set up the Media Notification Provider to style the notification correctly
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(NOTIFICATION_ID)
            .setChannelId(CHANNEL_ID)
            .setChannelName(com.skt.music.R.string.playback_channel_name)
            .build()
        setMediaNotificationProvider(notificationProvider)

        if (session.player.mediaItemCount > 0) {
            hadMedia = true
            onUpdateNotification(session, true)
        }

        if (!screenReceiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
                ContextCompat.registerReceiver(
                    this,
                    lockScreenReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                screenReceiverRegistered = true
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "Failed to register lockScreenReceiver", e)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    @OptIn(UnstableApi::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isForegroundStarted) ensureForeground()
        super.onStartCommand(intent, flags, startId)

        val session = mediaSession
        if (session == null) {
            if (!isExplicitPlayAction(intent)) {
                scheduleEmptyQueueStop()
            }
            return START_STICKY
        }

        val player = session.player
        val hasMedia = player.mediaItemCount > 0
        if (hasMedia) {
            cancelScheduledEmptyStop()
            hadMedia = true
            if (player.isPlaying) {
                acquireWakeLocks()
            }
        } else if (!isExplicitPlayAction(intent)) {
            scheduleEmptyQueueStop()
        } else {
            cancelScheduledEmptyStop()
        }
        return START_STICKY
    }

    @OptIn(UnstableApi::class)
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        try {
            if (session.player.mediaItemCount > 0) {
                cancelScheduledEmptyStop()
                hadMedia = true
                isForegroundStarted = true
                super.onUpdateNotification(session, startInForegroundRequired)
                return
            }
            // Queue empty: never stop immediately (guards against brief empty transitions)
            if (!isForegroundStarted) ensureForeground()
            scheduleEmptyQueueStop()
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Error building or updating media notification: ${e.message}", e)
            if (!isForegroundStarted) ensureForeground()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        playerManager.savePlaybackSessionBlocking()
        val player = mediaSession?.player
        if (player == null || player.playWhenReady.not() || player.playbackState == Player.STATE_IDLE) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        isRunning = false
        isForegroundStarted = false
        cancelScheduledEmptyStop()
        playerManager.savePlaybackSessionBlocking()
        if (screenReceiverRegistered) {
            try {
                unregisterReceiver(lockScreenReceiver)
            } catch (_: Exception) {
            }
            screenReceiverRegistered = false
        }
        playerManager.exoPlayer.removeListener(wakeLockListener)
        releaseWakeLocks()
        mediaSession?.run {
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}

