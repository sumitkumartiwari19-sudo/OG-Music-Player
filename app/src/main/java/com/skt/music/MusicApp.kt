package com.skt.music

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File

class MusicApp : Application(), ImageLoaderFactory {

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val appCtx = context.applicationContext
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(appCtx)
                        .onScreenOn()
                    com.skt.music.di.ServiceLocator.provideLockScreenLauncher(appCtx)
                        .onScreenOn()
                }
                Intent.ACTION_USER_PRESENT -> {
                    com.skt.music.di.ServiceLocator.provideLockScreenLauncher(appCtx)
                        .onUserUnlocked()
                }
            }
        }
    }

    private val configurationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_CONFIGURATION_CHANGED) {
                com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(context.applicationContext)
                    .onConfigurationChanged(context.applicationContext.resources.configuration)
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        val hdArt = com.skt.music.redesign.SktSettingsStore(this).isHdArtEnabledSync()
        return ImageLoader.Builder(this)
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(if (hdArt) 0.15 else 0.10)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("album_art_cache"))
                    .maxSizeBytes(100L * 1024L * 1024L)
                    .build()
            }
            .allowHardware(true)
            .respectCacheHeaders(false)
            .crossfade(false)
            .build()
    }

    override fun onCreate() {
        super.onCreate()

        // Clean up any improperly nested Code Cache folders inside HTTP Cache off the main thread
        Thread {
            try {
                val corruptedCodeCache = File(cacheDir, "WebView/Default/HTTP Cache/Code Cache")
                if (corruptedCodeCache.exists()) {
                    corruptedCodeCache.deleteRecursively()
                }
            } catch (_: Exception) {
                // Ignore cleanup errors safely
            }
        }.start()

        // Pre-create media notification channel so permission settings link properly
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val channelId = "music_playback_channel"
                val channel = NotificationChannel(
                    channelId,
                    getString(R.string.playback_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "OG Music Playback Controls"
                    setShowBadge(false)
                }
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.createNotificationChannel(channel)
            } catch (e: Exception) {
                Log.e("MusicApp", "Failed to create notification channel", e)
            }
        }

        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val prefs = getSharedPreferences("crash_reports", Context.MODE_PRIVATE)
                val stackTrace = Log.getStackTraceString(throwable)
                val message = throwable.localizedMessage ?: throwable.message ?: throwable.javaClass.simpleName
                val crashDetails = "Message: $message\n\nStack Trace:\n$stackTrace"

                prefs.edit().putString("last_crash", crashDetails).commit()
            } catch (_: Exception) {
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }

        // Initialize Home Screen Widget live updater & register screen-on / configuration receivers
        try {
            com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(this).start()
            com.skt.music.di.ServiceLocator.provideLockScreenLauncher(this)
            ContextCompat.registerReceiver(
                this,
                screenOnReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            ContextCompat.registerReceiver(
                this,
                configurationReceiver,
                IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (e: Exception) {
            Log.e("MusicApp", "Failed to start MusicWidgetUpdater or register dynamic receivers", e)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        try {
            com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(this)
                .onConfigurationChanged(newConfig)
        } catch (e: Exception) {
            Log.e("MusicApp", "Error notifying widget updater of configuration change", e)
        }
    }
}

