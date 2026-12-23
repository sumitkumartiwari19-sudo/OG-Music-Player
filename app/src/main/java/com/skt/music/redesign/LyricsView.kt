package com.skt.music.redesign

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.min

/**
 * Shared synced lyrics list:
 * - Clean Looper-style rendering with zero text-shadow glow and zero inactive blur.
 * - Reads [positionProvider] strictly inside [derivedStateOf] so PlayerScreen never recomposes per frame.
 * - Supports seamless morph from in-player live line coordinates using [lpProvider] inside graphicsLayer.
 */
@Composable
fun LyricsView(
    lyrics: LyricsUi,
    positionProvider: () -> Long,
    onSeekLine: (Long) -> Unit,
    modifier: Modifier = Modifier,
    useWhiteActive: Boolean = false,
    lpProvider: () -> Float = { 1f },
    isMorphing: Boolean = false,
    morphPreScrollTrigger: Int = 0,
    morphPreScrollIndex: Int = -1,
    hasLiveAnchor: Boolean = false,
    liveCoords: () -> Offset = { Offset.Zero },
    liveFontPxRatio: Float = 26f / 34f,
    travelSlotIndex: Int = -1,
    onActiveSlotBounds: (Int, Offset, Float) -> Unit = { _, _, _ -> }
) {
    val motion = LocalMotion.current
    val lite = LocalLite.current
    val listState = rememberLazyListState()
    val syncedLines = remember(lyrics.lines) { lyrics.lines.filter { it.startMs >= 0L } }
    if (syncedLines.isEmpty()) return

    val active by remember(syncedLines) {
        derivedStateOf { binarySearchLyricLine(syncedLines, positionProvider()) }
    }

    val prevPos = remember(lyrics) {
        mutableLongStateOf(Snapshot.withoutReadObservation { positionProvider() })
    }

    // Prepare exact scroll offset before morph begins (0ms, invisible at lp == 0)
    LaunchedEffect(morphPreScrollTrigger) {
        if (morphPreScrollTrigger > 0 && syncedLines.isNotEmpty()) {
            val target = morphPreScrollIndex.coerceIn(0, syncedLines.lastIndex)
            var info = listState.layoutInfo
            var tries = 0
            while ((info.viewportEndOffset - info.viewportStartOffset) <= 0 && tries < 6) {
                withFrameNanos { }
                info = listState.layoutInfo
                tries++
            }
            val viewportH = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            listState.scrollToItem(target, -(viewportH * 0.333f).toInt())
        }
    }

    // Pause auto-follow while morph is running; resume cleanly once settled in lyrics mode
    LaunchedEffect(active, isMorphing) {
        if (active < 0 || isMorphing) return@LaunchedEffect
        val curPos = Snapshot.withoutReadObservation { positionProvider() }
        val isSeekJump = abs(curPos - prevPos.longValue) > 1500L
        prevPos.longValue = curPos

        val info = listState.layoutInfo
        val viewportH = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
        val anchor = info.viewportStartOffset + (viewportH * 0.333f).toInt()
        val item = info.visibleItemsInfo.firstOrNull { it.index == active }
        if (item == null || isSeekJump) {
            listState.scrollToItem(active, -(viewportH * 0.333f).toInt())
        } else {
            val delta = (item.offset + item.size / 2 - anchor).toFloat()
            if (abs(delta) > 4f) {
                listState.animateScrollBy(
                    delta,
                    motion.tweenSpec(MotionTokens.LYRICS_SCROLL_MS, SktEaseInOut)
                )
            }
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val bottomPad = maxHeight * 0.55f
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val edgeAlpha = 1f - lpProvider().coerceIn(0f, 1f)
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = edgeAlpha),
                            0.12f to Color.Black,
                            0.88f to Color.Black,
                            1f to Color.Black.copy(alpha = edgeAlpha)
                        ),
                        blendMode = BlendMode.DstIn
                    )
                },
            contentPadding = PaddingValues(top = 24.dp, bottom = bottomPad)
        ) {
            val anchorIdx = if (hasLiveAnchor && travelSlotIndex in syncedLines.indices) {
                travelSlotIndex
            } else if (hasLiveAnchor && morphPreScrollIndex in syncedLines.indices) {
                morphPreScrollIndex
            } else {
                active
            }
            itemsIndexed(
                items = syncedLines,
                key = { i, line -> "${i}_${line.startMs}" },
                contentType = { _, _ -> "lyric_line" }
            ) { i, line ->
                LyricLineItem(
                    line = line,
                    index = i,
                    active = active,
                    allowWordSync = lyrics.wordSynced && lite.wordSync,
                    positionProvider = positionProvider,
                    useWhiteActive = useWhiteActive,
                    onSeek = onSeekLine,
                    lpProvider = lpProvider,
                    hasLiveAnchor = hasLiveAnchor && lite.richMotion,
                    isTravelingSlot = hasLiveAnchor && lite.richMotion && (i == anchorIdx),
                    isMeasurementAnchor = (i == anchorIdx),
                    onActiveSlotBounds = onActiveSlotBounds
                )
            }
        }
    }
}

@Composable
private fun LyricLineItem(
    line: LyricLine,
    index: Int,
    active: Int,
    allowWordSync: Boolean,
    positionProvider: () -> Long,
    useWhiteActive: Boolean,
    onSeek: (Long) -> Unit,
    lpProvider: () -> Float,
    hasLiveAnchor: Boolean,
    isTravelingSlot: Boolean,
    isMeasurementAnchor: Boolean,
    onActiveSlotBounds: (Int, Offset, Float) -> Unit
) {
    val s = LocalSettings.current
    val lite = LocalLite.current
    val lyc = rememberLyricColors()
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val isActive = index == active
    val dist = if (active < 0) index + 1 else abs(index - active)

    val p = if (!lite.lyricFx) {
        if (isActive) 1f else 0f
    } else {
        animateFloatAsState(
            targetValue = if (isActive) 1f else 0f,
            animationSpec = if (motion.reduce) snap() else motion.tweenSpec(220, SktEaseOut),
            label = "lineAnim"
        ).value
    }
    val activeColorTarget = if (useWhiteActive) Color.White else lyc.active
    val targetTextColor = when {
        isActive -> activeColorTarget
        !lite.lyricFx -> lyc.mid
        dist == 1 -> lyc.near
        dist == 2 -> lyc.mid
        else -> lyc.far
    }
    val animatedColor = if (!lite.lyricFx) {
        targetTextColor
    } else {
        animateColorAsState(
            targetValue = targetTextColor,
            animationSpec = if (motion.reduce) snap() else motion.tweenSpec(220, SktEaseOut),
            label = "lineColor"
        ).value
    }

    val displayText = if (line.text.isBlank()) "• • •" else line.text
    val sizeSp = (if (useWhiteActive || isActive) 34.sp else 26.sp) * LYRICS_SCALE
    val textStyle = TextStyle(
        fontSize = sizeSp,
        lineHeight = sizeSp * 1.15f,
        fontWeight = FontWeight.Bold
    )

    var itemWindowPos by remember { mutableStateOf(Offset.Zero) }
    var itemWidthPx by remember { mutableFloatStateOf(0f) }
    val curOnActiveSlotBounds by rememberUpdatedState(onActiveSlotBounds)
    val slideOffsetPx = with(density) { 16.dp.toPx() }

    SideEffect {
        if (isMeasurementAnchor && itemWindowPos != Offset.Zero) {
            curOnActiveSlotBounds(index, itemWindowPos, itemWidthPx)
        }
    }

    val innerModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
            val morphP = lpProvider().coerceIn(0f, 1f)
            if (!lite.richMotion) {
                alpha = morphP
                return@graphicsLayer
            }
            if (isTravelingSlot && morphP < 0.9995f) {
                // Hidden while the single TravelingLyricLine overlay in PlayerScreen handles travel;
                // flips to resting slot cleanly in the same frame at lp == 1f.
                alpha = 0f
            } else if (isTravelingSlot) {
                transformOrigin = TransformOrigin(0f, 0.5f)
                val settledScale = if (!lite.lyricFx || isActive) 1f else (0.94f + 0.06f * p)
                scaleX = settledScale
                scaleY = settledScale
                alpha = 1f
            } else if (isActive && !hasLiveAnchor) {
                // Fallback (instrumental gap or empty live line): fade active line cleanly with lp
                transformOrigin = TransformOrigin(0f, 0.5f)
                if (!lite.lyricFx) {
                    alpha = morphP
                } else {
                    val q = 1f - p
                    val baseScale = 0.94f + 0.06f * p
                    translationY = (1f - morphP) * slideOffsetPx
                    when (s.lineAnim) {
                        LineAnim.CUBE -> {
                            rotationX = 32f * q
                            cameraDistance = 14f * density.density
                            scaleX = baseScale
                            scaleY = baseScale
                            alpha = morphP
                        }
                        LineAnim.SLIDE -> {
                            translationX = -20f * q
                            scaleX = baseScale
                            scaleY = baseScale
                            alpha = morphP
                        }
                        LineAnim.FADE -> {
                            scaleX = baseScale
                            scaleY = baseScale
                            alpha = morphP
                        }
                    }
                }
            } else {
                // Other lyric lines fade in staggered ((lp - 0.25f) / 0.75f) + translationY (+16 dp -> 0)
                transformOrigin = TransformOrigin(0f, 0.5f)
                val staggerAlpha = ((morphP - 0.25f) / 0.75f).coerceIn(0f, 1f)
                if (!lite.lyricFx) {
                    alpha = staggerAlpha
                } else {
                    val q = 1f - p
                    val baseScale = 0.94f + 0.06f * p
                    translationY = (1f - morphP) * slideOffsetPx
                    when (s.lineAnim) {
                        LineAnim.CUBE -> {
                            rotationX = 32f * q
                            cameraDistance = 14f * density.density
                            scaleX = baseScale
                            scaleY = baseScale
                            alpha = staggerAlpha
                        }
                        LineAnim.SLIDE -> {
                            translationX = -20f * q
                            scaleX = baseScale
                            scaleY = baseScale
                            alpha = staggerAlpha
                        }
                        LineAnim.FADE -> {
                            scaleX = baseScale
                            scaleY = baseScale
                            alpha = (0.72f + 0.28f * p) * staggerAlpha
                        }
                    }
                }
            }
        }
        .bounceClick { onSeek(line.startMs) }

    // Outer Box stays un-transformed so positionInWindow() measures true resting item coordinates.
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = if (useWhiteActive) 10.dp else 13.dp)
            .onGloballyPositioned { coords ->
                if (isMeasurementAnchor) {
                    val pos = coords.positionInWindow()
                    val wPx = coords.size.width.toFloat()
                    if (pos != itemWindowPos || wPx != itemWidthPx) {
                        itemWindowPos = pos
                        itemWidthPx = wPx
                        curOnActiveSlotBounds(index, pos, wPx)
                    }
                }
            }
    ) {
        if (isActive && allowWordSync && s.wordSync && line.words.isNotEmpty()) {
            ActiveWordLineText(
                line = line,
                positionProvider = positionProvider,
                lyricColors = lyc,
                useWhiteActive = useWhiteActive,
                style = textStyle,
                modifier = innerModifier
            )
        } else {
            Text(
                text = displayText,
                color = animatedColor,
                softWrap = true,
                textAlign = TextAlign.Start,
                style = textStyle,
                modifier = innerModifier
            )
        }
    }
}

/** Narrow leaf composable so only the active word-synced line recomposes per 16 ms bucket. */
@Composable
private fun ActiveWordLineText(
    line: LyricLine,
    positionProvider: () -> Long,
    lyricColors: LyricColors,
    useWhiteActive: Boolean,
    style: TextStyle,
    modifier: Modifier = Modifier
) {
    val activeTarget = if (useWhiteActive) Color.White else lyricColors.active
    val bucket by remember(line) {
        derivedStateOf { positionProvider() / 16L }
    }
    val annotated = remember(line, lyricColors, activeTarget, bucket) {
        val pos = Snapshot.withoutReadObservation { positionProvider() }
        buildAnnotatedString {
            line.words.forEach { w ->
                val progress = lyricWordProgress(pos, w)
                val wordColor = lerpColor(lyricColors.upcoming, activeTarget, progress)
                withStyle(SpanStyle(color = wordColor)) { append(w.text) }
            }
        }
    }
    Text(
        text = annotated,
        softWrap = true,
        textAlign = TextAlign.Start,
        style = style,
        modifier = modifier
    )
}
