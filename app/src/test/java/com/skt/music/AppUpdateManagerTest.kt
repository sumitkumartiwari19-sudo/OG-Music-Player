package com.skt.music

import com.skt.music.update.AppUpdateManager
import com.skt.music.update.UpdateState
import com.skt.music.util.UpdateChecker
import com.skt.music.util.UpdateInfo
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AppUpdateManagerTest {

    @Test
    fun testUpdateCheckerSemanticVersionComparison() {
        val current = BuildConfig.VERSION_NAME
        // Newer version returns true
        assertTrue(UpdateChecker.isVersionNewer("2.2.2", current))
        assertTrue(UpdateChecker.isVersionNewer("2.3.0", current))
        assertTrue(UpdateChecker.isVersionNewer("3.0.0", current))
        assertTrue(UpdateChecker.isVersionNewer("2.2.1-build49-1", "2.2.0-build48-1"))
        assertTrue(UpdateChecker.isVersionNewer("2.2.0-build48-1", "2.1.2"))

        // Same or older version returns false
        assertFalse(UpdateChecker.isVersionNewer("2.2.1", current))
        assertFalse(UpdateChecker.isVersionNewer("2.2.0", current))
        assertFalse(UpdateChecker.isVersionNewer("2.2.0-build48-1", current))
        assertFalse(UpdateChecker.isVersionNewer("2.1.2", current))
        assertFalse(UpdateChecker.isVersionNewer("2.0.0", current))
        assertFalse(UpdateChecker.isVersionNewer("1.9.9", current))
    }

    @Test
    fun testUpdateInfoPayload() {
        val info = UpdateInfo(
            isUpdateAvailable = true,
            latestVersion = "2.2.0",
            changelog = "Bug fixes and enhancements",
            downloadUrl = "https://github.com/sumitkumartiwari19-sudo/OG-Music-Player/releases/latest/download/og-update-2.2.0.apk",
            apkSize = 15_000_000L,
            apkFileName = "og-update-2.2.0.apk"
        )

        assertEquals(true, info.isUpdateAvailable)
        assertEquals("2.2.0", info.latestVersion)
        assertEquals(15_000_000L, info.apkSize)
        assertEquals("og-update-2.2.0.apk", info.apkFileName)
        assertEquals(
            "https://github.com/sumitkumartiwari19-sudo/OG-Music-Player/releases/latest",
            UpdateChecker.RELEASES_PAGE_URL
        )
        assertEquals(
            "This update is signed with a different key, so Android cannot install it. Uninstall the app and install the latest APK from GitHub Releases. Favourites and playlists will be reset.",
            AppUpdateManager.ERROR_INCOMPATIBLE_SIGNING_KEY
        )
    }

    @Test
    fun testUpdateStateTypes() {
        val info = UpdateInfo(true, "2.2.0", "Changelog", "url", 1000L, "og-update-2.2.0.apk")
        val idle = UpdateState.Idle
        val checking = UpdateState.Checking
        val upToDate = UpdateState.UpToDate
        val available = UpdateState.Available(info)
        val downloading = UpdateState.Downloading(info, 0.5f)
        val ready = UpdateState.ReadyToInstall(info, File("/tmp/app.apk"))
        val installing = UpdateState.Installing
        val error = UpdateState.Error("Failed")

        assertNotNull(idle)
        assertNotNull(checking)
        assertNotNull(upToDate)
        assertNotNull(available)
        assertNotNull(installing)
        assertEquals(0.5f, downloading.progress)
        assertEquals("2.2.0", ready.info.latestVersion)
        assertEquals("Failed", error.message)
    }
}
