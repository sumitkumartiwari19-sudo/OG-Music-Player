package com.skt.music.redesign

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skt.music.ui.theme.DmSansFontFamily
import kotlin.math.abs

private const val INSTRUMENTAL_GAP_MS = 6_000L
private val LiveLineTextStyle = TextStyle(
    fontFamily = DmSansFontFamily,
    fontSize = 26.sp * LYRICS_SCALE,
    lineHeight = 32.sp * LYRICS_SCALE,
    fontWeight = FontWeight.SemiBold
)

data class LiveLyricAnchor(
    val x: Float = 0f,
    val y: Float = 0f,
    val widthPx: Float = 0f,
    val canAnchor: Boolean = false,
    val line: LyricLine? = null,
    val syncedIndex: Int = -1
)

private data class LiveLineSnapshot(
    val lineIndex: Int,
    val isInstrumental: Boolean,
    val beforeFirst: Boolean
)

private data class LiveWordSpan(
    val word: LyricWord,
    val startChar: Int,
    val endChar: Int
)

private data class LiveLineLayout(
    val fullText: String,
    val spans: List<LiveWordSpan>,
    val words: List<LyricWord>
)

private fun buildLiveLineLayout(line: LyricLine, useWordSync: Boolean): LiveLineLayout {
    if (!useWordSync || line.words.isEmpty()) {
        return LiveLineLayout(fullText = line.text, spans = emptyList(), words = emptyList())
    }
    val sb = StringBuilder()
    val spans = ArrayList<LiveWordSpan>(line.words.size)
    val words = ArrayList<LyricWord>(line.words.size)
    line.words.forEach { w ->
        val token = w.text.trim()
        if (token.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(' ')
            val start = sb.length
            sb.append(token)
            spans.add(LiveWordSpan(word = w, startChar = start, endChar = sb.length))
            words.add(w)
        }
    }
    val text = sb.toString().ifBlank { line.text }
    return LiveLineLayout(fullText = text, spans = spans, words = words)
}

/**
 * Single live lyric line displayed directly inside the player (Classic & Immersive layouts).
 * - Fixed 26 sp SemiBold, no glow, no shrink-to-fit, no ellipsis.
 * - Long lines scroll horizontally in sync with the active word (or line progress) with 16 dp edge fades.
 * - Reads [positionMs], [alphaProvider], and [shiftXProvider] strictly inside derivedStateOf/graphicsLayer.
 * - Reports its un-transformed window position + anchor eligibility via [onLineBounds] for seamless morph.
 */
@Composable
fun LiveLyricLine(
    lyrics: LyricsUi?,
    positionMs: () -> Long,
    @Suppress("UNUSED_PARAMETER") accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    alphaProvider: () -> Float = { 1f },
    shiftXProvider: () -> Float = { 0f },
    hideForTravel: () -> Boolean = { false },
    onLineBounds: (Float, Float, Boolean) -> Unit = { _, _, _ -> },
    onAnchorChanged: (LiveLyricAnchor) -> Unit = {}
) {
    val hasValid = lyrics != null && lyrics.lines.any { it.startMs >= 0L && it.text.isNotBlank() }
    if (!enabled || !hasValid) {
        SideEffect {
            onLineBounds(0f, 0f, false)
            onAnchorChanged(LiveLyricAnchor())
        }
        return
    }
    val safeLyrics = lyrics ?: return

    val motion = LocalMotion.current
    val settings = LocalSettings.current
    val lite = LocalLite.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val lines = safeLyrics.lines
    val syncedLines = remember(safeLyrics) { lines.filter { it.startMs >= 0L } }
    val useWordSync = settings.wordSync && lite.wordSync && safeLyrics.wordSynced
    val noLyricFx = !lite.lyricFx || motion.reduce

    val lineIndex by remember(safeLyrics) {
        derivedStateOf { binarySearchLyricLine(lines, positionMs()) }
    }

    val snapshot by remember(safeLyrics) {
        derivedStateOf {
            val idx = lineIndex
            if (idx < 0) {
                val firstNonBlank = lines.indexOfFirst { it.text.isNotBlank() }.coerceAtLeast(0)
                LiveLineSnapshot(firstNonBlank, isInstrumental = false, beforeFirst = true)
            } else {
                val line = lines[idx]
                val next = lines.getOrNull(idx + 1)
                val gapLong = next != null && next.startMs > line.startMs &&
                    (next.startMs - line.startMs) > INSTRUMENTAL_GAP_MS
                val inLongGap = if (gapLong) {
                    val pos = positionMs()
                    val endHint = line.words.lastOrNull()?.endMs?.plus(800L)
                        ?: (line.startMs + 4_500L)
                    pos > endHint
                } else false
                LiveLineSnapshot(
                    lineIndex = idx,
                    isInstrumental = line.text.isBlank() || inLongGap,
                    beforeFirst = false
                )
            }
        }
    }

    val prevIndex = remember(safeLyrics) { mutableIntStateOf(snapshot.lineIndex) }
    val prevPos = remember(safeLyrics) {
        mutableLongStateOf(Snapshot.withoutReadObservation { positionMs() })
    }
    val curPosSnapshot = Snapshot.withoutReadObservation { positionMs() }
    val isSeekJump = abs(curPosSnapshot - prevPos.longValue) > 1500L
    val isSequentialStep = (snapshot.lineIndex == prevIndex.intValue + 1) && !snapshot.isInstrumental && !isSeekJump
    SideEffect {
        prevIndex.intValue = snapshot.lineIndex
        prevPos.longValue = curPosSnapshot
    }

    val slidePx = with(density) { 10.dp.roundToPx() }
    val currentLine = lines.getOrNull(snapshot.lineIndex)
    val currentText = currentLine?.text.orEmpty()
    val canAnchor = !snapshot.isInstrumental && !snapshot.beforeFirst && currentLine != null && currentText.isNotBlank()
    val syncedIdx = remember(syncedLines, currentLine, canAnchor) {
        if (!canAnchor || currentLine == null) -1 else syncedLines.indexOf(currentLine)
    }
    var unTransformedPos by remember { mutableStateOf(Offset.Zero) }
    var unTransformedWidthPx by remember { mutableFloatStateOf(0f) }

    val curOnLineBounds by rememberUpdatedState(onLineBounds)
    val curOnAnchorChanged by rememberUpdatedState(onAnchorChanged)
    SideEffect {
        curOnLineBounds(unTransformedPos.x, unTransformedPos.y, canAnchor)
        curOnAnchorChanged(
            LiveLyricAnchor(
                x = unTransformedPos.x,
                y = unTransformedPos.y,
                widthPx = unTransformedWidthPx,
                canAnchor = canAnchor,
                line = if (canAnchor) currentLine else null,
                syncedIndex = syncedIdx
            )
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .testTag("live_lyric_line")
            .semantics {
                role = Role.Button
                contentDescription = if (snapshot.isInstrumental || currentText.isBlank()) {
                    "Open lyrics"
                } else {
                    "Current lyric: $currentText. Tap to open lyrics"
                }
            }
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.CenterStart
    ) {
        val maxWidthPx = with(density) { maxWidth.roundToPx().coerceAtLeast(1) }

        // Outer Box stays un-transformed so onGloballyPositioned measures true window origin immediately.
        Box(
            Modifier
                .fillMaxWidth()
                .wrapContentHeight(Alignment.CenterVertically)
                .onGloballyPositioned { coords ->
                    val p = coords.positionInWindow()
                    val wPx = coords.size.width.toFloat()
                    if (p != unTransformedPos || wPx != unTransformedWidthPx) {
                        unTransformedPos = p
                        unTransformedWidthPx = wPx
                        curOnLineBounds(p.x, p.y, canAnchor)
                        curOnAnchorChanged(
                            LiveLyricAnchor(
                                x = p.x,
                                y = p.y,
                                widthPx = wPx,
                                canAnchor = canAnchor,
                                line = if (canAnchor) currentLine else null,
                                syncedIndex = syncedIdx
                            )
                        )
                    }
                }
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = if (hideForTravel()) 0f else alphaProvider().coerceIn(0f, 1f)
                        translationX = shiftXProvider()
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                AnimatedContent(
                    targetState = snapshot,
                    contentKey = { "${it.lineIndex}:${it.isInstrumental}" },
                    transitionSpec = {
                        val spec = when {
                            !lite.lyricFx ->
                                fadeIn(snap()) togetherWith fadeOut(snap())
                            motion.reduce ->
                                fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                            isSequentialStep ->
                                (slideInVertically(tween(260, easing = EmphasizedDecelerate)) { slidePx } +
                                    fadeIn(tween(260, easing = EmphasizedDecelerate))) togetherWith
                                    (slideOutVertically(tween(160, easing = SktEaseInOut)) { -slidePx } +
                                        fadeOut(tween(160, easing = SktEaseInOut)))
                            else ->
                                fadeIn(tween(160)) togetherWith fadeOut(tween(160))
                        }
                        spec using SizeTransform(clip = false)
                    },
                    label = "liveLyricLine"
                ) { snap ->
                    if (snap.isInstrumental) {
                        InstrumentalDots(reduceMotion = noLyricFx)
                    } else {
                        val line = lines.getOrNull(snap.lineIndex)
                        if (line != null && line.text.isNotBlank()) {
                            val nextStartMs = lines.getOrNull(snap.lineIndex + 1)?.startMs
                            ScrollingLiveLyricText(
                                line = line,
                                nextStartMs = nextStartMs,
                                beforeFirst = snap.beforeFirst,
                                useWordSync = useWordSync,
                                maxWidthPx = maxWidthPx,
                                positionMs = positionMs,
                                measurer = textMeasurer,
                                reduceMotion = noLyricFx
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScrollingLiveLyricText(
    line: LyricLine,
    nextStartMs: Long?,
    beforeFirst: Boolean,
    useWordSync: Boolean,
    maxWidthPx: Int,
    positionMs: () -> Long,
    measurer: TextMeasurer,
    reduceMotion: Boolean
) {
    val density = LocalDensity.current
    val lyc = rememberLyricColors()
    val lineLayout = remember(line, useWordSync) { buildLiveLineLayout(line, useWordSync) }
    val textLayoutResult = remember(lineLayout.fullText, measurer) {
        measurer.measure(
            text = AnnotatedString(lineLayout.fullText),
            style = LiveLineTextStyle,
            maxLines = 1,
            softWrap = false,
            constraints = Constraints(maxWidth = Int.MAX_VALUE)
        )
    }
    val overflowPx = (textLayoutResult.size.width - maxWidthPx).coerceAtLeast(0)
    val wordMode = useWordSync && !beforeFirst && lineLayout.spans.isNotEmpty()

    // Compute desired horizontal scroll offset strictly inside derivedStateOf.
    val rawTargetPx by remember(lineLayout, textLayoutResult, maxWidthPx, overflowPx, wordMode, nextStartMs) {
        derivedStateOf {
            if (overflowPx <= 0 || beforeFirst) return@derivedStateOf 0f
            val pos = positionMs()
            if (wordMode) {
                val activeIdx = binarySearchLyricWord(lineLayout.words, pos)
                if (activeIdx < 0) return@derivedStateOf 0f
                val span = lineLayout.spans[activeIdx]
                val safeChar = span.startChar.coerceIn(0, (lineLayout.fullText.length - 1).coerceAtLeast(0))
                val startX = textLayoutResult.getBoundingBox(safeChar).left
                (startX - maxWidthPx * 0.35f).coerceIn(0f, overflowPx.toFloat())
            } else {
                val endMs = nextStartMs?.takeIf { it > line.startMs } ?: (line.startMs + 4_000L)
                val rawProgress = ((pos - line.startMs).toFloat() / (endMs - line.startMs).coerceAtLeast(1L))
                    .coerceIn(0f, 1f)
                val mapped = ((rawProgress - 0.15f) / 0.65f).coerceIn(0f, 1f)
                overflowPx * mapped
            }
        }
    }

    // Never scroll backwards within the same line (fresh instance on each line resets to 0f automatically).
    val monotoneTarget = remember(line) { mutableFloatStateOf(0f) }
    val lastPos = remember(line) { mutableLongStateOf(Snapshot.withoutReadObservation { positionMs() }) }
    LaunchedEffect(rawTargetPx) {
        val curPos = Snapshot.withoutReadObservation { positionMs() }
        val seekBack = curPos < lastPos.longValue - 400L
        lastPos.longValue = curPos
        if (seekBack || rawTargetPx > monotoneTarget.floatValue) {
            monotoneTarget.floatValue = rawTargetPx
        }
    }

    val scrollOffsetPx by animateFloatAsState(
        targetValue = monotoneTarget.floatValue,
        animationSpec = if (reduceMotion || overflowPx <= 0) snap()
        else tween(durationMillis = 320, easing = LinearOutSlowInEasing),
        label = "liveLyricScroll"
    )

    val fadeWidthPx = with(density) { 16.dp.toPx() }
    val containerModifier = if (overflowPx > 0) {
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val frac = (fadeWidthPx / size.width.coerceAtLeast(1f)).coerceIn(0f, 0.25f)
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        frac to Color.Black,
                        (1f - frac) to Color.Black,
                        1f to Color.Transparent
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    } else {
        Modifier.fillMaxWidth()
    }

    val textScrollModifier = Modifier
        .wrapContentWidth(align = Alignment.Start, unbounded = true)
        .graphicsLayer {
            translationX = if (overflowPx > 0) -scrollOffsetPx else 0f
        }

    Box(modifier = containerModifier, contentAlignment = Alignment.CenterStart) {
        if (wordMode) {
            WordSyncedSingleText(
                lineLayout = lineLayout,
                positionMs = positionMs,
                lyricColors = lyc,
                modifier = textScrollModifier
            )
        } else {
            val lineColor by animateColorAsState(
                targetValue = if (beforeFirst) lyc.upcoming else lyc.active,
                animationSpec = if (reduceMotion) snap() else tween(durationMillis = 220, easing = SktEaseOut),
                label = "liveLineColor"
            )
            Text(
                text = lineLayout.fullText,
                color = lineColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Visible,
                style = LiveLineTextStyle,
                modifier = textScrollModifier
            )
        }
    }
}

/**
 * Single [Text] backed by an [AnnotatedString] so scrolling and word-by-word highlight stay
 * locked together with zero glow. Recomputes only on 16 ms progress buckets.
 */
@Composable
private fun WordSyncedSingleText(
    lineLayout: LiveLineLayout,
    positionMs: () -> Long,
    lyricColors: LyricColors,
    modifier: Modifier = Modifier
) {
    val bucket by remember(lineLayout) {
        derivedStateOf { positionMs() / 16L }
    }
    val annotated = remember(lineLayout, lyricColors, bucket) {
        val pos = Snapshot.withoutReadObservation { positionMs() }
        buildAnnotatedString {
            append(lineLayout.fullText)
            addStyle(SpanStyle(color = lyricColors.upcoming), 0, lineLayout.fullText.length)
            lineLayout.spans.forEachIndexed { idx, span ->
                val p = lyricWordProgress(pos, span.word)
                val color = lerpColor(lyricColors.upcoming, lyricColors.active, p)
                addStyle(SpanStyle(color = color), span.startChar, span.endChar)
                if (p >= 0.999f && idx + 1 < lineLayout.spans.size) {
                    addStyle(SpanStyle(color = lyricColors.active), span.endChar, lineLayout.spans[idx + 1].startChar)
                }
            }
        }
    }
    Text(
        text = annotated,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
        style = LiveLineTextStyle,
        modifier = modifier
    )
}

@Composable
private fun InstrumentalDots(reduceMotion: Boolean) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (reduceMotion || !isResumed) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(3) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.60f))
                )
            }
        }
        return
    }
    val transition = rememberInfiniteTransition(label = "instrumentalDots")
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until 3) {
            val alpha by transition.animateFloat(
                initialValue = 0.30f,
                targetValue = 0.90f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 520, delayMillis = i * 150, easing = SktEaseInOut),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "dotAlpha_$i"
            )
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}
