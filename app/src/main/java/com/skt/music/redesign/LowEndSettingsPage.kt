package com.skt.music.redesign

import android.app.ActivityManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal const val SIX_GB_BYTES = 6L * 1024L * 1024L * 1024L

internal fun isLowEndDeviceMetrics(
    isLowRamDevice: Boolean,
    memoryClassMb: Int,
    totalMemBytes: Long
): Boolean = isLowRamDevice || memoryClassMb <= 256 || (totalMemBytes in 1L..SIX_GB_BYTES)

fun isLowEndDevice(context: Context): Boolean {
    return try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        isLowEndDeviceMetrics(
            isLowRamDevice = am.isLowRamDevice,
            memoryClassMb = am.memoryClass,
            totalMemBytes = mi.totalMem
        )
    } catch (_: Exception) {
        false
    }
}

@Composable
internal fun LowEndSettingsPage(
    c: SettingsCtx,
    onOpenCrossfade: () -> Unit
) {
    val ctx = LocalContext.current
    val s = c.s
    val changed = s.liteMode || !s.liteFlags.allEnabled() || !s.autoRefresh

    SettingsGroupCard(modifier = Modifier.testTag("low_end_master_card")) {
        SwitchRow(
            title = "Low-end device mode",
            subtitle = "Turns off heavy effects so the app runs lighter, cooler and uses less memory",
            checked = s.liteMode,
            default = false
        ) { enabled ->
            c.scope.launch {
                c.store.setLiteMode(enabled)
                if (enabled) {
                    Toast.makeText(ctx, "Low-end mode on", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    SectionLabel("Heavy features")
    SettingsGroupCard(modifier = Modifier.testTag("low_end_features_card")) {
        SwitchRow(
            title = "Blur effects",
            subtitle = "Blurred backgrounds in player, mini player and sheets",
            checked = s.fxBlur,
            default = true
        ) { c.set(SK.fxBlur, it) }
        SettingsDivider()

        SwitchRow(
            title = "Animated backgrounds",
            subtitle = "Moving gradients and backdrops",
            checked = s.fxAnimBg,
            default = true
        ) { c.set(SK.fxAnimBg, it) }
        SettingsDivider()

        SwitchRow(
            title = "Home collage animation",
            subtitle = "Animated album-art collage on Home",
            checked = s.fxCollage,
            default = true
        ) { c.set(SK.fxCollage, it) }
        SettingsDivider()

        SwitchRow(
            title = "Word-by-word lyrics",
            subtitle = "Per-word highlight and estimated words (off = line by line)",
            checked = s.fxWordSync,
            default = true
        ) { c.set(SK.fxWordSync, it) }
        SettingsDivider()

        SwitchRow(
            title = "Lyrics effects",
            subtitle = "Inactive-line blur/scale and live lyric line animation",
            checked = s.fxLyricFx,
            default = true
        ) { c.set(SK.fxLyricFx, it) }
        SettingsDivider()

        SwitchRow(
            title = "Rich animations",
            subtitle = "Player expand, lyrics morph, art swipe and mini-player effects (off = short simple fades)",
            checked = s.fxRichMotion,
            default = true
        ) { c.set(SK.fxRichMotion, it) }
        SettingsDivider()

        SwitchRow(
            title = "Colours from album art",
            subtitle = "Dynamic theme from the song art (off = one fixed normal theme)",
            checked = s.fxArtTheme,
            default = true
        ) { c.set(SK.fxArtTheme, it) }
        SettingsDivider()

        SwitchRow(
            title = "High-quality album art",
            subtitle = "Full-size art in the player (off = smaller, lighter images)",
            checked = s.fxHdArt,
            default = true
        ) { c.set(SK.fxHdArt, it) }
        SettingsDivider()

        SwitchRow(
            title = "Widget effects",
            subtitle = "Cover backgrounds and word colours on widgets (off = plain widgets)",
            checked = s.fxWidgetFx,
            default = true
        ) { c.set(SK.fxWidgetFx, it) }
    }

    SectionLabel("Not changed by this mode")
    SettingsGroupCard {
        SwitchRow(
            title = "Auto refresh library",
            subtitle = "Silently check for new songs after launch",
            checked = s.autoRefresh,
            default = true
        ) { c.set(SK.autoRefresh, it) }
        SettingsDivider()
        NavRow(
            icon = Icons.Rounded.Tune,
            title = "Crossfade",
            subtitle = "Open playback crossfade settings",
            onClick = onOpenCrossfade
        )
    }

    Text(
        text = "Lock screen player, notification, widgets and playback are never turned off by this mode.",
        color = Color.White.copy(alpha = 0.55f),
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    )

    ResetPageRow(enabled = changed) {
        c.scope.launch { c.store.resetLowEndPage() }
    }
}

@Composable
internal fun LowEndSuggestionDialog(
    onTurnOn: () -> Unit,
    onDismiss: () -> Unit
) {
    SettingsDialog(
        onDismiss = onDismiss,
        title = "Phone feels slow?",
        content = {
            Text(
                text = "Turn on Low-end device mode to make the app lighter. You can change every option in Settings > Miscellaneous.",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        },
        dismissButton = {
            Row(
                Modifier
                    .height(48.dp)
                    .clip(CircleShape)
                    .bounceClick(onClick = onDismiss)
                    .padding(horizontal = 16.dp)
                    .testTag("low_end_suggest_dismiss"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text("No thanks", color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        },
        confirmButton = {
            Row(
                Modifier
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .bounceClick(onClick = onTurnOn)
                    .padding(horizontal = 20.dp)
                    .testTag("low_end_suggest_turn_on"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text("Turn on", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
