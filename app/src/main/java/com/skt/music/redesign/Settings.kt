package com.skt.music.redesign

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

private val Context.sktDataStore by preferencesDataStore(name = "skt_redesign")

/** Derived feature flags for Low-end device mode (true = normal/enabled, false = disabled/lighter). */
@Immutable
data class LiteFlags(
    val blur: Boolean = true,
    val animBg: Boolean = true,
    val collage: Boolean = true,
    val wordSync: Boolean = true,
    val lyricFx: Boolean = true,
    val richMotion: Boolean = true,
    val artTheme: Boolean = true,
    val hdArt: Boolean = true,
    val widgetFx: Boolean = true
) {
    fun allEnabled(): Boolean =
        blur && animBg && collage && wordSync && lyricFx && richMotion && artTheme && hdArt && widgetFx

    fun allDisabled(): Boolean =
        !blur && !animBg && !collage && !wordSync && !lyricFx && !richMotion && !artTheme && !hdArt && !widgetFx

    fun toSnapshotString(): String = listOf(
        blur, animBg, collage, wordSync, lyricFx, richMotion, artTheme, hdArt, widgetFx
    ).joinToString(",") { if (it) "1" else "0" }

    companion object {
        val AllOff = LiteFlags(false, false, false, false, false, false, false, false, false)

        fun fromSnapshotString(raw: String): LiteFlags {
            val parts = raw.split(',')
            if (parts.size != 9) return LiteFlags()
            return LiteFlags(
                blur = parts[0] != "0",
                animBg = parts[1] != "0",
                collage = parts[2] != "0",
                wordSync = parts[3] != "0",
                lyricFx = parts[4] != "0",
                richMotion = parts[5] != "0",
                artTheme = parts[6] != "0",
                hdArt = parts[7] != "0",
                widgetFx = parts[8] != "0"
            )
        }
    }
}

/** Fixed neutral colours used when Colours from album art (fx_art_theme) is turned off. */
object LiteThemeColors {
    val Background = Color(0xFF0B0B0C)
    val Card = Color(0xFF161618)
    val Accent = ArtPalette.Default.accent
    val Palette = ArtPalette(
        accent = Accent,
        light = Color(0xFFFFA57A),
        muted = Card,
        darkVibrant = Background,
        dominant = Background
    )
}

/** Every redesign setting with its default. */
data class SktSettings(
    val bgIntensity: Int = 54,
    val darkHome: Int = 20,
    val darkSongs: Int = 25,
    val darkLibrary: Int = 25,
    val darkPlayer: Int = 40,
    val vibrancy: Int = 100,
    val haptics: Int = 1,              // -1 Off, 0 Low, 1 Medium, 2 High
    val fadeMs: Int = MotionTokens.DEFAULT_FADE_MS,
    val animSpeed: Float = 1f,
    val reduceMotion: Boolean = false,
    val playerLayout: PlayerLayout = PlayerLayout.CLASSIC,
    val progressStyle: ProgressStyle = ProgressStyle.THICK,
    val lineAnim: LineAnim = LineAnim.SLIDE,
    val lyricsInactiveBlur: Int = 0,
    val lyricsOffsetMs: Int = 0,
    val wordSync: Boolean = true,
    val lyricsEstimateWords: Boolean = true,
    val lyricsNetease: Boolean = true,
    val lyricsPreferLatin: Boolean = true,
    val lyricsShowOther: Boolean = true,
    val playerLyricLine: Boolean = true,
    val showQuality: Boolean = true,
    val showMix: Boolean = true,
    val showPicks: Boolean = true,
    val lockScreenEnabled: Boolean = true,
    val lockScreenMigratedV7: Boolean = false,
    val lockScreenPermPromptedOnce: Boolean = false,
    val lockScreenAutoCloseSeconds: Int = 5,
    val widgetLyricsWords: Boolean = false,
    val liteMode: Boolean = false,
    val fxBlur: Boolean = true,
    val fxAnimBg: Boolean = true,
    val fxCollage: Boolean = true,
    val fxWordSync: Boolean = true,
    val fxLyricFx: Boolean = true,
    val fxRichMotion: Boolean = true,
    val fxArtTheme: Boolean = true,
    val fxHdArt: Boolean = true,
    val fxWidgetFx: Boolean = true,
    val autoRefresh: Boolean = true,
    val liteSuggested: Boolean = false,
    val liteSnapshot: String = ""
) {
    val liteFlags: LiteFlags
        get() = LiteFlags(
            blur = fxBlur,
            animBg = fxAnimBg,
            collage = fxCollage,
            wordSync = fxWordSync,
            lyricFx = fxLyricFx,
            richMotion = fxRichMotion,
            artTheme = fxArtTheme,
            hdArt = fxHdArt,
            widgetFx = fxWidgetFx
        )

    fun liteSummaryLabel(): String = when {
        liteMode && liteFlags.allDisabled() -> "On"
        liteMode || !liteFlags.allEnabled() -> "Custom"
        else -> "Off"
    }

    fun darknessFor(route: String): Float = when (route) {
        "home" -> darkHome
        "library" -> darkLibrary
        "player" -> darkPlayer
        else -> darkSongs
    } / 100f
}

object SK {
    val bgIntensity = intPreferencesKey("bg_intensity")
    val darkHome = intPreferencesKey("dark_home")
    val darkSongs = intPreferencesKey("dark_songs")
    val darkLibrary = intPreferencesKey("dark_library")
    val darkPlayer = intPreferencesKey("dark_player")
    val darknessDefaultsV23Done = booleanPreferencesKey("darkness_defaults_v23_done")
    val vibrancy = intPreferencesKey("vibrancy")
    val haptics = intPreferencesKey("haptics")
    val fadeMs = intPreferencesKey("fade_ms")
    val animSpeed = floatPreferencesKey("anim_speed")
    val reduceMotion = booleanPreferencesKey("reduce_motion")
    val playerLayout = stringPreferencesKey("player_layout")
    val progressStyle = stringPreferencesKey("progress_style")
    val lineAnim = stringPreferencesKey("line_anim")
    val lyricsInactiveBlur = intPreferencesKey("lyrics_inactive_blur")
    val lyricsOffsetMs = intPreferencesKey("lyrics_offset_ms")
    val wordSync = booleanPreferencesKey("word_sync")
    val wordSyncMigratedV16 = booleanPreferencesKey("wordsync_default_migrated_v16")
    val lyricsEstimateWords = booleanPreferencesKey("lyrics_estimate_words")
    val lyricsNetease = booleanPreferencesKey("lyrics_netease")
    val lyricsPreferLatin = booleanPreferencesKey("lyrics_prefer_latin")
    val lyricsShowOther = booleanPreferencesKey("lyrics_show_other")
    val lyricsRankV30Done = booleanPreferencesKey("lyrics_rank_v30_done")
    val lyricsRankV31Done = booleanPreferencesKey("lyrics_rank_v31_done")
    val playerLyricLine = booleanPreferencesKey("player_lyric_line")
    val showQuality = booleanPreferencesKey("show_quality")
    val showMix = booleanPreferencesKey("show_mix")
    val showPicks = booleanPreferencesKey("show_picks")
    val lockScreenEnabled = booleanPreferencesKey("lockscreen_player_enabled")
    val lockScreenMigratedV7 = booleanPreferencesKey("lockscreen_default_migrated_v7")
    val lockScreenPermPromptedOnce = booleanPreferencesKey("lockscreen_perm_prompted_once")
    val lockScreenAutoCloseSeconds = intPreferencesKey("lockscreen_autoclose_seconds")
    val recentSearches = stringPreferencesKey("recent_searches")
    val pinFavorites = booleanPreferencesKey("pin_favorites")
    val pinFavoritesOrder = intPreferencesKey("pin_favorites_order")
    val libraryMetaV12Done = booleanPreferencesKey("library_meta_v12_done")
    val demoCleanupV17Done = booleanPreferencesKey("demo_cleanup_v17_done")
    val artistsView = stringPreferencesKey("artists_view")
    val widgetLyricsWords = booleanPreferencesKey("widget_lyrics_words")
    val appIcon = intPreferencesKey("app_icon")
    val skippedUpdateVersion = stringPreferencesKey("skipped_update_version")
    val liteMode = booleanPreferencesKey("lite_mode")
    val fxBlur = booleanPreferencesKey("fx_blur")
    val fxAnimBg = booleanPreferencesKey("fx_anim_bg")
    val fxCollage = booleanPreferencesKey("fx_collage")
    val fxWordSync = booleanPreferencesKey("fx_word_sync")
    val fxLyricFx = booleanPreferencesKey("fx_lyric_fx")
    val fxRichMotion = booleanPreferencesKey("fx_rich_motion")
    val fxArtTheme = booleanPreferencesKey("fx_art_theme")
    val fxHdArt = booleanPreferencesKey("fx_hd_art")
    val fxWidgetFx = booleanPreferencesKey("fx_widget_fx")
    val autoRefresh = booleanPreferencesKey("auto_refresh")
    val liteSuggested = booleanPreferencesKey("lite_suggested")
    val liteSnapshot = stringPreferencesKey("lite_snapshot")
    fun sortKey(page: String) = stringPreferencesKey("sort_$page")
}

class SktSettingsStore(context: Context) {
    private val appContext = context.applicationContext
    private val ds = appContext.sktDataStore
    private val scanStatePrefs by lazy {
        appContext.getSharedPreferences("skt_scan_state", Context.MODE_PRIVATE)
    }
    private val litePrefs by lazy {
        appContext.getSharedPreferences("skt_lite_prefs", Context.MODE_PRIVATE)
    }
    private val safe = ds.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }
    private val migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val layoutV26MigratedOnce = AtomicBoolean(false)
    @Volatile
    private var cachedSongsSort: Pair<String, String>? = null

    fun isFirstScanDoneSync(): Boolean = scanStatePrefs.getBoolean("first_scan_done", false)

    fun setFirstScanDoneSync(done: Boolean = true) {
        scanStatePrefs.edit().putBoolean("first_scan_done", done).apply()
    }

    fun isHdArtEnabledSync(): Boolean = litePrefs.getBoolean("fx_hd_art", true)

    fun getLiteFlagsSync(): LiteFlags = LiteFlags(
        blur = litePrefs.getBoolean("fx_blur", true),
        animBg = litePrefs.getBoolean("fx_anim_bg", true),
        collage = litePrefs.getBoolean("fx_collage", true),
        wordSync = litePrefs.getBoolean("fx_word_sync", true),
        lyricFx = litePrefs.getBoolean("fx_lyric_fx", true),
        richMotion = litePrefs.getBoolean("fx_rich_motion", true),
        artTheme = litePrefs.getBoolean("fx_art_theme", true),
        hdArt = litePrefs.getBoolean("fx_hd_art", true),
        widgetFx = litePrefs.getBoolean("fx_widget_fx", true)
    )

    private fun mirrorLiteFlags(flags: LiteFlags) {
        litePrefs.edit()
            .putBoolean("fx_blur", flags.blur)
            .putBoolean("fx_anim_bg", flags.animBg)
            .putBoolean("fx_collage", flags.collage)
            .putBoolean("fx_word_sync", flags.wordSync)
            .putBoolean("fx_lyric_fx", flags.lyricFx)
            .putBoolean("fx_rich_motion", flags.richMotion)
            .putBoolean("fx_art_theme", flags.artTheme)
            .putBoolean("fx_hd_art", flags.hdArt)
            .putBoolean("fx_widget_fx", flags.widgetFx)
            .apply()
    }

    val flow: Flow<SktSettings> = safe.map { p ->
        val d = SktSettings()
        val rawLayout = p[SK.playerLayout]
        val resolvedLayout = resolvePlayerLayout(rawLayout)
        if (rawLayout != null && PlayerLayout.entries.none { it.name == rawLayout } && layoutV26MigratedOnce.compareAndSet(false, true)) {
            migrationScope.launch { runPlayerLayoutV26Migration() }
        }
        val settings = SktSettings(
            bgIntensity = p[SK.bgIntensity] ?: d.bgIntensity,
            darkHome = p[SK.darkHome] ?: d.darkHome,
            darkSongs = p[SK.darkSongs] ?: d.darkSongs,
            darkLibrary = p[SK.darkLibrary] ?: d.darkLibrary,
            darkPlayer = (p[SK.darkPlayer] ?: d.darkPlayer).coerceIn(0, 95),
            vibrancy = p[SK.vibrancy] ?: d.vibrancy,
            haptics = (p[SK.haptics] ?: d.haptics).coerceIn(-1, 2),
            fadeMs = p[SK.fadeMs] ?: d.fadeMs,
            animSpeed = p[SK.animSpeed] ?: d.animSpeed,
            reduceMotion = p[SK.reduceMotion] ?: d.reduceMotion,
            playerLayout = resolvedLayout,
            progressStyle = enumOr(p[SK.progressStyle] ?: "", d.progressStyle),
            lineAnim = enumOr(p[SK.lineAnim] ?: "", d.lineAnim),
            lyricsInactiveBlur = p[SK.lyricsInactiveBlur] ?: d.lyricsInactiveBlur,
            lyricsOffsetMs = (p[SK.lyricsOffsetMs] ?: d.lyricsOffsetMs).coerceIn(-500, 500),
            wordSync = p[SK.wordSync] ?: d.wordSync,
            lyricsEstimateWords = p[SK.lyricsEstimateWords] ?: d.lyricsEstimateWords,
            lyricsNetease = p[SK.lyricsNetease] ?: d.lyricsNetease,
            lyricsPreferLatin = p[SK.lyricsPreferLatin] ?: d.lyricsPreferLatin,
            lyricsShowOther = p[SK.lyricsShowOther] ?: d.lyricsShowOther,
            playerLyricLine = p[SK.playerLyricLine] ?: d.playerLyricLine,
            showQuality = p[SK.showQuality] ?: d.showQuality,
            showMix = p[SK.showMix] ?: d.showMix,
            showPicks = p[SK.showPicks] ?: d.showPicks,
            lockScreenEnabled = p[SK.lockScreenEnabled] ?: d.lockScreenEnabled,
            lockScreenMigratedV7 = p[SK.lockScreenMigratedV7] ?: d.lockScreenMigratedV7,
            lockScreenPermPromptedOnce = p[SK.lockScreenPermPromptedOnce] ?: d.lockScreenPermPromptedOnce,
            lockScreenAutoCloseSeconds = (p[SK.lockScreenAutoCloseSeconds] ?: d.lockScreenAutoCloseSeconds)
                .takeIf { it in listOf(5, 10, 15, 30) } ?: d.lockScreenAutoCloseSeconds,
            widgetLyricsWords = p[SK.widgetLyricsWords] ?: d.widgetLyricsWords,
            liteMode = p[SK.liteMode] ?: d.liteMode,
            fxBlur = p[SK.fxBlur] ?: d.fxBlur,
            fxAnimBg = p[SK.fxAnimBg] ?: d.fxAnimBg,
            fxCollage = p[SK.fxCollage] ?: d.fxCollage,
            fxWordSync = p[SK.fxWordSync] ?: d.fxWordSync,
            fxLyricFx = p[SK.fxLyricFx] ?: d.fxLyricFx,
            fxRichMotion = p[SK.fxRichMotion] ?: d.fxRichMotion,
            fxArtTheme = p[SK.fxArtTheme] ?: d.fxArtTheme,
            fxHdArt = p[SK.fxHdArt] ?: d.fxHdArt,
            fxWidgetFx = p[SK.fxWidgetFx] ?: d.fxWidgetFx,
            autoRefresh = p[SK.autoRefresh] ?: d.autoRefresh,
            liteSuggested = p[SK.liteSuggested] ?: d.liteSuggested,
            liteSnapshot = p[SK.liteSnapshot] ?: d.liteSnapshot
        )
        mirrorLiteFlags(settings.liteFlags)
        settings
    }.distinctUntilChanged()

    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        ds.edit { it[key] = value }
        when (key) {
            SK.fxBlur, SK.fxAnimBg, SK.fxCollage, SK.fxWordSync,
            SK.fxLyricFx, SK.fxRichMotion, SK.fxArtTheme, SK.fxHdArt, SK.fxWidgetFx -> {
                litePrefs.edit().putBoolean(key.name, value as Boolean).apply()
            }
        }
    }

    /** Removes the given preference keys so their default values apply again. */
    suspend fun resetKeys(vararg keys: Preferences.Key<*>) {
        cachedSongsSort = null
        ds.edit { p -> keys.forEach { p.remove(it) } }
    }

    /** Removes the given flag_* preference keys so their default values apply again. */
    suspend fun resetFlags(vararg names: String) {
        ds.edit { p -> names.forEach { p.remove(booleanPreferencesKey("flag_$it")) } }
    }

    /** Reads legacy flag_hide_short value (default true) once for migrating to SettingsManager.minDuration. */
    suspend fun readLegacyHideShortFlag(): Boolean =
        safe.first()[booleanPreferencesKey("flag_hide_short")] ?: true

    /** One-time migration for v7: forces lock screen player ON once for fresh installs and updates. */
    suspend fun runLockScreenV7Migration() {
        ds.edit { p ->
            if (p[SK.lockScreenMigratedV7] != true) {
                p[SK.lockScreenEnabled] = true
                p[SK.lockScreenMigratedV7] = true
            }
        }
    }

    /** One-time migration for v16: sets word-by-word highlight ON once for existing users. */
    suspend fun runWordSyncV16Migration() {
        ds.edit { p ->
            if (p[SK.wordSyncMigratedV16] != true) {
                p[SK.wordSync] = true
                p[SK.wordSyncMigratedV16] = true
            }
        }
    }

    /** One-time migration for v23: sets darkness defaults (Songs 25, Library 25, Player 40) once. */
    suspend fun runDarknessDefaultsV23Migration() {
        ds.edit { p ->
            if (p[SK.darknessDefaultsV23Done] != true) {
                p[SK.darkSongs] = 25
                p[SK.darkLibrary] = 25
                p[SK.darkPlayer] = 40
                p[SK.darknessDefaultsV23Done] = true
            }
        }
    }

    /** One-time migration for v26: maps removed/unknown saved player_layout values back to CLASSIC. */
    suspend fun runPlayerLayoutV26Migration() {
        ds.edit { p ->
            val saved = p[SK.playerLayout]
            if (saved != null && PlayerLayout.entries.none { it.name == saved }) {
                p[SK.playerLayout] = resolvePlayerLayout(saved).name
            }
        }
    }

    private fun resolvePlayerLayout(saved: String?): PlayerLayout {
        if (saved.isNullOrBlank()) return PlayerLayout.CLASSIC
        PlayerLayout.entries.firstOrNull { it.name == saved }?.let { return it }
        saved.toIntOrNull()?.let { idx ->
            return PlayerLayout.entries.getOrElse(idx) { PlayerLayout.CLASSIC }
        }
        return PlayerLayout.CLASSIC
    }

    /** Extra on/off switches (Settings pages that have no dedicated field). */
    fun boolFlow(name: String, default: Boolean): Flow<Boolean> =
        safe.map { it[booleanPreferencesKey("flag_$name")] ?: default }.distinctUntilChanged()

    suspend fun setBool(name: String, value: Boolean) { ds.edit { it[booleanPreferencesKey("flag_$name")] = value } }

    suspend fun resetAll() {
        cachedSongsSort = null
        ds.edit { p ->
            val migrated = p[SK.lockScreenMigratedV7] ?: false
            val prompted = p[SK.lockScreenPermPromptedOnce] ?: false
            val wsMigrated = p[SK.wordSyncMigratedV16] ?: false
            val demoCleaned = p[SK.demoCleanupV17Done] ?: false
            val darknessMigrated = p[SK.darknessDefaultsV23Done] ?: false
            val rankV30Done = p[SK.lyricsRankV30Done] ?: false
            val rankV31Done = p[SK.lyricsRankV31Done] ?: false
            val liteSuggested = p[SK.liteSuggested] ?: false
            p.clear()
            p[SK.lockScreenMigratedV7] = migrated
            p[SK.lockScreenPermPromptedOnce] = prompted
            p[SK.wordSyncMigratedV16] = wsMigrated
            p[SK.demoCleanupV17Done] = demoCleaned
            p[SK.darknessDefaultsV23Done] = darknessMigrated
            p[SK.lyricsRankV30Done] = rankV30Done
            p[SK.lyricsRankV31Done] = rankV31Done
            p[SK.liteSuggested] = liteSuggested
        }
        mirrorLiteFlags(LiteFlags())
    }

    /** Atomically turns Low-end device mode ON (snapshotting current flags and disabling all 9) or OFF (restoring snapshot). */
    suspend fun setLiteMode(enabled: Boolean) {
        var applied = LiteFlags()
        ds.edit { p ->
            if (enabled) {
                val current = LiteFlags(
                    blur = p[SK.fxBlur] ?: true,
                    animBg = p[SK.fxAnimBg] ?: true,
                    collage = p[SK.fxCollage] ?: true,
                    wordSync = p[SK.fxWordSync] ?: true,
                    lyricFx = p[SK.fxLyricFx] ?: true,
                    richMotion = p[SK.fxRichMotion] ?: true,
                    artTheme = p[SK.fxArtTheme] ?: true,
                    hdArt = p[SK.fxHdArt] ?: true,
                    widgetFx = p[SK.fxWidgetFx] ?: true
                )
                p[SK.liteSnapshot] = current.toSnapshotString()
                p[SK.liteMode] = true
                p[SK.fxBlur] = false
                p[SK.fxAnimBg] = false
                p[SK.fxCollage] = false
                p[SK.fxWordSync] = false
                p[SK.fxLyricFx] = false
                p[SK.fxRichMotion] = false
                p[SK.fxArtTheme] = false
                p[SK.fxHdArt] = false
                p[SK.fxWidgetFx] = false
                applied = LiteFlags.AllOff
            } else {
                val restored = LiteFlags.fromSnapshotString(p[SK.liteSnapshot].orEmpty())
                p[SK.liteMode] = false
                p[SK.fxBlur] = restored.blur
                p[SK.fxAnimBg] = restored.animBg
                p[SK.fxCollage] = restored.collage
                p[SK.fxWordSync] = restored.wordSync
                p[SK.fxLyricFx] = restored.lyricFx
                p[SK.fxRichMotion] = restored.richMotion
                p[SK.fxArtTheme] = restored.artTheme
                p[SK.fxHdArt] = restored.hdArt
                p[SK.fxWidgetFx] = restored.widgetFx
                applied = restored
            }
        }
        mirrorLiteFlags(applied)
    }

    /** Resets Low-end device mode page: master OFF, all 9 fx_* TRUE, auto_refresh TRUE. */
    suspend fun resetLowEndPage() {
        ds.edit { p ->
            p[SK.liteMode] = false
            p[SK.fxBlur] = true
            p[SK.fxAnimBg] = true
            p[SK.fxCollage] = true
            p[SK.fxWordSync] = true
            p[SK.fxLyricFx] = true
            p[SK.fxRichMotion] = true
            p[SK.fxArtTheme] = true
            p[SK.fxHdArt] = true
            p[SK.fxWidgetFx] = true
            p[SK.autoRefresh] = true
            p.remove(SK.liteSnapshot)
        }
        mirrorLiteFlags(LiteFlags())
    }

    suspend fun markLiteSuggested() {
        ds.edit { p -> p[SK.liteSuggested] = true }
    }

    val recentSearchesFlow: Flow<List<String>> = safe.map { p ->
        val raw = p[SK.recentSearches].orEmpty()
        if (raw.isBlank()) emptyList() else raw.split('\n').filter { it.isNotBlank() }.take(8)
    }.distinctUntilChanged()

    suspend fun addRecentSearch(query: String) {
        val cleaned = query.trim().replace("\n", " ")
        if (cleaned.isEmpty()) return
        ds.edit { p ->
            val current = p[SK.recentSearches].orEmpty().split('\n').filter { it.isNotBlank() }
            val updated = (listOf(cleaned) + current.filterNot { it.equals(cleaned, ignoreCase = true) }).take(8)
            p[SK.recentSearches] = updated.joinToString("\n")
        }
    }

    suspend fun removeRecentSearch(query: String) {
        ds.edit { p ->
            val current = p[SK.recentSearches].orEmpty().split('\n').filter { it.isNotBlank() }
            val updated = current.filterNot { it.equals(query, ignoreCase = true) }
            p[SK.recentSearches] = updated.joinToString("\n")
        }
    }

    suspend fun clearRecentSearches() {
        ds.edit { it.remove(SK.recentSearches) }
    }

    val pinFavoritesFlow: Flow<Boolean> = safe.map { it[SK.pinFavorites] ?: false }.distinctUntilChanged()
    val pinFavoritesOrderFlow: Flow<Int> = safe.map { it[SK.pinFavoritesOrder] ?: 0 }.distinctUntilChanged()

    suspend fun setPinFavorites(pinned: Boolean, order: Int? = null) {
        ds.edit { p ->
            p[SK.pinFavorites] = pinned
            if (order != null) p[SK.pinFavoritesOrder] = order
        }
    }

    suspend fun setPinFavoritesOrder(order: Int) {
        ds.edit { p -> p[SK.pinFavoritesOrder] = order }
    }

    fun getSongsSortInitialSync(): Pair<String, String> {
        cachedSongsSort?.let { return it }
        val loaded = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            val p = safe.first()
            val id = p[SK.sortKey("songs")] ?: "date_added"
            val defaultDir = if (id == "title" || id == "artist" || id == "album") "asc" else "desc"
            val dir = p[SK.sortKey("songs_dir")] ?: defaultDir
            id to dir
        }
        cachedSongsSort = loaded
        return loaded
    }

    fun sortFlow(page: String, default: String): Flow<String> =
        safe.map { it[SK.sortKey(page)] ?: default }.distinctUntilChanged()

    suspend fun setSort(page: String, value: String) {
        if (page == "songs" || page == "songs_dir") {
            cachedSongsSort = null
        }
        ds.edit { p -> p[SK.sortKey(page)] = value }
    }

    val artistsViewFlow: Flow<String> = safe.map { it[SK.artistsView] ?: "grid" }.distinctUntilChanged()

    suspend fun setArtistsView(mode: String) {
        ds.edit { p -> p[SK.artistsView] = mode }
    }

    suspend fun isLibraryMetaV12Done(): Boolean = safe.first()[SK.libraryMetaV12Done] == true

    suspend fun setLibraryMetaV12Done() {
        ds.edit { p -> p[SK.libraryMetaV12Done] = true }
    }

    suspend fun isDemoCleanupV17Done(): Boolean = safe.first()[SK.demoCleanupV17Done] == true

    suspend fun setDemoCleanupV17Done() {
        ds.edit { p -> p[SK.demoCleanupV17Done] = true }
    }

    val skippedUpdateVersionFlow: Flow<String?> = safe.map { it[SK.skippedUpdateVersion] }.distinctUntilChanged()

    suspend fun setSkippedUpdateVersion(version: String) {
        ds.edit { p -> p[SK.skippedUpdateVersion] = version }
    }

    suspend fun isLyricsPreferLatin(): Boolean = safe.first()[SK.lyricsPreferLatin] ?: true

    suspend fun isLyricsShowOther(): Boolean = safe.first()[SK.lyricsShowOther] ?: true

    suspend fun isLyricsRankV30Done(): Boolean = safe.first()[SK.lyricsRankV30Done] == true

    suspend fun setLyricsRankV30Done() {
        ds.edit { p -> p[SK.lyricsRankV30Done] = true }
    }

    suspend fun isLyricsRankV31Done(): Boolean = safe.first()[SK.lyricsRankV31Done] == true

    suspend fun setLyricsRankV31Done() {
        ds.edit { p -> p[SK.lyricsRankV31Done] = true }
    }
}

@Composable
fun SktSettingsStore.collectSettings(): State<SktSettings> = flow.collectAsState(initial = SktSettings())

@Composable
fun SktSettingsStore.collectRecentSearches(): State<List<String>> = recentSearchesFlow.collectAsState(initial = emptyList())

@Composable
fun SktSettingsStore.flagState(name: String, default: Boolean): State<Boolean> =
    remember(name) { boolFlow(name, default) }.collectAsState(initial = default)
