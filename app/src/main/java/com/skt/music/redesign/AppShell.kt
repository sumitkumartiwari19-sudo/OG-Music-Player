package com.skt.music.redesign

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.skt.music.di.ServiceLocator
import com.skt.music.ui.theme.AppTypography
import com.skt.music.ui.theme.DmSansFontFamily
import com.skt.music.update.UpdateState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Gives every composable the settings, the auto-detected art palette, the single app background colour, and motion config. */
@Composable
fun SktTheme(
    settings: SktSettings,
    artUri: String?,
    fallbackPaletteSeed: String? = null,
    content: @Composable () -> Unit
) {
    val lite = settings.liteFlags
    val pal = rememberArtPalette(artUri, settings.vibrancy, enabled = lite.artTheme, fallbackSeed = fallbackPaletteSeed)
    val appBg = rememberAppBackground(pal, artThemeEnabled = lite.artTheme)
    val surfaceColor = if (!lite.artTheme) LiteThemeColors.Card else lerpColor(pal.darkVibrant, Color.Black, 0.5f)
    CompositionLocalProvider(
        LocalSettings provides settings,
        LocalPalette provides pal,
        LocalAppBg provides appBg,
        LocalMotion provides MotionConfig(settings.animSpeed, settings.reduceMotion),
        LocalLite provides lite
    ) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = pal.accent, onPrimary = pal.onAccent,
                surface = surfaceColor, onSurface = Color.White,
                background = appBg, onBackground = Color.White
            ),
            typography = AppTypography
        ) {
            ProvideTextStyle(TextStyle(fontFamily = DmSansFontFamily)) {
                content()
            }
        }
    }
}

private fun LibraryRoute.encode(): String = when (this) {
    LibraryRoute.Recent -> "recent"
    LibraryRoute.Favorites -> "favorites"
    LibraryRoute.Playlists -> "playlists"
    is LibraryRoute.Playlist -> "playlist:$id"
    LibraryRoute.Artists -> "artists"
    is LibraryRoute.Artist -> "artist:$name"
    LibraryRoute.Albums -> "albums"
    is LibraryRoute.Album -> "album:$id"
    LibraryRoute.Folders -> "folders"
    is LibraryRoute.Folder -> "folder:$path"
    LibraryRoute.Genres -> "genres"
    is LibraryRoute.Genre -> "genre:$name"
}

private fun decodeLibraryRoute(raw: String): LibraryRoute? = when {
    raw == "recent" -> LibraryRoute.Recent
    raw == "favorites" -> LibraryRoute.Favorites
    raw == "playlists" -> LibraryRoute.Playlists
    raw.startsWith("playlist:") -> raw.removePrefix("playlist:").toLongOrNull()?.let { LibraryRoute.Playlist(it) }
    raw == "artists" -> LibraryRoute.Artists
    raw.startsWith("artist:") -> LibraryRoute.Artist(raw.removePrefix("artist:"))
    raw == "albums" -> LibraryRoute.Albums
    raw.startsWith("album:") -> LibraryRoute.Album(raw.removePrefix("album:"))
    raw == "folders" -> LibraryRoute.Folders
    raw.startsWith("folder:") -> LibraryRoute.Folder(raw.removePrefix("folder:"))
    raw == "genres" -> LibraryRoute.Genres
    raw.startsWith("genre:") -> LibraryRoute.Genre(raw.removePrefix("genre:"))
    else -> null
}

private val LibraryRouteStackSaver = listSaver<List<LibraryRoute>, String>(
    save = { list -> list.map { it.encode() } },
    restore = { saved -> saved.mapNotNull { decodeLibraryRoute(it) } }
)

private fun routeForKey(key: String): LibraryRoute? = when (key) {
    "recent" -> LibraryRoute.Recent
    "favorites" -> LibraryRoute.Favorites
    "playlists" -> LibraryRoute.Playlists
    "artists" -> LibraryRoute.Artists
    "albums" -> LibraryRoute.Albums
    "folders" -> LibraryRoute.Folders
    "genres" -> LibraryRoute.Genres
    else -> null
}

/**
 * Root shell:
 * Single hoisted LocalAppBg -> FluidBackground -> active tab -> LibraryRoute stack -> MiniPlayer container transform -> PlayerScreen (with lyrics morph).
 */
@Composable
fun SktApp(
    bridge: PlayerBridge,
    appState: StateFlow<AppUiState>,
    songActions: SongActions,
    libraryActions: LibraryActions,
    store: SktSettingsStore,
    openPlayerRequest: Int = 0,
    openLyricsRequest: Int = 0,
    onRescan: () -> Unit = {},
    onPullRefresh: ((onDone: (com.skt.music.data.repository.ScanResult) -> Unit) -> Unit)? = null,
    storagePermissionGranted: Boolean = false,
    isScanning: Boolean = false,
    hasCompletedScan: Boolean = true,
    enrichProgress: com.skt.music.data.repository.EnrichState? = null,
    onRequestStoragePermission: () -> Unit = {},
    onStartupSilentRefresh: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val settings by store.collectSettings()
    val player by bridge.state.collectAsState()
    val app by appState.collectAsState()
    val rootSettingsManager = remember(ctx) { ServiceLocator.provideSettingsManager(ctx.applicationContext) }
    val lyricsEnabled by rootSettingsManager.lyricsEnabled.collectAsState(initial = true)

    val updateManager = remember(ctx) { ServiceLocator.provideAppUpdateManager(ctx.applicationContext) }
    val updateState by updateManager.updateState.collectAsState()
    val autoUpdateEnabled by store.flagState("auto_update", true)
    val skippedUpdateVersion by store.skippedUpdateVersionFlow.collectAsState(initial = null)
    var updateSheetOpen by rememberSaveable { mutableStateOf(false) }
    var autoShownUpdateVersion by rememberSaveable { mutableStateOf<String?>(null) }
    var sleepTimerOpen by rememberSaveable { mutableStateOf(false) }

    // One-time v7 migration: default lock screen player ON for fresh installs and updates
    var migrationDone by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        store.runLockScreenV7Migration()
        store.runWordSyncV16Migration()
        store.runDarknessDefaultsV23Migration()
        migrationDone = true
    }

    // First-launch permission rationale dialog (shown once when lock screen player is ON by default)
    var showLockPermDialog by remember { mutableStateOf(false) }

    LockScreenPermissionFlowHost()

    LaunchedEffect(migrationDone, settings.lockScreenMigratedV7, settings.lockScreenEnabled, settings.lockScreenPermPromptedOnce) {
        if (migrationDone && settings.lockScreenMigratedV7 && settings.lockScreenEnabled &&
            !settings.lockScreenPermPromptedOnce && LockPerms.anySetupPermissionMissing(ctx)
        ) {
            showLockPermDialog = true
        }
    }

    CompositionLocalProvider(LocalSongsLoaded provides app.songsLoaded) {
    SktTheme(settings, player.song?.artUri, fallbackPaletteSeed = player.song?.let { "${it.id}_${it.title}" }) {
        val motion = LocalMotion.current
        val lite = LocalLite.current
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()
        val appBg = LocalAppBg.current
        var tab by rememberSaveable { mutableStateOf("home") }
        var showLowEndSuggest by remember { mutableStateOf(false) }
        var playerOpen by rememberSaveable { mutableStateOf(false) }
        var settingsOpen by rememberSaveable { mutableStateOf(false) }
        var lockSetupOpen by rememberSaveable { mutableStateOf(false) }
        var searchOpen by rememberSaveable { mutableStateOf(false) }
        var customizeOpen by rememberSaveable { mutableStateOf(false) }
        var routeStack by rememberSaveable(stateSaver = LibraryRouteStackSaver) { mutableStateOf(emptyList<LibraryRoute>()) }
        val stateHolder = rememberSaveableStateHolder()
        var menuSong by remember { mutableStateOf<SongUi?>(null) }
        var menuPlaylist by remember { mutableStateOf<PlaylistUi?>(null) }
        var menuQueueIndex by remember { mutableStateOf<Int?>(null) }
        var pendingDelete by remember { mutableStateOf<SongUi?>(null) }
        var awaitingDeleteSong by remember { mutableStateOf<SongUi?>(null) }
        var playlistPickerFor by remember { mutableStateOf<SongUi?>(null) }
        var songsSortOpen by remember { mutableStateOf(false) }
        var lyricsOpenRequest by remember { mutableIntStateOf(0) }
        var lastBackMs by remember { mutableLongStateOf(0L) }
        var showExitHint by remember { mutableStateOf(false) }

        val resetExitHint: () -> Unit = {
            showExitHint = false
            lastBackMs = 0L
        }
        val selectTab: (String) -> Unit = { next ->
            if (tab != next) {
                tab = next
            }
            resetExitHint()
        }

        LaunchedEffect(showExitHint) {
            if (showExitHint) {
                delay(3000L)
                showExitHint = false
            }
        }

        LaunchedEffect(
            tab,
            playerOpen,
            settingsOpen,
            lockSetupOpen,
            searchOpen,
            customizeOpen,
            routeStack.size,
            menuSong != null,
            playlistPickerFor != null,
            updateSheetOpen,
            sleepTimerOpen
        ) {
            if (
                tab != "home" ||
                playerOpen ||
                settingsOpen ||
                lockSetupOpen ||
                searchOpen ||
                customizeOpen ||
                routeStack.isNotEmpty() ||
                menuSong != null ||
                playlistPickerFor != null ||
                updateSheetOpen ||
                sleepTimerOpen
            ) {
                resetExitHint()
            }
        }

        LaunchedEffect(openPlayerRequest) {
            if (openPlayerRequest > 0 && player.song != null) {
                lyricsOpenRequest = 0
                playerOpen = true
            }
        }
        LaunchedEffect(openLyricsRequest) {
            if (openLyricsRequest > 0 && player.song != null) {
                playerOpen = true
                lyricsOpenRequest++
            }
        }
        LaunchedEffect(playerOpen) {
            if (!playerOpen) {
                lyricsOpenRequest = 0
            }
        }

        LaunchedEffect(autoUpdateEnabled, updateState, skippedUpdateVersion) {
            if (!autoUpdateEnabled) return@LaunchedEffect
            val targetVer = when (val st = updateState) {
                is UpdateState.ReadyToInstall -> st.info.latestVersion
                is UpdateState.Available -> st.info.latestVersion
                else -> null
            } ?: return@LaunchedEffect
            if (targetVer == skippedUpdateVersion || targetVer == autoShownUpdateVersion) return@LaunchedEffect
            delay(1500L)
            val curVer = when (val st = updateManager.updateState.value) {
                is UpdateState.ReadyToInstall -> st.info.latestVersion
                is UpdateState.Available -> st.info.latestVersion
                else -> null
            }
            if (curVer == targetVer && targetVer != skippedUpdateVersion && targetVer != autoShownUpdateVersion) {
                autoShownUpdateVersion = targetVer
                updateSheetOpen = true
            }
        }

        DisposableEffect(Unit) {
            val cb: (SongUi) -> Unit = { pendingDelete = it }
            val addPlaylistCb: (SongUi) -> Unit = { playlistPickerFor = it }
            val updateCb: () -> Unit = { updateSheetOpen = true }
            val sleepCb: () -> Unit = { sleepTimerOpen = true }
            ServiceLocator.onRequestDelete = cb
            ServiceLocator.onAddToPlaylist = addPlaylistCb
            ServiceLocator.onOpenUpdateSheet = updateCb
            ServiceLocator.onOpenSleepTimer = sleepCb
            onDispose {
                if (ServiceLocator.onRequestDelete === cb) {
                    ServiceLocator.onRequestDelete = null
                }
                if (ServiceLocator.onAddToPlaylist === addPlaylistCb) {
                    ServiceLocator.onAddToPlaylist = null
                }
                if (ServiceLocator.onOpenUpdateSheet === updateCb) {
                    ServiceLocator.onOpenUpdateSheet = null
                }
                if (ServiceLocator.onOpenSleepTimer === sleepCb) {
                    ServiceLocator.onOpenSleepTimer = null
                }
            }
        }

        val finalizeDeleted: (SongUi) -> Unit = { song ->
            scope.launch {
                ServiceLocator.finalizeDeletedSong(ctx, song)
                Toast.makeText(ctx, "Deleted ${song.title}", Toast.LENGTH_SHORT).show()
            }
        }

        val deleteIntentLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            val song = awaitingDeleteSong
            awaitingDeleteSong = null
            if (result.resultCode == Activity.RESULT_OK && song != null) {
                if (Build.VERSION.SDK_INT >= 30) {
                    finalizeDeleted(song)
                } else if (Build.VERSION.SDK_INT == 29) {
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            val uri = ServiceLocator.resolveSongContentUri(ctx, song) ?: return@withContext false
                            try {
                                ctx.contentResolver.delete(uri, null, null) > 0
                            } catch (_: Exception) {
                                false
                            }
                        }
                        if (deleted) finalizeDeleted(song)
                    }
                }
            }
        }

        val writePermLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            val song = awaitingDeleteSong
            awaitingDeleteSong = null
            if (granted && song != null) {
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        val fileDeleted = try {
                            song.path.isNotBlank() && File(song.path).let { it.exists() && it.delete() }
                        } catch (_: Exception) {
                            false
                        }
                        val uriDeleted = try {
                            val uri = ServiceLocator.resolveSongContentUri(ctx, song)
                            uri != null && ctx.contentResolver.delete(uri, null, null) > 0
                        } catch (_: Exception) {
                            false
                        }
                        fileDeleted || uriDeleted
                    }
                    if (deleted) finalizeDeleted(song)
                }
            }
        }

        val startRealDelete: (SongUi) -> Unit = { song ->
            scope.launch {
                val uri = withContext(Dispatchers.IO) { ServiceLocator.resolveSongContentUri(ctx, song) }
                when {
                    Build.VERSION.SDK_INT >= 30 -> {
                        if (uri != null) {
                            try {
                                val pi = MediaStore.createDeleteRequest(ctx.contentResolver, listOf(uri))
                                awaitingDeleteSong = song
                                deleteIntentLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                            } catch (_: Exception) {
                                Toast.makeText(ctx, "Unable to delete file", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            val deleted = withContext(Dispatchers.IO) {
                                try {
                                    song.path.isNotBlank() && File(song.path).let { it.exists() && it.delete() }
                                } catch (_: Exception) {
                                    false
                                }
                            }
                            if (deleted) finalizeDeleted(song)
                            else Toast.makeText(ctx, "Unable to delete file", Toast.LENGTH_SHORT).show()
                        }
                    }
                    Build.VERSION.SDK_INT == 29 -> {
                        if (uri != null) {
                            var pendingIntent: android.content.IntentSender? = null
                            val deleted = withContext(Dispatchers.IO) {
                                try {
                                    ctx.contentResolver.delete(uri, null, null) > 0
                                } catch (e: RecoverableSecurityException) {
                                    pendingIntent = e.userAction.actionIntent.intentSender
                                    false
                                } catch (_: Exception) {
                                    false
                                }
                            }
                            val sender = pendingIntent
                            if (deleted) {
                                finalizeDeleted(song)
                            } else if (sender != null) {
                                awaitingDeleteSong = song
                                deleteIntentLauncher.launch(IntentSenderRequest.Builder(sender).build())
                            } else {
                                Toast.makeText(ctx, "Unable to delete file", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            Toast.makeText(ctx, "Unable to delete file", Toast.LENGTH_SHORT).show()
                        }
                    }
                    else -> {
                        val granted = ContextCompat.checkSelfPermission(
                            ctx,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            val deleted = withContext(Dispatchers.IO) {
                                val fileDeleted = try {
                                    song.path.isNotBlank() && File(song.path).let { it.exists() && it.delete() }
                                } catch (_: Exception) {
                                    false
                                }
                                val uriDeleted = try {
                                    uri != null && ctx.contentResolver.delete(uri, null, null) > 0
                                } catch (_: Exception) {
                                    false
                                }
                                fileDeleted || uriDeleted
                            }
                            if (deleted) finalizeDeleted(song)
                            else Toast.makeText(ctx, "Unable to delete file", Toast.LENGTH_SHORT).show()
                        } else {
                            awaitingDeleteSong = song
                            writePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                    }
                }
            }
        }

        var rootBounds by remember { mutableStateOf<Rect?>(null) }
        var miniBounds by remember { mutableStateOf<Rect?>(null) }

        // 0 = mini player, 1 = full screen player. Container transform progress.
        val prog = remember { Animatable(0f) }
        val progSnapChannel = remember { Channel<Float>(Channel.CONFLATED) }
        var dragProgLocal by remember { mutableFloatStateOf(0f) }
        var userDragging by remember { mutableStateOf(false) }
        var skipNextPlayerEffect by remember { mutableStateOf(false) }
        var openHapticCrossed by remember { mutableStateOf(false) }
        LaunchedEffect(prog) {
            for (v in progSnapChannel) {
                if (userDragging) prog.snapTo(v)
            }
        }
        val playerSpringSpec = remember { spring<Float>(dampingRatio = 0.9f, stiffness = 380f) }
        LaunchedEffect(playerOpen, lite.richMotion) {
            if (skipNextPlayerEffect) {
                skipNextPlayerEffect = false
                return@LaunchedEffect
            }
            if (userDragging) return@LaunchedEffect
            val target = if (playerOpen) 1f else 0f
            val spec: androidx.compose.animation.core.AnimationSpec<Float> = when {
                motion.reduce -> snap()
                !lite.richMotion -> tween(220, easing = SktEaseOut)
                else -> playerSpringSpec
            }
            prog.animateTo(target, spec)
        }
        val playerClosing by remember { derivedStateOf { !playerOpen || prog.targetValue == 0f } }
        val playerVisible by remember { derivedStateOf { prog.value > 0.002f || playerOpen } }
        val curPlayerOpen by rememberUpdatedState(playerOpen)
        val curUserDragging by rememberUpdatedState(userDragging)

        LaunchedEffect(player.song == null) {
            if (player.song == null && playerOpen) playerOpen = false
        }

        val rootRect = rootBounds
        val rootW = (rootRect?.width ?: 1080f).coerceAtLeast(1f)
        val rootH = (rootRect?.height ?: 2400f).coerceAtLeast(1f)
        val rawPreloadArtPx = (minOf(rootW * 0.84f, rootH * 0.45f)).roundToInt().coerceIn(320, 1080)
        val preloadArtPx = if (!lite.hdArt) rawPreloadArtPx.coerceAtMost(512) else rawPreloadArtPx
        LaunchedEffect(player.song?.artUri, preloadArtPx, lite.blur) {
            val uri = player.song?.artUri ?: return@LaunchedEffect
            ctx.imageLoader.enqueue(
                ImageRequest.Builder(ctx)
                    .data(uri)
                    .size(preloadArtPx)
                    .allowHardware(true)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .build()
            )
            if (lite.blur) BlurredArtCache.preload(ctx, uri)
        }
        val travelPx = (rootH * 0.62f).coerceAtLeast(1f)
        val flingVelPx = with(density) { 900.dp.toPx() }
        val curRootH by rememberUpdatedState(rootH)
        val curTravelPx by rememberUpdatedState(travelPx)
        val curFlingVelPx by rememberUpdatedState(flingVelPx)
        var artSwipeActive by remember { mutableStateOf(false) }
        val curArtSwipeActive by rememberUpdatedState(artSwipeActive)

        val statusTopInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val animatedMiniInsetState = animateDpAsState(
            targetValue = if (player.song != null) 76.dp else 0.dp,
            animationSpec = if (motion.reduce) snap() else tween(200, easing = EmphasizedDecelerate),
            label = "miniInset"
        )
        val miniInsetProvider: () -> Dp = remember(animatedMiniInsetState) { { animatedMiniInsetState.value } }
        val homeBottomPadding = remember(navBottomInset, miniInsetProvider) {
            DynamicBottomPaddingValues(
                baseBottom = navBottomInset + 72.dp,
                extraBottomProvider = miniInsetProvider
            )
        }
        val songs = app.songs
        val haptic = rememberHaptic()
        val onPlay: (List<SongUi>, Int) -> Unit = { l, i -> songActions.playSongs(l, i) }

        val hazeState = rememberHazeState()
        val hasRootBlockingOverlay = playerOpen || settingsOpen || lockSetupOpen || searchOpen || customizeOpen ||
            routeStack.isNotEmpty() || menuSong != null || pendingDelete != null || playlistPickerFor != null ||
            songsSortOpen || showLockPermDialog || showLowEndSuggest || updateSheetOpen || sleepTimerOpen

        LaunchedEffect(tab, migrationDone, settings.liteSuggested, settings.liteMode) {
            if (migrationDone && tab == "home" && !settings.liteSuggested && !settings.liteMode && isLowEndDevice(ctx)) {
                delay(4000L)
                if (!settings.liteSuggested && !settings.liteMode && !showLockPermDialog) {
                    showLowEndSuggest = true
                }
            }
        }

        LaunchedEffect(storagePermissionGranted, settings.autoRefresh) {
            if (!storagePermissionGranted || !settings.autoRefresh) return@LaunchedEffect
            withFrameNanos { }
            delay(2000L)
            while (
                prog.isRunning || userDragging || artSwipeActive ||
                menuSong != null || playlistPickerFor != null || songsSortOpen ||
                updateSheetOpen || sleepTimerOpen || pendingDelete != null ||
                customizeOpen || settingsOpen || lockSetupOpen
            ) {
                delay(1000L)
            }
            onStartupSilentRefresh()
        }

        // Root BackHandler (composed BEFORE all specific BackHandlers so overlays, lyrics, player, search & route stack keep priority)
        BackHandler(enabled = !hasRootBlockingOverlay) {
            if (tab != "home") {
                selectTab("home")
            } else {
                val now = SystemClock.elapsedRealtime()
                if (showExitHint && (now - lastBackMs) <= 3000L) {
                    showExitHint = false
                    (ctx as? Activity)?.finish()
                } else {
                    lastBackMs = now
                    showExitHint = true
                }
            }
        }

        Box(
            Modifier.fillMaxSize().onGloballyPositioned { coords ->
                rootBounds = coords.boundsInRoot()
            }
        ) {
            FluidBackground(
                player.song?.artUri,
                settings.darknessFor(if (settingsOpen || lockSetupOpen) "songs" else tab),
                modifier = Modifier.hazeSource(state = hazeState, zIndex = 0f)
            )

            // ===== Everything behind the player: scale 0.91, 32dp corners, dim via black overlay alpha (keeps LocalAppBg constant!) =====
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val p = prog.value.coerceIn(0f, 1f)
                    if (lite.richMotion) {
                        scaleX = 1f - 0.09f * p; scaleY = scaleX
                        translationY = -10.dp.toPx() * p
                        shape = RoundedCornerShape((32f * p).coerceAtLeast(0f).dp)
                        clip = p > 0.001f
                    }
                }
            ) {
                if (!settingsOpen && !lockSetupOpen) {
                    val hasRoute = routeStack.isNotEmpty()
                    val behindRouteScale by animateFloatAsState(
                        targetValue = if (!lite.richMotion) 1f else if (customizeOpen) 0.96f else if (hasRoute) 0.97f else 1f,
                        animationSpec = if (motion.reduce || !lite.richMotion) snap() else tween(300, easing = EmphasizedDecelerate),
                        label = "behindRouteScale"
                    )
                    val behindRouteAlpha by animateFloatAsState(
                        targetValue = if (hasRoute) 0.6f else 1f,
                        animationSpec = if (motion.reduce) snap() else tween(if (hasRoute) 320 else 280, easing = EmphasizedDecelerate),
                        label = "behindRouteAlpha"
                    )
                    val customizeCorner by animateFloatAsState(
                        targetValue = if (lite.richMotion && customizeOpen) 28f else 0f,
                        animationSpec = if (motion.reduce || !lite.richMotion) snap() else tween(300, easing = EmphasizedDecelerate),
                        label = "customizeCorner"
                    )

                    val tabSlidePx = with(density) { 12.dp.roundToPx() }
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            if (!lite.richMotion) {
                                fadeIn(tween(180, easing = SktEaseOut)) togetherWith fadeOut(tween(120, easing = SktEaseOut))
                            } else {
                                (fadeIn(motion.tweenSpec(220, SktEaseOut)) + slideInVertically(motion.tweenSpec(220, SktEaseOut)) { tabSlidePx }) togetherWith
                                    fadeOut(motion.tweenSpec(120, SktEaseOut))
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = hazeState, zIndex = 1f)
                            .graphicsLayer {
                                scaleX = behindRouteScale
                                scaleY = behindRouteScale
                                alpha = behindRouteAlpha
                                if (customizeCorner > 0.01f) {
                                    shape = RoundedCornerShape(customizeCorner.dp)
                                    clip = true
                                }
                            },
                        label = "tabs"
                    ) { t ->
                        stateHolder.SaveableStateProvider("tab:$t") {
                            when (t) {
                                "home" -> HomeScreen(
                                    app = app.copy(songs = songs),
                                    songActions = songActions,
                                    onMenu = { menuPlaylist = null; menuSong = it },
                                    onSearch = { searchOpen = true },
                                    onProfile = { settingsOpen = true },
                                    onPullRefresh = onPullRefresh,
                                    isScanning = isScanning,
                                    hasCompletedScan = hasCompletedScan,
                                    storagePermissionGranted = storagePermissionGranted,
                                    enrichProgress = enrichProgress,
                                    onRescan = onRescan,
                                    onRequestPermission = onRequestStoragePermission,
                                    bottomPadding = homeBottomPadding
                                )
                                "songs" -> SongsScreen(
                                    songs = songs,
                                    current = player.song,
                                    onPlay = onPlay,
                                    onMenu = { menuPlaylist = null; menuSong = it },
                                    topInset = statusTopInset,
                                    store = store,
                                    playCounts = app.playCounts,
                                    fullPlayCounts = app.fullPlayCounts,
                                    recent = app.library.recent,
                                    onSearch = { searchOpen = true },
                                    onProfile = { settingsOpen = true },
                                    onRescan = onRescan,
                                    onPullRefresh = onPullRefresh,
                                    onOpenSort = { songsSortOpen = true },
                                    songsLoaded = app.songsLoaded,
                                    isScanning = isScanning,
                                    hasCompletedScan = hasCompletedScan,
                                    storagePermissionGranted = storagePermissionGranted,
                                    enrichProgress = enrichProgress,
                                    onRequestPermission = onRequestStoragePermission,
                                    extraBottomProvider = miniInsetProvider
                                )
                                else -> LibraryScreen(
                                    library = app.library,
                                    playlists = app.playlists,
                                    favoritesCount = app.favorites.size,
                                    favoritesPinned = app.favoritesPinned,
                                    favoritesPinOrder = app.favoritesPinOrder,
                                    onOpen = { key ->
                                        if (key == "customize") customizeOpen = true
                                        else routeForKey(key)?.let { r -> routeStack = routeStack + r }
                                    },
                                    onOpenPlaylist = { id ->
                                        routeStack = routeStack + LibraryRoute.Playlist(id)
                                    },
                                    onPlay = onPlay,
                                    topInset = statusTopInset,
                                    onSearch = { searchOpen = true },
                                    onProfile = { settingsOpen = true },
                                    extraBottomProvider = miniInsetProvider
                                )
                            }
                        }
                    }

                    // Library route stack overlay (above tabs, below MiniPlayer & Player card)
                    BackHandler(
                        enabled = hasRoute && !playerOpen && !settingsOpen && !lockSetupOpen && !searchOpen && !customizeOpen
                    ) {
                        routeStack = routeStack.dropLast(1)
                    }

                    val routeSlidePx = with(density) { 24.dp.roundToPx() }
                    val subBottomInset = navBottomInset + 12.dp
                    AnimatedContent(
                        targetState = routeStack,
                        contentKey = { stack -> "${stack.size}|${stack.lastOrNull()?.encode() ?: "root"}" },
                        transitionSpec = {
                            val isForward = targetState.size >= initialState.size
                            if (motion.reduce || !lite.richMotion) {
                                fadeIn(tween(150)) togetherWith fadeOut(tween(120))
                            } else if (isForward) {
                                (slideInHorizontally(tween(320, easing = EmphasizedDecelerate)) { routeSlidePx } +
                                    fadeIn(tween(320, easing = EmphasizedDecelerate))) togetherWith
                                    fadeOut(tween(240, easing = EmphasizedDecelerate))
                            } else {
                                fadeIn(tween(280, easing = EmphasizedDecelerate)) togetherWith
                                    (slideOutHorizontally(tween(280, easing = EmphasizedDecelerate)) { routeSlidePx } +
                                        fadeOut(tween(280, easing = EmphasizedDecelerate)))
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = hazeState, zIndex = 1.5f),
                        label = "libraryRoutes"
                    ) { stack ->
                        val top = stack.lastOrNull()
                        if (top != null) {
                            val pop: () -> Unit = {
                                if (routeStack.isNotEmpty()) routeStack = routeStack.dropLast(1)
                            }
                            val shufflePlay: (List<SongUi>) -> Unit = { list ->
                                if (list.isNotEmpty()) {
                                    songActions.playSongs(list, kotlin.random.Random.nextInt(list.size), shuffle = true)
                                }
                            }
                            stateHolder.SaveableStateProvider("route:${top.encode()}") {
                                when (top) {
                                    LibraryRoute.Recent -> RecentlyPlayedPage(
                                        recent = app.library.recent,
                                        current = player.song,
                                        onPlay = onPlay,
                                        onToggleFavorite = { libraryActions.toggleFavorite(it) },
                                        onMenu = { menuPlaylist = null; menuSong = it },
                                        onBack = pop,
                                        onSearch = { searchOpen = true },
                                        onProfile = { settingsOpen = true },
                                        bottomInset = subBottomInset,
                                        extraBottomProvider = miniInsetProvider
                                    )
                                    LibraryRoute.Favorites -> FavoritesPage(
                                        favorites = app.favorites,
                                        recent = app.library.recent,
                                        playCounts = app.playCounts,
                                        current = player.song,
                                        store = store,
                                        onPlay = onPlay,
                                        onToggleFavorite = { libraryActions.toggleFavorite(it) },
                                        onMenu = { menuPlaylist = null; menuSong = it },
                                        onBack = pop,
                                        onSearch = { searchOpen = true },
                                        onProfile = { settingsOpen = true },
                                        bottomInset = subBottomInset,
                                        extraBottomProvider = miniInsetProvider
                                    )
                                    LibraryRoute.Playlists -> PlaylistsPage(
                                        playlists = app.playlists,
                                        libraryActions = libraryActions,
                                        onOpenPlaylist = { id -> routeStack = routeStack + LibraryRoute.Playlist(id) },
                                        onBack = pop,
                                        onSearch = { searchOpen = true },
                                        onProfile = { settingsOpen = true },
                                        bottomInset = subBottomInset,
                                        extraBottomProvider = miniInsetProvider
                                    )
                                    is LibraryRoute.Playlist -> {
                                        val pl = app.playlists.firstOrNull { it.id == top.id }
                                        if (pl != null) {
                                            PlaylistDetailPage(
                                                playlist = pl,
                                                songs = app.playlistSongs[pl.id].orEmpty(),
                                                allSongs = songs,
                                                current = player.song,
                                                store = store,
                                                libraryActions = libraryActions,
                                                onPlay = onPlay,
                                                onShufflePlay = shufflePlay,
                                                onMenuForPlaylistSong = { song, owner ->
                                                    menuPlaylist = owner
                                                    menuSong = song
                                                },
                                                onBack = pop,
                                                bottomInset = subBottomInset,
                                                extraBottomProvider = miniInsetProvider
                                            )
                                        } else {
                                            LaunchedEffect(top.id) { pop() }
                                        }
                                    }
                                    LibraryRoute.Artists -> ArtistsPage(
                                        artists = app.artists,
                                        store = store,
                                        onOpenArtist = { name -> routeStack = routeStack + LibraryRoute.Artist(name) },
                                        onBack = pop,
                                        onSearch = { searchOpen = true },
                                        onProfile = { settingsOpen = true },
                                        bottomInset = subBottomInset,
                                        extraBottomProvider = miniInsetProvider
                                    )
                                    is LibraryRoute.Artist -> {
                                        val detailSongs = remember(app, top) { app.songsFor(top) }
                                        val artUri = remember(detailSongs) { detailSongs.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri }
                                        val n = detailSongs.size
                                        CollectionDetailPage(
                                            title = top.name,
                                            subtitle = "Artist • $n ${if (n == 1) "song" else "songs"}",
                                            artUri = artUri,
                                            songs = detailSongs,
                                            current = player.song,
                                            isFolder = false,
                                            isAlbum = false,
                                            store = store,
                                            onPlay = onPlay,
                                            onShufflePlay = shufflePlay,
                                            onToggleFavorite = { libraryActions.toggleFavorite(it) },
                                            onMenu = { menuPlaylist = null; menuSong = it },
                                            onBack = pop,
                                            onSearch = { searchOpen = true },
                                            onProfile = { settingsOpen = true },
                                            bottomInset = subBottomInset,
                                            extraBottomProvider = miniInsetProvider
                                        )
                                    }
                                    LibraryRoute.Albums -> AlbumsPage(
                                        albums = app.albums,
                                        store = store,
                                        onOpenAlbum = { id -> routeStack = routeStack + LibraryRoute.Album(id) },
                                        onBack = pop,
                                        onSearch = { searchOpen = true },
                                        onProfile = { settingsOpen = true },
                                        bottomInset = subBottomInset,
                                        extraBottomProvider = miniInsetProvider
                                    )
                                    is LibraryRoute.Album -> {
                                        val album = app.albums.firstOrNull { it.id == top.id }
                                        val detailSongs = remember(app, top) { app.songsFor(top) }
                                        val artUri = remember(album, detailSongs) {
                                            album?.artUri ?: detailSongs.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri
                                        }
                                        val n = detailSongs.size
                                        val year = album?.year ?: detailSongs.maxOfOrNull { it.year } ?: 0
                                        val artistName = album?.artist ?: detailSongs.firstOrNull()?.artist.orEmpty()
                                        val sub = buildString {
                                            append("Album")
                                            if (artistName.isNotBlank()) append(" • ").append(artistName)
                                            append(" • $n ").append(if (n == 1) "song" else "songs")
                                            if (year > 0) append(" • $year")
                                        }
                                        CollectionDetailPage(
                                            title = album?.name ?: detailSongs.firstOrNull()?.album ?: "Album",
                                            subtitle = sub,
                                            artUri = artUri,
                                            songs = detailSongs,
                                            current = player.song,
                                            isFolder = false,
                                            isAlbum = true,
                                            store = store,
                                            onPlay = onPlay,
                                            onShufflePlay = shufflePlay,
                                            onToggleFavorite = { libraryActions.toggleFavorite(it) },
                                            onMenu = { menuPlaylist = null; menuSong = it },
                                            onBack = pop,
                                            onSearch = { searchOpen = true },
                                            onProfile = { settingsOpen = true },
                                            bottomInset = subBottomInset,
                                            extraBottomProvider = miniInsetProvider
                                        )
                                    }
                                    LibraryRoute.Folders -> FoldersPage(
                                        folders = app.folders,
                                        onOpenFolder = { path -> routeStack = routeStack + LibraryRoute.Folder(path) },
                                        onBack = pop,
                                        onSearch = { searchOpen = true },
                                        onProfile = { settingsOpen = true },
                                        bottomInset = subBottomInset,
                                        extraBottomProvider = miniInsetProvider
                                    )
                                    is LibraryRoute.Folder -> {
                                        val detailSongs = remember(app, top) { app.songsFor(top) }
                                        val folderName = remember(top.path) {
                                            top.path.trimEnd('/').substringAfterLast('/').ifBlank { "Root" }
                                        }
                                        CollectionDetailPage(
                                            title = folderName,
                                            subtitle = top.path,
                                            artUri = null,
                                            songs = detailSongs,
                                            current = player.song,
                                            isFolder = true,
                                            isAlbum = false,
                                            folderPath = top.path,
                                            store = store,
                                            onPlay = onPlay,
                                            onShufflePlay = shufflePlay,
                                            onToggleFavorite = { libraryActions.toggleFavorite(it) },
                                            onMenu = { menuPlaylist = null; menuSong = it },
                                            onBack = pop,
                                            onSearch = { searchOpen = true },
                                            onProfile = { settingsOpen = true },
                                            bottomInset = subBottomInset,
                                            extraBottomProvider = miniInsetProvider
                                        )
                                    }
                                    LibraryRoute.Genres -> GenresPage(
                                        genres = app.genres,
                                        store = store,
                                        onOpenGenre = { name -> routeStack = routeStack + LibraryRoute.Genre(name) },
                                        onBack = pop,
                                        onSearch = { searchOpen = true },
                                        onProfile = { settingsOpen = true },
                                        bottomInset = subBottomInset,
                                        extraBottomProvider = miniInsetProvider
                                    )
                                    is LibraryRoute.Genre -> {
                                        val detailSongs = remember(app, top) { app.songsFor(top) }
                                        val artUri = remember(detailSongs) { detailSongs.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri }
                                        val n = detailSongs.size
                                        CollectionDetailPage(
                                            title = top.name,
                                            subtitle = "Genre • $n ${if (n == 1) "song" else "songs"}",
                                            artUri = artUri,
                                            songs = detailSongs,
                                            current = player.song,
                                            isFolder = false,
                                            isAlbum = false,
                                            store = store,
                                            onPlay = onPlay,
                                            onShufflePlay = shufflePlay,
                                            onToggleFavorite = { libraryActions.toggleFavorite(it) },
                                            onMenu = { menuPlaylist = null; menuSong = it },
                                            onBack = pop,
                                            onSearch = { searchOpen = true },
                                            onProfile = { settingsOpen = true },
                                            bottomInset = subBottomInset,
                                            extraBottomProvider = miniInsetProvider
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val searchSlidePx = with(density) { 24.dp.roundToPx() }
                    AnimatedVisibility(
                        visible = searchOpen,
                        enter = slideInVertically(motion.tweenSpec(250, SktEaseOut)) { searchSlidePx } + fadeIn(motion.tweenSpec(250, SktEaseOut)),
                        exit = slideOutVertically(motion.tweenSpec(200, SktEaseInOut)) { searchSlidePx } + fadeOut(motion.tweenSpec(200, SktEaseInOut)),
                        modifier = Modifier.fillMaxSize().hazeSource(state = hazeState, zIndex = 2f)
                    ) {
                        SearchScreen(
                            songs = songs,
                            current = player.song,
                            store = store,
                            onPlay = onPlay,
                            onMenu = { menuPlaylist = null; menuSong = it },
                            onProfile = { searchOpen = false; settingsOpen = true },
                            onClose = { searchOpen = false },
                            bottomInset = navBottomInset + 12.dp,
                            extraBottomProvider = miniInsetProvider
                        )
                    }

                    if (!searchOpen && !hasRoute) {
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(navBottomInset + 68.dp + 120.dp)
                                .graphicsLayer {
                                    val p = prog.value.coerceIn(0f, 1f)
                                    alpha = FastOutSlowInEasing.transform((1f - p / 0.45f).coerceIn(0f, 1f))
                                }
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.35f to Color.Black.copy(alpha = 0.35f),
                                        0.7f to Color.Black.copy(alpha = 0.80f),
                                        1f to Color.Black.copy(alpha = 0.97f)
                                    )
                                )
                        )
                    }
                    var lastMiniSong by remember { mutableStateOf(player.song) }
                    if (player.song != null) lastMiniSong = player.song
                    val miniVisible = player.song != null
                    val navVisible = !searchOpen && routeStack.isEmpty()
                    val hasBottomOverlay = miniVisible || navVisible
                    if (hasBottomOverlay) {
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Main)
                                            event.changes.forEach { change ->
                                                if (!change.isConsumed) change.consume()
                                            }
                                        }
                                    }
                                }
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp)
                                    .padding(bottom = 8.dp)
                            ) {
                                val miniContentAlpha: () -> Float = remember(prog) {
                                    {
                                        val p = prog.value.coerceIn(0f, 1f)
                                        (1f - p / 0.2f).coerceIn(0f, 1f)
                                    }
                                }
                                val hideMiniArtwork: () -> Boolean = remember(prog, lite.richMotion) {
                                    { lite.richMotion && prog.value > 0.001f }
                                }
                                AnimatedVisibility(
                                    visible = miniVisible,
                                    enter = when {
                                        motion.reduce -> fadeIn(snap())
                                        !lite.richMotion -> fadeIn(tween(180, easing = SktEaseOut))
                                        else -> expandVertically(tween(260, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom) +
                                            slideInVertically(tween(260, easing = EmphasizedDecelerate)) { it / 2 } +
                                            fadeIn(tween(260, easing = SktEaseOut))
                                    },
                                    exit = when {
                                        motion.reduce -> fadeOut(snap())
                                        !lite.richMotion -> fadeOut(tween(120, easing = SktEaseOut))
                                        else -> shrinkVertically(tween(140, easing = SktEaseInOut), shrinkTowards = Alignment.Bottom) +
                                            fadeOut(tween(80))
                                    }
                                ) {
                                    val miniState = if (player.song != null) player else player.copy(song = lastMiniSong)
                                    Column(Modifier.fillMaxWidth()) {
                                        MiniPlayer(
                                            state = miniState,
                                            actions = bridge.actions,
                                            onExpand = {
                                                if (lite.blur) {
                                                    player.song?.artUri?.let { uri ->
                                                        scope.launch { BlurredArtCache.preload(ctx, uri) }
                                                    }
                                                }
                                                playerOpen = true
                                            },
                                            hazeState = hazeState,
                                            contentAlpha = miniContentAlpha,
                                            hideArtwork = hideMiniArtwork,
                                            onBoundsChanged = { miniBounds = it },
                                            onDragStart = {
                                                if (lite.blur) {
                                                    player.song?.artUri?.let { uri ->
                                                        scope.launch { BlurredArtCache.preload(ctx, uri) }
                                                    }
                                                }
                                                userDragging = true
                                                dragProgLocal = prog.value
                                                openHapticCrossed = dragProgLocal > 0.30f
                                            },
                                            onDrag = { dy ->
                                                val next = (dragProgLocal + (-dy / curTravelPx)).coerceIn(0f, 1f)
                                                dragProgLocal = next
                                                val nowCrossed = next > 0.30f
                                                if (nowCrossed != openHapticCrossed) {
                                                    openHapticCrossed = nowCrossed
                                                    haptic()
                                                }
                                                progSnapChannel.trySend(next)
                                            },
                                            onDragEnd = { vy ->
                                                while (progSnapChannel.tryReceive().isSuccess) {}
                                                userDragging = false
                                                val shouldOpen = dragProgLocal > 0.30f || vy < -curFlingVelPx
                                                if (shouldOpen) {
                                                    if (!playerOpen) skipNextPlayerEffect = true
                                                    playerOpen = true
                                                    scope.launch {
                                                        prog.animateTo(
                                                            1f,
                                                            if (motion.reduce) snap() else playerSpringSpec,
                                                            initialVelocity = (-vy / curTravelPx).coerceIn(-12f, 12f)
                                                        )
                                                    }
                                                } else {
                                                    scope.launch {
                                                        val res = prog.animateTo(
                                                            0f,
                                                            if (motion.reduce) snap() else playerSpringSpec,
                                                            initialVelocity = (-vy / curTravelPx).coerceIn(-12f, 12f)
                                                        )
                                                        if (res.endReason == AnimationEndReason.Finished) {
                                                            skipNextPlayerEffect = true
                                                            playerOpen = false
                                                        }
                                                    }
                                                }
                                            },
                                            onDragCancel = {
                                                while (progSnapChannel.tryReceive().isSuccess) {}
                                                userDragging = false
                                                scope.launch {
                                                    val res = prog.animateTo(
                                                        0f,
                                                        if (motion.reduce) snap() else playerSpringSpec
                                                    )
                                                    if (res.endReason == AnimationEndReason.Finished) {
                                                        skipNextPlayerEffect = true
                                                        playerOpen = false
                                                    }
                                                }
                                            }
                                        )
                                        if (navVisible) {
                                            Spacer(Modifier.height(8.dp))
                                        }
                                    }
                                }
                                var navHeightPx by remember { mutableFloatStateOf(0f) }
                                val navBottomClearPx = with(density) { (navBottomInset + 16.dp).toPx() }
                                if (navVisible) {
                                    BottomNav(
                                        selected = tab,
                                        onSelect = selectTab,
                                        modifier = Modifier
                                            .onSizeChanged { sz ->
                                                val hPx = sz.height.toFloat()
                                                if (hPx > 0f) navHeightPx = hPx + navBottomClearPx
                                            }
                                            .graphicsLayer {
                                                val p = prog.value.coerceIn(0f, 1f)
                                                val h = if (navHeightPx > 0f) navHeightPx else 240f
                                                translationY = p * h
                                            }
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showExitHint && !hasRootBlockingOverlay,
                        enter = fadeIn(if (motion.reduce) snap() else tween(150)),
                        exit = fadeOut(if (motion.reduce) snap() else tween(200)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 86.dp + animatedMiniInsetState.value)
                    ) {
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Color(0xEB1C1C1E),
                            border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f)),
                            shadowElevation = 6.dp
                        ) {
                            Text(
                                text = "Press back again to exit",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                // Dim overlay using pure alpha inside graphicsLayer (zero recompositions)
                if (playerVisible) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .graphicsLayer { alpha = 0.50f * prog.value.coerceIn(0f, 1f) }
                            .background(Color.Black)
                    )
                }
            }

            // ===== Player container transform from exact mini player bounds to full screen =====
            if (playerVisible) {
                BackHandler(enabled = playerOpen) { playerOpen = false }
                val defaultMiniTop = with(density) { (rootH - (navBottomInset + 80.dp + 72.dp).toPx()).coerceAtLeast(0f) }
                val defaultMiniLeft = with(density) { 16.dp.toPx() }
                val defaultMiniBottom = with(density) { (rootH - (navBottomInset + 80.dp).toPx()).coerceAtLeast(defaultMiniTop + 1f) }
                val fallbackMini = Rect(defaultMiniLeft, defaultMiniTop, (rootW - defaultMiniLeft).coerceAtLeast(defaultMiniLeft + 1f), defaultMiniBottom)

                val mRect = if (miniBounds != null && rootRect != null) {
                    miniBounds!!.translate(-rootRect.left, -rootRect.top)
                } else fallbackMini

                val miniArtStartPadPx = with(density) { 13.dp.toPx() }
                val miniArtSizePx = with(density) { 52.dp.toPx() }
                val miniArtLeft = mRect.left + miniArtStartPadPx
                val miniArtTop = mRect.top + (mRect.height - miniArtSizePx) / 2f
                val sharedArtStartRect = if (lite.richMotion) {
                    Rect(miniArtLeft, miniArtTop, miniArtLeft + miniArtSizePx, miniArtTop + miniArtSizePx)
                } else null

                val miniTint = if (!lite.artTheme) LiteThemeColors.Card else lerpColor(appBg, Color.White, 0.10f)
                val clipPathObj = remember { Path() }
                val closeLockPx = with(density) { 8.dp.toPx() }
                val closeProgProvider: () -> Float = remember(prog) { { prog.value.coerceIn(0f, 1f) } }

                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (playerClosing) Modifier.clearAndSetSemantics {} else Modifier)
                        .then(
                            if (!lite.richMotion) {
                                Modifier.graphicsLayer {
                                    val p = prog.value.coerceIn(0f, 1f)
                                    alpha = p
                                    translationY = (1f - p) * rootH * 0.14f
                                }
                            } else {
                                Modifier.drawWithContent {
                                    val p = prog.value.coerceIn(0f, 1f)
                                    val left = lerp(mRect.left, 0f, p)
                                    val top = lerp(mRect.top, 0f, p)
                                    val right = lerp(mRect.right, rootW, p)
                                    val bottom = lerp(mRect.bottom, rootH, p)
                                    val cornerDp = lerp(30f, 0f, p).coerceAtLeast(0f)
                                    val cornerPx = cornerDp.dp.toPx()
                                    clipPathObj.rewind()
                                    clipPathObj.addRoundRect(
                                        RoundRect(left, top, right, bottom, CornerRadius(cornerPx, cornerPx))
                                    )
                                    val bgAlpha = FastOutSlowInEasing.transform((p / 0.25f).coerceIn(0f, 1f))
                                    val cardBg = androidx.compose.ui.graphics.lerp(miniTint, appBg, p).copy(alpha = bgAlpha)
                                    clipPath(clipPathObj) {
                                        drawRect(cardBg)
                                        this@drawWithContent.drawContent()
                                    }
                                }
                            }
                        )
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val closingNow = !curPlayerOpen || prog.targetValue == 0f
                                    if (closingNow && !curUserDragging) {
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val vt = VelocityTracker()
                                vt.addPointerInputChange(down)
                                var totalDx = 0f
                                var totalDy = 0f
                                var lockedDown = false
                                var closeHapticCrossed = false
                                var released = false

                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        released = true
                                        vt.addPointerInputChange(change)
                                        if (lockedDown) {
                                            while (progSnapChannel.tryReceive().isSuccess) {}
                                            val velY = vt.calculateVelocity().y
                                            userDragging = false
                                            val hPx = curRootH.coerceAtLeast(1f)
                                            val shouldClose = (1f - dragProgLocal) > 0.22f || velY > curFlingVelPx
                                            if (shouldClose) {
                                                scope.launch {
                                                    val res = prog.animateTo(
                                                        0f,
                                                        if (motion.reduce) snap() else playerSpringSpec,
                                                        initialVelocity = (-velY / hPx).coerceIn(-12f, 12f)
                                                    )
                                                    if (res.endReason == AnimationEndReason.Finished) {
                                                        skipNextPlayerEffect = true
                                                        playerOpen = false
                                                    }
                                                }
                                            } else {
                                                scope.launch {
                                                    prog.animateTo(
                                                        1f,
                                                        if (motion.reduce) snap() else playerSpringSpec,
                                                        initialVelocity = (-velY / hPx).coerceIn(-12f, 12f)
                                                    )
                                                }
                                            }
                                        }
                                        break
                                    }

                                    if (!lockedDown && (change.isConsumed || curArtSwipeActive)) break

                                    val delta = change.positionChange()
                                    vt.addPointerInputChange(change)
                                    totalDx += delta.x
                                    totalDy += delta.y

                                    if (!lockedDown) {
                                        if (totalDy > closeLockPx && totalDy > abs(totalDx) * 1.25f) {
                                            lockedDown = true
                                            userDragging = true
                                            closeHapticCrossed = (1f - prog.value) > 0.22f
                                            change.consume()
                                            val hPx = curRootH.coerceAtLeast(1f)
                                            val next = (prog.value - (totalDy / hPx)).coerceIn(0f, 1f)
                                            dragProgLocal = next
                                            progSnapChannel.trySend(next)
                                        } else if (abs(totalDx) > closeLockPx && abs(totalDx) > abs(totalDy) * 1.25f) {
                                            break
                                        }
                                    } else {
                                        change.consume()
                                        val hPx = curRootH.coerceAtLeast(1f)
                                        val next = (dragProgLocal - (delta.y / hPx)).coerceIn(0f, 1f)
                                        dragProgLocal = next
                                        val nowCrossed = (1f - next) > 0.22f
                                        if (nowCrossed != closeHapticCrossed) {
                                            closeHapticCrossed = nowCrossed
                                            haptic()
                                        }
                                        progSnapChannel.trySend(next)
                                    }
                                }

                                if (!released && lockedDown) {
                                    while (progSnapChannel.tryReceive().isSuccess) {}
                                    userDragging = false
                                    scope.launch {
                                        prog.animateTo(
                                            if (playerOpen) 1f else 0f,
                                            if (motion.reduce) snap() else playerSpringSpec
                                        )
                                    }
                                }
                            }
                        }
                ) {
                    PlayerScreen(
                        state = player,
                        actions = bridge.actions,
                        layout = settings.playerLayout,
                        progressStyle = settings.progressStyle,
                        onCollapse = { playerOpen = false },
                        onPickLayout = { l -> scope.launch { store.set(SK.playerLayout, l.name) } },
                        onMoreOptions = {
                            menuPlaylist = null
                            menuQueueIndex = null
                            menuSong = player.song
                        },
                        allSongs = songs,
                        onQueueSongMenu = { qSong, qIdx ->
                            menuPlaylist = null
                            menuQueueIndex = qIdx
                            menuSong = qSong
                        },
                        lyricsOpenRequest = lyricsOpenRequest,
                        isPlayerOpen = playerOpen,
                        onConsumeLyricsOpenRequest = { lyricsOpenRequest = 0 },
                        closeProg = closeProgProvider,
                        sharedArtStartRect = sharedArtStartRect,
                        onArtSwipeActiveChange = { artSwipeActive = it },
                        lyricsEnabledOverride = lyricsEnabled
                    )
                }
            }

            AnimatedVisibility(settingsOpen, enter = fadeIn(motion.tweenSpec(settings.fadeMs + 100)), exit = fadeOut(motion.tweenSpec(settings.fadeMs))) {
                Box(Modifier.fillMaxSize()) {
                    SettingsRoot(
                        store = store,
                        onClose = { settingsOpen = false },
                        onLockSetup = { lockSetupOpen = true },
                        previewState = player
                    )
                }
            }
            AnimatedVisibility(lockSetupOpen, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize()) { LockScreenSetupScreen(store = store) { lockSetupOpen = false } }
            }

            CustomizeLibrarySheet(
                visible = customizeOpen,
                playlists = app.playlists,
                favoritesPinned = app.favoritesPinned,
                favoritesPinOrder = app.favoritesPinOrder,
                libraryActions = libraryActions,
                onDismiss = { customizeOpen = false }
            )

            menuSong?.let { song ->
                val owningPl = menuPlaylist
                val queueIdx = menuQueueIndex
                val isCurrentSong = song.id == player.song?.id
                SongMenuSheet(
                    song = song,
                    isCurrent = isCurrentSong,
                    actions = songActions,
                    lyricsStatus = if (isCurrentSong) (player.lyrics?.source ?: "Not loaded") else "Not loaded",
                    onOpenLyrics = {
                        if (isCurrentSong) {
                            playerOpen = true
                            lyricsOpenRequest++
                        } else {
                            bridge.actions.playRelatedNow(song)
                            playerOpen = true
                            lyricsOpenRequest++
                        }
                    },
                    onRemoveFromPlaylist = if (owningPl != null) {
                        { libraryActions.removeSongFromPlaylist(owningPl.id, song.id) }
                    } else null,
                    onRemoveFromQueue = if (queueIdx != null) {
                        { bridge.actions.removeQueueIndex(queueIdx) }
                    } else null,
                    onDismiss = {
                        menuSong = null
                        menuPlaylist = null
                        menuQueueIndex = null
                    }
                )
            }

            pendingDelete?.let { song ->
                DeleteSongDialog(
                    song = song,
                    onCancel = { pendingDelete = null },
                    onConfirm = {
                        pendingDelete = null
                        startRealDelete(song)
                    }
                )
            }

            playlistPickerFor?.let { song ->
                val containingIds = remember(song.id, app.playlistSongs) {
                    app.playlistSongs.filterValues { list -> list.any { it.id == song.id } }.keys
                }
                PlaylistPickerSheet(
                    song = song,
                    playlists = app.playlists,
                    initialContainingIds = containingIds,
                    onDismiss = { playlistPickerFor = null }
                )
            }

            // First-launch Lock Screen Player rationale dialog
            if (showLockPermDialog) {
                AllowLockScreenPlayerDialog(
                    onAllow = {
                        showLockPermDialog = false
                        scope.launch {
                            store.set(SK.lockScreenEnabled, true)
                            store.set(SK.lockScreenPermPromptedOnce, true)
                        }
                        LockScreenPermissionFlow.start(ctx)
                    },
                    onNotNow = {
                        showLockPermDialog = false
                        scope.launch {
                            store.set(SK.lockScreenEnabled, false)
                            store.set(SK.lockScreenPermPromptedOnce, true)
                        }
                    }
                )
            }

            if (showLowEndSuggest && !showLockPermDialog) {
                LowEndSuggestionDialog(
                    onTurnOn = {
                        showLowEndSuggest = false
                        scope.launch {
                            store.setLiteMode(true)
                            store.markLiteSuggested()
                        }
                        Toast.makeText(ctx, "Low-end mode on", Toast.LENGTH_SHORT).show()
                    },
                    onDismiss = {
                        showLowEndSuggest = false
                        scope.launch { store.markLiteSuggested() }
                    }
                )
            }

            if (updateSheetOpen) {
                UpdateSheet(
                    updateManager = updateManager,
                    store = store,
                    onDismiss = { updateSheetOpen = false }
                )
            }

            if (sleepTimerOpen) {
                SleepTimerSheet(
                    sleepState = player.sleepTimer,
                    actions = bridge.actions,
                    onDismiss = { sleepTimerOpen = false }
                )
            }

            run {
                val initialSongsSort = remember(store) { store.getSongsSortInitialSync() }
                val songsSortId by remember(store) {
                    store.sortFlow("songs", "date_added")
                }.collectAsState(initial = initialSongsSort.first)
                val songsSortDir by remember(store) {
                    store.sortFlow("songs_dir", "desc")
                }.collectAsState(initial = initialSongsSort.second)
                SongsSortSheet(
                    visible = songsSortOpen,
                    selectedId = songsSortId,
                    direction = songsSortDir,
                    onSelect = { newId ->
                        scope.launch {
                            store.setSort("songs", newId)
                            if (newId != songsSortId) {
                                store.setSort("songs_dir", defaultSongsSortDirection(newId))
                            }
                        }
                    },
                    onToggleDirection = {
                        val nextDir = if (songsSortDir == "asc") "desc" else "asc"
                        scope.launch { store.setSort("songs_dir", nextDir) }
                    },
                    onDismiss = { songsSortOpen = false }
                )
            }
        }
    }
    }
}
