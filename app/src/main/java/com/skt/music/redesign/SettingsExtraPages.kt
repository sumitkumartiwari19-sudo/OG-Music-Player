package com.skt.music.redesign

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.skt.music.BuildConfig
import com.skt.music.data.lyrics.ALL_LYRICS_PROVIDERS_INFO
import com.skt.music.data.lyrics.DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
import com.skt.music.di.ServiceLocator
import com.skt.music.player.PlayerManager
import com.skt.music.update.UpdateState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private val providerDisplayNames = mapOf(
    "lrclib" to "LRCLIB",
    "lyricsovh" to "lyrics.ovh",
    "netease" to "NetEase",
    "kugou" to "KuGou",
    "musixmatch" to "Musixmatch",
    "paxsenix" to "Paxsenix",
    "betterlyrics" to "BetterLyrics",
    "lyricsplus" to "LyricsPlus",
    "lrcred" to "LRC.red",
    "amll_ttml" to "AMLL-TTML"
)

@Composable
internal fun InterfacePage(c: SettingsCtx) {
    val s = c.s
    val d = remember { SktSettings() }
    val ctx = LocalContext.current
    val view = LocalView.current
    val supportsIconPicker = Build.VERSION.SDK_INT >= 26
    var currentIconId by remember {
        mutableIntStateOf(if (supportsIconPicker) readActiveAppIcon(ctx) else DEFAULT_APP_ICON_ID)
    }
    var iconSheetOpen by remember { mutableStateOf(false) }

    fun selectIcon(iconId: Int) {
        if (applyAppIcon(ctx, iconId)) {
            currentIconId = iconId
            c.set(SK.appIcon, iconId)
        }
    }

    val changed = s.vibrancy != d.vibrancy ||
        s.bgIntensity != d.bgIntensity ||
        s.darkHome != d.darkHome ||
        s.darkSongs != d.darkSongs ||
        s.darkLibrary != d.darkLibrary ||
        s.darkPlayer != d.darkPlayer ||
        s.showMix != d.showMix ||
        s.showPicks != d.showPicks ||
        s.haptics != d.haptics ||
        s.fadeMs != d.fadeMs ||
        s.animSpeed != d.animSpeed ||
        s.reduceMotion != d.reduceMotion ||
        (supportsIconPicker && currentIconId != DEFAULT_APP_ICON_ID)

    SectionLabel("Colours")
    SettingsGroupCard {
        SliderRow("Accent vibrancy", s.vibrancy, 0..150, "%", d.vibrancy) { c.set(SK.vibrancy, it) }
        SettingsDivider()
        SliderRow("Background intensity", s.bgIntensity, 0..100, "%", d.bgIntensity) { c.set(SK.bgIntensity, it) }
    }
    SectionLabel("Darkness")
    SettingsGroupCard {
        SliderRow("Home", s.darkHome, 0..95, "%", d.darkHome) { c.set(SK.darkHome, it) }
        SettingsDivider()
        SliderRow("Songs", s.darkSongs, 0..95, "%", d.darkSongs) { c.set(SK.darkSongs, it) }
        SettingsDivider()
        SliderRow("Library", s.darkLibrary, 0..95, "%", d.darkLibrary) { c.set(SK.darkLibrary, it) }
        SettingsDivider()
        SliderRow("Player", s.darkPlayer, 0..95, "%", d.darkPlayer) { c.set(SK.darkPlayer, it) }
    }
    SectionLabel("Home")
    SettingsGroupCard {
        SwitchRow("Today Mix", null, s.showMix, d.showMix) { c.set(SK.showMix, it) }
        SettingsDivider()
        SwitchRow("Picks For You", null, s.showPicks, d.showPicks) { c.set(SK.showPicks, it) }
    }
    SectionLabel("Motion & feedback")
    SettingsGroupCard {
        ChipRow(
            title = "Haptics",
            options = listOf(-1, 0, 1, 2),
            selected = s.haptics,
            default = d.haptics,
            label = {
                when (it) {
                    -1 -> "Off"
                    0 -> "Low"
                    1 -> "Medium"
                    else -> "High"
                }
            },
            hapticOnPick = false
        ) { level ->
            c.set(SK.haptics, level)
            if (level >= 0) SktHaptics.perform(ctx, view, level)
        }
        SettingsDivider()
        SliderRow("Fade duration", s.fadeMs, 0..600, "ms", d.fadeMs) { c.set(SK.fadeMs, it) }
        SettingsDivider()
        SliderRow(
            title = "Animation speed",
            value = (s.animSpeed * 100).roundToInt(),
            range = 50..200,
            unit = "%",
            default = (d.animSpeed * 100).roundToInt()
        ) { c.set(SK.animSpeed, it / 100f) }
        SettingsDivider()
        SwitchRow("Reduce motion", null, s.reduceMotion, d.reduceMotion) { c.set(SK.reduceMotion, it) }
    }
    if (supportsIconPicker) {
        SectionLabel("Launcher")
        SettingsGroupCard {
            AppIconSettingsRow(
                currentIconId = currentIconId,
                onOpenPicker = { iconSheetOpen = true },
                onReset = { selectIcon(DEFAULT_APP_ICON_ID) }
            )
        }
    }
    ResetPageRow(enabled = changed) {
        c.scope.launch {
            c.store.resetKeys(
                SK.vibrancy, SK.bgIntensity,
                SK.darkHome, SK.darkSongs, SK.darkLibrary, SK.darkPlayer,
                SK.showMix, SK.showPicks,
                SK.haptics, SK.fadeMs, SK.animSpeed, SK.reduceMotion,
                SK.appIcon
            )
        }
        if (supportsIconPicker && currentIconId != DEFAULT_APP_ICON_ID) {
            selectIcon(DEFAULT_APP_ICON_ID)
        }
    }
    if (iconSheetOpen && supportsIconPicker) {
        AppIconPickerSheet(
            selectedIconId = currentIconId,
            onSelect = { selectIcon(it) },
            onDismiss = { iconSheetOpen = false }
        )
    }
}

@Composable
internal fun NowPlayingPage(c: SettingsCtx, previewState: PlayerUiState) {
    val s = c.s
    val d = remember { SktSettings() }
    val changed = s.playerLayout != d.playerLayout || s.progressStyle != d.progressStyle || s.showQuality != d.showQuality

    SettingsGroupCard {
        PlayerStylePicker(
            current = s.playerLayout,
            onSave = { c.set(SK.playerLayout, it.name) },
            modifier = Modifier.clip(RoundedCornerShape(22.dp)),
            previewState = previewState
        )
    }
    SettingsGroupCard {
        ChipRow("Seek bar", ProgressStyle.values().toList(), s.progressStyle, d.progressStyle, { it.label }) {
            c.set(SK.progressStyle, it.name)
        }
        SettingsDivider()
        SwitchRow("Show audio quality chip", "High Quality | OPUS | 141 kbps", s.showQuality, d.showQuality) {
            c.set(SK.showQuality, it)
        }
    }
    ResetPageRow(enabled = changed) {
        c.scope.launch { c.store.resetKeys(SK.playerLayout, SK.progressStyle, SK.showQuality) }
    }
}

@Composable
internal fun LyricsPage(c: SettingsCtx) {
    val ctx = LocalContext.current
    val s = c.s
    val d = remember { SktSettings() }
    val lyricsEnabled by c.settingsManager.lyricsEnabled.collectAsState(initial = true)
    val enabledProviders by c.settingsManager.enabledLyricsProviders.collectAsState(initial = DEFAULT_ENABLED_LYRICS_PROVIDER_IDS)
    val token by c.settingsManager.musixmatchToken.collectAsState(initial = "")
    var draftToken by remember(token) { mutableStateOf(token) }

    val changed = !lyricsEnabled ||
        s.playerLyricLine != d.playerLyricLine ||
        s.lineAnim != d.lineAnim ||
        s.lyricsOffsetMs != d.lyricsOffsetMs ||
        s.wordSync != d.wordSync ||
        s.lyricsEstimateWords != d.lyricsEstimateWords ||
        s.lyricsNetease != d.lyricsNetease ||
        s.lyricsPreferLatin != d.lyricsPreferLatin ||
        s.lyricsShowOther != d.lyricsShowOther ||
        enabledProviders != DEFAULT_ENABLED_LYRICS_PROVIDER_IDS ||
        token.isNotEmpty()

    SectionLabel("Player")
    SettingsGroupCard {
        SwitchRow(
            title = "Show lyrics in player",
            subtitle = "Classic and Immersive styles",
            checked = s.playerLyricLine,
            default = d.playerLyricLine
        ) { c.set(SK.playerLyricLine, it) }
        SettingsDivider()
        SwitchRow("Show lyrics", "Hide lyrics button and stop fetching when off", lyricsEnabled, true) {
            c.vm.setLyricsEnabled(it)
        }
        SettingsDivider()
        ChipRow("Line change animation", LineAnim.values().toList(), s.lineAnim, d.lineAnim, { it.label }) {
            c.set(SK.lineAnim, it.name)
        }
        SettingsDivider()
        SliderRow(
            title = "Lyrics sync offset",
            value = s.lyricsOffsetMs,
            range = -500..500,
            unit = "ms",
            default = d.lyricsOffsetMs,
            step = 50,
            valueLabel = { if (it > 0) "+${it}ms" else "${it}ms" },
            subtitle = "If lyrics feel early or late"
        ) {
            c.set(SK.lyricsOffsetMs, it)
        }
        SettingsDivider()
        SwitchRow("Word-by-word highlight", "Only when the lyrics have word timing", s.wordSync, d.wordSync) {
            c.set(SK.wordSync, it)
        }
        SettingsDivider()
        SwitchRow(
            title = "Estimate word timing",
            subtitle = "Highlights words even when the lyrics only have line timing.",
            checked = s.lyricsEstimateWords,
            default = d.lyricsEstimateWords
        ) { c.set(SK.lyricsEstimateWords, it) }
        SettingsDivider()
        SwitchRow(
            title = "Use NetEase for word-synced lyrics",
            subtitle = "Finds real word timing online. Needs internet.",
            checked = s.lyricsNetease,
            default = d.lyricsNetease
        ) { c.set(SK.lyricsNetease, it) }
        SettingsDivider()
        SwitchRow(
            title = "Prefer English (Latin) lyrics",
            subtitle = "Pick romanised or English script before Hindi script",
            checked = s.lyricsPreferLatin,
            default = d.lyricsPreferLatin
        ) { c.set(SK.lyricsPreferLatin, it) }
        SettingsDivider()
        SwitchRow(
            title = "Show other-language lyrics",
            subtitle = "Show Punjabi, Urdu, Tamil and other scripts when found",
            checked = s.lyricsShowOther,
            default = d.lyricsShowOther
        ) {
            c.set(SK.lyricsShowOther, it)
            ServiceLocator.provideLyricsLoader(ctx).clearCache()
        }
    }

    SectionLabel("Lyrics sources")
    SettingsGroupCard {
        ALL_LYRICS_PROVIDERS_INFO.forEachIndexed { idx, info ->
            val label = providerDisplayNames[info.id] ?: info.name
            val isOn = enabledProviders.contains(info.id)
            SwitchRow(
                title = label,
                subtitle = info.description.ifBlank { null },
                checked = isOn,
                default = info.defaultEnabled
            ) { enabled -> c.vm.setLyricsProviderEnabled(info.id, enabled) }
            if (info.id == "musixmatch" && isOn) {
                SettingsDivider()
                SettingsTextFieldRow(
                    title = "Musixmatch token",
                    value = draftToken,
                    placeholder = "Paste personal user token",
                    isPassword = true,
                    onValueChange = {
                        draftToken = it
                        c.vm.setMusixmatchToken(it)
                    }
                )
            }
            if (idx < ALL_LYRICS_PROVIDERS_INFO.lastIndex) SettingsDivider()
        }
    }

    ResetPageRow(enabled = changed) {
        c.scope.launch {
            c.store.resetKeys(
                SK.playerLyricLine,
                SK.lineAnim,
                SK.lyricsOffsetMs,
                SK.wordSync,
                SK.lyricsEstimateWords,
                SK.lyricsNetease,
                SK.lyricsPreferLatin,
                SK.lyricsShowOther
            )
            ServiceLocator.provideLyricsLoader(ctx).clearCache()
            c.settingsManager.resetLyricsProvidersToDefault()
        }
        c.vm.setLyricsEnabled(true)
        c.vm.setMusixmatchToken("")
    }
}

@Composable
internal fun PlaybackPage(c: SettingsCtx) {
    val audioFocus by c.store.flagState("audio_focus", true)
    val pauseUnplug by c.store.flagState("pause_unplug", true)
    val crossfade by c.settingsManager.crossfadeDuration.collectAsState(initial = 0)
    val gapless by c.settingsManager.gaplessPlayback.collectAsState(initial = true)
    val speed by c.settingsManager.playbackSpeed.collectAsState(initial = 1.0f)
    val pitch by c.settingsManager.playbackPitch.collectAsState(initial = 1.0f)
    val replayGain by c.settingsManager.replayGainEnabled.collectAsState(initial = false)
    val eqPreset by c.settingsManager.equalizerPreset.collectAsState(initial = "Normal")
    val eqSupported = remember(c.vm) { c.vm.isEqualizerSupported() }
    val pitchInt = (pitch * 100f).roundToInt().coerceIn(50, 200)
    val speedOptions = remember { listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f) }

    val changed = audioFocus != true || pauseUnplug != true ||
        crossfade != 0 || !gapless || speed != 1.0f || pitchInt != 100 ||
        replayGain || (eqSupported && eqPreset != "Normal")

    SectionLabel("Behaviour")
    SettingsGroupCard {
        FlagRow(c, "audio_focus", "Pause when another app plays", true)
        SettingsDivider()
        FlagRow(c, "pause_unplug", "Pause when headset unplugs", true)
    }
    SectionLabel("Transitions")
    SettingsGroupCard {
        SliderRow(
            title = "Crossfade",
            value = crossfade,
            range = 0..12,
            default = 0,
            valueLabel = { if (it == 0) "Off" else "${it}s" }
        ) { c.vm.setCrossfadeDuration(it) }
        SettingsDivider()
        SwitchRow("Gapless playback", "No silence between tracks", gapless, true) {
            c.vm.setGaplessPlayback(it)
        }
    }
    SectionLabel("Sound")
    SettingsGroupCard {
        ChipRow(
            title = "Playback speed",
            options = speedOptions,
            selected = speedOptions.minByOrNull { kotlin.math.abs(it - speed) } ?: 1.0f,
            default = 1.0f,
            label = { v -> if (v == v.toInt().toFloat()) "${v.toInt()}x" else "${v}x" }
        ) { c.vm.setPlaybackSpeed(it) }
        SettingsDivider()
        SliderRow(
            title = "Pitch",
            value = pitchInt,
            range = 50..200,
            default = 100,
            step = 5,
            valueLabel = { String.format(Locale.US, "%.2fx", it / 100f) }
        ) { c.vm.setPlaybackPitch(it / 100f) }
        SettingsDivider()
        SwitchRow("ReplayGain", "Normalize loudness across tracks", replayGain, false) {
            c.vm.setReplayGainEnabled(it)
        }
        if (eqSupported) {
            SettingsDivider()
            ChipRow(
                title = "Equalizer preset",
                options = PlayerManager.EQ_PRESETS,
                selected = eqPreset,
                default = "Normal",
                label = { it }
            ) { c.vm.applyEqualizerPreset(it) }
        }
    }
    ResetPageRow(enabled = changed) {
        c.scope.launch { c.store.resetFlags("audio_focus", "pause_unplug") }
        c.vm.setCrossfadeDuration(0)
        c.vm.setGaplessPlayback(true)
        c.vm.setPlaybackSpeed(1.0f)
        c.vm.setPlaybackPitch(1.0f)
        c.vm.setReplayGainEnabled(false)
        if (eqSupported) c.vm.applyEqualizerPreset("Normal")
    }
}

private fun formatDurationLabel(sec: Int): String = when {
    sec <= 0 -> "Off"
    sec < 60 -> "${sec}s"
    sec % 60 == 0 -> "${sec / 60}m"
    else -> "${sec / 60}m ${sec % 60}s"
}

@Composable
internal fun MusicManagementPage(c: SettingsCtx, onOpenExcluded: () -> Unit) {
    val minDur by c.settingsManager.minDuration.collectAsState(initial = 30)
    val maxDur by c.settingsManager.maxDuration.collectAsState(initial = 0)
    val skipFolders by c.vm.skipFoldersList.collectAsState()
    val excludedPaths by c.vm.excludedFolderPaths.collectAsState()
    val isScanning by c.vm.isScanning.collectAsState()
    val totalExcluded = skipFolders.size + excludedPaths.size
    val motion = LocalMotion.current

    val isResumed = rememberIsResumed()
    val spin = if (isScanning && isResumed && !motion.reduce) {
        val inf = rememberInfiniteTransition(label = "scan_spin")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "scan_angle"
        ).value
    } else {
        0f
    }
    val changed = minDur != 30 || maxDur != 0 || totalExcluded > 0

    SettingsGroupCard {
        SliderRow(
            title = "Minimum track length",
            value = minDur.coerceIn(0, 300),
            range = 0..300,
            default = 30,
            step = 5,
            valueLabel = ::formatDurationLabel
        ) { c.vm.setMinDuration(it) }
        SettingsDivider()
        SliderRow(
            title = "Maximum track length",
            value = maxDur.coerceIn(0, 3600),
            range = 0..3600,
            default = 0,
            step = 30,
            valueLabel = ::formatDurationLabel
        ) { c.vm.setMaxDuration(it) }
    }
    SettingsGroupCard {
        NavRow(
            icon = Icons.Rounded.FolderOff,
            title = "Excluded folders",
            subtitle = if (totalExcluded == 0) "None" else "$totalExcluded folder${if (totalExcluded == 1) "" else "s"} excluded",
            onClick = onOpenExcluded
        )
        SettingsDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .bounceClick(enabled = !isScanning) { c.vm.scanLocalFiles() }
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(20.dp).rotate(if (isScanning && !motion.reduce) spin else 0f)
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text("Rescan library", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                SubText(if (isScanning) "Scanning device..." else "Look for new or changed audio files", 12.sp)
            }
        }
    }
    ResetPageRow(enabled = changed) {
        c.vm.setMinDuration(30)
        c.vm.setMaxDuration(0)
        c.scope.launch {
            c.settingsManager.setSkipFolders("")
            c.settingsManager.includeAllFolders()
        }
    }
}

private fun extractFolderInfo(uri: Uri): Pair<String, String> {
    val seg = Uri.decode(uri.lastPathSegment ?: uri.toString())
    val cleanPath = seg.substringAfter(':', seg).trim('/')
    val name = cleanPath.substringAfterLast('/').ifBlank { "Folder" }
    return name to if (cleanPath.isNotBlank()) "/$cleanPath" else seg
}

@Composable
internal fun ExcludedFoldersPage(c: SettingsCtx) {
    val ctx = LocalContext.current
    val skipFolders by c.vm.skipFoldersList.collectAsState()
    val excludedPaths by c.vm.excludedFolderPaths.collectAsState()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            val (name, path) = extractFolderInfo(uri)
            c.vm.addSkipFolder(uri, name, path)
        }
    }

    SettingsGroupCard {
        NavRow(Icons.Rounded.CreateNewFolder, "Add folder", "Exclude songs inside a folder") {
            picker.launch(null)
        }
    }

    if (skipFolders.isEmpty() && excludedPaths.isEmpty()) {
        SettingsGroupCard {
            Text(
                "No excluded folders",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 14.sp,
                modifier = Modifier.padding(18.dp)
            )
        }
    } else {
        SectionLabel("Excluded")
        SettingsGroupCard {
            var idx = 0
            val total = skipFolders.size + excludedPaths.size
            skipFolders.forEach { folder ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.FolderOff, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(folder.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        SubText(folder.path, 12.sp)
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                            .bounceClick { c.vm.removeSkipFolder(folder) },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Rounded.Close, "Remove folder", tint = Color.White, modifier = Modifier.size(18.dp)) }
                }
                idx++
                if (idx < total) SettingsDivider()
            }
            excludedPaths.sorted().forEach { path ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.FolderOff, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(path.substringAfterLast('/').ifBlank { path }, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        SubText(path, 12.sp)
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                            .bounceClick { c.vm.includeFolder(path) },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Rounded.Close, "Remove folder", tint = Color.White, modifier = Modifier.size(18.dp)) }
                }
                idx++
                if (idx < total) SettingsDivider()
            }
        }
    }
}

@Composable
internal fun LockScreenPage(c: SettingsCtx, onLockSetup: () -> Unit) {
    val ctx = LocalContext.current
    val s = c.s
    val d = remember { SktSettings() }
    val owner = LocalLifecycleOwner.current
    val flowState by LockScreenPermissionFlow.state.collectAsState()
    var permTick by remember { mutableIntStateOf(0) }
    var showDelayDialog by remember { mutableStateOf(false) }
    var showAllowDialog by remember { mutableStateOf(false) }

    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) permTick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(flowState) {
        if (flowState == LockPermFlowState.Idle) permTick++
    }

    val missingPerms = remember(permTick) { LockPerms.anySetupPermissionMissing(ctx) }
    val changed = s.lockScreenEnabled != d.lockScreenEnabled || s.lockScreenAutoCloseSeconds != d.lockScreenAutoCloseSeconds

    SettingsGroupCard {
        SwitchRow(
            title = "Lock screen player",
            subtitle = "Show the full player on the lock screen while music plays",
            checked = s.lockScreenEnabled,
            default = d.lockScreenEnabled
        ) { enable ->
            if (enable) {
                showAllowDialog = true
            } else {
                c.set(SK.lockScreenEnabled, false)
                c.set(SK.lockScreenPermPromptedOnce, true)
            }
        }

        if (s.lockScreenEnabled && missingPerms) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Permission needed", color = Color.White.copy(alpha = 0.60f), fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { LockScreenPermissionFlow.start(ctx) }) {
                    Text("Allow", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        SettingsDivider()

        val delayEnabled = s.lockScreenEnabled
        Row(
            Modifier
                .fillMaxWidth()
                .alpha(if (delayEnabled) 1f else 0.38f)
                .then(if (delayEnabled) Modifier.bounceClick { showDelayDialog = true } else Modifier)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Close after pause", color = Color.White, fontSize = 16.sp)
                Text("${s.lockScreenAutoCloseSeconds} seconds", color = Color.White.copy(alpha = 0.60f), fontSize = 12.sp)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = Color.White.copy(alpha = 0.45f))
        }
    }

    SettingsGroupCard {
        NavRow(Icons.Rounded.Lock, "Lock screen setup", "Permissions and battery") { onLockSetup() }
    }

    ResetPageRow(enabled = changed) {
        c.scope.launch { c.store.resetKeys(SK.lockScreenEnabled, SK.lockScreenAutoCloseSeconds) }
    }

    if (showAllowDialog) {
        AllowLockScreenPlayerDialog(
            onAllow = {
                showAllowDialog = false
                c.set(SK.lockScreenEnabled, true)
                c.set(SK.lockScreenPermPromptedOnce, true)
                LockScreenPermissionFlow.start(ctx)
            },
            onNotNow = {
                showAllowDialog = false
                c.set(SK.lockScreenEnabled, false)
                c.set(SK.lockScreenPermPromptedOnce, true)
            }
        )
    }

    if (showDelayDialog) {
        val options = listOf(5, 10, 15, 30)
        SettingsDialog(
            onDismiss = { showDelayDialog = false },
            title = "Close after pause",
            content = {
                Column {
                    options.forEach { sec ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .bounceClick {
                                    c.set(SK.lockScreenAutoCloseSeconds, sec)
                                    showDelayDialog = false
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = s.lockScreenAutoCloseSeconds == sec,
                                onClick = {
                                    c.set(SK.lockScreenAutoCloseSeconds, sec)
                                    showDelayDialog = false
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Color.White,
                                    unselectedColor = Color.White.copy(alpha = 0.45f)
                                )
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("$sec seconds", color = Color.White, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {
                Text(
                    "Cancel",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 14.sp,
                    modifier = Modifier.clip(CircleShape).bounceClick { showDelayDialog = false }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        )
    }
}

@Composable
internal fun AppUpdatesPage(c: SettingsCtx) {
    val ctx = LocalContext.current
    val updateManager = remember(ctx) { ServiceLocator.provideAppUpdateManager(ctx.applicationContext) }
    val updateState by updateManager.updateState.collectAsState()
    val lastCheckMs by c.settingsManager.lastUpdateCheckTime.collectAsState(initial = 0L)
    val autoUpdate by c.store.flagState("auto_update", true)
    val wifiOnly by c.store.flagState("wifi_only", false)
    val changed = !autoUpdate || wifiOnly

    val lastCheckedText = remember(lastCheckMs) {
        if (lastCheckMs <= 0L) "Never"
        else SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(lastCheckMs))
    }

    val statusText = when (val st = updateState) {
        is UpdateState.Idle -> "Tap to check for updates"
        is UpdateState.Checking -> "Checking..."
        is UpdateState.UpToDate -> "Already latest"
        is UpdateState.Available -> "Update v${st.info.latestVersion} available"
        is UpdateState.Downloading -> "Downloading ${(st.progress * 100).toInt()}%"
        is UpdateState.ReadyToInstall -> "Update v${st.info.latestVersion} ready to install"
        is UpdateState.Installing -> "Installing..."
        is UpdateState.Error -> st.message
    }

    val openSheetAndCheck: () -> Unit = {
        val st = updateManager.updateState.value
        if (st is UpdateState.Idle || st is UpdateState.UpToDate || st is UpdateState.Error) {
            updateManager.checkForUpdates(isManual = true)
        }
        ServiceLocator.onOpenUpdateSheet?.invoke()
    }

    SectionLabel("Updates")
    SettingsGroupCard {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .bounceClick { openSheetAndCheck() }
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Current version", color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text("v${BuildConfig.VERSION_NAME}", color = Color.White.copy(alpha = 0.60f), fontSize = 14.sp)
        }
        SettingsDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Last checked", color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(lastCheckedText, color = Color.White.copy(alpha = 0.60f), fontSize = 14.sp)
        }
        SettingsDivider()
        NavRow(Icons.Rounded.SystemUpdate, "Check for updates", statusText) {
            openSheetAndCheck()
        }
    }

    SectionLabel("Preferences")
    SettingsGroupCard {
        FlagRow(
            c,
            "auto_update",
            "Check automatically",
            true,
            "Show the update sheet once when a new release is found"
        )
        SettingsDivider()
        FlagRow(
            c,
            "wifi_only",
            "Wi-Fi only",
            false,
            "Only check for updates on Wi-Fi"
        )
    }

    ResetPageRow(enabled = changed) {
        c.scope.launch { c.store.resetFlags("auto_update", "wifi_only") }
    }
}

/** Complete About page for Sumit Kumar Tiwari. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AboutPage() {
    val ctx = LocalContext.current
    val view = LocalView.current
    val hapticsLevel = LocalSettings.current.haptics
    val pal = LocalPalette.current
    val motion = LocalMotion.current

    val updateManager = remember(ctx) { ServiceLocator.provideAppUpdateManager(ctx.applicationContext) }
    val openUpdateSheet: () -> Unit = {
        val st = updateManager.updateState.value
        if (st is UpdateState.Idle || st is UpdateState.UpToDate || st is UpdateState.Error) {
            updateManager.checkForUpdates(isManual = true)
        }
        ServiceLocator.onOpenUpdateSheet?.invoke()
    }

    val isResumed = rememberIsResumed()
    val animateGlow = isResumed && LocalLite.current.animBg && !motion.reduce
    val glowScale: Float
    val glowAlpha: Float
    if (animateGlow) {
        val inf = rememberInfiniteTransition(label = "about_glow")
        glowScale = inf.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(tween(3000, easing = SktEaseInOut), RepeatMode.Reverse),
            label = "glow_scale"
        ).value
        glowAlpha = inf.animateFloat(
            initialValue = 0.5f,
            targetValue = 0.8f,
            animationSpec = infiniteRepeatable(tween(3000, easing = SktEaseInOut), RepeatMode.Reverse),
            label = "glow_alpha"
        ).value
    } else {
        glowScale = 1.0f
        glowAlpha = 0.5f
    }

    val tileGrad = Brush.verticalGradient(listOf(pal.muted, pal.darkVibrant))

    StaggerItem(0) {
        Column(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.size(116.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(96.dp)
                        .graphicsLayer {
                            scaleX = if (motion.reduce) 1f else glowScale
                            scaleY = if (motion.reduce) 1f else glowScale
                            alpha = if (motion.reduce) 0.5f else glowAlpha
                        }
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(pal.muted.copy(alpha = 0.55f), Color.Transparent)))
                )
                Box(
                    Modifier.size(88.dp).clip(CircleShape).background(tileGrad),
                    contentAlignment = Alignment.Center
                ) {
                    Text("SKT", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("OG Music Player", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(CircleShape)
                    .bounceClick { openUpdateSheet() }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    color = Color.White.copy(alpha = 0.60f),
                    fontSize = 13.sp
                )
            }
        }
    }

    StaggerItem(1) {
        SectionLabel("Developer")
        SettingsGroupCard {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(tileGrad),
                    contentAlignment = Alignment.Center
                ) {
                    Text("ST", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.padding(start = 14.dp)) {
                    Text("Sumit Kumar Tiwari", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Independent Android Developer", color = Color.White.copy(alpha = 0.60f), fontSize = 13.sp)
                }
            }
            SettingsDivider()
            NavRow(Icons.Rounded.Code, "GitHub", "sumitkumartiwari19-sudo") { openExternalUrl(ctx, SktLinks.GITHUB) }
            SettingsDivider()
            NavRow(Icons.Rounded.PhotoCamera, "Instagram", "@sumitkumartiwari19") { openExternalUrl(ctx, SktLinks.INSTAGRAM) }
            SettingsDivider()
            NavRow(Icons.Rounded.Email, "Email", "mr.sumitkumartiwari19@gmail.com") { openExternalUrl(ctx, SktLinks.EMAIL) }
        }
    }

    StaggerItem(2) {
        SectionLabel("App")
        SettingsGroupCard {
            NavRow(Icons.Rounded.SystemUpdate, "Check for updates", "v${BuildConfig.VERSION_NAME}") {
                openUpdateSheet()
            }
            SettingsDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 15.dp)) {
                Text("Built with", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                SubText("Kotlin, Jetpack Compose, Media3", 12.sp)
            }
        }
    }

    StaggerItem(3) {
        Text(
            "Made with care by Sumit Kumar Tiwari",
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp)
        )
    }
}
