package com.skt.music.redesign

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skt.music.R

internal const val DEFAULT_APP_ICON_ID = 3

/** Manifest namespace prefix for MainActivity and its IconSkt* activity aliases. */
private const val ALIAS_CLASS_PREFIX = "com.skt.music.IconSkt"

internal data class AppIconOption(
    val id: Int,
    val label: String,
    @ColorRes val bgRes: Int,
    @DrawableRes val fgRes: Int
)

internal val APP_ICON_OPTIONS = listOf(
    AppIconOption(3, "Default", R.color.skt_icon_3_bg, R.drawable.ic_skt_icon_3_fg),
    AppIconOption(1, "Vinyl", R.color.skt_icon_1_bg, R.drawable.ic_skt_icon_1_fg),
    AppIconOption(2, "Pink player", R.color.skt_icon_2_bg, R.drawable.ic_skt_icon_2_fg),
    AppIconOption(6, "Blue disc", R.color.skt_icon_6_bg, R.drawable.ic_skt_icon_6_fg),
    AppIconOption(7, "Black vinyl", R.color.skt_icon_7_bg, R.drawable.ic_skt_icon_7_fg),
    AppIconOption(10, "Disc note", R.color.skt_icon_10_bg, R.drawable.ic_skt_icon_10_fg)
)

internal fun appIconLabel(id: Int): String =
    APP_ICON_OPTIONS.firstOrNull { it.id == id }?.label ?: "Default"

private fun aliasComponent(context: Context, iconId: Int): ComponentName =
    ComponentName(context.packageName, "$ALIAS_CLASS_PREFIX$iconId")

/**
 * Reads the currently enabled launcher icon alias from PackageManager.
 * If none is explicitly enabled, defaults to icon 3 (and enables it if it was disabled).
 */
internal fun readActiveAppIcon(context: Context): Int {
    return try {
        val pm = context.packageManager
        for (option in APP_ICON_OPTIONS) {
            val state = pm.getComponentEnabledSetting(aliasComponent(context, option.id))
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return option.id
            }
        }
        val defaultState = pm.getComponentEnabledSetting(aliasComponent(context, DEFAULT_APP_ICON_ID))
        if (defaultState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            defaultState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        ) {
            applyAppIcon(context, DEFAULT_APP_ICON_ID)
        }
        DEFAULT_APP_ICON_ID
    } catch (_: Throwable) {
        DEFAULT_APP_ICON_ID
    }
}

/**
 * Switches launcher icon safely: enables the target alias FIRST, then disables the other five,
 * using DONT_KILL_APP so the session is preserved where supported by the launcher.
 */
internal fun applyAppIcon(context: Context, iconId: Int): Boolean {
    val target = APP_ICON_OPTIONS.firstOrNull { it.id == iconId }?.id ?: DEFAULT_APP_ICON_ID
    return try {
        val pm = context.packageManager
        pm.setComponentEnabledSetting(
            aliasComponent(context, target),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        APP_ICON_OPTIONS.forEach { option ->
            if (option.id != target) {
                pm.setComponentEnabledSetting(
                    aliasComponent(context, option.id),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
        true
    } catch (_: Throwable) {
        false
    }
}

/** Settings row opening the App icon picker, with inline per-control ResetMiniButton. */
@Composable
internal fun AppIconSettingsRow(
    currentIconId: Int,
    onOpenPicker: () -> Unit,
    onReset: () -> Unit
) {
    val current = APP_ICON_OPTIONS.firstOrNull { it.id == currentIconId } ?: APP_ICON_OPTIONS.first()
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("app_icon_row")
            .bounceClick(onClick = onOpenPicker)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colorResource(current.bgRes)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(current.fgRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.requiredSize(36.dp * 1.5f)
            )
        }
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "App icon",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                ResetMiniButton(visible = currentIconId != DEFAULT_APP_ICON_ID, onReset = onReset)
            }
            SubText(current.label, 12.sp)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = Color.White.copy(alpha = 0.45f))
    }
}

/** Bottom sheet displaying the 6 adaptive launcher icons in a 3-column grid. */
@Composable
internal fun AppIconPickerSheet(
    selectedIconId: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val accent = ensureReadable(LocalPalette.current.accent)
    val checkTint = if (accent.luminance() > 0.5f) Color.Black else Color.White

    SktSheet(onDismiss = onDismiss) { dismiss ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Apps, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "App icon",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(20.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            APP_ICON_OPTIONS.chunked(3).forEach { rowItems ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    rowItems.forEach { option ->
                        val isSelected = option.id == selectedIconId
                        AppIconTile(
                            option = option,
                            selected = isSelected,
                            accent = accent,
                            checkTint = checkTint,
                            onClick = {
                                onSelect(option.id)
                                dismiss()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = "Your launcher may take a few seconds to update the icon. If the app closes, just open it again.",
            color = Color.White.copy(alpha = 0.58f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        )
    }
}

@Composable
private fun AppIconTile(
    option: AppIconOption,
    selected: Boolean,
    accent: Color,
    checkTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tileShape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .testTag("app_icon_tile_${option.id}")
            .semantics {
                role = Role.Button
                this.selected = selected
                contentDescription = if (selected) "${option.label}, selected" else option.label
            }
            .bounceClick(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(tileShape)
                    .background(colorResource(option.bgRes))
                    .then(
                        if (selected) Modifier.border(2.dp, accent, tileShape)
                        else Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), tileShape)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(option.fgRes),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.requiredSize(64.dp * 1.5f)
                )
            }
            if (selected) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = checkTint,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = option.label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
