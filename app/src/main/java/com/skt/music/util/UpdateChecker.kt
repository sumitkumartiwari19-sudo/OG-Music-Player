package com.skt.music.util

import android.util.Log
import com.skt.music.BuildConfig
import com.skt.music.data.remote.GitHubApiService
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

data class UpdateInfo(
    val isUpdateAvailable: Boolean,
    val latestVersion: String,
    val changelog: String,
    val downloadUrl: String,
    val apkSize: Long = 0L,
    val apkFileName: String = "",
    val releaseUrl: String = UpdateChecker.RELEASES_PAGE_URL,
    val publishedAt: String = "",
    val error: String? = null
)

typealias InUpdateChecker = UpdateChecker

object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private const val GITHUB_BASE_URL = "https://api.github.com/"
    const val RELEASES_PAGE_URL = "https://github.com/sumitkumartiwari19-sudo/OG-Music-Player/releases/latest"

    private val apiService: GitHubApiService by lazy {
        val moshi = Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()
        val retrofit = Retrofit.Builder()
            .baseUrl(GITHUB_BASE_URL)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
        retrofit.create(GitHubApiService::class.java)
    }

    suspend fun checkForUpdate(currentVersion: String = BuildConfig.VERSION_NAME): UpdateInfo {
        return withContext(Dispatchers.IO) {
            try {
                val release = apiService.getLatestRelease()
                val rawTag = release.tagName ?: release.name ?: ""
                val latestTag = cleanVersionTag(rawTag)
                val currentClean = cleanVersionTag(currentVersion)

                if (latestTag.isEmpty()) {
                    return@withContext UpdateInfo(
                        isUpdateAvailable = false,
                        latestVersion = currentVersion,
                        changelog = "",
                        downloadUrl = "",
                        apkSize = 0L,
                        apkFileName = "",
                        releaseUrl = release.htmlUrl ?: RELEASES_PAGE_URL,
                        publishedAt = release.publishedAt ?: "",
                        error = "No release tag found"
                    )
                }

                val hasNewerVersion = isVersionNewer(latestTag, currentClean)

                // Locate APK download URL and size from assets list, fallback to any asset or release HTML page
                val apkAsset = release.assets?.firstOrNull { asset ->
                    asset.name?.endsWith(".apk", ignoreCase = true) == true
                }
                val fallbackAsset = release.assets?.firstOrNull()

                val releasePageUrl = release.htmlUrl ?: RELEASES_PAGE_URL
                val downloadUrl = apkAsset?.browserDownloadUrl
                    ?: fallbackAsset?.browserDownloadUrl
                    ?: releasePageUrl

                val apkSize = apkAsset?.size ?: fallbackAsset?.size ?: 0L
                val apkFileName = apkAsset?.name ?: fallbackAsset?.name ?: "og-update-$latestTag.apk"

                val changelog = release.body ?: "No release description provided."

                UpdateInfo(
                    isUpdateAvailable = hasNewerVersion,
                    latestVersion = latestTag,
                    changelog = changelog,
                    downloadUrl = downloadUrl,
                    apkSize = apkSize,
                    apkFileName = apkFileName,
                    releaseUrl = releasePageUrl,
                    publishedAt = release.publishedAt ?: ""
                )
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 404) {
                    return@withContext UpdateInfo(
                        isUpdateAvailable = false,
                        latestVersion = currentVersion,
                        changelog = "",
                        downloadUrl = "",
                        apkSize = 0L,
                        apkFileName = "",
                        releaseUrl = RELEASES_PAGE_URL,
                        error = null
                    )
                }
                Log.e(TAG, "Failed to check for updates from GitHub API", e)
                UpdateInfo(
                    isUpdateAvailable = false,
                    latestVersion = currentVersion,
                    changelog = "",
                    downloadUrl = "",
                    apkSize = 0L,
                    apkFileName = "",
                    releaseUrl = RELEASES_PAGE_URL,
                    error = e.message ?: "Failed to check for updates"
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to check for updates from GitHub API", e)
                UpdateInfo(
                    isUpdateAvailable = false,
                    latestVersion = currentVersion,
                    changelog = "",
                    downloadUrl = "",
                    apkSize = 0L,
                    apkFileName = "",
                    releaseUrl = RELEASES_PAGE_URL,
                    error = e.message ?: "Failed to check for updates"
                )
            }
        }
    }

    private fun cleanVersionTag(tag: String): String {
        return tag.trim().removePrefix("v").removePrefix("V")
    }

    /**
     * Semantic version comparison between two version strings (e.g. "1.1.3" vs "1.1.2").
     * Returns true if latest is strictly greater than current.
     */
    fun isVersionNewer(latestStr: String, currentStr: String): Boolean {
        return try {
            val latestParts = latestStr.split("-")[0].split(".").mapNotNull { part ->
                part.filter { char -> char.isDigit() }.toIntOrNull()
            }
            val currentParts = currentStr.split("-")[0].split(".").mapNotNull { part ->
                part.filter { char -> char.isDigit() }.toIntOrNull()
            }

            val maxLength = maxOf(latestParts.size, currentParts.size)
            for (i in 0 until maxLength) {
                val lPart = latestParts.getOrElse(i) { 0 }
                val cPart = currentParts.getOrElse(i) { 0 }
                if (lPart > cPart) return true
                if (lPart < cPart) return false
            }
            false
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing semver numbers", e)
            false
        }
    }
}
