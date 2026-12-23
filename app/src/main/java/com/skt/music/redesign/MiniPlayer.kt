package com.skt.music.redesign

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.math.abs
import kotlin.math.sign

/**
 * Looper mini player: frosted blurred pill, round art, title/artist, divider, play + next.
 * Song change effect: "Blur Fade" applied solely to the left content layer (art + title + artist);
 * divider, play/pause, and next controls stay completely fixed.
 *  - Horizontal drag: current blurs + fades + drifts 0.25x, incoming neighbour sharpens + fades in.
 *  - Non-swipe song change: old layer fades out with blur 0 -> 7dp (160ms), new fades in with blur 7 -> 0dp (220ms).
 *  - Vertical UP drag: streams live container transform drag to AppShell.
 *  - Vertical DOWN drag: follow finger with fade and dismiss-to-stop (stopAndClear).
 */
@Composable
fun MiniPlayer(
    state: PlayerUiState,
    actions: PlayerActions,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    contentAlpha: () -> Float = { 1f },
    hideArtwork: () -> Boolean = { false },
    onBoundsChanged: (Rect) -> Unit = {},
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: (Float) -> Unit = {},
    onDragCancel: () -> Unit = {}
) {
    val song = state.song ?: return
    val motion = LocalMotion.current
    val lite = LocalLite.current
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()

    val axisLockSlopPx = with(density) { 8.dp.toPx() }
    val miniMinCommitPx = with(density) { 120.dp.toPx() }
    val horizFlickVelPx = with(density) { 1000.dp.toPx() }
    val horizFlickMinDistPx = with(density) { 48.dp.toPx() }
    val miniHeightPx = with(density) { 72.dp.toPx() }
    val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val resistStartPx = with(density) { 24.dp.toPx() }
    val upResistMaxPx = with(density) { 12.dp.toPx() }
    val dismissCommitPx = with(density) { 56.dp.toPx() }
    val dismissVelPx = with(density) { 900.dp.toPx() }
    val dismissFadeSpanPx = miniHeightPx + with(density) { 24.dp.toPx() }
    val dismissExitMinPx = miniHeightPx + navBottomPx + with(density) { 96.dp.toPx() }
    val maxBlurPx = with(density) { 7.dp.toPx() }
    val artSizePx = with(density) { 52.dp.roundToPx() }
    val effArtSizePx = if (!lite.hdArt) artSizePx.coerceAtMost(256) else artSizePx

    val q = state.queue
    val qi = state.queueIndex
    val canWrap = state.repeatMode == 1 && q.size > 1
    val prevSong = when {
        q.isEmpty() || qi !in q.indices -> null
        qi > 0 -> q[qi - 1]
        canWrap -> q.last()
        else -> null
    }?.takeIf { it.id != song.id }
    val nextSong = when {
        q.isEmpty() || qi !in q.indices -> null
        qi < q.lastIndex -> q[qi + 1]
        canWrap -> q.first()
        else -> null
    }?.takeIf { it.id != song.id }

    LaunchedEffect(prevSong?.artUri, nextSong?.artUri, effArtSizePx) {
        val loader = ctx.imageLoader
        listOfNotNull(prevSong?.artUri, nextSong?.artUri).distinct().forEach { uri ->
            val req = ImageRequest.Builder(ctx)
                .data(uri)
                .size(effArtSizePx)
                .allowHardware(true)
                .crossfade(false)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .build()
            loader.enqueue(req)
        }
    }

    val shape = RoundedCornerShape(30.dp)
    val useHaze = hazeState != null && Build.VERSION.SDK_INT >= 31 && lite.blur

    val appBg = LocalAppBg.current
    val pillTint = if (!lite.artTheme) LiteThemeColors.Card else lerpColor(appBg, Color.White, 0.10f)
    val offsetX = remember { Animatable(0f) }
    val dragY = remember { Animatable(0f) }
    var pillWidthPx by remember { mutableFloatStateOf(1f) }
    var dragAnchorSongId by remember { mutableLongStateOf(song.id) }
    var dragDirHint by remember { mutableIntStateOf(0) } // -1 = next (swipe left), +1 = prev (swipe right), 0 = none
    var expectedSwipeTargetId by remember { mutableStateOf<Long?>(null) }
    var settledOnce by remember { mutableStateOf(false) }

    val curSongId by rememberUpdatedState(song.id)
    val curPrevSong by rememberUpdatedState(prevSong)
    val curNextSong by rememberUpdatedState(nextSong)
    val curActions by rememberUpdatedState(actions)
    val curHaptic by rememberUpdatedState(haptic)
    val curMotion by rememberUpdatedState(motion)
    val curLite by rememberUpdatedState(lite)
    val curOnDragStart by rememberUpdatedState(onDragStart)
    val curOnDrag by rememberUpdatedState(onDrag)
    val curOnDragEnd by rememberUpdatedState(onDragEnd)
    val curOnDragCancel by rememberUpdatedState(onDragCancel)

    LaunchedEffect(Unit) {
        settledOnce = true
    }

    LaunchedEffect(song.id) {
        dragY.snapTo(0f)
        offsetX.snapTo(0f)
        dragAnchorSongId = song.id
        dragDirHint = 0
        yield()
        if (expectedSwipeTargetId == song.id) {
            expectedSwipeTargetId = null
        }
    }

    // Static outer container owns pointerInput & bounds measurement so translationY on the pill never feeds back into touch coordinates.
    Box(
        modifier
            .fillMaxWidth()
            .height(72.dp)
            .onSizeChanged { sz -> pillWidthPx = sz.width.toFloat().coerceAtLeast(1f) }
            .onGloballyPositioned { onBoundsChanged(it.boundsInRoot()) }
            .pointerInput(Unit) {
                coroutineScope {
                    val snapY = Channel<Float>(Channel.CONFLATED)
                    val snapX = Channel<Float>(Channel.CONFLATED)
                    launch { for (v in snapY) dragY.snapTo(v) }
                    launch { for (v in snapX) offsetX.snapTo(v) }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val vt = VelocityTracker()
                        vt.addPointerInputChange(down)
                        var totalDx = 0f
                        var totalDy = 0f
                        var rawDismissDy = 0f
                        // 0 = undecided, 1 = horizontal song swipe, 2 = vertical UP expand, 3 = vertical DOWN dismiss
                        var lockedAxis = 0
                        var crossedHoriz = false
                        var released = false

                        fun mapDismissY(raw: Float): Float = when {
                            raw < 0f -> (raw * 0.25f).coerceAtLeast(-upResistMaxPx)
                            raw <= resistStartPx -> raw
                            else -> resistStartPx + (raw - resistStartPx) * 0.8f
                        }

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                released = true
                                vt.addPointerInputChange(change)
                                val vel = vt.calculateVelocity()
                                when (lockedAxis) {
                                    1 -> {
                                        while (snapX.tryReceive().isSuccess) {}
                                        val w = pillWidthPx.coerceAtLeast(1f)
                                        val commitDist = maxOf(miniMinCommitPx, 0.32f * w)
                                        val neighbor = when {
                                            totalDx < 0f -> curNextSong
                                            totalDx > 0f -> curPrevSong
                                            else -> null
                                        }
                                        val byDist = abs(totalDx) >= commitDist
                                        val byFlick = abs(vel.x) >= horizFlickVelPx && abs(totalDx) >= horizFlickMinDistPx
                                        if (neighbor != null && (byDist || byFlick)) {
                                            val isNext = totalDx < 0f
                                            val exitTarget = if (isNext) -w else w
                                            val targetId = neighbor.id
                                            val anchorId = curSongId
                                            dragDirHint = if (isNext) -1 else 1
                                            scope.launch {
                                                val spec = when {
                                                    curMotion.reduce -> tween<Float>(160, easing = FastOutSlowInEasing)
                                                    byFlick && abs(vel.x) >= horizFlickVelPx ->
                                                        spring(dampingRatio = 0.85f, stiffness = 380f)
                                                    else -> tween(260, easing = FastOutSlowInEasing)
                                                }
                                                val res = if (byFlick && !curMotion.reduce && abs(vel.x) >= horizFlickVelPx) {
                                                    offsetX.animateTo(exitTarget, spec, initialVelocity = vel.x)
                                                } else {
                                                    offsetX.animateTo(exitTarget, spec)
                                                }
                                                if (res.endReason == AnimationEndReason.Finished) {
                                                    expectedSwipeTargetId = targetId
                                                    if (isNext) curActions.next() else curActions.skipToPreviousTrack()
                                                    delay(600L)
                                                    if (curSongId == anchorId && abs(offsetX.value) > 0.5f) {
                                                        expectedSwipeTargetId = null
                                                        offsetX.animateTo(
                                                            0f,
                                                            if (curMotion.reduce) snap() else spring(dampingRatio = 0.85f, stiffness = 380f)
                                                        )
                                                        dragDirHint = 0
                                                    }
                                                }
                                            }
                                        } else {
                                            scope.launch {
                                                offsetX.animateTo(
                                                    0f,
                                                    if (curMotion.reduce) snap() else spring(dampingRatio = 0.85f, stiffness = 380f)
                                                )
                                                dragDirHint = 0
                                            }
                                        }
                                    }
                                    2 -> {
                                        curOnDragEnd(vel.y)
                                    }
                                    3 -> {
                                        while (snapY.tryReceive().isSuccess) {}
                                        val byDist = dragY.value > dismissCommitPx
                                        val byFlick = vel.y > dismissVelPx
                                        if (byDist || byFlick) {
                                            SktHaptics.perform(ctx, view, 2)
                                            val screenHeightPx = view.rootView.height.toFloat().coerceAtLeast(dismissExitMinPx)
                                            scope.launch {
                                                if (!curMotion.reduce) {
                                                    dragY.animateTo(
                                                        screenHeightPx,
                                                        spring(dampingRatio = 1f, stiffness = 380f),
                                                        initialVelocity = vel.y.coerceAtLeast(0f)
                                                    )
                                                }
                                                curActions.stopAndClear()
                                            }
                                        } else {
                                            scope.launch {
                                                dragY.animateTo(
                                                    0f,
                                                    if (curMotion.reduce) snap() else spring(dampingRatio = 0.8f, stiffness = 500f),
                                                    initialVelocity = vel.y
                                                )
                                            }
                                        }
                                    }
                                }
                                break
                            }

                            if (lockedAxis == 0 && change.isConsumed) break

                            val delta = change.positionChange()
                            vt.addPointerInputChange(change)
                            totalDx += delta.x
                            totalDy += delta.y

                            if (lockedAxis == 0) {
                                val distX = abs(totalDx)
                                val distY = abs(totalDy)
                                if (distX > axisLockSlopPx || distY > axisLockSlopPx) {
                                    if (distX > distY) {
                                        lockedAxis = 1
                                        change.consume()
                                        val w = pillWidthPx.coerceAtLeast(1f)
                                        val commitDist = maxOf(miniMinCommitPx, 0.32f * w)
                                        val neighbor = when {
                                            totalDx < 0f -> curNextSong
                                            totalDx > 0f -> curPrevSong
                                            else -> null
                                        }
                                        dragDirHint = when {
                                            neighbor == null -> 0
                                            totalDx < 0f -> -1
                                            else -> 1
                                        }
                                        val nowCrossed = neighbor != null && abs(totalDx) >= commitDist
                                        if (nowCrossed) {
                                            crossedHoriz = true
                                            curHaptic()
                                        }
                                        val snapped = if (neighbor != null) totalDx else totalDx * 0.12f
                                        snapX.trySend(snapped)
                                    } else {
                                        change.consume()
                                        if (totalDy < 0f) {
                                            lockedAxis = 2
                                            curOnDragStart()
                                            curOnDrag(totalDy)
                                        } else {
                                            lockedAxis = 3
                                            rawDismissDy = totalDy
                                            snapY.trySend(mapDismissY(rawDismissDy))
                                        }
                                    }
                                }
                            } else if (lockedAxis == 1) {
                                change.consume()
                                val w = pillWidthPx.coerceAtLeast(1f)
                                val commitDist = maxOf(miniMinCommitPx, 0.32f * w)
                                val neighbor = when {
                                    totalDx < 0f -> curNextSong
                                    totalDx > 0f -> curPrevSong
                                    else -> null
                                }
                                val nextHint = when {
                                    neighbor == null -> 0
                                    totalDx < 0f -> -1
                                    else -> 1
                                }
                                if (nextHint != dragDirHint) dragDirHint = nextHint
                                val nowCrossed = neighbor != null && abs(totalDx) >= commitDist
                                if (nowCrossed != crossedHoriz) {
                                    crossedHoriz = nowCrossed
                                    if (neighbor != null) curHaptic()
                                }
                                val snapped = if (neighbor != null) totalDx else totalDx * 0.12f
                                snapX.trySend(snapped)
                            } else if (lockedAxis == 2) {
                                change.consume()
                                curOnDrag(delta.y)
                            } else if (lockedAxis == 3) {
                                change.consume()
                                rawDismissDy += delta.y
                                snapY.trySend(mapDismissY(rawDismissDy))
                            }
                        }

                        if (!released) {
                            when (lockedAxis) {
                                1 -> {
                                    while (snapX.tryReceive().isSuccess) {}
                                    scope.launch {
                                        offsetX.animateTo(
                                            0f,
                                            if (curMotion.reduce) snap() else spring(dampingRatio = 0.85f, stiffness = 380f)
                                        )
                                        dragDirHint = 0
                                    }
                                }
                                2 -> curOnDragCancel()
                                3 -> {
                                    while (snapY.tryReceive().isSuccess) {}
                                    scope.launch {
                                        dragY.animateTo(
                                            0f,
                                            if (curMotion.reduce) snap() else spring(dampingRatio = 0.8f, stiffness = 500f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val dy = dragY.value
                    val dragFade = 1f - (dy.coerceAtLeast(0f) / dismissFadeSpanPx.coerceAtLeast(1f)).coerceIn(0f, 1f) * 0.35f
                    translationY = dy
                    alpha = contentAlpha().coerceIn(0f, 1f) * dragFade
                }
                .clip(shape)
                .then(
                    if (useHaze) {
                        Modifier.hazeEffect(state = hazeState!!) {
                            blurRadius = 24.dp
                            backgroundColor = Color.Transparent
                            tints = listOf(HazeTint(pillTint.copy(alpha = 0.72f)))
                            noiseFactor = 0f
                        }
                    } else {
                        Modifier.background(pillTint)
                    }
                )
                .border(0.5.dp, Color.White.copy(alpha = 0.12f), shape)
                .bounceClick(onClick = onExpand)
                .padding(start = 13.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clipToBounds(),
            contentAlignment = Alignment.CenterStart
        ) {
            // CURRENT layer (art + title + artist as ONE layer; handles both non-swipe blur-fade via AnimatedContent and drag via outer graphicsLayer)
            val simpleMiniSwap = motion.reduce || !lite.richMotion
            val useBlurFade = lite.blur && lite.richMotion && !motion.reduce
            AnimatedContent(
                targetState = song,
                contentKey = { it.id },
                transitionSpec = {
                    val isSwipeSwap = expectedSwipeTargetId == targetState.id
                    when {
                        isSwipeSwap -> fadeIn(snap()) togetherWith fadeOut(snap())
                        !lite.richMotion -> fadeIn(tween(180, easing = SktEaseOut)) togetherWith fadeOut(tween(180, easing = SktEaseOut))
                        motion.reduce -> fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                        else -> fadeIn(tween(220, easing = SktEaseOut)) togetherWith fadeOut(tween(160, easing = SktEaseInOut))
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val active = (dragAnchorSongId == curSongId)
                        val dx = if (active) offsetX.value else 0f
                        val w = pillWidthPx.coerceAtLeast(1f)
                        val m = (abs(dx) / w).coerceIn(0f, 1f)
                        translationX = dx * 0.25f
                        val sc = if (curMotion.reduce || !curLite.richMotion) 1f else 1f - 0.04f * m
                        scaleX = sc
                        scaleY = sc
                        alpha = (1f - 1.5f * m).coerceIn(0f, 1f)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !curMotion.reduce && curLite.blur && curLite.richMotion) {
                            val blurPx = m * maxBlurPx
                            renderEffect = if (blurPx >= 0.5f) {
                                BlurEffect(blurPx, blurPx, TileMode.Decal)
                            } else null
                        } else {
                            renderEffect = null
                        }
                    },
                label = "miniBlurFade"
            ) { shown ->
                val isCurrentTarget = shown.id == song.id
                val blurProg = remember(shown.id) {
                    Animatable(if (!settledOnce || !useBlurFade || expectedSwipeTargetId == shown.id) 0f else 1f)
                }
                LaunchedEffect(isCurrentTarget, expectedSwipeTargetId, useBlurFade) {
                    if (!useBlurFade || expectedSwipeTargetId == song.id) {
                        blurProg.snapTo(0f)
                        return@LaunchedEffect
                    }
                    if (isCurrentTarget) {
                        blurProg.animateTo(0f, tween(220, easing = SktEaseOut))
                    } else {
                        blurProg.animateTo(1f, tween(160, easing = SktEaseInOut))
                    }
                }
                MiniSongContent(
                    shown = shown,
                    artSizePx = effArtSizePx,
                    hideArtwork = if (isCurrentTarget) hideArtwork else ({ false }),
                    keepPreviousArt = isCurrentTarget,
                    modifier = Modifier.graphicsLayer {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !curMotion.reduce && curLite.blur && curLite.richMotion) {
                            val blurPx = blurProg.value.coerceIn(0f, 1f) * maxBlurPx
                            renderEffect = if (blurPx >= 0.5f) {
                                BlurEffect(blurPx, blurPx, TileMode.Decal)
                            } else null
                        } else {
                            renderEffect = null
                        }
                    }
                )
            }

            // INCOMING layer (only drawn when a horizontal drag has a valid neighbour)
            val incomingSong = when (dragDirHint) {
                -1 -> nextSong
                1 -> prevSong
                else -> null
            }
            if (incomingSong != null) {
                val expectedSign = dragDirHint
                MiniSongContent(
                    shown = incomingSong,
                    artSizePx = effArtSizePx,
                    modifier = Modifier.graphicsLayer {
                        val active = (dragAnchorSongId == curSongId)
                        val dx = if (active) offsetX.value else 0f
                        val d = sign(dx)
                        if (!active || abs(dx) < 0.5f || (d > 0f && expectedSign < 0) || (d < 0f && expectedSign > 0)) {
                            alpha = 0f
                            renderEffect = null
                            return@graphicsLayer
                        }
                        val w = pillWidthPx.coerceAtLeast(1f)
                        val m = (abs(dx) / w).coerceIn(0f, 1f)
                        translationX = -d * w * (1f - m) * 0.2f
                        val sc = if (simpleMiniSwap) 1f else 0.96f + 0.04f * m
                        scaleX = sc
                        scaleY = sc
                        alpha = ((m - 0.4f) / 0.6f).coerceIn(0f, 1f)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !curMotion.reduce && curLite.blur && curLite.richMotion) {
                            val blurPx = (1f - m) * maxBlurPx
                            renderEffect = if (blurPx >= 0.5f) {
                                BlurEffect(blurPx, blurPx, TileMode.Decal)
                            } else null
                        } else {
                            renderEffect = null
                        }
                    }
                )
            }
        }
        Box(Modifier.width(1.dp).height(46.dp).background(Color.White.copy(alpha = 0.2f)))
        IconBtn(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow) { actions.playPause() }
        IconBtn(Icons.Rounded.SkipNext) { actions.next() }
        }
    }
}

@Composable
private fun MiniSongContent(
    shown: SongUi,
    artSizePx: Int,
    hideArtwork: () -> Boolean = { false },
    keepPreviousArt: Boolean = false,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtImage(
            uri = shown.artUri,
            modifier = Modifier
                .size(52.dp)
                .graphicsLayer {
                    alpha = if (hideArtwork()) 0f else 1f
                },
            shape = CircleShape,
            sizePx = artSizePx,
            seed = "${shown.id}_${shown.title}",
            keepPrevious = keepPreviousArt
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            TitleText(shown.title, 18.sp, weight = FontWeight.Medium)
            SubText(shown.artist, 15.sp)
        }
    }
}

@Composable
private fun IconBtn(icon: ImageVector, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).bounceClick(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(28.dp))
    }
}
