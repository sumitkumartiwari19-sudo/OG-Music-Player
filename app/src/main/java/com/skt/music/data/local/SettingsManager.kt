package com.skt.music.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.skt.music.data.lyrics.DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
import com.skt.music.ui.theme.AnimationStyle
import com.skt.music.ui.theme.AppTheme
import com.skt.music.ui.theme.PlayerLayout
import com.skt.music.ui.theme.PlayerTransitionStyle
import com.skt.music.ui.theme.SwipeStyle
import com.skt.music.widget.WidgetSnapshot
import com.skt.music.widget.WidgetTheme

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "skt_music_settings")

class SettingsManager(private val context: Context) {

    companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_APP_THEME = stringPreferencesKey("app_theme")
        val KEY_ACCENT_COLOR = stringPreferencesKey("accent_color")
        val KEY_EQUALIZER_PRESET = stringPreferencesKey("equalizer_preset")
        val KEY_LYRICS_ENABLED = booleanPreferencesKey("lyrics_enabled")
        val KEY_PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val KEY_SKIP_FOLDERS = stringPreferencesKey("skip_folders")
        val KEY_FORCE_INCLUDE_FOLDERS = stringPreferencesKey("force_include_folders")
        val KEY_MIN_DURATION = intPreferencesKey("min_duration")
        val KEY_MAX_DURATION = intPreferencesKey("max_duration")
        val KEY_APP_FONT = stringPreferencesKey("app_font")
        val KEY_MINI_PLAYER_SHAPE = stringPreferencesKey("mini_player_shape")
        val KEY_MINI_PLAYER_RADIUS = intPreferencesKey("mini_player_radius")
        val KEY_BOTTOM_BAR_SHAPE = stringPreferencesKey("bottom_bar_shape")
        val KEY_BOTTOM_BAR_RADIUS = intPreferencesKey("bottom_bar_radius")
        val KEY_CROSSFADE_DURATION = intPreferencesKey("crossfade_duration")
        val KEY_GAPLESS_PLAYBACK = booleanPreferencesKey("gapless_playback")
        val KEY_PLAYBACK_PITCH = floatPreferencesKey("playback_pitch")
        val KEY_REPLAY_GAIN_ENABLED = booleanPreferencesKey("replay_gain_enabled")
        val KEY_CUSTOM_HOME_TITLE = stringPreferencesKey("custom_home_title")
        const val DEFAULT_HOME_TITLE = "SKT MUSIC"
        val KEY_USERNAME = stringPreferencesKey("username")
        const val DEFAULT_USERNAME = "Music Lover"
        val KEY_RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        val KEY_ENABLED_LYRICS_PROVIDERS = stringSetPreferencesKey("enabled_lyrics_providers")
        val KEY_MUSIXMATCH_TOKEN = stringPreferencesKey("musixmatch_token")
        val KEY_EXCLUDED_FOLDER_PATHS = stringSetPreferencesKey("excluded_folder_paths")
        val KEY_AUTO_DOWNLOAD_UPDATES = booleanPreferencesKey("auto_download_updates")
        val KEY_WIFI_ONLY_UPDATES = booleanPreferencesKey("wifi_only_updates")
        val KEY_LAST_UPDATE_CHECK_TIME = longPreferencesKey("last_update_check_time")
        val KEY_PLAY_COUNTS = stringPreferencesKey("play_counts")
        val KEY_FULL_PLAY_COUNTS = stringPreferencesKey("full_play_counts")
        val KEY_ANIMATION_STYLE = stringPreferencesKey("animation_style")
        val KEY_ARTWORK_TINT = booleanPreferencesKey("artwork_tint")
        val KEY_MINI_SWIPE_STYLE = stringPreferencesKey("mini_swipe_style")
        val KEY_PLAYER_TRANSITION_STYLE = stringPreferencesKey("player_transition_style")
        val KEY_WIDGET_THEME = stringPreferencesKey("widget_theme")
        val KEY_GLASS_BLUR = booleanPreferencesKey("glass_blur")
        val KEY_WIDGET_SONG_ID = stringPreferencesKey("widget_last_song_id")
        val KEY_WIDGET_TITLE = stringPreferencesKey("widget_last_title")
        val KEY_WIDGET_ARTIST = stringPreferencesKey("widget_last_artist")
        val KEY_WIDGET_DURATION = longPreferencesKey("widget_last_duration")
        val KEY_WIDGET_FAVORITE = booleanPreferencesKey("widget_last_favorite")
        val KEY_WIDGET_POSITION = longPreferencesKey("widget_last_position")
        val KEY_WIDGET_ART_URI = stringPreferencesKey("widget_last_art_uri")
        val KEY_LOCK_SCREEN_ENABLED = booleanPreferencesKey("lock_screen_enabled")
        val KEY_LOCK_SCREEN_SEEK_BAR = booleanPreferencesKey("lock_screen_seek_bar")
        val KEY_LOCK_SCREEN_EXTRA_BUTTONS = booleanPreferencesKey("lock_screen_extra_buttons")
        val KEY_LOCK_SCREEN_LYRICS = booleanPreferencesKey("lock_screen_lyrics")
        val KEY_PLAYER_LAYOUT = stringPreferencesKey("player_layout")
        val KEY_LOCK_SCREEN_SETUP_SHOWN = booleanPreferencesKey("lock_screen_setup_shown")
        val KEY_HOME_ROWS_ORDER = stringPreferencesKey("home_rows_order")
        val KEY_HOME_ROWS_HIDDEN = stringSetPreferencesKey("home_rows_hidden")
        val KEY_LIBRARY_SECTIONS_ORDER = stringPreferencesKey("library_sections_order")
        val KEY_LIBRARY_SECTIONS_HIDDEN = stringSetPreferencesKey("library_sections_hidden")
        val KEY_LIBRARY_SECTIONS_PINNED = stringSetPreferencesKey("library_sections_pinned")
        val KEY_PLAYBACK_SESSION_JSON = stringPreferencesKey("playback_session_json")

        fun serializeFolders(folders: List<com.skt.music.data.local.entity.SelectedFolder>): String {
            return folders.joinToString(";") { "${android.net.Uri.encode(it.uri)}|${android.net.Uri.encode(it.name)}|${android.net.Uri.encode(it.path)}" }
        }

        fun deserializeFolders(serialized: String): List<com.skt.music.data.local.entity.SelectedFolder> {
            if (serialized.isEmpty()) return emptyList()
            return serialized.split(";").mapNotNull {
                val parts = it.split("|")
                if (parts.size >= 3) {
                    com.skt.music.data.local.entity.SelectedFolder(
                        android.net.Uri.decode(parts[0]),
                        android.net.Uri.decode(parts[1]),
                        android.net.Uri.decode(parts[2])
                    )
                } else null
            }
        }

        private fun normalizeFolderPath(path: String): String {
            val trimmed = path.trim().replace('\\', '/')
            return if (trimmed.length > 1) trimmed.trimEnd('/') else trimmed
        }

        fun isSameOrChildPath(candidatePath: String, existingPath: String): Boolean {
            val cand = normalizeFolderPath(candidatePath)
            val parent = normalizeFolderPath(existingPath)
            if (cand.isEmpty() || parent.isEmpty()) return false
            if (cand.equals(parent, ignoreCase = true)) return true
            val prefix = if (parent == "/") "/" else "$parent/"
            return cand.startsWith(prefix, ignoreCase = true)
        }
    }

    // Default values
    val themeMode: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_THEME_MODE] ?: "system"
    }

    val accentColor: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_ACCENT_COLOR] ?: "Default"
    }

    val equalizerPreset: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_EQUALIZER_PRESET] ?: "Normal"
    }

    val lyricsEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_LYRICS_ENABLED] ?: true
    }

    val playbackSpeed: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[KEY_PLAYBACK_SPEED] ?: 1.0f
    }

    val skipFolders: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_SKIP_FOLDERS] ?: ""
    }

    val forceIncludeFolders: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_FORCE_INCLUDE_FOLDERS] ?: ""
    }

    val minDuration: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[KEY_MIN_DURATION] ?: 30
    }

    val maxDuration: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[KEY_MAX_DURATION] ?: 0
    }

    val appFont: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_APP_FONT] ?: "Default"
    }

    val miniPlayerShape: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_MINI_PLAYER_SHAPE] ?: "Pill"
    }

    val miniPlayerRadius: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[KEY_MINI_PLAYER_RADIUS] ?: 20
    }

    val bottomBarShape: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_BOTTOM_BAR_SHAPE] ?: "Box"
    }

    val bottomBarRadius: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[KEY_BOTTOM_BAR_RADIUS] ?: 0
    }

    val crossfadeDuration: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[KEY_CROSSFADE_DURATION] ?: 0
    }

    val gaplessPlayback: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_GAPLESS_PLAYBACK] ?: true
    }

    val playbackPitch: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[KEY_PLAYBACK_PITCH] ?: 1.0f
    }

    val replayGainEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_REPLAY_GAIN_ENABLED] ?: false
    }

    val customHomeTitle: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_CUSTOM_HOME_TITLE] ?: DEFAULT_HOME_TITLE
    }

    val username: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_USERNAME] ?: DEFAULT_USERNAME
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_THEME_MODE] = mode
        }
    }

    suspend fun setAccentColor(colorName: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_ACCENT_COLOR] = colorName
        }
    }

    suspend fun setEqualizerPreset(preset: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_EQUALIZER_PRESET] = preset
        }
    }

    suspend fun setLyricsEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LYRICS_ENABLED] = enabled
        }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.dataStore.edit { preferences ->
            preferences[KEY_PLAYBACK_SPEED] = speed
        }
    }

    suspend fun setSkipFolders(folders: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_SKIP_FOLDERS] = folders
        }
    }

    suspend fun setForceIncludeFolders(folders: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_FORCE_INCLUDE_FOLDERS] = folders
        }
    }

    suspend fun addSkipFolder(folder: com.skt.music.data.local.entity.SelectedFolder): Boolean {
        var added = false
        context.dataStore.edit { preferences ->
            added = false
            val current = deserializeFolders(preferences[KEY_SKIP_FOLDERS] ?: "")
            val alreadyCovered = current.any {
                it.uri == folder.uri || isSameOrChildPath(folder.path, it.path)
            }
            if (!alreadyCovered) {
                preferences[KEY_SKIP_FOLDERS] = serializeFolders(current + folder)
                added = true
            }
        }
        return added
    }

    suspend fun removeSkipFolder(uri: String): Boolean {
        var removed = false
        context.dataStore.edit { preferences ->
            removed = false
            val current = deserializeFolders(preferences[KEY_SKIP_FOLDERS] ?: "")
            val updated = current.filterNot { it.uri == uri }
            if (updated.size != current.size) {
                preferences[KEY_SKIP_FOLDERS] = serializeFolders(updated)
                removed = true
            }
        }
        return removed
    }

    suspend fun addForceIncludeFolder(folder: com.skt.music.data.local.entity.SelectedFolder): Boolean {
        var added = false
        context.dataStore.edit { preferences ->
            added = false
            val current = deserializeFolders(preferences[KEY_FORCE_INCLUDE_FOLDERS] ?: "")
            val alreadyCovered = current.any {
                it.uri == folder.uri || isSameOrChildPath(folder.path, it.path)
            }
            if (!alreadyCovered) {
                preferences[KEY_FORCE_INCLUDE_FOLDERS] = serializeFolders(current + folder)
                added = true
            }
        }
        return added
    }

    suspend fun removeForceIncludeFolder(uri: String): Boolean {
        var removed = false
        context.dataStore.edit { preferences ->
            removed = false
            val current = deserializeFolders(preferences[KEY_FORCE_INCLUDE_FOLDERS] ?: "")
            val updated = current.filterNot { it.uri == uri }
            if (updated.size != current.size) {
                preferences[KEY_FORCE_INCLUDE_FOLDERS] = serializeFolders(updated)
                removed = true
            }
        }
        return removed
    }

    suspend fun setMinDuration(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[KEY_MIN_DURATION] = seconds
        }
    }

    suspend fun setMaxDuration(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[KEY_MAX_DURATION] = seconds
        }
    }

    suspend fun setAppFont(font: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_APP_FONT] = font
        }
    }

    suspend fun setMiniPlayerShape(shape: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_MINI_PLAYER_SHAPE] = shape
        }
    }

    suspend fun setMiniPlayerRadius(radius: Int) {
        context.dataStore.edit { preferences ->
            preferences[KEY_MINI_PLAYER_RADIUS] = radius
        }
    }

    suspend fun setBottomBarShape(shape: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_BOTTOM_BAR_SHAPE] = shape
        }
    }

    suspend fun setBottomBarRadius(radius: Int) {
        context.dataStore.edit { preferences ->
            preferences[KEY_BOTTOM_BAR_RADIUS] = radius
        }
    }

    suspend fun setCrossfadeDuration(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[KEY_CROSSFADE_DURATION] = seconds
        }
    }

    suspend fun setGaplessPlayback(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_GAPLESS_PLAYBACK] = enabled
        }
    }

    suspend fun setPlaybackPitch(pitch: Float) {
        context.dataStore.edit { preferences ->
            preferences[KEY_PLAYBACK_PITCH] = pitch
        }
    }

    suspend fun setReplayGainEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_REPLAY_GAIN_ENABLED] = enabled
        }
    }

    suspend fun setCustomHomeTitle(title: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_CUSTOM_HOME_TITLE] = title
        }
    }

    suspend fun setUsername(name: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_USERNAME] = name
        }
    }

    val recentSearches: Flow<List<String>> = context.dataStore.data.map { preferences ->
        val raw = preferences[KEY_RECENT_SEARCHES] ?: ""
        if (raw.isBlank()) emptyList() else raw.split("\n").filter { it.isNotBlank() }
    }

    suspend fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        context.dataStore.edit { preferences ->
            val raw = preferences[KEY_RECENT_SEARCHES] ?: ""
            val currentList = if (raw.isBlank()) mutableListOf() else raw.split("\n").filter { it.isNotBlank() }.toMutableList()
            currentList.remove(trimmed)
            currentList.add(0, trimmed)
            val trimmedList = currentList.take(10)
            preferences[KEY_RECENT_SEARCHES] = trimmedList.joinToString("\n")
        }
    }

    suspend fun removeRecentSearch(query: String) {
        val trimmed = query.trim()
        context.dataStore.edit { preferences ->
            val raw = preferences[KEY_RECENT_SEARCHES] ?: ""
            val currentList = if (raw.isBlank()) mutableListOf() else raw.split("\n").filter { it.isNotBlank() }.toMutableList()
            currentList.remove(trimmed)
            preferences[KEY_RECENT_SEARCHES] = currentList.joinToString("\n")
        }
    }

    suspend fun clearRecentSearches() {
        context.dataStore.edit { preferences ->
            preferences.remove(KEY_RECENT_SEARCHES)
        }
    }

    // Lyrics Settings
    val enabledLyricsProviders: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[KEY_ENABLED_LYRICS_PROVIDERS] ?: DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
    }

    val musixmatchToken: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_MUSIXMATCH_TOKEN] ?: ""
    }

    @Volatile
    var currentEnabledLyricsProviders: Set<String> = DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
        private set

    @Volatile
    var currentMusixmatchToken: String = ""
        private set

    init {
        CoroutineScope(Dispatchers.IO).launch {
            enabledLyricsProviders.collect { currentEnabledLyricsProviders = it }
        }
        CoroutineScope(Dispatchers.IO).launch {
            musixmatchToken.collect { currentMusixmatchToken = it }
        }
    }

    suspend fun setLyricsProviderEnabled(id: String, enabled: Boolean) {
        context.dataStore.edit { preferences ->
            val current = (preferences[KEY_ENABLED_LYRICS_PROVIDERS] ?: DEFAULT_ENABLED_LYRICS_PROVIDER_IDS).toMutableSet()
            if (enabled) {
                current.add(id)
            } else {
                current.remove(id)
            }
            preferences[KEY_ENABLED_LYRICS_PROVIDERS] = current
            currentEnabledLyricsProviders = current
        }
    }

    suspend fun resetLyricsProvidersToDefault() {
        context.dataStore.edit { preferences ->
            preferences[KEY_ENABLED_LYRICS_PROVIDERS] = DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
            currentEnabledLyricsProviders = DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
        }
    }

    suspend fun setMusixmatchToken(token: String) {
        val trimmed = token.trim()
        context.dataStore.edit { preferences ->
            preferences[KEY_MUSIXMATCH_TOKEN] = trimmed
            currentMusixmatchToken = trimmed
        }
    }

    // Music Folder Exclusion Settings
    val excludedFolderPaths: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[KEY_EXCLUDED_FOLDER_PATHS] ?: emptySet()
    }

    suspend fun excludeFolder(path: String) {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return
        context.dataStore.edit { preferences ->
            val current = (preferences[KEY_EXCLUDED_FOLDER_PATHS] ?: emptySet()).toMutableSet()
            current.add(trimmed)
            preferences[KEY_EXCLUDED_FOLDER_PATHS] = current
        }
    }

    suspend fun includeFolder(path: String) {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return
        context.dataStore.edit { preferences ->
            val current = (preferences[KEY_EXCLUDED_FOLDER_PATHS] ?: emptySet()).toMutableSet()
            current.remove(trimmed)
            // Also remove any parent paths that were excluding this folder
            current.removeAll { p -> trimmed == p || trimmed.startsWith("$p/") }
            preferences[KEY_EXCLUDED_FOLDER_PATHS] = current
        }
    }

    suspend fun excludeMany(paths: Collection<String>) {
        val validPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }
        if (validPaths.isEmpty()) return
        context.dataStore.edit { preferences ->
            val current = (preferences[KEY_EXCLUDED_FOLDER_PATHS] ?: emptySet()).toMutableSet()
            current.addAll(validPaths)
            preferences[KEY_EXCLUDED_FOLDER_PATHS] = current
        }
    }

    suspend fun includeMany(paths: Collection<String>) {
        val targets = paths.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (targets.isEmpty()) return
        context.dataStore.edit { preferences ->
            val current = (preferences[KEY_EXCLUDED_FOLDER_PATHS] ?: emptySet()).toMutableSet()
            current.removeAll(targets)
            current.removeAll { p -> targets.any { t -> t == p || t.startsWith("$p/") } }
            preferences[KEY_EXCLUDED_FOLDER_PATHS] = current
        }
    }

    suspend fun includeAll() {
        context.dataStore.edit { preferences ->
            preferences[KEY_EXCLUDED_FOLDER_PATHS] = emptySet()
        }
    }

    suspend fun excludeFolders(paths: Collection<String>) = excludeMany(paths)
    suspend fun includeFolders(paths: Collection<String>) = includeMany(paths)
    suspend fun includeAllFolders() = includeAll()

    // App Update Settings
    val autoDownloadUpdates: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_AUTO_DOWNLOAD_UPDATES] ?: true
    }

    val wifiOnlyUpdates: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_WIFI_ONLY_UPDATES] ?: false
    }

    val lastUpdateCheckTime: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[KEY_LAST_UPDATE_CHECK_TIME] ?: 0L
    }

    suspend fun setAutoDownloadUpdates(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_AUTO_DOWNLOAD_UPDATES] = enabled
        }
    }

    suspend fun setWifiOnlyUpdates(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_WIFI_ONLY_UPDATES] = enabled
        }
    }

    suspend fun setLastUpdateCheckTime(time: Long) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LAST_UPDATE_CHECK_TIME] = time
        }
    }

    private fun parseCountsMap(raw: String): Map<String, Int> {
        if (raw.isBlank()) return emptyMap()
        return raw.split(",").mapNotNull { entry ->
            val parts = entry.split(":")
            if (parts.size == 2) {
                val id = parts[0].trim()
                val count = parts[1].trim().toIntOrNull()
                if (id.isNotEmpty() && count != null) id to count else null
            } else null
        }.toMap()
    }

    private suspend fun incrementCounterKey(key: Preferences.Key<String>, songId: String) = withContext(Dispatchers.IO) {
        val trimmed = songId.trim()
        if (trimmed.isEmpty()) return@withContext
        context.dataStore.edit { preferences ->
            val raw = preferences[key] ?: ""
            val counts = parseCountsMap(raw).toMutableMap()
            val current = counts[trimmed] ?: 0
            counts[trimmed] = current + 1

            val finalCounts = if (counts.size > 2000) {
                counts.entries
                    .sortedByDescending { it.value }
                    .take(2000)
                    .associate { it.key to it.value }
            } else {
                counts
            }
            preferences[key] = finalCounts.entries.joinToString(",") { "${it.key}:${it.value}" }
        }
    }

    private fun removeIdFromRaw(raw: String, songId: String): String {
        if (raw.isBlank()) return ""
        return raw.split(",").mapNotNull { entry ->
            val parts = entry.split(":")
            if (parts.size == 2) {
                val id = parts[0].trim()
                val count = parts[1].trim().toIntOrNull()
                if (id.isNotEmpty() && id != songId && count != null) "$id:$count" else null
            } else null
        }.joinToString(",")
    }

    private fun removePrefixFromRaw(raw: String, prefix: String): String {
        if (raw.isBlank()) return ""
        return raw.split(",").mapNotNull { entry ->
            val parts = entry.split(":")
            if (parts.size == 2) {
                val id = parts[0].trim()
                val count = parts[1].trim().toIntOrNull()
                if (id.isNotEmpty() && !id.startsWith(prefix) && count != null) "$id:$count" else null
            } else null
        }.joinToString(",")
    }

    // Play counts for smart playlists (format: "songId:count,songId:count", max 2000 entries)
    val playCounts: Flow<Map<String, Int>> = context.dataStore.data.map { preferences ->
        parseCountsMap(preferences[KEY_PLAY_COUNTS] ?: "")
    }

    // Full play counts (songs played >= 90% or completed, format: "songId:count,songId:count", max 2000 entries)
    val fullPlayCounts: Flow<Map<String, Int>> = context.dataStore.data.map { preferences ->
        parseCountsMap(preferences[KEY_FULL_PLAY_COUNTS] ?: "")
    }

    suspend fun incrementPlayCount(songId: String) = incrementCounterKey(KEY_PLAY_COUNTS, songId)

    suspend fun incrementFullPlayCount(songId: String) = incrementCounterKey(KEY_FULL_PLAY_COUNTS, songId)

    suspend fun removePlayCount(songId: String) = withContext(Dispatchers.IO) {
        val trimmed = songId.trim()
        if (trimmed.isEmpty()) return@withContext
        context.dataStore.edit { preferences ->
            val raw = preferences[KEY_PLAY_COUNTS] ?: ""
            if (raw.isNotBlank()) {
                preferences[KEY_PLAY_COUNTS] = removeIdFromRaw(raw, trimmed)
            }
            val fullRaw = preferences[KEY_FULL_PLAY_COUNTS] ?: ""
            if (fullRaw.isNotBlank()) {
                preferences[KEY_FULL_PLAY_COUNTS] = removeIdFromRaw(fullRaw, trimmed)
            }
        }
    }

    suspend fun removePlayCountsWithPrefix(prefix: String) = withContext(Dispatchers.IO) {
        if (prefix.isEmpty()) return@withContext
        context.dataStore.edit { preferences ->
            val raw = preferences[KEY_PLAY_COUNTS] ?: ""
            if (raw.isNotBlank()) {
                preferences[KEY_PLAY_COUNTS] = removePrefixFromRaw(raw, prefix)
            }
            val fullRaw = preferences[KEY_FULL_PLAY_COUNTS] ?: ""
            if (fullRaw.isNotBlank()) {
                preferences[KEY_FULL_PLAY_COUNTS] = removePrefixFromRaw(fullRaw, prefix)
            }
        }
    }

    val animationStyle: Flow<AnimationStyle> = context.dataStore.data.map { preferences ->
        val raw = preferences[KEY_ANIMATION_STYLE]
        AnimationStyle.fromKey(raw)
    }

    suspend fun setAnimationStyle(style: AnimationStyle) {
        context.dataStore.edit { preferences ->
            preferences[KEY_ANIMATION_STYLE] = style.key
        }
    }

    val appTheme: Flow<AppTheme> = context.dataStore.data.map { preferences ->
        val raw = preferences[KEY_APP_THEME]
        AppTheme.fromKey(raw)
    }

    suspend fun setAppTheme(theme: AppTheme) {
        context.dataStore.edit { preferences ->
            preferences[KEY_APP_THEME] = theme.key
        }
    }

    val artworkTint: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_ARTWORK_TINT] ?: false
    }

    suspend fun setArtworkTint(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_ARTWORK_TINT] = enabled
        }
    }

    val miniSwipeStyle: Flow<SwipeStyle> = context.dataStore.data.map { preferences ->
        val raw = preferences[KEY_MINI_SWIPE_STYLE]
        SwipeStyle.fromKey(raw)
    }

    suspend fun setMiniSwipeStyle(style: SwipeStyle) {
        context.dataStore.edit { preferences ->
            preferences[KEY_MINI_SWIPE_STYLE] = style.key
        }
    }

    val playerTransitionStyle: Flow<PlayerTransitionStyle> = context.dataStore.data.map { preferences ->
        val raw = preferences[KEY_PLAYER_TRANSITION_STYLE]
        PlayerTransitionStyle.fromKey(raw)
    }

    suspend fun setPlayerTransitionStyle(style: PlayerTransitionStyle) {
        context.dataStore.edit { preferences ->
            preferences[KEY_PLAYER_TRANSITION_STYLE] = style.key
        }
    }

    val widgetTheme: Flow<WidgetTheme> = context.dataStore.data.map { preferences ->
        WidgetTheme.fromKey(preferences[KEY_WIDGET_THEME])
    }

    suspend fun setWidgetTheme(theme: WidgetTheme) {
        context.dataStore.edit { preferences ->
            preferences[KEY_WIDGET_THEME] = theme.key
        }
        com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(context).requestFull()
    }

    val glassBlur: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_GLASS_BLUR] ?: true
    }

    suspend fun setGlassBlur(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_GLASS_BLUR] = enabled
        }
    }

    val lockScreenEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_LOCK_SCREEN_ENABLED] ?: true
    }

    suspend fun setLockScreenEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LOCK_SCREEN_ENABLED] = enabled
        }
    }

    val lockScreenSeekBar: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_LOCK_SCREEN_SEEK_BAR] ?: true
    }

    suspend fun setLockScreenSeekBar(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LOCK_SCREEN_SEEK_BAR] = enabled
        }
    }

    val lockScreenExtraButtons: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_LOCK_SCREEN_EXTRA_BUTTONS] ?: true
    }

    suspend fun setLockScreenExtraButtons(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LOCK_SCREEN_EXTRA_BUTTONS] = enabled
        }
    }

    val lockScreenLyrics: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_LOCK_SCREEN_LYRICS] ?: true
    }

    suspend fun setLockScreenLyrics(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LOCK_SCREEN_LYRICS] = enabled
        }
    }

    val playerLayout: Flow<PlayerLayout> = context.dataStore.data.map { preferences ->
        PlayerLayout.fromKey(preferences[KEY_PLAYER_LAYOUT])
    }

    suspend fun setPlayerLayout(layout: PlayerLayout) {
        context.dataStore.edit { preferences ->
            preferences[KEY_PLAYER_LAYOUT] = layout.key
        }
    }

    val lockScreenSetupShown: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_LOCK_SCREEN_SETUP_SHOWN] ?: false
    }

    suspend fun setLockScreenSetupShown(shown: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LOCK_SCREEN_SETUP_SHOWN] = shown
        }
    }

    val homeRowsOrder: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_HOME_ROWS_ORDER] ?: ""
    }

    suspend fun setHomeRowsOrder(order: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_HOME_ROWS_ORDER] = order
        }
    }

    val homeRowsHidden: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[KEY_HOME_ROWS_HIDDEN] ?: emptySet()
    }

    suspend fun setHomeRowsHidden(hidden: Set<String>) {
        context.dataStore.edit { preferences ->
            preferences[KEY_HOME_ROWS_HIDDEN] = hidden
        }
    }

    val librarySectionsOrder: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_LIBRARY_SECTIONS_ORDER] ?: ""
    }

    suspend fun setLibrarySectionsOrder(order: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LIBRARY_SECTIONS_ORDER] = order
        }
    }

    val librarySectionsHidden: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[KEY_LIBRARY_SECTIONS_HIDDEN] ?: emptySet()
    }

    suspend fun setLibrarySectionsHidden(hidden: Set<String>) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LIBRARY_SECTIONS_HIDDEN] = hidden
        }
    }

    val librarySectionsPinned: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[KEY_LIBRARY_SECTIONS_PINNED] ?: emptySet()
    }

    suspend fun setLibrarySectionsPinned(pinned: Set<String>) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LIBRARY_SECTIONS_PINNED] = pinned
        }
    }

    suspend fun getWidgetSnapshot(): WidgetSnapshot = withContext(Dispatchers.IO) {
        val prefs = context.dataStore.data.first()
        WidgetSnapshot(
            songId = prefs[KEY_WIDGET_SONG_ID] ?: "",
            title = prefs[KEY_WIDGET_TITLE] ?: "",
            artist = prefs[KEY_WIDGET_ARTIST] ?: "",
            durationMs = prefs[KEY_WIDGET_DURATION] ?: 0L,
            isFavorite = prefs[KEY_WIDGET_FAVORITE] ?: false,
            lastPositionMs = prefs[KEY_WIDGET_POSITION] ?: 0L,
            artUri = prefs[KEY_WIDGET_ART_URI] ?: ""
        )
    }

    suspend fun saveWidgetSnapshot(snapshot: WidgetSnapshot) = withContext(Dispatchers.IO) {
        context.dataStore.edit { prefs ->
            prefs[KEY_WIDGET_SONG_ID] = snapshot.songId
            prefs[KEY_WIDGET_TITLE] = snapshot.title
            prefs[KEY_WIDGET_ARTIST] = snapshot.artist
            prefs[KEY_WIDGET_DURATION] = snapshot.durationMs
            prefs[KEY_WIDGET_FAVORITE] = snapshot.isFavorite
            prefs[KEY_WIDGET_POSITION] = snapshot.lastPositionMs
            prefs[KEY_WIDGET_ART_URI] = snapshot.artUri
        }
    }

    /** One-time migration: if min_duration was never set and legacy flag_hide_short was true/default, store 30. */
    suspend fun migrateMinDurationIfNeeded(legacyHideShort: Boolean) {
        context.dataStore.edit { prefs ->
            if (!prefs.contains(KEY_MIN_DURATION)) {
                prefs[KEY_MIN_DURATION] = if (legacyHideShort) 30 else 0
            }
        }
    }

    /** Resets all legacy settings exposed inside the redesign Settings pages. */
    suspend fun resetSettingsForRedesign() {
        context.dataStore.edit { prefs ->
            prefs[KEY_LYRICS_ENABLED] = true
            prefs[KEY_ENABLED_LYRICS_PROVIDERS] = DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
            currentEnabledLyricsProviders = DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
            prefs[KEY_MUSIXMATCH_TOKEN] = ""
            currentMusixmatchToken = ""
            prefs[KEY_CROSSFADE_DURATION] = 0
            prefs[KEY_GAPLESS_PLAYBACK] = true
            prefs[KEY_PLAYBACK_SPEED] = 1.0f
            prefs[KEY_PLAYBACK_PITCH] = 1.0f
            prefs[KEY_REPLAY_GAIN_ENABLED] = false
            prefs[KEY_EQUALIZER_PRESET] = "Normal"
            prefs[KEY_MIN_DURATION] = 30
            prefs[KEY_MAX_DURATION] = 0
            prefs[KEY_SKIP_FOLDERS] = ""
            prefs[KEY_FORCE_INCLUDE_FOLDERS] = ""
            prefs[KEY_EXCLUDED_FOLDER_PATHS] = emptySet()
            prefs[KEY_WIDGET_THEME] = WidgetTheme.FOLLOW_APP.key
            prefs[KEY_USERNAME] = ""
        }
        try {
            com.skt.music.di.ServiceLocator.provideMusicWidgetUpdater(context).requestFull()
        } catch (_: Exception) {}
    }

    suspend fun savePlaybackSession(session: PlaybackSessionState) = withContext(Dispatchers.IO) {
        if (session.queueIds.isEmpty()) return@withContext
        val obj = org.json.JSONObject().apply {
            put("queueIds", org.json.JSONArray(session.queueIds))
            if (session.unshuffledQueueIds.isNotEmpty()) {
                put("unshuffledQueueIds", org.json.JSONArray(session.unshuffledQueueIds))
            }
            put("currentIndex", session.currentIndex)
            put("currentSongId", session.currentSongId)
            put("positionMs", session.positionMs.coerceAtLeast(0L))
            put("shuffleEnabled", session.shuffleEnabled)
            put("repeatMode", session.repeatMode)
            put("playbackSpeed", session.playbackSpeed.toDouble())
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_PLAYBACK_SESSION_JSON] = obj.toString()
        }
    }

    suspend fun clearPlaybackSession() = withContext(Dispatchers.IO) {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_PLAYBACK_SESSION_JSON)
        }
    }

    suspend fun loadPlaybackSession(): PlaybackSessionState? = withContext(Dispatchers.IO) {
        try {
            val raw = context.dataStore.data.first()[KEY_PLAYBACK_SESSION_JSON] ?: return@withContext null
            if (raw.isBlank()) return@withContext null
            val obj = org.json.JSONObject(raw)
            val qArr = obj.optJSONArray("queueIds") ?: return@withContext null
            val qIds = ArrayList<String>(qArr.length())
            for (i in 0 until qArr.length()) {
                val id = qArr.optString(i, "")
                if (id.isNotEmpty()) qIds.add(id)
            }
            if (qIds.isEmpty()) return@withContext null
            val uArr = obj.optJSONArray("unshuffledQueueIds")
            val uIds = if (uArr != null) {
                ArrayList<String>(uArr.length()).apply {
                    for (i in 0 until uArr.length()) {
                        val id = uArr.optString(i, "")
                        if (id.isNotEmpty()) add(id)
                    }
                }
            } else emptyList()
            PlaybackSessionState(
                queueIds = qIds,
                unshuffledQueueIds = uIds,
                currentIndex = obj.optInt("currentIndex", 0),
                currentSongId = obj.optString("currentSongId", ""),
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                shuffleEnabled = obj.optBoolean("shuffleEnabled", false),
                repeatMode = obj.optInt("repeatMode", 0),
                playbackSpeed = obj.optDouble("playbackSpeed", 1.0).toFloat().coerceIn(0.25f, 3.0f)
            )
        } catch (_: Exception) {
            null
        }
    }
}

data class PlaybackSessionState(
    val queueIds: List<String> = emptyList(),
    val unshuffledQueueIds: List<String> = emptyList(),
    val currentIndex: Int = 0,
    val currentSongId: String = "",
    val positionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = 0,
    val playbackSpeed: Float = 1.0f
)

