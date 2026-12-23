package com.skt.music.data.repository

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.skt.music.ui.theme.DefaultAccent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.appearanceDataStore: DataStore<Preferences> by preferencesDataStore(name = "skt_appearance_settings")

enum class ArtColorMode {
    AUTO,
    MATCH_ACCENT,
    CUSTOM
}

/**
 * Repository managing UI appearance settings persisted in Jetpack DataStore:
 * - accentColor
 * - artColorMode (AUTO / MATCH_ACCENT / CUSTOM)
 * - customArtColor
 * All exposed as StateFlow.
 */
class AppearanceRepository(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
) {
    companion object {
        val KEY_ACCENT_COLOR = stringPreferencesKey("appearance_accent_color")
        val KEY_ART_COLOR_MODE = stringPreferencesKey("appearance_art_color_mode")
        val KEY_CUSTOM_ART_COLOR = stringPreferencesKey("appearance_custom_art_color")

        const val DEFAULT_ACCENT_HEX = "#FFD23F"
        const val DEFAULT_CUSTOM_ART_HEX = "#5AA9FF"

        fun parseColorHex(hex: String, fallback: Color): Color {
            return try {
                val clean = hex.trim().removePrefix("#")
                val colorInt = when (clean.length) {
                    6 -> (0xFF000000 or clean.toLong(16)).toInt()
                    8 -> clean.toLong(16).toInt()
                    else -> return fallback
                }
                Color(colorInt)
            } catch (_: Exception) {
                fallback
            }
        }

        fun colorToHex(color: Color): String {
            val argb = (color.value shr 32).toInt() and 0xFFFFFF
            return String.format("#%06X", argb)
        }
    }

    val accentColorHex: StateFlow<String> = context.appearanceDataStore.data
        .map { prefs -> prefs[KEY_ACCENT_COLOR] ?: DEFAULT_ACCENT_HEX }
        .stateIn(scope, SharingStarted.Eagerly, DEFAULT_ACCENT_HEX)

    val accentColor: StateFlow<Color> = context.appearanceDataStore.data
        .map { prefs ->
            parseColorHex(prefs[KEY_ACCENT_COLOR] ?: DEFAULT_ACCENT_HEX, DefaultAccent)
        }
        .stateIn(scope, SharingStarted.Eagerly, DefaultAccent)

    val artColorMode: StateFlow<ArtColorMode> = context.appearanceDataStore.data
        .map { prefs ->
            val modeStr = prefs[KEY_ART_COLOR_MODE] ?: ArtColorMode.AUTO.name
            try {
                ArtColorMode.valueOf(modeStr)
            } catch (_: Exception) {
                ArtColorMode.AUTO
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, ArtColorMode.AUTO)

    val customArtColorHex: StateFlow<String> = context.appearanceDataStore.data
        .map { prefs -> prefs[KEY_CUSTOM_ART_COLOR] ?: DEFAULT_CUSTOM_ART_HEX }
        .stateIn(scope, SharingStarted.Eagerly, DEFAULT_CUSTOM_ART_HEX)

    val customArtColor: StateFlow<Color> = context.appearanceDataStore.data
        .map { prefs ->
            parseColorHex(prefs[KEY_CUSTOM_ART_COLOR] ?: DEFAULT_CUSTOM_ART_HEX, Color(0xFF5AA9FF))
        }
        .stateIn(scope, SharingStarted.Eagerly, Color(0xFF5AA9FF))

    suspend fun setAccentColor(hex: String) {
        context.appearanceDataStore.edit { prefs ->
            prefs[KEY_ACCENT_COLOR] = hex
        }
    }

    suspend fun setAccentColor(color: Color) {
        setAccentColor(colorToHex(color))
    }

    suspend fun setArtColorMode(mode: ArtColorMode) {
        context.appearanceDataStore.edit { prefs ->
            prefs[KEY_ART_COLOR_MODE] = mode.name
        }
    }

    suspend fun setCustomArtColor(hex: String) {
        context.appearanceDataStore.edit { prefs ->
            prefs[KEY_CUSTOM_ART_COLOR] = hex
        }
    }

    suspend fun setCustomArtColor(color: Color) {
        setCustomArtColor(colorToHex(color))
    }
}
