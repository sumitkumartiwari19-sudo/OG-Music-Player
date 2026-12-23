package com.skt.music

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import com.skt.music.data.local.SettingsManager
import com.skt.music.ui.theme.AppPalettes
import com.skt.music.ui.theme.AppTheme
import com.skt.music.ui.theme.DefaultAccent
import com.skt.music.widget.MusicWidgetProvider
import com.skt.music.widget.WidgetActionReceiver
import com.skt.music.widget.WidgetColors
import com.skt.music.widget.WidgetSnapshot
import com.skt.music.widget.WidgetTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicWidgetTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `widget 4x2 layout inflates with all required views and ids`() {
        val root = LayoutInflater.from(context).inflate(R.layout.widget_music, null)
        assertTrue(root is FrameLayout)

        assertNotNull(root.findViewById<ImageView>(R.id.w_bg))
        assertNotNull(root.findViewById<ImageView>(R.id.w_border))
        assertNotNull(root.findViewById<View>(R.id.w_badge))
        assertNotNull(root.findViewById<ImageView>(R.id.w_vinyl))
        assertNotNull(root.findViewById<ImageView>(R.id.w_art))
        assertNotNull(root.findViewById<TextView>(R.id.w_title))
        assertNotNull(root.findViewById<TextView>(R.id.w_artist))
        assertNotNull(root.findViewById<Chronometer>(R.id.w_time_now))
        val progress = root.findViewById<ProgressBar>(R.id.w_progress)
        assertNotNull(progress)
        assertEquals(1000, progress.max)
        assertNotNull(root.findViewById<TextView>(R.id.w_time_total))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_prev))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_play))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_next))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_fav))
    }

    @Test
    fun `widget compact layout omits artist line and seek row`() {
        val root = LayoutInflater.from(context).inflate(R.layout.widget_music_compact, null)
        assertTrue(root is FrameLayout)

        assertNotNull(root.findViewById<ImageView>(R.id.w_bg))
        assertNotNull(root.findViewById<ImageView>(R.id.w_border))
        assertNotNull(root.findViewById<View>(R.id.w_badge))
        assertNotNull(root.findViewById<ImageView>(R.id.w_vinyl))
        assertNotNull(root.findViewById<ImageView>(R.id.w_art))
        assertNotNull(root.findViewById<TextView>(R.id.w_title))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_prev))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_play))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_next))
        assertNotNull(root.findViewById<ImageButton>(R.id.w_fav))

        assertNull(root.findViewById<View>(R.id.w_artist))
        assertNull(root.findViewById<View>(R.id.w_time_now))
        assertNull(root.findViewById<View>(R.id.w_progress))
        assertNull(root.findViewById<View>(R.id.w_time_total))
    }

    @Test
    fun `manifest declares MusicWidgetProvider exported and WidgetActionReceiver not exported`() {
        val pm = context.packageManager
        val providerInfo = pm.getReceiverInfo(
            ComponentName(context, MusicWidgetProvider::class.java),
            PackageManager.GET_META_DATA
        )
        assertTrue(providerInfo.exported)
        assertNotNull(providerInfo.metaData)
        assertTrue(providerInfo.metaData.containsKey("android.appwidget.provider"))

        val actionInfo = pm.getReceiverInfo(
            ComponentName(context, WidgetActionReceiver::class.java),
            0
        )
        assertFalse(actionInfo.exported)
    }

    private fun <T> runSuspend(block: suspend () -> T): T {
        val deferred = CoroutineScope(Dispatchers.Default).async { block() }
        val deadline = System.currentTimeMillis() + 8000L
        while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        return runBlocking { withTimeout(1000L) { deferred.await() } }
    }

    @Test
    fun `DataStore persists and restores WidgetSnapshot`() {
        val settings = com.skt.music.di.ServiceLocator.provideSettingsManager(context)
        val snapshot = WidgetSnapshot(
            songId = "song_42",
            title = "Midnight Vinyl",
            artist = "The Groove Band",
            durationMs = 215000L,
            isFavorite = true,
            lastPositionMs = 64000L,
            artUri = "content://media/external/audio/albumart/42"
        )
        val restored = runSuspend {
            settings.saveWidgetSnapshot(snapshot)
            settings.getWidgetSnapshot()
        }
        assertEquals(snapshot, restored)
        assertTrue(restored.hasSnapshot)
    }

    @Test
    fun `MusicWidgetProvider onUpdate renders snapshot into RemoteViews for normal and compact widgets`() {
        val settings = com.skt.music.di.ServiceLocator.provideSettingsManager(context)
        runSuspend {
            settings.saveWidgetSnapshot(
                WidgetSnapshot(
                    songId = "song_7",
                    title = "Night Drive",
                    artist = "Synthwave",
                    durationMs = 180000L,
                    isFavorite = true,
                    lastPositionMs = 45000L,
                    artUri = ""
                )
            )
        }

        val appWidgetManager = AppWidgetManager.getInstance(context)
        val shadowAppWidgetManager = Shadows.shadowOf(appWidgetManager)

        val normalId = shadowAppWidgetManager.createWidget(MusicWidgetProvider::class.java, R.layout.widget_music)
        val compactId = shadowAppWidgetManager.createWidget(MusicWidgetProvider::class.java, R.layout.widget_music_compact)

        appWidgetManager.updateAppWidgetOptions(normalId, Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 180)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140)
        })
        appWidgetManager.updateAppWidgetOptions(compactId, Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 100)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 80)
        })

        val updater = com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(context)
        runSuspend {
            updater.updateSpecificWidgetsFull(intArrayOf(normalId, compactId))
        }

        val normalView = shadowAppWidgetManager.getViewFor(normalId)
        val compactView = shadowAppWidgetManager.getViewFor(compactId)

        val normalTitle = normalView.findViewById<TextView>(R.id.w_title)
        val normalArtist = normalView.findViewById<TextView>(R.id.w_artist)
        val normalTotal = normalView.findViewById<TextView>(R.id.w_time_total)
        val normalProgress = normalView.findViewById<ProgressBar>(R.id.w_progress)

        assertEquals("Night Drive", normalTitle.text.toString())
        assertTrue(normalArtist.text.toString().contains("Tap to play"))
        assertEquals("3:00", normalTotal.text.toString())
        assertEquals(250, normalProgress.progress)

        val compactTitle = compactView.findViewById<TextView>(R.id.w_title)
        assertEquals("Night Drive", compactTitle.text.toString())
        assertNull(compactView.findViewById<View>(R.id.w_artist))
        assertNull(compactView.findViewById<View>(R.id.w_progress))
    }

    @Test
    fun `WidgetActionReceiver launches MainActivity without starting foreground service when no song is loaded`() {
        val receiver = WidgetActionReceiver()
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            action = WidgetActionReceiver.ACTION_PLAY_PAUSE
        }
        receiver.onReceive(context, intent)

        val shadowApp = Shadows.shadowOf(ApplicationProvider.getApplicationContext<MusicApp>())
        val deadline = System.currentTimeMillis() + 2000L
        while (shadowApp.peekNextStartedActivity() == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }

        val startedActivity = shadowApp.nextStartedActivity
        assertNotNull(startedActivity)
        assertEquals(MainActivity::class.java.name, startedActivity.component?.className)
        assertNull(shadowApp.nextStartedService)
    }

    @Test
    fun `MusicWidgetUpdater skips updates when no widgets are registered`() {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val ids = appWidgetManager.getAppWidgetIds(ComponentName(context, MusicWidgetProvider::class.java))
        assertEquals(0, ids.size)

        val updater = com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(context)
        runSuspend {
            updater.updateSpecificWidgetsFull(IntArray(0))
        }
        updater.requestUpdate(full = true, immediate = true)
    }

    @Test
    fun `WidgetTheme resolves all 7 palettes accurately`() {
        val accent = DefaultAccent
        val songTint = Color(0xFF5AA9FF)

        // DARK, AMOLED, LIGHT, MIDNIGHT match AppPalettes directly
        val dark = WidgetColors.resolve(context, WidgetTheme.DARK, AppTheme.LIGHT, accent, songTint, isSystemDark = false)
        assertEquals(AppPalettes.Dark.surface, dark.cardColor)
        assertEquals(AppPalettes.Dark.outline, dark.borderColor)
        assertEquals(AppPalettes.Dark.text, dark.textColor)
        assertEquals(AppPalettes.Dark.textMuted, dark.mutedColor)
        assertEquals(AppPalettes.Dark.surfaceHigh, dark.badgeColor)
        assertEquals(accent, dark.progressColor)
        assertEquals(lerp(AppPalettes.Dark.surface, AppPalettes.Dark.text, 0.2f), dark.trackColor)

        val amoled = WidgetColors.resolve(context, WidgetTheme.AMOLED, AppTheme.DARK, accent, null, isSystemDark = true)
        assertEquals(AppPalettes.Amoled.surface, amoled.cardColor)
        assertEquals(AppPalettes.Amoled.surfaceHigh, amoled.badgeColor)

        val light = WidgetColors.resolve(context, WidgetTheme.LIGHT, AppTheme.DARK, accent, songTint, isSystemDark = true)
        assertEquals(AppPalettes.Light.surface, light.cardColor)
        assertEquals(AppPalettes.Light.text, light.textColor)
        assertEquals(lerp(accent, Color.Black, 0.5f), light.progressColor)

        val midnight = WidgetColors.resolve(context, WidgetTheme.MIDNIGHT, AppTheme.DARK, accent, null, isSystemDark = true)
        assertEquals(AppPalettes.Midnight.surface, midnight.cardColor)
        assertEquals(AppPalettes.Midnight.text, midnight.textColor)

        // FROSTED translucent panel
        val frosted = WidgetColors.resolve(context, WidgetTheme.FROSTED, AppTheme.DARK, accent, null, isSystemDark = true)
        assertEquals(Color(0xFF141824), frosted.cardColor)
        assertEquals(0.52f, frosted.cardAlpha, 0.001f)
        assertEquals(Color.White.copy(alpha = 0.24f), frosted.borderColor)
        assertEquals(Color.White, frosted.textColor)
        assertEquals(Color.White.copy(alpha = 0.78f), frosted.mutedColor)
        assertEquals(132, frosted.cardAlphaInt)

        // ALBUM_ART blends song color with #101114
        val albumArt = WidgetColors.resolve(context, WidgetTheme.ALBUM_ART, AppTheme.DARK, accent, songTint, isSystemDark = true)
        assertEquals(lerp(songTint, Color(0xFF101114), 0.82f), albumArt.cardColor)
        assertEquals(lerp(songTint, Color(0xFF101114), 0.65f), albumArt.badgeColor)
        assertEquals(songTint, albumArt.progressColor)
        assertEquals(Color(0xFFF4F4F2), albumArt.textColor)
    }

    @Test
    fun `FOLLOW_APP reacts to AppTheme SYSTEM dark and light changes and artwork tint`() {
        val accent = Color(0xFFFF7A59)
        val songTint = Color(0xFF5BD6C0)

        val systemDarkNoTint = WidgetColors.resolve(
            context, WidgetTheme.FOLLOW_APP, AppTheme.SYSTEM, accent, artworkTint = null, isSystemDark = true
        )
        assertEquals(AppPalettes.Dark.surface, systemDarkNoTint.cardColor)
        assertEquals(accent, systemDarkNoTint.progressColor)

        val systemDarkWithTint = WidgetColors.resolve(
            context, WidgetTheme.FOLLOW_APP, AppTheme.SYSTEM, accent, artworkTint = songTint, isSystemDark = true
        )
        assertEquals(lerp(AppPalettes.Dark.surface, songTint, 0.18f), systemDarkWithTint.cardColor)
        assertEquals(songTint, systemDarkWithTint.progressColor)

        val systemLight = WidgetColors.resolve(
            context, WidgetTheme.FOLLOW_APP, AppTheme.SYSTEM, accent, artworkTint = songTint, isSystemDark = false
        )
        assertEquals(AppPalettes.Light.surface, systemLight.cardColor)
        assertEquals(lerp(accent, Color.Black, 0.5f), systemLight.progressColor)

        val followFrosted = WidgetColors.resolve(
            context, WidgetTheme.FOLLOW_APP, AppTheme.FROSTED, accent, artworkTint = null, isSystemDark = true
        )
        assertEquals(0.52f, followFrosted.cardAlpha, 0.001f)
    }

    @Test
    fun `SettingsManager persists widgetTheme with default follow_app and updates full RemoteViews`() {
        val settings = com.skt.music.di.ServiceLocator.provideSettingsManager(context)
        assertEquals(WidgetTheme.FOLLOW_APP, runSuspend { settings.widgetTheme.first() })
        assertEquals(WidgetTheme.FOLLOW_APP, WidgetTheme.fromKey("unknown_key"))

        runSuspend {
            settings.saveWidgetSnapshot(
                WidgetSnapshot(
                    songId = "song_99",
                    title = "Frosted Track",
                    artist = "Glass Artist",
                    durationMs = 200000L,
                    isFavorite = true,
                    lastPositionMs = 50000L,
                    artUri = ""
                )
            )
        }

        val appWidgetManager = AppWidgetManager.getInstance(context)
        val shadowAppWidgetManager = Shadows.shadowOf(appWidgetManager)
        val widgetId = shadowAppWidgetManager.createWidget(MusicWidgetProvider::class.java, R.layout.widget_music)

        runSuspend { settings.setWidgetTheme(WidgetTheme.FROSTED) }
        assertEquals(WidgetTheme.FROSTED, runSuspend { settings.widgetTheme.first() })

        val updater = com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(context)
        val nightConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        updater.onConfigurationChanged(nightConfig)
        runSuspend { updater.updateSpecificWidgetsFull(intArrayOf(widgetId)) }

        val rendered = shadowAppWidgetManager.getViewFor(widgetId)
        val title = rendered.findViewById<TextView>(R.id.w_title)
        val bg = rendered.findViewById<ImageView>(R.id.w_bg)
        val vinyl = rendered.findViewById<ImageView>(R.id.w_vinyl)
        assertEquals(android.graphics.Color.WHITE, title.currentTextColor)
        // Vinyl disc keeps its dark colors (no tint applied on API 31+)
        assertNull(vinyl.imageTintList)
        // Frosted card sets translucent tintList on API 36
        assertNotNull(bg.imageTintList)
        assertEquals(132, android.graphics.Color.alpha(bg.imageTintList!!.defaultColor))

        // Switch to Light theme and verify text color updates cleanly
        runSuspend {
            settings.setWidgetTheme(WidgetTheme.LIGHT)
            updater.updateSpecificWidgetsFull(intArrayOf(widgetId))
        }
        val lightRendered = shadowAppWidgetManager.getViewFor(widgetId)
        val lightTitle = lightRendered.findViewById<TextView>(R.id.w_title)
        assertEquals(AppPalettes.Light.text.toArgb(), lightTitle.currentTextColor)
    }
}
