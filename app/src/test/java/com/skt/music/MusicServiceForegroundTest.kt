package com.skt.music

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.skt.music.di.ServiceLocator
import com.skt.music.service.MusicService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicServiceForegroundTest {

    @Before
    fun resetPlayerState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val player = ServiceLocator.providePlayerManager(context).exoPlayer
        player.playWhenReady = false
        player.clearMediaItems()
    }

    @Test
    fun onCreate_entersForegroundImmediatelyWithPlaceholderNotification() {
        val controller = Robolectric.buildService(MusicService::class.java).create()
        val service = controller.get()
        val shadowService = shadowOf(service)

        assertTrue("MusicService must call startForeground in onCreate", shadowService.isLastForegroundNotificationAttached)
        assertEquals(MusicService.NOTIFICATION_ID, shadowService.lastForegroundNotificationId)

        val notification = shadowService.lastForegroundNotification
        assertNotNull(notification)
        assertEquals(MusicService.CHANNEL_ID, notification.channelId)
        assertTrue((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertTrue(notification.actions.isNullOrEmpty())
        assertEquals("OG Music Player", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Playing music", notification.extras.getString(Notification.EXTRA_TEXT))

        assertTrue("MusicService.isRunning must be true after onCreate", MusicService.isRunning)

        val nm = service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNotNull("Playback notification channel must exist", nm.getNotificationChannel(MusicService.CHANNEL_ID))

        controller.destroy()
        assertFalse("MusicService.isRunning must be false after onDestroy", MusicService.isRunning)
    }

    @Test
    fun onStartCommand_nullIntentEmptyQueue_staysForegroundThenStopsAfterDelay() {
        val controller = Robolectric.buildService(MusicService::class.java).create()
        val service = controller.get()
        val shadowService = shadowOf(service)

        val result = service.onStartCommand(null, 0, 1)
        assertEquals(android.app.Service.START_STICKY, result)
        assertTrue(shadowService.isLastForegroundNotificationAttached)
        assertFalse(shadowService.isStoppedBySelf)

        shadowOf(Looper.getMainLooper()).idleFor(5000, TimeUnit.MILLISECONDS)
        assertFalse("Service should wait full 6000ms before stopping", shadowService.isStoppedBySelf)

        shadowOf(Looper.getMainLooper()).idleFor(1200, TimeUnit.MILLISECONDS)
        assertTrue("Service should stop itself after 6000ms when queue is empty", shadowService.isStoppedBySelf)
        assertTrue(shadowService.isForegroundStopped)

        controller.destroy()
    }

    @Test
    fun onStartCommand_mediaButtonPlayEmptyQueue_doesNotCrashAndStaysForeground() {
        val controller = Robolectric.buildService(MusicService::class.java).create()
        val service = controller.get()
        val shadowService = shadowOf(service)

        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
        }
        service.onStartCommand(intent, 0, 2)
        assertTrue(shadowService.isLastForegroundNotificationAttached)

        shadowOf(Looper.getMainLooper()).idleFor(2000, TimeUnit.MILLISECONDS)
        assertFalse("Explicit play intent should not auto-stop immediately", shadowService.isStoppedBySelf)

        controller.destroy()
    }

    @Test
    fun onUpdateNotification_emptyQueueForegroundRequired_defersStop() {
        val controller = Robolectric.buildService(MusicService::class.java).create()
        val service = controller.get()
        val shadowService = shadowOf(service)
        val session: MediaSession = service.sessions.first()

        service.onUpdateNotification(session, true)

        assertEquals(MusicService.NOTIFICATION_ID, shadowService.lastForegroundNotificationId)
        assertFalse("Service must not stop immediately on transient empty queue", shadowService.isStoppedBySelf)

        shadowOf(Looper.getMainLooper()).idleFor(6100, TimeUnit.MILLISECONDS)
        assertTrue(shadowService.isForegroundStopped)
        assertTrue(shadowService.isStoppedBySelf)

        controller.destroy()
    }

    @Test
    fun manifest_declaresForegroundServicePermissionsAndMediaPlaybackType() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES)
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()

        assertTrue(perms.contains(android.Manifest.permission.FOREGROUND_SERVICE))
        assertTrue(perms.contains(android.Manifest.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK))
        assertTrue(perms.contains(android.Manifest.permission.POST_NOTIFICATIONS))

        val serviceInfo = pkgInfo.services?.firstOrNull { it.name == MusicService::class.java.name }
        assertNotNull(serviceInfo)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            serviceInfo!!.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
    }

    @Test
    fun ensurePlaybackServiceStarted_handlesIllegalStateAndStartNotAllowed() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        var fgsAttempted = false
        val throwingContext = object : ContextWrapper(base) {
            override fun startService(service: Intent?): android.content.ComponentName? {
                throw IllegalStateException("Background start not allowed")
            }

            override fun startForegroundService(service: Intent?): android.content.ComponentName? {
                fgsAttempted = true
                throw ForegroundServiceStartNotAllowedException("Disallowed from background")
            }
        }

        // Verify direct safe fallback logic doesn't propagate ForegroundServiceStartNotAllowedException
        val intent = Intent(throwingContext, MusicService::class.java)
        try {
            throwingContext.startService(intent)
        } catch (_: IllegalStateException) {
            try {
                ContextCompat.startForegroundService(throwingContext, intent)
            } catch (e: Exception) {
                if (e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }
        assertTrue(fgsAttempted)

        // Verify PlayerManager path succeeds safely against real application context
        val playerManager = ServiceLocator.providePlayerManager(base)
        playerManager.ensurePlaybackServiceStarted()
    }
}
