package com.skt.music.redesign

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewmodel.compose.viewModel
import com.skt.music.data.local.SettingsManager
import com.skt.music.di.ServiceLocator
import com.skt.music.viewmodel.MusicViewModel
import com.skt.music.widget.WidgetTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Put YOUR real links here. */
object SktLinks {
    const val GITHUB = "https://github.com/sumitkumartiwari19-sudo"
    const val INSTAGRAM = "https://instagram.com/sumitkumartiwari19"
    const val EMAIL = "mailto:mr.sumitkumartiwari19@gmail.com"
}

private data class Entry(
    val key: String,
    val title: String,
    val icon: ImageVector,
    val keywords: List<String> = emptyList()
)

private val group1 = listOf(
    Entry("interface", "Player Interface", Icons.Rounded.Palette, listOf("colour", "color", "vibrancy", "background", "intensity", "darkness", "home", "songs", "library", "player", "today mix", "picks", "haptics", "vibration", "fade", "animation", "speed", "reduce motion", "app icon", "icon", "launcher")),
    Entry("nowplaying", "Now Playing", Icons.Rounded.PlayCircle, listOf("layout", "style", "seek bar", "wavy", "audio quality", "chip")),
    Entry("lyrics", "Lyrics", Icons.Rounded.Notes, listOf("show lyrics", "line change", "animation", "inactive", "blur", "word", "english", "latin", "hindi", "romanised", "prefer", "sources", "lrclib", "netease", "kugou", "musixmatch", "token", "paxsenix", "betterlyrics", "lyricsplus", "lrc.red", "amll", "ovh"))
)
private val group2 = listOf(
    Entry("playback", "Playback & Audio", Icons.Rounded.GraphicEq, listOf("audio focus", "headset", "unplug", "crossfade", "gapless", "playback speed", "pitch", "replaygain", "equalizer", "eq", "preset")),
    Entry("network", "Network & Internet", Icons.Rounded.Wifi, listOf("online lyrics", "wifi", "wi-fi")),
    Entry("music", "Music Management", Icons.Rounded.LibraryMusic, listOf("minimum", "maximum", "track length", "duration", "excluded", "folders", "skip", "rescan", "scan"))
)
private val group3 = listOf(
    Entry("lockscreen", "Lock Screen", Icons.Rounded.Lock, listOf("lock screen", "lock screen setup", "permissions", "battery", "overlay", "full-screen", "auto-start", "close after pause", "permission")),
    Entry("widget", "Widget", Icons.Rounded.Widgets, listOf("widget", "theme", "amoled", "frosted"))
)
private val groupUpdates = listOf(
    Entry("updates", "App updates", Icons.Rounded.SystemUpdate, listOf("update", "version", "check", "download"))
)
private val group4 = listOf(
    Entry("misc", "Miscellaneous", Icons.Rounded.Tune, listOf("name", "profile", "greeting", "recent searches", "clear", "reset")),
    Entry("low_end", "For low-end devices", Icons.Rounded.Speed, listOf("low end", "lite", "slow", "lag", "heat", "blur", "battery", "performance", "light")),
    Entry("about", "About", Icons.Rounded.Info, listOf("developer", "sumit", "version", "package", "github", "instagram", "email")),
    Entry("support", "Support Us", Icons.Rounded.Favorite, listOf("github", "instagram", "email", "contact"))
)

internal class SettingsCtx(
    val s: SktSettings,
    val store: SktSettingsStore,
    val scope: CoroutineScope,
    val vm: MusicViewModel,
    val settingsManager: SettingsManager
) {
    fun <T> set(k: Preferences.Key<T>, v: T) { scope.launch { store.set(k, v) } }
}

private fun pageDepth(page: String): Int = when (page) {
    "root" -> 0
    "excluded_folders", "low_end" -> 2
    else -> 1
}

@Composable
fun SettingsRoot(
    store: SktSettingsStore,
    onClose: () -> Unit,
    onLockSetup: () -> Unit,
    previewState: PlayerUiState = PlayerUiState()
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val settingsManager = remember(appCtx) { ServiceLocator.provideSettingsManager(appCtx) }
    val vm: MusicViewModel = viewModel(factory = MusicViewModel.provideFactory(appCtx))
    val s by store.collectSettings()
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    val c = remember(s, store, scope, vm, settingsManager) { SettingsCtx(s, store, scope, vm, settingsManager) }

    var page by rememberSaveable { mutableStateOf("root") }
    var query by rememberSaveable { mutableStateOf("") }

    BackHandler {
        when (page) {
            "root" -> onClose()
            "excluded_folders" -> page = "music"
            "low_end" -> page = "misc"
            else -> page = "root"
        }
    }

    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (motion.reduce) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                val forward = pageDepth(targetState) >= pageDepth(initialState)
                val dur = motion.ms(300)
                if (forward) {
                    (slideInHorizontally(tween(dur, easing = EmphasizedDecelerate)) { it / 4 } + fadeIn(tween(dur))) togetherWith
                        (slideOutHorizontally(tween(dur, easing = EmphasizedDecelerate)) { -it / 6 } + fadeOut(tween(dur)))
                } else {
                    (slideInHorizontally(tween(dur, easing = EmphasizedDecelerate)) { -it / 6 } + fadeIn(tween(dur))) togetherWith
                        (slideOutHorizontally(tween(dur, easing = EmphasizedDecelerate)) { it / 4 } + fadeOut(tween(dur)))
                }
            }
        },
        label = "settings_page_nav"
    ) { targetPage ->
        when (targetPage) {
            "root" -> SettingsPage(
                title = "Settings",
                onBack = onClose,
                trailing = {
                    Box(
                        Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(SettingsTopCircleBg)
                            .bounceClick { page = "about" },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Rounded.Info, "About", tint = Color.White, modifier = Modifier.size(24.dp)) }
                }
            ) {
                StaggerItem(0) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 8.dp)
                            .height(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(SettingsSearchBg)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            cursorBrush = SolidColor(Color.White),
                            textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                            decorationBox = { inner ->
                                if (query.isEmpty()) Text("Search settings", color = Color.White.copy(alpha = 0.5f), fontSize = 16.sp)
                                inner()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                val q = query.trim()
                if (q.isNotEmpty()) {
                    val allEntries = group1 + group2 + group3 + groupUpdates + group4
                    val matches = allEntries.filter { e ->
                        e.title.contains(q, ignoreCase = true) || e.keywords.any { it.contains(q, ignoreCase = true) }
                    }
                    StaggerItem(1) {
                        SettingsGroupCard {
                            if (matches.isEmpty()) {
                                Text(
                                    "No matching settings",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(18.dp)
                                )
                            } else {
                                matches.forEachIndexed { idx, e ->
                                    NavRow(e.icon, e.title) { page = e.key }
                                    if (idx < matches.lastIndex) SettingsDivider()
                                }
                            }
                        }
                    }
                } else {
                    val groups = listOf(group1, group2, group3, groupUpdates, group4)
                    groups.forEachIndexed { gIdx, g ->
                        StaggerItem(gIdx + 1) {
                            SettingsGroupCard {
                                g.forEachIndexed { idx, e ->
                                    NavRow(e.icon, e.title) { page = e.key }
                                    if (idx < g.lastIndex) SettingsDivider()
                                }
                            }
                        }
                    }
                }
            }
            "interface" -> SettingsPage("Player Interface", { page = "root" }) { InterfacePage(c) }
            "nowplaying" -> SettingsPage("Now Playing", { page = "root" }) { NowPlayingPage(c, previewState) }
            "lyrics" -> SettingsPage("Lyrics", { page = "root" }) { LyricsPage(c) }
            "playback" -> SettingsPage("Playback & Audio", { page = "root" }) { PlaybackPage(c) }
            "network" -> SettingsPage("Network & Internet", { page = "root" }) { NetworkPage(c) }
            "music" -> SettingsPage("Music Management", { page = "root" }) {
                MusicManagementPage(c) { page = "excluded_folders" }
            }
            "excluded_folders" -> SettingsPage("Excluded folders", { page = "music" }) {
                ExcludedFoldersPage(c)
            }
            "lockscreen" -> SettingsPage("Lock Screen", { page = "root" }) { LockScreenPage(c, onLockSetup) }
            "widget" -> SettingsPage("Widget", { page = "root" }) { WidgetPage(c) }
            "updates" -> SettingsPage("App updates", { page = "root" }) { AppUpdatesPage(c) }
            "misc" -> SettingsPage("Miscellaneous", { page = "root" }) {
                MiscPage(c, onOpenLowEnd = { page = "low_end" })
            }
            "low_end" -> SettingsPage("For low-end devices", { page = "misc" }) {
                LowEndSettingsPage(c, onOpenCrossfade = { page = "playback" })
            }
            "about" -> SettingsPage("About", { page = "root" }) { AboutPage() }
            "support" -> SettingsPage("Support Us", { page = "root" }) { SupportLinks() }
        }
    }
}

@Composable
internal fun FlagRow(c: SettingsCtx, name: String, title: String, default: Boolean, sub: String? = null) {
    val v by c.store.flagState(name, default)
    SwitchRow(title = title, subtitle = sub, checked = v, default = default) {
        c.scope.launch { c.store.setBool(name, it) }
    }
}

@Composable
private fun NetworkPage(c: SettingsCtx) {
    val online by c.store.flagState("online_lyrics", true)
    val wifiOnly by c.store.flagState("wifi_only", false)
    val changed = online != true || wifiOnly != false

    SettingsGroupCard {
        FlagRow(c, "online_lyrics", "Fetch lyrics online", true, "All enabled online lyrics providers")
        SettingsDivider()
        FlagRow(c, "wifi_only", "Wi-Fi only", false, "Online lyrics and updates only on Wi-Fi")
    }
    ResetPageRow(enabled = changed) {
        c.scope.launch { c.store.resetFlags("online_lyrics", "wifi_only") }
    }
}

@Composable
private fun WidgetPage(c: SettingsCtx) {
    val theme by c.settingsManager.widgetTheme.collectAsState(initial = WidgetTheme.FOLLOW_APP)
    val wordsEnabled = c.s.widgetLyricsWords
    val changed = theme != WidgetTheme.FOLLOW_APP || wordsEnabled
    SettingsGroupCard {
        ChipRow(
            title = "Widget theme",
            options = WidgetTheme.values().toList(),
            selected = theme,
            default = WidgetTheme.FOLLOW_APP,
            label = { it.label }
        ) { c.vm.setWidgetTheme(it) }
        SettingsDivider()
        SwitchRow(
            title = "Highlight words in lyrics widget",
            subtitle = "Lights up sung words on the 4x3 widget (up to 2 updates/sec)",
            checked = wordsEnabled,
            default = false
        ) {
            c.scope.launch {
                c.store.set(SK.widgetLyricsWords, it)
            }
        }
    }
    Text(
        text = "Widgets update while the screen is on.",
        color = Color.White.copy(alpha = 0.55f),
        fontSize = 12.sp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
    ResetPageRow(enabled = changed) {
        c.vm.setWidgetTheme(WidgetTheme.FOLLOW_APP)
        c.scope.launch { c.store.resetKeys(SK.widgetLyricsWords) }
    }
}

@Composable
private fun MiscPage(c: SettingsCtx, onOpenLowEnd: () -> Unit) {
    val rawUsername by c.settingsManager.username.collectAsState(initial = "")
    var draftName by remember(rawUsername) {
        mutableStateOf(if (rawUsername == SettingsManager.DEFAULT_USERNAME) "" else rawUsername)
    }
    var clearedNote by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }

    SectionLabel("Profile")
    SettingsGroupCard {
        SettingsTextFieldRow(
            title = "Your name",
            value = draftName,
            placeholder = "Used in Search greeting",
            onValueChange = {
                draftName = it
                c.vm.setUsername(it)
            }
        )
    }
    SectionLabel("General")
    SettingsGroupCard {
        NavRow(
            Icons.Rounded.Speed,
            "For low-end devices",
            c.s.liteSummaryLabel(),
            onClick = onOpenLowEnd
        )
        SettingsDivider()
        NavRow(
            Icons.Rounded.History,
            "Clear recent searches",
            if (clearedNote) "Recent searches cleared" else "Remove search history"
        ) {
            c.scope.launch {
                c.store.clearRecentSearches()
                c.settingsManager.clearRecentSearches()
                clearedNote = true
            }
        }
    }
    SettingsGroupCard {
        NavRow(Icons.Rounded.RestartAlt, "Reset all settings", "Restore all defaults") {
            showResetDialog = true
        }
    }

    if (showResetDialog) {
        SettingsDialog(
            onDismiss = { showResetDialog = false },
            title = "Reset all settings?",
            content = {
                Text(
                    "This restores appearance, playback, lyrics, widget, and library filter settings to their defaults.",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp
                )
            },
            dismissButton = {
                Text(
                    "Cancel",
                    color = Color.White.copy(alpha = 0.70f),
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .bounceClick { showResetDialog = false }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            },
            confirmButton = {
                Text(
                    "Reset",
                    color = Color.Black,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White)
                        .bounceClick {
                            showResetDialog = false
                            c.scope.launch {
                                c.store.resetAll()
                                c.settingsManager.resetSettingsForRedesign()
                                c.vm.scanLocalFiles()
                            }
                        }
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }
        )
    }
}

internal fun openExternalUrl(ctx: Context, url: String) {
    try {
        val intent = if (url.startsWith("mailto:")) {
            Intent(Intent.ACTION_SENDTO, Uri.parse(url))
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(ctx, "No app available to open link", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun SupportLinks() {
    val ctx = LocalContext.current
    SettingsGroupCard {
        NavRow(Icons.Rounded.Code, "GitHub", "sumitkumartiwari19-sudo") { openExternalUrl(ctx, SktLinks.GITHUB) }
        SettingsDivider()
        NavRow(Icons.Rounded.PhotoCamera, "Instagram", "@sumitkumartiwari19") { openExternalUrl(ctx, SktLinks.INSTAGRAM) }
        SettingsDivider()
        NavRow(Icons.Rounded.Email, "Email", "mr.sumitkumartiwari19@gmail.com") { openExternalUrl(ctx, SktLinks.EMAIL) }
    }
}
