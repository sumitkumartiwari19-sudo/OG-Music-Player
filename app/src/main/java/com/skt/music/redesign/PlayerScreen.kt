package com.skt.music.redesign

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Both player styles are full-screen; lock screen opens for both. */
val PlayerLayout.isExpanded: Boolean
    get() = true

/**
 * Full-screen player supporting CLASSIC (default) and IMMERSIVE layouts:
 * - Single shared 3-slot art carousel with preloaded neighbours.
 * - Single Animatable `lp` driving seamless graphicsLayer morph to/from Lyrics mode.
 * - Zero per-frame recompositions or relayouts during drag, lyrics clock, or morph.
 * - showChrome = false hides collapse / menu buttons (used by lock screen and style previews).
 */
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    actions: PlayerActions,
    layout: PlayerLayout,
    progressStyle: ProgressStyle,
    onCollapse: () -> Unit,
    onPickLayout: (PlayerLayout) -> Unit,
    modifier: Modifier = Modifier,
    showChrome: Boolean = true,
    onMoreOptions: () -> Unit = {},
    allSongs: List<SongUi> = emptyList(),
    onQueueSongMenu: ((SongUi, Int?) -> Unit)? = null,
    lyricsOpenRequest: Int = 0,
    isPlayerOpen: Boolean = true,
    onConsumeLyricsOpenRequest: () -> Unit = {},
    closeProg: () -> Float = { 1f },
    sharedArtStartRect: androidx.compose.ui.geometry.Rect? = null,
    onArtSwipeActiveChange: (Boolean) -> Unit = {},
    lyricsEnabledOverride: Boolean? = null
) {
    val motion = LocalMotion.current
    val settings = LocalSettings.current
    val lite = LocalLite.current
    val pal = LocalPalette.current
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val lyricsEnabled = if (lyricsEnabledOverride != null) {
        lyricsEnabledOverride
    } else {
        val settingsManager = remember(ctx) { com.skt.music.di.ServiceLocator.provideSettingsManager(ctx.applicationContext) }
        settingsManager.lyricsEnabled.collectAsState(initial = true).value
    }
    val hasWordSyncedLyrics = state.lyrics?.wordSynced == true
    val lyricsPosState = rememberLyricsPositionMs(
        state = state,
        extraOffsetMs = LYRICS_BUILTIN_LEAD_MS + settings.lyricsOffsetMs.toLong(),
        useFrameClock = settings.wordSync && lite.wordSync && hasWordSyncedLyrics,
        isVisible = isPlayerOpen
    )
    val posProvider: () -> Long = remember(lyricsPosState) { { lyricsPosState.value } }

    val hasSyncedLyrics = state.lyrics?.lines?.any { it.startMs >= 0L && it.text.isNotBlank() } == true
    val hasLiveLyrics = lyricsEnabled && settings.playerLyricLine && hasSyncedLyrics
    val lyricSlotH by animateDpAsState(
        targetValue = if (hasLiveLyrics) 40.dp else 0.dp,
        animationSpec = if (motion.reduce) snap() else tween(250, easing = EmphasizedDecelerate),
        label = "liveLyricSlotH"
    )
    val lyricSlotFrac = (lyricSlotH / 40.dp).coerceIn(0f, 1f)

    var popupOpen by remember { mutableStateOf(false) }
    var menuAnchor by remember { mutableStateOf(MenuAnchor.BOTTOM_END) }
    var styleSheet by remember { mutableStateOf(false) }
    var gestureTips by remember { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    var lyricsMode by remember { mutableStateOf(false) }

    // Single Animatable driving the entire Lyrics open/close morph (0 = player, 1 = lyrics mode)
    val lp = remember { Animatable(0f) }
    val lpProvider: () -> Float = remember(lp) { { lp.value.coerceIn(0f, 1f) } }

    // Pre-scroll state so LyricsView snaps scroll BEFORE lp morphs from 0 -> 1
    var preScrollActive by remember { mutableStateOf(false) }
    var preScrollTrigger by remember { mutableIntStateOf(0) }
    var preScrollIndex by remember { mutableIntStateOf(-1) }
    var preparePlayerAnchor by remember { mutableStateOf(false) }

    // Frozen single-line state during lp open/close travel
    val liveAnchorState = remember { mutableStateOf(LiveLyricAnchor()) }
    val onAnchorChanged: (LiveLyricAnchor) -> Unit = remember {
        { anchor ->
            if (liveAnchorState.value != anchor) liveAnchorState.value = anchor
        }
    }
    val lyricsActiveWindowPos = remember { mutableStateOf(Offset.Zero) }
    val lyricsActiveWidthPx = remember { mutableFloatStateOf(0f) }
    var lyricsActiveMeasuredIdx by remember { mutableIntStateOf(-1) }
    val onActiveSlotBounds: (Int, Offset, Float) -> Unit = remember {
        { idx, pos, wPx ->
            if (lyricsActiveMeasuredIdx != idx) lyricsActiveMeasuredIdx = idx
            if (lyricsActiveWindowPos.value != pos) lyricsActiveWindowPos.value = pos
            if (lyricsActiveWidthPx.floatValue != wPx) lyricsActiveWidthPx.floatValue = wPx
        }
    }
    var travelLine by remember { mutableStateOf<LyricLine?>(null) }
    var travelLineIndex by remember { mutableIntStateOf(-1) }
    val hideLiveForTravel: () -> Boolean = remember(lp) {
        { travelLine != null && lp.value.coerceIn(0f, 1f) > 0.0005f }
    }

    val showPlayerLayer by remember { derivedStateOf { !showChrome || preparePlayerAnchor || lp.value < 0.9995f } }
    val showLyricsLayer by remember { derivedStateOf { showChrome && (preScrollActive || lp.value > 0.0005f) } }
    val isMorphing by remember { derivedStateOf { lp.value > 0.0005f && lp.value < 0.9995f } }
    val isInLyricsEnd by remember { derivedStateOf { lp.value > 0.5f } }

    // Live lyric line anchor coords (un-transformed window coordinates)
    val liveCoordState = remember { mutableStateOf(Offset.Zero) }
    var hasLiveAnchor by remember { mutableStateOf(false) }
    val onLiveBounds: (Float, Float, Boolean) -> Unit = remember {
        { x, y, visible ->
            liveCoordState.value = Offset(x, y)
            hasLiveAnchor = visible
        }
    }
    val liveCoordsProvider: () -> Offset = remember { { liveCoordState.value } }

    LaunchedEffect(lyricsEnabled) {
        if (!lyricsEnabled && lyricsMode) lyricsMode = false
    }

    LaunchedEffect(lyricsOpenRequest, lyricsEnabled) {
        if (lyricsOpenRequest > 0) {
            if (lyricsEnabled && isPlayerOpen) {
                lyricsMode = true
            }
            onConsumeLyricsOpenRequest()
        }
    }

    LaunchedEffect(isPlayerOpen) {
        if (!isPlayerOpen) {
            lyricsMode = false
            preScrollActive = false
            preparePlayerAnchor = false
            travelLine = null
            travelLineIndex = -1
            if (lp.value != 0f) lp.snapTo(0f)
        } else if (lyricsOpenRequest <= 0 && !lyricsMode && lp.value != 0f) {
            preScrollActive = false
            preparePlayerAnchor = false
            travelLine = null
            travelLineIndex = -1
            lp.snapTo(0f)
        }
    }

    LaunchedEffect(closeProg) {
        snapshotFlow { closeProg() <= 0.002f }
            .distinctUntilChanged()
            .collect { collapsed ->
                if (collapsed) {
                    lyricsMode = false
                    preScrollActive = false
                    preparePlayerAnchor = false
                    travelLine = null
                    travelLineIndex = -1
                    if (lp.value != 0f) lp.snapTo(0f)
                }
            }
    }

    LaunchedEffect(state.song?.id) {
        if (!isPlayerOpen || closeProg() <= 0.002f) {
            lyricsMode = false
            preScrollActive = false
            preparePlayerAnchor = false
            travelLine = null
            travelLineIndex = -1
            if (lp.value != 0f) lp.snapTo(0f)
        }
    }

    LaunchedEffect(lyricsMode, lite.richMotion) {
        val spec: androidx.compose.animation.core.AnimationSpec<Float> = when {
            !lite.richMotion -> tween(180, easing = SktEaseOut)
            motion.reduce -> tween(150)
            else -> spring(dampingRatio = 0.9f, stiffness = 300f)
        }
        val synced = state.lyrics?.lines?.filter { it.startMs >= 0L }.orEmpty()
        val curLp = lp.value.coerceIn(0f, 1f)
        if (lyricsMode) {
            if (!isPlayerOpen && lyricsOpenRequest <= 0) {
                lyricsMode = false
                if (lp.value != 0f) lp.snapTo(0f)
                return@LaunchedEffect
            }
            if (!lite.richMotion) {
                travelLine = null
                travelLineIndex = -1
                if (synced.isNotEmpty()) {
                    preScrollIndex = binarySearchLyricLine(
                        synced,
                        Snapshot.withoutReadObservation { posProvider() }
                    ).coerceAtLeast(0)
                    preScrollActive = true
                    preScrollTrigger++
                }
                lp.animateTo(1f, spec)
                preScrollActive = false
                return@LaunchedEffect
            }
            if (curLp <= 0.001f) {
                val anchor = liveAnchorState.value
                if (anchor.canAnchor && anchor.line != null && hasLiveLyrics) {
                    travelLine = anchor.line
                    travelLineIndex = anchor.syncedIndex.takeIf { it in synced.indices }
                        ?: synced.indexOf(anchor.line).coerceAtLeast(0)
                } else {
                    travelLine = null
                    travelLineIndex = -1
                }
                if (synced.isNotEmpty()) {
                    preScrollIndex = if (travelLineIndex >= 0) {
                        travelLineIndex
                    } else {
                        binarySearchLyricLine(
                            synced,
                            Snapshot.withoutReadObservation { posProvider() }
                        ).coerceAtLeast(0)
                    }
                    preScrollActive = true
                    preScrollTrigger++
                    withFrameNanos { }
                    withFrameNanos { }
                    withFrameNanos { }
                }
            }
            lp.animateTo(1f, spec)
            preScrollActive = false
            travelLine = null
            travelLineIndex = -1
        } else {
            preScrollActive = false
            if (!lite.richMotion) {
                preparePlayerAnchor = false
                travelLine = null
                travelLineIndex = -1
                lp.animateTo(0f, spec)
                return@LaunchedEffect
            }
            if (curLp <= 0.001f) {
                preparePlayerAnchor = false
                travelLine = null
                travelLineIndex = -1
                if (lp.value != 0f) lp.snapTo(0f)
                return@LaunchedEffect
            }
            if (curLp >= 0.999f) {
                val curPos = Snapshot.withoutReadObservation { posProvider() }
                val idx = binarySearchLyricLine(synced, curPos)
                val line = synced.getOrNull(idx)
                val canCloseTravel = idx >= 0 && line != null && line.text.isNotBlank() &&
                    hasLiveLyrics && run {
                        val next = synced.getOrNull(idx + 1)
                        val gapLong = next != null && next.startMs > line.startMs &&
                            (next.startMs - line.startMs) > 6_000L
                        if (gapLong) {
                            val endHint = line.words.lastOrNull()?.endMs?.plus(800L) ?: (line.startMs + 4_500L)
                            curPos <= endHint
                        } else true
                    }
                if (canCloseTravel && line != null) {
                    travelLine = line
                    travelLineIndex = idx
                    preparePlayerAnchor = true
                    withFrameNanos { }
                    withFrameNanos { }
                    preparePlayerAnchor = false
                } else {
                    travelLine = null
                    travelLineIndex = -1
                }
            }
            lp.animateTo(0f, spec)
            travelLine = null
            travelLineIndex = -1
        }
    }

    val effectiveLyricsMode = showChrome && lyricsEnabled && lyricsMode
    BackHandler(enabled = effectiveLyricsMode && !popupOpen && !styleSheet && !gestureTips && !queueOpen) {
        lyricsMode = false
    }

    val onNext: () -> Unit = { actions.next() }
    val onPrev: () -> Unit = { actions.previous() }
    val onSwipePrev: () -> Unit = { actions.skipToPreviousTrack() }
    val onOpenLyrics: () -> Unit = { if (showChrome && lyricsEnabled) lyricsMode = true }
    val onCloseLyrics: () -> Unit = { lyricsMode = false }
    val onCollapseOrCloseLyrics: () -> Unit = {
        if (lyricsMode) lyricsMode = false else onCollapse()
    }
    val onOpenTopMenu: () -> Unit = {
        if (popupOpen && menuAnchor == MenuAnchor.TOP_END) {
            popupOpen = false
        } else {
            menuAnchor = MenuAnchor.TOP_END
            popupOpen = true
        }
    }
    val onToggleBottomMenu: () -> Unit = {
        if (popupOpen && menuAnchor == MenuAnchor.BOTTOM_END) {
            popupOpen = false
        } else {
            menuAnchor = MenuAnchor.BOTTOM_END
            popupOpen = true
        }
    }

    // Expand/collapse reveal helpers driven only by closeProg inside graphicsLayer lambdas (zero recomposition per frame)
    val twentyFourDpPx = with(density) { 24.dp.toPx() }
    val closeBackdropAlphaProvider: () -> Float = remember(closeProg, lite.richMotion) {
        if (!lite.richMotion) ({ 1f })
        else ({ ((closeProg().coerceIn(0f, 1f) - 0.05f) / 0.55f).coerceIn(0f, 1f) })
    }
    val closeContentAlphaProvider: () -> Float = remember(closeProg, lite.richMotion) {
        if (!lite.richMotion) ({ 1f })
        else ({ ((closeProg().coerceIn(0f, 1f) - 0.25f) / 0.60f).coerceIn(0f, 1f) })
    }
    val closeContentSlidePxProvider: () -> Float = remember(closeProg, twentyFourDpPx, lite.richMotion) {
        if (!lite.richMotion) ({ 0f })
        else ({
            val t = ((closeProg().coerceIn(0f, 1f) - 0.25f) / 0.60f).coerceIn(0f, 1f)
            twentyFourDpPx * (1f - t)
        })
    }
    val closeTopBarAlphaProvider = closeContentAlphaProvider
    val closeTopBarSlidePxProvider = closeContentSlidePxProvider
    val closeLyricAlphaProvider = closeContentAlphaProvider
    val closeSeekAlphaProvider = closeContentAlphaProvider
    val closeSeekSlidePxProvider = closeContentSlidePxProvider
    val closeControlsAlphaProvider = closeContentAlphaProvider
    val closeControlsSlidePxProvider = closeContentSlidePxProvider

    var rootWindowPos by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val p = coords.positionInWindow()
                if (p != rootWindowPos) rootWindowPos = p
            }
    ) {
        val w = maxWidth
        val h = maxHeight
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val song = state.song
        val isClassic = layout == PlayerLayout.CLASSIC

        // Neighbors from queue (wrap only when repeatMode == 1)
        val queue = state.queue
        val qIdx = state.queueIndex
        val prevSong: SongUi? = remember(queue, qIdx, state.repeatMode) {
            when {
                queue.isEmpty() -> null
                qIdx > 0 -> queue[qIdx - 1]
                state.repeatMode == 1 && queue.size > 1 -> queue.last()
                else -> null
            }
        }
        val nextSong: SongUi? = remember(queue, qIdx, state.repeatMode) {
            when {
                queue.isEmpty() -> null
                qIdx in 0 until queue.lastIndex -> queue[qIdx + 1]
                state.repeatMode == 1 && queue.size > 1 -> queue.first()
                else -> null
            }
        }

        // Single persistent blurred backdrop backed by precomputed BlurredArtCache + staggered alpha
        BlurredPlayerBackdrop(
            artUri = song?.artUri,
            alphaProvider = closeBackdropAlphaProvider
        )

        // Compute static per-layout measurements (never read lp here!)
        val topBarH = maxOf(52.dp, h * 0.06f)
        val classicBottomPad = navBottom + 20.dp
        val classicBottomPillsH = if (showChrome) 58.dp else 0.dp
        val classicLowerReserve = 56.dp + 12.dp + 62.dp + 20.dp + 88.dp +
            (if (showChrome) 16.dp + classicBottomPillsH else 0.dp) + 20.dp
        val classicMaxArt = (h - statusTop - topBarH - classicBottomPad - classicLowerReserve).coerceAtLeast(120.dp)
        val classicArtSize = minOf(w * 0.84f, classicMaxArt)
        val classicArtTop = statusTop + topBarH + (h * 0.015f).coerceAtLeast(6.dp)
        val rawGapAboveLine = lerp(12f, 14f, lyricSlotFrac).dp
        val rawGapBelowLine = lerp(0f, 6f, lyricSlotFrac).dp
        val rawLowerEnd = classicArtTop + classicArtSize + rawGapAboveLine + lyricSlotH + rawGapBelowLine +
            56.dp + 62.dp + 20.dp + 88.dp + (if (showChrome) 16.dp + classicBottomPillsH else 0.dp) + 8.dp
        val overflowDp = (rawLowerEnd - (h - classicBottomPad)).coerceAtLeast(0.dp)
        val trimAbove = minOf(overflowDp, (rawGapAboveLine - 4.dp).coerceAtLeast(0.dp))
        val trimBelow = minOf((overflowDp - trimAbove).coerceAtLeast(0.dp), rawGapBelowLine)
        val classicLineTop = classicArtTop + classicArtSize + (rawGapAboveLine - trimAbove)
        val classicTitleTop = classicLineTop + lyricSlotH + (rawGapBelowLine - trimBelow)

        val artSize = when (layout) {
            PlayerLayout.CLASSIC -> classicArtSize
            PlayerLayout.IMMERSIVE -> minOf(w * 0.815f, h * 0.40f)
        }
        val startArtTop = when (layout) {
            PlayerLayout.CLASSIC -> classicArtTop
            PlayerLayout.IMMERSIVE -> maxOf(statusTop + 48.dp, h * 0.085f)
        }
        val immersiveBottomReserve = navBottom + (if (showChrome) 118.dp else 72.dp) + 74.dp + 20.dp + 62.dp + 8.dp
        val rawImmGapAbove = lerp(16f, 12f, lyricSlotFrac).dp
        val rawImmGapBelow = lerp(0f, 6f, lyricSlotFrac).dp
        val rawImmEnd = startArtTop + artSize + rawImmGapAbove + lyricSlotH + rawImmGapBelow + 58.dp
        val immOverflow = (rawImmEnd - (h - immersiveBottomReserve)).coerceAtLeast(0.dp)
        val immTrimAbove = minOf(immOverflow, (rawImmGapAbove - 4.dp).coerceAtLeast(0.dp))
        val immTrimBelow = minOf((immOverflow - immTrimAbove).coerceAtLeast(0.dp), rawImmGapBelow)
        val immersiveLineTop = startArtTop + artSize + (rawImmGapAbove - immTrimAbove)
        val immersiveTitleTop = immersiveLineTop + lyricSlotH + (rawImmGapBelow - immTrimBelow)
        val startArtCornerDp = when (layout) {
            PlayerLayout.CLASSIC -> 24.dp
            PlayerLayout.IMMERSIVE -> 20.dp
        }

        // Shared ArtCarousel state
        val artSizePx = with(density) { artSize.toPx() }.roundToInt().coerceAtLeast(1)
        val artGapPx = with(density) { 16.dp.toPx() }
        val artStepPx = artSizePx.toFloat() + artGapPx
        val artDrag = remember { Animatable(0f) }
        var dragAnchorSongId by remember { mutableStateOf(song?.id) }

        // Snap artDrag ONLY in same frame song.id arrives in composition
        LaunchedEffect(song?.id) {
            artDrag.snapTo(0f)
            dragAnchorSongId = song?.id
        }

        // Coil preload prev & next art at exact player artSizePx with CachePolicy.ENABLED
        LaunchedEffect(prevSong?.artUri, nextSong?.artUri, artSizePx) {
            val loader = ctx.imageLoader
            listOfNotNull(prevSong?.artUri, nextSong?.artUri).distinct().forEach { uri ->
                val req = ImageRequest.Builder(ctx)
                    .data(uri)
                    .size(artSizePx)
                    .crossfade(false)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .build()
                loader.enqueue(req)
            }
        }

        // Keep previous song title/metadata visible until a new non-null song arrives (no blank flash)
        var shownSong by remember { mutableStateOf(song) }
        val textSwapAlpha = remember { Animatable(1f) }
        LaunchedEffect(song?.id) {
            if (song == null) return@LaunchedEffect
            if (song.id != shownSong?.id) {
                val hadPrev = shownSong != null
                shownSong = song
                if (hadPrev && !motion.reduce) {
                    textSwapAlpha.snapTo(0f)
                    textSwapAlpha.animateTo(1f, tween(180, easing = SktEaseOut))
                } else {
                    textSwapAlpha.snapTo(1f)
                }
            } else {
                shownSong = song
            }
        }

        val curSongId = song?.id
        val eightDpPx = with(density) { 8.dp.toPx() }
        val swipeProgressProvider: () -> Float = {
            if (artStepPx > 0f && dragAnchorSongId == curSongId) {
                (artDrag.value / artStepPx).coerceIn(-1f, 1f)
            } else 0f
        }
        val swipeTextAlphaProvider: () -> Float = {
            val sp = swipeProgressProvider()
            (1f - 1.4f * abs(sp)).coerceIn(0f, 1f) * textSwapAlpha.value
        }
        val swipeTextShiftProvider: () -> Float = {
            val sp = swipeProgressProvider()
            sp * eightDpPx
        }

        val playerTransportH = when (layout) {
            PlayerLayout.CLASSIC -> 88.dp
            PlayerLayout.IMMERSIVE -> 74.dp
        }
        val playerTransportBottom = when (layout) {
            PlayerLayout.CLASSIC -> classicBottomPad + (if (showChrome) classicBottomPillsH + 16.dp else 0.dp)
            PlayerLayout.IMMERSIVE -> navBottom + (if (showChrome) 118.dp else 72.dp)
        }
        val availableBottomSpace = (playerTransportBottom - navBottom).coerceAtLeast(0.dp)
        val lyricsLowerDp = minOf(32.dp, (availableBottomSpace - 28.dp).coerceAtLeast(0.dp))
        val lyricsLowerPx = with(density) { lyricsLowerDp.toPx() }
        val lyricsSeekTopFromBottom = (playerTransportBottom - lyricsLowerDp) + playerTransportH + 20.dp + 62.dp
        val lyricsListBottomPad = lyricsSeekTopFromBottom + 12.dp

        // 1. Player-only chrome layer (arc progress, live lyric line in Classic/Immersive, bottom pills, volume)
        if (showPlayerLayer) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = lpProvider()
                        alpha = (1f - (p / 0.50f)).coerceIn(0f, 1f)
                    }
            ) {
                when (layout) {
                    PlayerLayout.IMMERSIVE -> ImmersiveChrome(
                        state = state,
                        actions = actions,
                        popupOpen = popupOpen && menuAnchor == MenuAnchor.BOTTOM_END,
                        showChrome = showChrome,
                        immersiveLineTop = immersiveLineTop,
                        onOpenLyrics = onOpenLyrics,
                        onOpenQueue = { queueOpen = true },
                        onOpenTopMenu = onOpenTopMenu,
                        onToggleBottomMenu = onToggleBottomMenu,
                        lyricsEnabled = lyricsEnabled,
                        lyricSlotH = lyricSlotH,
                        liveLyricEnabled = hasLiveLyrics,
                        posProvider = posProvider,
                        accent = pal.accent,
                        lpProvider = lpProvider,
                        lyricsLowerPx = lyricsLowerPx,
                        hideLiveForTravel = hideLiveForTravel,
                        swipeTextAlphaProvider = swipeTextAlphaProvider,
                        swipeTextShiftProvider = swipeTextShiftProvider,
                        closeTopBarAlpha = closeTopBarAlphaProvider,
                        closeTopBarSlidePx = closeTopBarSlidePxProvider,
                        closeLyricAlpha = closeLyricAlphaProvider,
                        closeControlsAlpha = closeControlsAlphaProvider,
                        closeControlsSlidePx = closeControlsSlidePxProvider,
                        onLiveBounds = onLiveBounds,
                        onAnchorChanged = onAnchorChanged
                    )
                    PlayerLayout.CLASSIC -> ClassicChrome(
                        state = state,
                        actions = actions,
                        topBarH = topBarH,
                        bottomPad = classicBottomPad,
                        showChrome = showChrome,
                        isInLyricsEnd = isInLyricsEnd,
                        onCollapse = onCollapseOrCloseLyrics,
                        onOpenLyrics = onOpenLyrics,
                        onOpenQueue = { queueOpen = true },
                        onOpenTopMenu = onOpenTopMenu,
                        lyricsEnabled = lyricsEnabled,
                        classicLineTop = classicLineTop,
                        lyricSlotH = lyricSlotH,
                        hasLiveLyrics = hasLiveLyrics,
                        posProvider = posProvider,
                        accent = pal.accent,
                        lpProvider = lpProvider,
                        lyricsLowerPx = lyricsLowerPx,
                        hideLiveForTravel = hideLiveForTravel,
                        swipeTextAlphaProvider = swipeTextAlphaProvider,
                        swipeTextShiftProvider = swipeTextShiftProvider,
                        closeLyricAlpha = closeLyricAlphaProvider,
                        closeControlsAlpha = closeControlsAlphaProvider,
                        closeControlsSlidePx = closeControlsSlidePxProvider,
                        onLiveBounds = onLiveBounds,
                        onAnchorChanged = onAnchorChanged
                    )
                }
            }
        }

        // 2. Lyrics-mode top bar (for non-Classic, fade in; Classic uses shared morphing chip top bar) + LyricsView layer
        if (showLyricsLayer) {
            if (!isClassic) {
                // 3-pill top bar fading in during lyrics morph (close controls also fade/slide)
                LyricsTopBarRow(
                    lyrics = state.lyrics,
                    hasSyncedLyrics = hasSyncedLyrics,
                    onCloseLyrics = onCloseLyrics,
                    onOpenTopMenu = onOpenTopMenu,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                        .graphicsLayer {
                            val p = lpProvider()
                            alpha = ((p - 0.15f) / 0.45f).coerceIn(0f, 1f) * closeTopBarAlphaProvider()
                            translationY = closeTopBarSlidePxProvider()
                        }
                )
            }

            // Lyrics list area: bottom fades 12dp above the lowered seekbar top
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(
                        top = statusTop + 140.dp,
                        bottom = lyricsListBottomPad,
                        start = 12.dp,
                        end = 12.dp
                    )
                    .graphicsLayer {
                        alpha = if (lpProvider() > 0.0005f) closeProg().coerceIn(0f, 1f) else 0f
                    }
            ) {
                val lyr = state.lyrics
                if (lyr == null || lyr.lines.none { it.startMs >= 0L && it.text.isNotBlank() }) {
                    Text(
                        "No lyrics found",
                        color = TextSecondary,
                        fontSize = 18.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                val p = lpProvider()
                                alpha = ((p - 0.3f) / 0.5f).coerceIn(0f, 1f)
                            }
                    )
                } else {
                    LyricsView(
                        lyrics = lyr,
                        positionProvider = posProvider,
                        onSeekLine = actions::seekTo,
                        modifier = Modifier.fillMaxSize(),
                        lpProvider = lpProvider,
                        isMorphing = isMorphing,
                        morphPreScrollTrigger = preScrollTrigger,
                        morphPreScrollIndex = preScrollIndex,
                        hasLiveAnchor = travelLine != null && hasLiveLyrics,
                        liveCoords = liveCoordsProvider,
                        liveFontPxRatio = (26f / 34f),
                        travelSlotIndex = travelLineIndex,
                        onActiveSlotBounds = onActiveSlotBounds
                    )
                }
            }
        }

        // For CLASSIC: Single persistent top bar with Crossfade(tween(200)) between Quality chip & Source+Sync chip
        if (isClassic) {
            ClassicSharedTopBar(
                state = state,
                actions = actions,
                topBarH = topBarH,
                horizPad = w * 0.05f,
                showChrome = showChrome,
                inLyrics = showChrome && isInLyricsEnd,
                onCollapseOrCloseLyrics = onCollapseOrCloseLyrics,
                onOpenTopMenu = onOpenTopMenu,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = statusTop)
                    .graphicsLayer {
                        alpha = closeTopBarAlphaProvider()
                        translationY = closeTopBarSlidePxProvider()
                    }
            )
        }

        // 3. ONE shared 3-slot ArtCarouselFrame for ALL 5 layouts.
        val endArtSize = 44.dp
        val endArtX = 22.dp
        val endArtY = statusTop + 76.dp
        val startArtX = (w - artSize) / 2f
        val endArtPx = with(density) { endArtSize.toPx() }
        val startCxPx = with(density) { (startArtX + artSize / 2f).toPx() }
        val startCyPx = with(density) { (startArtTop + artSize / 2f).toPx() }
        val endCxPx = with(density) { (endArtX + endArtSize / 2f).toPx() }
        val endCyPx = with(density) { (endArtY + endArtSize / 2f).toPx() }
        val startCornerPx = with(density) { startArtCornerDp.toPx() }
        val endCornerPx = with(density) { 12.dp.toPx() }

        ArtCarouselFrame(
            song = song,
            prevSong = prevSong,
            nextSong = nextSong,
            artDrag = artDrag,
            dragAnchorSongId = dragAnchorSongId,
            artSize = artSize,
            artSizePx = artSizePx,
            artStepPx = artStepPx,
            startCornerDp = startArtCornerDp,
            swipeEnabled = showChrome && !effectiveLyricsMode,
            lpProvider = lpProvider,
            isInLyricsEnd = isInLyricsEnd,
            startCxPx = startCxPx,
            startCyPx = startCyPx,
            endCxPx = endCxPx,
            endCyPx = endCyPx,
            endArtPx = endArtPx,
            startCornerPx = startCornerPx,
            endCornerPx = endCornerPx,
            closeProg = closeProg,
            sharedArtStartRect = sharedArtStartRect,
            onNext = onNext,
            onPrev = onSwipePrev,
            onOpenLyrics = onOpenLyrics,
            onCloseLyrics = onCloseLyrics,
            onArtSwipeActiveChange = onArtSwipeActiveChange,
            modifier = Modifier
                .offset(x = startArtX, y = startArtTop)
                .size(artSize)
        )

        // 4. ONE shared Title/Artist block for BOTH layouts.
        val endTitleX = 80.dp
        val endTitleY = statusTop + 76.dp
        val startTitleX = when (layout) {
            PlayerLayout.CLASSIC -> w * 0.08f
            PlayerLayout.IMMERSIVE -> w * 0.07f
        }
        val startTitleY = when (layout) {
            PlayerLayout.CLASSIC -> classicTitleTop
            PlayerLayout.IMMERSIVE -> immersiveTitleTop
        }
        val titleWidth = when (layout) {
            PlayerLayout.CLASSIC -> (w - w * 0.16f - if (song != null) 54.dp else 0.dp).coerceAtLeast(100.dp)
            PlayerLayout.IMMERSIVE -> (w - w * 0.14f - if (song != null) 56.dp else 0.dp).coerceAtLeast(100.dp)
        }
        val startTitleXpx = with(density) { startTitleX.toPx() }
        val startTitleYpx = with(density) { startTitleY.toPx() }
        val endTitleXpx = with(density) { endTitleX.toPx() }
        val endTitleYpx = with(density) { endTitleY.toPx() }

        val titleFont = when (layout) {
            PlayerLayout.CLASSIC -> 26.sp
            PlayerLayout.IMMERSIVE -> 24.sp
        }
        val artistFont = when (layout) {
            PlayerLayout.CLASSIC -> 20.sp
            PlayerLayout.IMMERSIVE -> 22.sp
        }
        val baseTitleAlpha = 1f
        val baseArtistAlpha = when (layout) {
            PlayerLayout.CLASSIC -> 0.70f
            PlayerLayout.IMMERSIVE -> 0.45f
        }

        if (shownSong != null) {
            val sDisplay = shownSong!!
            Box(
                Modifier
                    .offset(x = startTitleX, y = startTitleY)
                    .width(titleWidth)
                    .graphicsLayer {
                        val p = lpProvider()
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = (endTitleXpx - startTitleXpx) * p + swipeTextShiftProvider()
                        translationY = (endTitleYpx - startTitleYpx) * p + closeContentSlidePxProvider()
                        val sc = lerp(1f, 0.8f, p)
                        scaleX = sc
                        scaleY = sc
                        alpha = swipeTextAlphaProvider() * lerp(baseTitleAlpha, 1f, p) * closeContentAlphaProvider()
                    }
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        sDisplay.title,
                        color = Color.White,
                        fontSize = titleFont,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = if (layout == PlayerLayout.IMMERSIVE) (-0.02).em else 0.em,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val sub = if (isClassic && !isInLyricsEnd) {
                        listOf(sDisplay.artist, sDisplay.album).filter { it.isNotBlank() }.joinToString(" • ")
                    } else sDisplay.artist
                    Text(
                        sub,
                        color = Color.White.copy(alpha = baseArtistAlpha),
                        fontSize = artistFont,
                        fontWeight = if (layout == PlayerLayout.IMMERSIVE) FontWeight.SemiBold else FontWeight.Normal,
                        letterSpacing = if (layout == PlayerLayout.IMMERSIVE) (-0.02).em else 0.em,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Favorite Star (positioned right of title; fades out cleanly during swipe & lyrics morph)
        if (song != null) {
            Box(
                Modifier
                    .offset(
                        x = w - (if (isClassic) w * 0.08f else w * 0.07f) - 48.dp,
                        y = startTitleY + 4.dp
                    )
                    .graphicsLayer {
                        val p = lpProvider()
                        alpha = (1f - p * 2.5f).coerceIn(0f, 1f) *
                            swipeTextAlphaProvider() *
                            closeControlsAlphaProvider()
                        translationX = swipeTextShiftProvider()
                        translationY = closeControlsSlidePxProvider()
                    }
            ) {
                StarFavButton(song, actions, size = 30.dp, unfavTint = Color.White.copy(alpha = 0.30f))
            }
        }

        // 4b. ONE single Traveling Lyric Line in top-level morph layer (alpha 1.0 across open/close, no fade, no re-wrap)
        val activeTravelLine = travelLine
        if (activeTravelLine != null) {
            val anchor = liveAnchorState.value
            val fallbackStartX = with(density) { (if (isClassic) w * 0.08f else w * 0.07f).toPx() }
            val fallbackStartY = with(density) {
                when (layout) {
                    PlayerLayout.CLASSIC -> classicLineTop.toPx()
                    PlayerLayout.IMMERSIVE -> immersiveLineTop.toPx()
                }
            }
            val hasMeasuredStart = anchor.x != 0f || anchor.y != 0f
            val startTravelX = if (hasMeasuredStart) anchor.x - rootWindowPos.x else fallbackStartX
            val startTravelY = if (hasMeasuredStart) anchor.y - rootWindowPos.y else fallbackStartY

            val endWidthPxEff = lyricsActiveWidthPx.floatValue.takeIf { it > 1f }
                ?: with(density) { (w - 48.dp).toPx().coerceAtLeast(1f) }
            val endWidthDp = with(density) { endWidthPxEff.toDp() }
            val endPosWin = lyricsActiveWindowPos.value
            val hasFreshEnd = endPosWin != Offset.Zero && lyricsActiveMeasuredIdx == travelLineIndex
            val fallbackEndX = with(density) { 24.dp.toPx() }
            val fallbackEndY = with(density) {
                val topPad = (statusTop + 140.dp).toPx()
                val botPad = lyricsListBottomPad.toPx()
                val vpH = (h.toPx() - topPad - botPad).coerceAtLeast(1f)
                topPad + vpH * 0.333f + 13.dp.toPx()
            }
            val endTravelX = if (hasFreshEnd) endPosWin.x - rootWindowPos.x else fallbackEndX
            val endTravelY = if (hasFreshEnd) endPosWin.y - rootWindowPos.y else fallbackEndY

            TravelingLyricLineOverlay(
                line = activeTravelLine,
                wordSyncEnabled = settings.wordSync && lite.wordSync && state.lyrics?.wordSynced == true,
                positionMs = posProvider,
                lpProvider = lpProvider,
                closeProg = closeProg,
                startX = startTravelX,
                startY = startTravelY,
                endX = endTravelX,
                endY = endTravelY,
                endWidthDp = endWidthDp,
                startScale = (26f / 34f)
            )
        }

        // 5. ONE SharedSeekBar + ONE SharedTransportRow at PlayerScreen root level
        //    Layout metrics NEVER depend on lp/prog; movement uses ONLY graphicsLayer!
        val playerHPad = if (isClassic) w * 0.08f else w * 0.07f
        val seekThickness = if (progressStyle == ProgressStyle.THICK) 10.dp else 6.dp

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = playerHPad)
                .padding(bottom = playerTransportBottom)
                .graphicsLayer {
                    translationY = lyricsLowerPx * lpProvider()
                }
        ) {
            SharedSeekBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                isPlaying = state.isPlaying,
                style = progressStyle,
                thickness = seekThickness,
                onSeek = actions::seekTo,
                songId = song?.id,
                swipeFade = swipeTextAlphaProvider,
                swipeShiftPx = swipeTextShiftProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = closeSeekAlphaProvider()
                        translationY = closeSeekSlidePxProvider()
                    }
            )
            Spacer(Modifier.height(20.dp))
            SharedTransportRow(
                state = state,
                actions = actions,
                height = playerTransportH,
                morphProvider = lpProvider,
                accentMiddle = true,
                onNext = onNext,
                onPrev = onPrev,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = closeControlsAlphaProvider()
                        translationY = closeControlsSlidePxProvider()
                    }
            )
        }

        if (showChrome) {
            PlayerMenuPopup(
                visible = popupOpen,
                anchor = menuAnchor,
                state = state,
                actions = actions,
                onDismiss = { popupOpen = false },
                onOpenLyrics = onOpenLyrics,
                onOpenStylePicker = { styleSheet = true },
                onOpenMoreOptions = onMoreOptions,
                onOpenGestureTips = { gestureTips = true },
                lyricsEnabled = lyricsEnabled,
                modifier = Modifier.zIndex(10f)
            )
            if (styleSheet) {
                Box(Modifier.fillMaxSize().zIndex(12f)) {
                    PlayerStyleSheet(
                        current = layout,
                        onPick = onPickLayout,
                        onDismiss = { styleSheet = false },
                        previewState = state
                    )
                }
            }
            if (gestureTips) {
                Box(Modifier.fillMaxSize().zIndex(12f)) {
                    GestureTipsSheet { gestureTips = false }
                }
            }
            QueueSheet(
                visible = queueOpen,
                state = state,
                actions = actions,
                onDismiss = { queueOpen = false },
                modifier = Modifier.zIndex(14f),
                allSongs = allSongs,
                onSongMenu = onQueueSongMenu
            )
        }
    }
}

/* ==================== Shared Backdrops, 3-Slot Carousel & Lyrics Top Bar ==================== */

@Composable
private fun BlurredPlayerBackdrop(
    artUri: String?,
    alphaProvider: () -> Float = { 1f }
) {
    val ctx = LocalContext.current
    val appBg = LocalAppBg.current
    val pal = LocalPalette.current
    val motion = LocalMotion.current
    val lite = LocalLite.current
    val darkAlpha = (LocalSettings.current.darkPlayer / 100f).coerceIn(0f, 0.95f)
    LaunchedEffect(artUri, lite.blur) {
        if (lite.blur) BlurredArtCache.preload(ctx, artUri)
    }
    val flatTint = if (!lite.artTheme) {
        LiteThemeColors.Background
    } else {
        lerpColor(appBg, pal.muted, 0.45f).copy(alpha = 0.85f)
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = alphaProvider().coerceIn(0f, 1f) }
            .background(if (!lite.artTheme) LiteThemeColors.Background else appBg)
    ) {
        if (lite.blur) {
            Crossfade(
                targetState = artUri,
                animationSpec = motion.tweenSpec(350, SktEaseOut),
                label = "playerBg"
            ) { uri ->
                if (uri != null) {
                    val cachedBlur = BlurredArtCache.get(uri)
                    if (cachedBlur != null) {
                        Image(
                            bitmap = cachedBlur,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { scaleX = 1.25f; scaleY = 1.25f; alpha = 0.72f }
                        )
                    } else {
                        AsyncImage(
                            model = ImageRequest.Builder(ctx)
                                .data(uri)
                                .size(if (lite.hdArt) 256 else 128)
                                .allowHardware(true)
                                .crossfade(false)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                                .graphicsLayer { scaleX = 1.5f; scaleY = 1.5f; alpha = 0.72f }
                                .then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(60.dp) else Modifier)
                        )
                    }
                }
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0.0f to appBg.copy(alpha = 0.25f),
                        0.60f to appBg.copy(alpha = 0.45f),
                        1.0f to appBg.copy(alpha = 0.65f)
                    )
                )
            )
        } else if (lite.artTheme) {
            Box(Modifier.fillMaxSize().background(flatTint))
        }
        if (darkAlpha > 0f) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = darkAlpha)))
        }
    }
}

/**
 * 3-slot continuous art carousel + graphicsLayer morph to top-left lyrics thumbnail.
 * - Only composes previous/next slots when |artDrag| > 4 px or animation is active.
 * - Uses dragAnchorSongId so artDrag resets cleanly on the EXACT frame the new song is placed in center slot.
 */
@Composable
private fun ArtCarouselFrame(
    song: SongUi?,
    prevSong: SongUi?,
    nextSong: SongUi?,
    artDrag: Animatable<Float, *>,
    dragAnchorSongId: Long?,
    artSize: Dp,
    artSizePx: Int,
    artStepPx: Float,
    startCornerDp: Dp,
    swipeEnabled: Boolean,
    lpProvider: () -> Float,
    isInLyricsEnd: Boolean,
    startCxPx: Float,
    startCyPx: Float,
    endCxPx: Float,
    endCyPx: Float,
    endArtPx: Float,
    startCornerPx: Float,
    endCornerPx: Float,
    closeProg: () -> Float,
    sharedArtStartRect: androidx.compose.ui.geometry.Rect?,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onOpenLyrics: () -> Unit,
    onCloseLyrics: () -> Unit,
    onArtSwipeActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val motion = LocalMotion.current
    val lite = LocalLite.current
    val density = LocalDensity.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()

    val showNeighbours by remember {
        derivedStateOf { !isInLyricsEnd && (abs(artDrag.value) > 4f || artDrag.isRunning) }
    }

    val curSong by rememberUpdatedState(song)
    val curPrevSong by rememberUpdatedState(prevSong)
    val curNextSong by rememberUpdatedState(nextSong)
    val curAnchorId by rememberUpdatedState(dragAnchorSongId)
    val curSwipeEnabled by rememberUpdatedState(swipeEnabled)
    val curIsLyricsEnd by rememberUpdatedState(isInLyricsEnd)
    val curMotion by rememberUpdatedState(motion)
    val curHaptic by rememberUpdatedState(haptic)
    val curOnNext by rememberUpdatedState(onNext)
    val curOnPrev by rememberUpdatedState(onPrev)
    val curOnOpenLyrics by rememberUpdatedState(onOpenLyrics)
    val curOnCloseLyrics by rememberUpdatedState(onCloseLyrics)
    val curOnSwipeActive by rememberUpdatedState(onArtSwipeActiveChange)

    val eightDpPx = with(density) { 8.dp.toPx() }
    val minCommitPx = with(density) { 120.dp.toPx() }
    val flickVelPx = with(density) { 1100.dp.toPx() }
    val flickMinDistPx = with(density) { 64.dp.toPx() }
    val upCommitPx = with(density) { 96.dp.toPx() }
    val upFlickVelPx = with(density) { 1000.dp.toPx() }

    val slotShape = RoundedCornerShape(startCornerDp)
    val slotMod = Modifier.fillMaxSize()

    Box(
        modifier
            .graphicsLayer {
                val lp = lpProvider()
                val cp = closeProg().coerceIn(0f, 1f)
                if (!lite.richMotion) {
                    alpha = 1f - lp
                    return@graphicsLayer
                }
                val baseSizePx = artSizePx.toFloat().coerceAtLeast(1f)
                // Shared element transform from mini player thumbnail circle to full rounded-rect artwork
                val openScale: Float
                val openTx: Float
                val openTy: Float
                val openCornerScreenPx: Float
                if (sharedArtStartRect != null && cp < 0.9999f) {
                    val miniSize = minOf(sharedArtStartRect.width, sharedArtStartRect.height).coerceAtLeast(1f)
                    val miniScale = miniSize / baseSizePx
                    openScale = lerp(miniScale, 1f, cp)
                    openTx = lerp(sharedArtStartRect.center.x - startCxPx, 0f, cp)
                    openTy = lerp(sharedArtStartRect.center.y - startCyPx, 0f, cp)
                    openCornerScreenPx = lerp(miniSize / 2f, startCornerPx, cp)
                } else {
                    openScale = 1f
                    openTx = 0f
                    openTy = 0f
                    openCornerScreenPx = startCornerPx
                }

                val lpScale = lerp(1f, endArtPx / baseSizePx, lp)
                val scale = openScale * lpScale
                scaleX = scale
                scaleY = scale
                translationX = openTx + (endCxPx - startCxPx) * lp
                translationY = openTy + (endCyPx - startCyPx) * lp
                val rPx = if (lp > 0.001f) lerp(openCornerScreenPx, endCornerPx, lp) else openCornerScreenPx
                shape = RoundedCornerShape((rPx / scale.coerceAtLeast(0.01f)).coerceAtLeast(0f))
                clip = lp > 0.001f || cp < 0.999f
            }
            .pointerInput(artStepPx, artSizePx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = maxOf(viewConfiguration.touchSlop, eightDpPx)
                    val vt = VelocityTracker()
                    vt.addPosition(down.uptimeMillis, down.position)
                    var totalDx = 0f
                    var totalDy = 0f
                    var lastPos = down.position
                    var lockedAxis = 0 // 0 = none, 1 = horiz carousel, 2 = up open lyrics
                    var crossedCommit = false
                    var released = false
                    var notifiedSwipe = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                released = true
                                vt.addPosition(change.uptimeMillis, change.position)
                                val vel = vt.calculateVelocity()
                                when (lockedAxis) {
                                    0 -> {
                                        if (abs(totalDx) < slop && abs(totalDy) < slop) {
                                            curHaptic()
                                            if (curIsLyricsEnd) curOnCloseLyrics() else curOnOpenLyrics()
                                        }
                                    }
                                    1 -> {
                                        val ox = artDrag.value
                                        val wPx = artSizePx.toFloat().coerceAtLeast(1f)
                                        val commitDist = maxOf(minCommitPx, 0.32f * wPx)
                                        val canCommitPrev = ox > 0f && curPrevSong != null
                                        val canCommitNext = ox < 0f && curNextSong != null
                                        val byDist = abs(ox) >= commitDist
                                        val byFlick = abs(vel.x) >= flickVelPx && abs(ox) >= flickMinDistPx
                                        if ((byDist || byFlick) && (canCommitPrev || canCommitNext)) {
                                            val isNext = ox < 0f
                                            val target = if (isNext) -artStepPx else artStepPx
                                            val startedId = curSong?.id
                                            scope.launch {
                                                val spec = if (curMotion.reduce) snap<Float>() else spring(0.85f, 380f)
                                                artDrag.animateTo(target, spec, initialVelocity = vel.x)
                                                if (isNext) curOnNext() else curOnPrev()
                                                // Keep settled at offset until new song arrives; safety bounce at 600 ms
                                                var waited = 0L
                                                while (curSong?.id == startedId && waited < 600L) {
                                                    delay(50L)
                                                    waited += 50L
                                                }
                                                if (curSong?.id == startedId && abs(artDrag.value) > 1f) {
                                                    artDrag.animateTo(0f, spec)
                                                }
                                            }
                                        } else {
                                            scope.launch {
                                                val spec = if (curMotion.reduce) snap<Float>() else spring(0.85f, 380f)
                                                artDrag.animateTo(0f, spec, initialVelocity = vel.x)
                                            }
                                        }
                                    }
                                    2 -> {
                                        if (abs(totalDy) >= upCommitPx || vel.y <= -upFlickVelPx) {
                                            curHaptic()
                                            curOnOpenLyrics()
                                        }
                                    }
                                }
                                break
                            }

                            if (lockedAxis == 0 && change.isConsumed) break

                            val delta = change.position - lastPos
                            lastPos = change.position
                            vt.addPosition(change.uptimeMillis, change.position)
                            totalDx += delta.x
                            totalDy += delta.y

                            if (lockedAxis == 0) {
                                val distX = abs(totalDx)
                                val distY = abs(totalDy)
                                if (curSwipeEnabled && distX > eightDpPx && distX > distY * 1.25f) {
                                    lockedAxis = 1
                                    notifiedSwipe = true
                                    curOnSwipeActive(true)
                                    change.consume()
                                    val clamped = computeCarouselDrag(totalDx, artStepPx, curPrevSong != null, curNextSong != null)
                                    scope.launch { artDrag.snapTo(clamped) }
                                } else if (distY > eightDpPx && distY > distX * 1.25f) {
                                    if (totalDy > 0f) {
                                        // Downward drag passes straight to AppShell player close gesture
                                        break
                                    } else if (curSwipeEnabled) {
                                        lockedAxis = 2
                                        change.consume()
                                    } else {
                                        break
                                    }
                                }
                            } else if (lockedAxis == 1) {
                                change.consume()
                                val clamped = computeCarouselDrag(totalDx, artStepPx, curPrevSong != null, curNextSong != null)
                                val wPx = artSizePx.toFloat().coerceAtLeast(1f)
                                val commitDist = maxOf(minCommitPx, 0.32f * wPx)
                                val nowCrossed = abs(clamped) >= commitDist
                                if (nowCrossed != crossedCommit) {
                                    crossedCommit = nowCrossed
                                    curHaptic()
                                }
                                scope.launch { artDrag.snapTo(clamped) }
                            } else if (lockedAxis == 2) {
                                change.consume()
                            }
                        }

                        if (!released && lockedAxis == 1) {
                            scope.launch {
                                val spec = if (curMotion.reduce) snap<Float>() else spring(0.85f, 380f)
                                artDrag.animateTo(0f, spec)
                            }
                        }
                    } finally {
                        if (notifiedSwipe) curOnSwipeActive(false)
                    }
                }
            }
    ) {
        // Slot 0: Previous song (composed ONLY when |artDrag| > 4 px or animating)
        if (showNeighbours && prevSong != null) {
            key(prevSong.id) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val effDrag = if (curSong?.id == curAnchorId) artDrag.value else 0f
                            translationX = effDrag - artStepPx
                        }
                ) {
                    ArtImage(
                        uri = prevSong.artUri,
                        modifier = slotMod,
                        shape = slotShape,
                        sizePx = artSizePx,
                        seed = "${prevSong.id}_${prevSong.title}"
                    )
                }
            }
        }

        // Slot 2: Next song (composed ONLY when |artDrag| > 4 px or animating)
        if (showNeighbours && nextSong != null) {
            key(nextSong.id) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val effDrag = if (curSong?.id == curAnchorId) artDrag.value else 0f
                            translationX = effDrag + artStepPx
                        }
                ) {
                    ArtImage(
                        uri = nextSong.artUri,
                        modifier = slotMod,
                        shape = slotShape,
                        sizePx = artSizePx,
                        seed = "${nextSong.id}_${nextSong.title}"
                    )
                }
            }
        }

        // Slot 1: Current center song
        key(song?.id) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val effDrag = if (curSong?.id == curAnchorId) artDrag.value else 0f
                        translationX = effDrag
                    }
            ) {
                ArtImage(
                    uri = song?.artUri,
                    modifier = slotMod,
                    shape = slotShape,
                    sizePx = artSizePx,
                    seed = song?.let { "${it.id}_${it.title}" }.orEmpty(),
                    keepPrevious = true
                )
            }
        }
    }
}

private fun computeCarouselDrag(
    rawDx: Float,
    stepPx: Float,
    hasPrev: Boolean,
    hasNext: Boolean
): Float {
    val allowed = (rawDx > 0f && hasPrev) || (rawDx < 0f && hasNext)
    if (!allowed) return rawDx * 0.35f
    val sign = if (rawDx >= 0f) 1f else -1f
    val absDx = abs(rawDx)
    return if (absDx <= stepPx) {
        rawDx
    } else {
        sign * (stepPx + (absDx - stepPx) * 0.35f)
    }
}

@Composable
private fun LyricsSourceSyncChip(
    lyrics: LyricsUi?,
    hasSyncedLyrics: Boolean,
    modifier: Modifier = Modifier
) {
    val lyrMeta = lyrics?.takeIf { hasSyncedLyrics }
    val syncLabel = when (lyrMeta?.sync) {
        LyricSync.WORD -> "Word synced"
        LyricSync.ESTIMATED_WORD -> "Estimated words"
        LyricSync.LINE -> "Line synced"
        null -> null
    }
    val source = lyrMeta?.source?.takeIf { it.isNotBlank() }
    val chipText = when {
        source != null && syncLabel != null -> "$source | $syncLabel"
        source != null -> source
        else -> "No lyrics"
    }
    Box(
        modifier
            .height(44.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = chipText,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun LyricsTopBarRow(
    lyrics: LyricsUi?,
    hasSyncedLyrics: Boolean,
    onCloseLyrics: () -> Unit,
    onOpenTopMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 56.dp, height = 48.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .bounceClick { onCloseLyrics() },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Rounded.KeyboardArrowDown, "Close lyrics", tint = Color.White, modifier = Modifier.size(26.dp)) }

        Box(
            Modifier.weight(1f).padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            LyricsSourceSyncChip(lyrics = lyrics, hasSyncedLyrics = hasSyncedLyrics, modifier = Modifier.fillMaxWidth())
        }

        Box(
            Modifier
                .size(width = 56.dp, height = 48.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .bounceClick { onOpenTopMenu() },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Rounded.MoreVert, "More", tint = Color.White, modifier = Modifier.size(22.dp)) }
    }
}

/** Classic top bar persists seamlessly, crossfading the center chip over 200ms. */
@Composable
private fun ClassicSharedTopBar(
    state: PlayerUiState,
    actions: PlayerActions,
    topBarH: Dp,
    horizPad: Dp,
    showChrome: Boolean,
    inLyrics: Boolean,
    onCollapseOrCloseLyrics: () -> Unit,
    onOpenTopMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val motion = LocalMotion.current
    val hasSyncedLyrics = state.lyrics?.lines?.any { it.startMs >= 0L && it.text.isNotBlank() } == true
    Box(
        modifier
            .fillMaxWidth()
            .height(topBarH)
            .padding(horizontal = horizPad),
        contentAlignment = Alignment.Center
    ) {
        if (showChrome) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).bounceClick(onClick = onCollapseOrCloseLyrics), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Collapse", tint = Color.White, modifier = Modifier.size(28.dp))
                }
                Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                    Crossfade(
                        targetState = inLyrics,
                        animationSpec = motion.tweenSpec(200, SktEaseOut),
                        label = "classicTopChip"
                    ) { lyrMode ->
                        if (lyrMode) {
                            LyricsSourceSyncChip(
                                lyrics = state.lyrics,
                                hasSyncedLyrics = hasSyncedLyrics,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            ClassicQualityChip(state.qualityLabel)
                        }
                    }
                }
                SleepTimerHeaderChip(
                    sleepTimer = state.sleepTimer,
                    onClick = { actions.openSleepTimer() }
                )
                TopMenuButton(onClick = onOpenTopMenu)
            }
        } else {
            ClassicQualityChip(state.qualityLabel)
        }
    }
}

/* ==================== Layout Chromes (Player Mode Helpers) ==================== */

@Composable
private fun ImmersiveChrome(
    state: PlayerUiState,
    actions: PlayerActions,
    popupOpen: Boolean,
    showChrome: Boolean,
    immersiveLineTop: Dp,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenTopMenu: () -> Unit,
    onToggleBottomMenu: () -> Unit,
    lyricsEnabled: Boolean,
    lyricSlotH: Dp,
    liveLyricEnabled: Boolean,
    posProvider: () -> Long,
    accent: Color,
    lpProvider: () -> Float,
    lyricsLowerPx: Float,
    hideLiveForTravel: () -> Boolean,
    swipeTextAlphaProvider: () -> Float,
    swipeTextShiftProvider: () -> Float,
    closeTopBarAlpha: () -> Float,
    closeTopBarSlidePx: () -> Float,
    closeLyricAlpha: () -> Float,
    closeControlsAlpha: () -> Float,
    closeControlsSlidePx: () -> Float,
    onLiveBounds: (Float, Float, Boolean) -> Unit,
    onAnchorChanged: (LiveLyricAnchor) -> Unit
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth

        if (showChrome) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = statusTop + 2.dp, end = 6.dp)
                    .graphicsLayer {
                        alpha = closeTopBarAlpha()
                        translationY = closeTopBarSlidePx()
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                SleepTimerHeaderChip(
                    sleepTimer = state.sleepTimer,
                    onClick = { actions.openSleepTimer() }
                )
                TopMenuButton(onClick = { onOpenTopMenu() })
            }
        }

        // LiveLyricLine placed cleanly in column flow between album art and title (never overlaid on art)
        if (lyricSlotH > 0.5.dp && liveLyricEnabled) {
            Box(
                Modifier
                    .offset(x = w * 0.07f, y = immersiveLineTop)
                    .width((w - w * 0.14f).coerceAtLeast(80.dp))
                    .height(lyricSlotH),
                contentAlignment = Alignment.CenterStart
            ) {
                LiveLyricLine(
                    lyrics = state.lyrics,
                    positionMs = posProvider,
                    accent = accent,
                    enabled = liveLyricEnabled,
                    onClick = onOpenLyrics,
                    alphaProvider = {
                        (1f - lpProvider() * 3f).coerceIn(0f, 1f) *
                            swipeTextAlphaProvider() *
                            closeLyricAlpha()
                    },
                    shiftXProvider = swipeTextShiftProvider,
                    hideForTravel = hideLiveForTravel,
                    onLineBounds = onLiveBounds,
                    onAnchorChanged = onAnchorChanged,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Volume row + bottom pill (slide down cleanly & fade)
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = navBottom + (if (showChrome) 64.dp else 18.dp), start = w * 0.07f, end = w * 0.07f)
                .fillMaxWidth()
                .graphicsLayer {
                    val p = lpProvider()
                    translationY = lyricsLowerPx * p + closeControlsSlidePx()
                    alpha = (1f - p * 1.6f).coerceIn(0f, 1f) * closeControlsAlpha()
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.VolumeDown, "Volume low", tint = Color.White, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            VolumeBar(state.volume, actions::setVolume, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Rounded.VolumeUp, "Volume high", tint = Color.White, modifier = Modifier.size(26.dp))
        }

        if (showChrome) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = navBottom + 10.dp)
                    .width(152.dp)
                    .height(48.dp)
                    .graphicsLayer {
                        val p = lpProvider()
                        translationY = lyricsLowerPx * p + closeControlsSlidePx()
                        alpha = (1f - p * 1.6f).coerceIn(0f, 1f) * closeControlsAlpha()
                    }
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (lyricsEnabled) {
                    Box(Modifier.size(48.dp).bounceClick { onOpenLyrics() }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.FormatQuote, "Lyrics", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
                Box(Modifier.size(48.dp).bounceClick { onOpenQueue() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.QueueMusic, "Queue", tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Box(
                    Modifier.size(48.dp)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(if (popupOpen) Color.White.copy(alpha = 0.28f) else Color.Transparent)
                        .bounceClick { onToggleBottomMenu() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.MoreHoriz, "Menu", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
private fun ClassicChrome(
    state: PlayerUiState,
    actions: PlayerActions,
    topBarH: Dp,
    bottomPad: Dp,
    showChrome: Boolean,
    @Suppress("UNUSED_PARAMETER") isInLyricsEnd: Boolean,
    @Suppress("UNUSED_PARAMETER") onCollapse: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenTopMenu: () -> Unit,
    lyricsEnabled: Boolean,
    classicLineTop: Dp,
    lyricSlotH: Dp,
    hasLiveLyrics: Boolean,
    posProvider: () -> Long,
    accent: Color,
    lpProvider: () -> Float,
    lyricsLowerPx: Float,
    hideLiveForTravel: () -> Boolean,
    swipeTextAlphaProvider: () -> Float,
    swipeTextShiftProvider: () -> Float,
    closeLyricAlpha: () -> Float,
    closeControlsAlpha: () -> Float,
    closeControlsSlidePx: () -> Float,
    onLiveBounds: (Float, Float, Boolean) -> Unit,
    onAnchorChanged: (LiveLyricAnchor) -> Unit
) {
    val pal = LocalPalette.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth

        if (lyricSlotH > 0.5.dp && hasLiveLyrics) {
            Box(
                Modifier
                    .offset(x = w * 0.08f, y = classicLineTop)
                    .width((w - w * 0.16f).coerceAtLeast(80.dp))
                    .height(lyricSlotH),
                contentAlignment = Alignment.CenterStart
            ) {
                LiveLyricLine(
                    lyrics = state.lyrics,
                    positionMs = posProvider,
                    accent = accent,
                    enabled = hasLiveLyrics,
                    onClick = onOpenLyrics,
                    alphaProvider = {
                        (1f - lpProvider() * 3f).coerceIn(0f, 1f) *
                            swipeTextAlphaProvider() *
                            closeLyricAlpha()
                    },
                    shiftXProvider = swipeTextShiftProvider,
                    hideForTravel = hideLiveForTravel,
                    onLineBounds = onLiveBounds,
                    onAnchorChanged = onAnchorChanged,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (showChrome) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = bottomPad, start = w * 0.08f, end = w * 0.08f)
                    .height(58.dp)
                    .graphicsLayer {
                        val p = lpProvider()
                        translationY = lyricsLowerPx * p + closeControlsSlidePx()
                        alpha = (1f - p * 1.4f).coerceIn(0f, 1f) * closeControlsAlpha()
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.height(58.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(48.dp).bounceClick { actions.toggleShuffle() }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (state.shuffle) pal.accent else Color.White.copy(alpha = 0.85f), modifier = Modifier.size(22.dp))
                        }
                    }
                    Box(Modifier.size(48.dp).bounceClick { actions.cycleRepeat() }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                if (state.repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                "Repeat",
                                tint = if (state.repeatMode != 0) pal.accent else Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.height(58.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(48.dp).bounceClick { onOpenQueue() }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.QueueMusic, "Queue", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                    if (lyricsEnabled) {
                        Box(Modifier.size(48.dp).bounceClick { onOpenLyrics() }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.FormatQuote, "Lyrics", tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Single shared traveling lyric line drawn in PlayerScreen's top-level morph layer.
 * Measured once at END width (`endWidthDp`, 34.sp * LYRICS_SCALE Bold), zero text re-wrap, zero fade.
 * Scales smoothly between `startScale` (`26/34` or `21/34`) and `1.0f` via TransformOrigin(0, 0).
 */
@Composable
private fun TravelingLyricLineOverlay(
    line: LyricLine,
    wordSyncEnabled: Boolean,
    positionMs: () -> Long,
    lpProvider: () -> Float,
    closeProg: () -> Float,
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
    endWidthDp: Dp,
    startScale: Float
) {
    val lyc = rememberLyricColors()
    val sizeSp = 34.sp * LYRICS_SCALE
    val style = remember(sizeSp) {
        TextStyle(
            fontSize = sizeSp,
            lineHeight = sizeSp * 1.15f,
            fontWeight = FontWeight.Bold
        )
    }
    val travelModifier = Modifier
        .width(endWidthDp)
        .graphicsLayer {
            val p = lpProvider().coerceIn(0f, 1f)
            transformOrigin = TransformOrigin(0f, 0f)
            translationX = lerp(startX, endX, p)
            translationY = lerp(startY, endY, p)
            val sc = lerp(startScale, 1f, p)
            scaleX = sc
            scaleY = sc
            alpha = if (p <= 0.0005f || p >= 0.9995f) 0f else closeProg().coerceIn(0f, 1f)
        }

    if (wordSyncEnabled && line.words.isNotEmpty()) {
        val bucket by remember(line) {
            derivedStateOf { positionMs() / 16L }
        }
        val annotated = remember(line, lyc, bucket) {
            val pos = Snapshot.withoutReadObservation { positionMs() }
            buildAnnotatedString {
                line.words.forEach { w ->
                    val progress = lyricWordProgress(pos, w)
                    val wordColor = lerpColor(lyc.upcoming, lyc.active, progress)
                    withStyle(SpanStyle(color = wordColor)) { append(w.text) }
                }
            }
        }
        Text(
            text = annotated,
            softWrap = true,
            textAlign = TextAlign.Start,
            style = style,
            modifier = travelModifier
        )
    } else {
        Text(
            text = line.text,
            color = lyc.active,
            softWrap = true,
            textAlign = TextAlign.Start,
            style = style,
            modifier = travelModifier
        )
    }
}

@Composable
private fun SleepTimerHeaderChip(
    sleepTimer: SleepState,
    onClick: () -> Unit,
    withScrimCircle: Boolean = false
) {
    val label = formatSleepChipLabel(sleepTimer) ?: return
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .bounceClick(onClick = onClick)
            .padding(end = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(
                    if (withScrimCircle) Color.Black.copy(alpha = 0.42f)
                    else Color.White.copy(alpha = 0.12f)
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Timer,
                contentDescription = "Sleep timer active",
                tint = Color(0xFFE8781A),
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TopMenuButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    withScrimCircle: Boolean = false
) {
    Box(
        modifier
            .size(52.dp)
            .then(
                if (withScrimCircle) Modifier.padding(4.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.25f))
                else Modifier
            )
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.MoreVert, "Menu", tint = Color.White, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun VolumeBar(volume: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val v = (drag ?: volume).coerceIn(0f, 1f)
    Box(
        modifier.height(28.dp)
            .pointerInput(Unit) { detectTapGestures { o -> onChange((o.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f); onChange(drag!!) },
                    onDragEnd = { drag = null },
                    onDragCancel = { drag = null }
                ) { change, _ ->
                    val nv = (change.position.x / size.width).coerceIn(0f, 1f)
                    drag = nv
                    onChange(nv)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val r = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(Color.White.copy(alpha = 0.18f), size = size, cornerRadius = r)
            if (v > 0f) drawRoundRect(Color.White, size = Size(size.width * v, size.height), cornerRadius = r)
        }
    }
}
