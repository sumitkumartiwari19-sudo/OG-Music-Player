package com.skt.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.skt.music.redesign.LiteFlags
import com.skt.music.redesign.SK
import com.skt.music.redesign.SktSettings
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.isLowEndDeviceMetrics
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LowEndModeTest {

    @Test
    fun `lite flags snapshot roundtrip and helpers`() {
        val defaultFlags = LiteFlags()
        assertTrue(defaultFlags.allEnabled())
        assertFalse(defaultFlags.allDisabled())
        assertEquals("1,1,1,1,1,1,1,1,1", defaultFlags.toSnapshotString())

        val allOff = LiteFlags.AllOff
        assertFalse(allOff.allEnabled())
        assertTrue(allOff.allDisabled())
        assertEquals("0,0,0,0,0,0,0,0,0", allOff.toSnapshotString())

        val custom = LiteFlags(
            blur = false,
            animBg = true,
            collage = false,
            wordSync = true,
            lyricFx = false,
            richMotion = true,
            artTheme = false,
            hdArt = true,
            widgetFx = false
        )
        assertFalse(custom.allEnabled())
        assertFalse(custom.allDisabled())
        assertEquals(custom, LiteFlags.fromSnapshotString(custom.toSnapshotString()))
        assertEquals(LiteFlags(), LiteFlags.fromSnapshotString(""))
        assertEquals(LiteFlags(), LiteFlags.fromSnapshotString("invalid"))
    }

    @Test
    fun `summary label covers all master and manual combinations`() {
        assertEquals("Off", SktSettings().liteSummaryLabel())
        assertEquals(
            "On",
            SktSettings(
                liteMode = true,
                fxBlur = false,
                fxAnimBg = false,
                fxCollage = false,
                fxWordSync = false,
                fxLyricFx = false,
                fxRichMotion = false,
                fxArtTheme = false,
                fxHdArt = false,
                fxWidgetFx = false
            ).liteSummaryLabel()
        )
        assertEquals(
            "Custom",
            SktSettings(
                liteMode = true,
                fxBlur = true,
                fxAnimBg = false,
                fxCollage = false,
                fxWordSync = false,
                fxLyricFx = false,
                fxRichMotion = false,
                fxArtTheme = false,
                fxHdArt = false,
                fxWidgetFx = false
            ).liteSummaryLabel()
        )
        assertEquals(
            "Custom",
            SktSettings(
                liteMode = false,
                fxBlur = false
            ).liteSummaryLabel()
        )
    }

    @Test
    fun `master toggle snapshots disables restores and resets properly`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = SktSettingsStore(ctx)
        store.resetLowEndPage()

        // Customize two flags while master is OFF
        store.set(SK.fxBlur, false)
        store.set(SK.fxHdArt, false)
        store.set(SK.autoRefresh, false)
        val beforeMaster = store.flow.first()
        assertFalse(beforeMaster.liteMode)
        assertFalse(beforeMaster.fxBlur)
        assertFalse(beforeMaster.fxHdArt)
        assertTrue(beforeMaster.fxWordSync)
        assertEquals("Custom", beforeMaster.liteSummaryLabel())

        // Turn master ON -> snapshots custom flags & turns all 9 OFF
        store.setLiteMode(true)
        val onState = store.flow.first()
        assertTrue(onState.liteMode)
        assertTrue(onState.liteFlags.allDisabled())
        assertFalse(onState.autoRefresh) // unchanged by master mode
        assertEquals("On", onState.liteSummaryLabel())
        assertFalse(store.isHdArtEnabledSync())
        assertTrue(store.getLiteFlagsSync().allDisabled())

        // Manual override while master is ON -> subtitle becomes Custom
        store.set(SK.fxWordSync, true)
        val customOnState = store.flow.first()
        assertTrue(customOnState.liteMode)
        assertTrue(customOnState.fxWordSync)
        assertEquals("Custom", customOnState.liteSummaryLabel())

        // Turn master OFF -> restores exact pre-master snapshot
        store.setLiteMode(false)
        val restored = store.flow.first()
        assertFalse(restored.liteMode)
        assertFalse(restored.fxBlur)
        assertFalse(restored.fxHdArt)
        assertTrue(restored.fxWordSync)
        assertTrue(restored.fxAnimBg)
        assertTrue(restored.fxRichMotion)
        assertEquals("Custom", restored.liteSummaryLabel())

        // Reset page -> master OFF, all 9 TRUE, autoRefresh TRUE
        store.resetLowEndPage()
        val reset = store.flow.first()
        assertFalse(reset.liteMode)
        assertTrue(reset.liteFlags.allEnabled())
        assertTrue(reset.autoRefresh)
        assertEquals("Off", reset.liteSummaryLabel())
        assertTrue(store.isHdArtEnabledSync())
    }

    @Test
    fun `resetAll preserves liteSuggested flag`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = SktSettingsStore(ctx)
        store.markLiteSuggested()
        store.setLiteMode(true)

        store.resetAll()
        val afterReset = store.flow.first()
        assertTrue(afterReset.liteSuggested)
        assertFalse(afterReset.liteMode)
        assertTrue(afterReset.liteFlags.allEnabled())
    }

    @Test
    fun `low end device detection thresholds`() {
        val gb = 1024L * 1024L * 1024L
        assertTrue(isLowEndDeviceMetrics(isLowRamDevice = true, memoryClassMb = 512, totalMemBytes = 8L * gb))
        assertTrue(isLowEndDeviceMetrics(isLowRamDevice = false, memoryClassMb = 256, totalMemBytes = 8L * gb))
        assertTrue(isLowEndDeviceMetrics(isLowRamDevice = false, memoryClassMb = 512, totalMemBytes = 6L * gb))
        assertFalse(isLowEndDeviceMetrics(isLowRamDevice = false, memoryClassMb = 512, totalMemBytes = 8L * gb))
        assertFalse(isLowEndDeviceMetrics(isLowRamDevice = false, memoryClassMb = 384, totalMemBytes = 0L))
    }
}
