package com.skt.music.redesign

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

/* ---------- Custom rounded transport glyphs ---------- */

/** Two rounded triangles pointing left (forward=false) or right (forward=true). */
@Composable
fun DoubleSkipGlyph(
    forward: Boolean,
    tint: Color,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(width, height)) {
        val w = size.width
        val h = size.height
        val strokePx = 6.dp.toPx().coerceAtMost(h * 0.28f)
        val corner = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val inset = strokePx / 2f
        val triW = w * 0.425f // 34.dp each at 80.dp total width
        val gap = w - triW * 2f

        fun drawTri(startX: Float, endX: Float) {
            val path = Path().apply {
                if (forward) {
                    moveTo(startX + inset, inset)
                    lineTo(endX - inset, h / 2f)
                    lineTo(startX + inset, h - inset)
                    close()
                } else {
                    moveTo(endX - inset, inset)
                    lineTo(startX + inset, h / 2f)
                    lineTo(endX - inset, h - inset)
                    close()
                }
            }
            drawPath(path, tint)
            drawPath(path, tint, style = corner)
        }

        drawTri(0f, triW)
        drawTri(triW + gap, w)
    }
}

/** Tall rounded pause bars (14x56 proportion, 24dp c-t-c) or rounded play triangle with 150ms morph. */
@Composable
fun PlayPauseGlyph(
    isPlaying: Boolean,
    tint: Color,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier
) {
    val motion = LocalMotion.current
    AnimatedContent(
        targetState = isPlaying,
        transitionSpec = {
            (fadeIn(motion.tweenSpec(150)) + scaleIn(motion.tweenSpec(150), initialScale = 0.8f)) togetherWith
                (fadeOut(motion.tweenSpec(120)) + scaleOut(motion.tweenSpec(120), targetScale = 0.8f))
        },
        modifier = modifier.size(width, height),
        label = "bigPlayPause"
    ) { playing ->
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (playing) {
                val barW = w * (14f / 38f)
                val r = CornerRadius(barW / 2f, barW / 2f)
                drawRoundRect(tint, topLeft = Offset(0f, 0f), size = Size(barW, h), cornerRadius = r)
                drawRoundRect(tint, topLeft = Offset(w - barW, 0f), size = Size(barW, h), cornerRadius = r)
            } else {
                val strokePx = 6.dp.toPx().coerceAtMost(w * 0.28f)
                val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val inset = strokePx / 2f
                val path = Path().apply {
                    moveTo(inset, inset)
                    lineTo(w - inset, h / 2f)
                    lineTo(inset, h - inset)
                    close()
                }
                drawPath(path, tint)
                drawPath(path, tint, style = stroke)
            }
        }
    }
}

/* ---------- Seek bars with smooth 300ms reset animation ---------- */

@Composable
internal fun rememberAnimatedFraction(positionMs: Long, durationMs: Long, songId: Long?): Float {
    val rawFrac = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    var prevSongId by remember { mutableStateOf(songId) }
    var animateReset by remember { mutableStateOf(false) }
    LaunchedEffect(songId) {
        if (songId != prevSongId) {
            prevSongId = songId
            animateReset = true
            kotlinx.coroutines.delay(320)
            animateReset = false
        }
    }
    val animFrac by animateFloatAsState(
        targetValue = rawFrac,
        animationSpec = if (animateReset || rawFrac < 0.01f) tween(300, easing = SktEaseOut) else snap(),
        label = "seekReset"
    )
    return if (animateReset) animFrac else rawFrac
}

/** Single shared seek bar used by BOTH Player mode and Lyrics mode.
 *  `style` comes ONLY from user settings; wave amplitude, wavelength, and phase stay constant across modes. */
@Composable
fun SharedSeekBar(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    style: ProgressStyle,
    thickness: Dp,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    songId: Long? = null,
    swipeFade: () -> Float = { 1f },
    swipeShiftPx: () -> Float = { 0f }
) {
    val pal = LocalPalette.current
    val fillAccent = rememberLyricColors().active
    val motion = LocalMotion.current
    val lite = LocalLite.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = rememberHaptic()
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    val smoothFrac = rememberAnimatedFraction(positionMs, durationMs, songId)
    val frac = dragFrac ?: smoothFrac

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

    val animateWave = style == ProgressStyle.WAVY && isPlaying && !motion.reduce && lite.animBg && isResumed
    val phase = if (animateWave) {
        val inf = rememberInfiniteTransition(label = "wave")
        inf.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "ph").value
    } else {
        0f
    }
    val amp by animateFloatAsState(if (animateWave) 1f else 0f, tween(400), label = "amp")

    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(34.dp)
                .pointerInput(durationMs) {
                    detectTapGestures { o ->
                        haptic()
                        if (durationMs > 0) onSeek((o.x / size.width * durationMs).toLong())
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            haptic()
                            dragFrac = (it.x / size.width).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            haptic()
                            dragFrac?.let { f -> if (durationMs > 0) onSeek((f * durationMs).toLong()) }
                            dragFrac = null
                        },
                        onDragCancel = { dragFrac = null }
                    ) { change, _ -> dragFrac = (change.position.x / size.width).coerceIn(0f, 1f) }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val midY = size.height / 2f
                val stroke = thickness.coerceAtLeast(2.dp).toPx()
                val px = w * frac
                drawLine(Color.White.copy(alpha = 0.28f), Offset(px, midY), Offset(w, midY), stroke, StrokeCap.Round)
                if (style == ProgressStyle.WAVY) {
                    val ampPx = 4.dp.toPx() * amp
                    val wl = 28.dp.toPx()
                    val path = Path().apply {
                        moveTo(0f, midY)
                        var x = 0f
                        while (x <= px) {
                            lineTo(x, midY + ampPx * sin(x / wl * 2f * PI.toFloat() - phase))
                            x += 3f
                        }
                    }
                    drawPath(path, fillAccent, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                } else {
                    drawLine(fillAccent, Offset(0f, midY), Offset(px, midY), stroke, StrokeCap.Round)
                }
                if (style != ProgressStyle.THICK) {
                    val thumbW = 7.dp.toPx()
                    val thumbH = 24.dp.toPx()
                    drawRoundRect(
                        color = fillAccent,
                        topLeft = Offset((px - thumbW / 2f).coerceIn(0f, (w - thumbW).coerceAtLeast(0f)), midY - thumbH / 2f),
                        size = Size(thumbW, thumbH),
                        cornerRadius = CornerRadius(thumbW / 2f, thumbW / 2f)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().height(22.dp)
                .graphicsLayer {
                    alpha = swipeFade().coerceIn(0f, 1f)
                    translationX = swipeShiftPx()
                },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shownPos = dragFrac?.let { (it * durationMs).toLong() } ?: positionMs
            Text(formatTime(shownPos), color = Color.White, fontSize = 14.sp, maxLines = 1, letterSpacing = 0.12.em)
            Text(formatTime(durationMs), color = Color.White, fontSize = 14.sp, maxLines = 1, letterSpacing = 0.12.em)
        }
    }
}

/** Single shared transport row placed ONCE at PlayerScreen root level (alpha always 1f).
 *  Interpolates button colours & scale inside draw/graphicsLayer using `morphProvider` (0f = Player, 1f = Lyrics). */
@Composable
fun SharedTransportRow(
    state: PlayerUiState,
    actions: PlayerActions,
    height: Dp,
    morph: Float = 0f,
    modifier: Modifier = Modifier,
    accentMiddle: Boolean = true,
    onNext: () -> Unit = actions::next,
    onPrev: () -> Unit = actions::previous,
    morphProvider: () -> Float = { morph }
) {
    val pal = LocalPalette.current
    val motion = LocalMotion.current
    val midRadius by animateDpAsState(
        targetValue = if (accentMiddle && !state.isPlaying) 40.dp else 14.dp,
        animationSpec = motion.tweenSpec(250, SktEaseOut),
        label = "midCorner"
    )
    val safeMidRadius = midRadius.coerceAtLeast(0.dp)
    val midBg = pal.accent.copy(alpha = 0.30f)
    val midTint = Color.White

    Row(modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.weight(1f).fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 40.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 40.dp))
                .drawBehind {
                    drawRect(Color.White.copy(alpha = 0.14f))
                }
                .bounceClick { onPrev() },
            contentAlignment = Alignment.Center
        ) {
            DoubleSkipGlyph(
                forward = false,
                tint = Color.White,
                width = 46.dp,
                height = 24.dp,
                modifier = Modifier.graphicsLayer {
                    val m = morphProvider().coerceIn(0f, 1f)
                    val s = androidx.compose.ui.util.lerp(1f, 0.94f, m)
                    scaleX = s
                    scaleY = s
                    alpha = androidx.compose.ui.util.lerp(1f, 0.94f, m)
                }
            )
        }

        Box(
            Modifier.weight(1f).fillMaxHeight()
                .clip(RoundedCornerShape(safeMidRadius))
                .drawBehind {
                    if (accentMiddle) {
                        drawRect(midBg)
                    } else {
                        drawRect(Color.White.copy(alpha = 0.14f))
                    }
                }
                .bounceClick { actions.playPause() },
            contentAlignment = Alignment.Center
        ) {
            PlayPauseGlyph(
                state.isPlaying,
                midTint,
                width = 22.dp,
                height = 32.dp,
                modifier = Modifier.graphicsLayer {
                    val m = morphProvider().coerceIn(0f, 1f)
                    val s = androidx.compose.ui.util.lerp(1f, 0.94f, m)
                    scaleX = s
                    scaleY = s
                }
            )
        }

        Box(
            Modifier.weight(1f).fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 40.dp, bottomEnd = 40.dp, bottomStart = 14.dp))
                .drawBehind {
                    drawRect(Color.White.copy(alpha = 0.14f))
                }
                .bounceClick { onNext() },
            contentAlignment = Alignment.Center
        ) {
            DoubleSkipGlyph(
                forward = true,
                tint = Color.White,
                width = 46.dp,
                height = 24.dp,
                modifier = Modifier.graphicsLayer {
                    val m = morphProvider().coerceIn(0f, 1f)
                    val s = androidx.compose.ui.util.lerp(1f, 0.94f, m)
                    scaleX = s
                    scaleY = s
                    alpha = androidx.compose.ui.util.lerp(1f, 0.94f, m)
                }
            )
        }
    }
}

@Composable
fun ClassicQualityChip(label: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    if (label.isBlank() || !LocalSettings.current.showQuality) return
    val text = remember(label, compact) {
        val body = if (compact) label
        else label.replaceFirst("HQ", "High Quality").replaceFirst("SQ", "Standard Quality")
        "✦ $body"
    }
    val shape = if (compact) RoundedCornerShape(6.dp) else CircleShape
    val borderColor = if (compact) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.50f)
    val borderWidth = if (compact) 1.dp else 1.5.dp
    Text(
        text,
        color = Color.White.copy(alpha = if (compact) 0.72f else 0.90f),
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(shape)
            .border(borderWidth, borderColor, shape)
            .padding(horizontal = if (compact) 8.dp else 14.dp, vertical = if (compact) 3.dp else 6.dp)
    )
}

@Composable
fun StarFavButton(
    song: SongUi,
    actions: PlayerActions,
    size: Dp = 30.dp,
    modifier: Modifier = Modifier,
    unfavTint: Color = Color.White.copy(alpha = 0.30f)
) {
    val pal = LocalPalette.current
    var burst by remember { mutableStateOf(false) }
    val sc by animateFloatAsState(
        targetValue = if (burst) 1.32f else 1f,
        animationSpec = spring(0.35f, 400f),
        label = "starFav",
        finishedListener = { burst = false }
    )
    Box(
        modifier.size(48.dp).bounceClick { burst = true; actions.toggleFavorite(song.id) },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (song.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            "Favorite",
            tint = if (song.isFavorite) pal.accent else unfavTint,
            modifier = Modifier.size(size).scale(sc)
        )
    }
}

/* ---------- 3-dot Popup Menu & Gesture Tips ---------- */

enum class MenuAnchor { TOP_END, BOTTOM_END }

@Composable
fun PlayerMenuPopup(
    visible: Boolean,
    anchor: MenuAnchor,
    state: PlayerUiState,
    actions: PlayerActions,
    onDismiss: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenStylePicker: () -> Unit,
    onOpenMoreOptions: () -> Unit,
    onOpenGestureTips: () -> Unit,
    modifier: Modifier = Modifier,
    lyricsEnabled: Boolean = true
) {
    val motion = LocalMotion.current
    if (visible) BackHandler(onBack = onDismiss)

    val isTop = anchor == MenuAnchor.TOP_END
    val origin = if (isTop) TransformOrigin(1f, 0f) else TransformOrigin(1f, 1f)
    val align = if (isTop) Alignment.TopEnd else Alignment.BottomEnd

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize(),
        enter = fadeIn(motion.tweenSpec(200, SktEaseOut)),
        exit = fadeOut(motion.tweenSpec(160, SktEaseOut))
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
        ) {
            val popupW = (maxWidth * 0.56f).coerceIn(220.dp, 320.dp)
            Box(
                Modifier.align(align)
                    .then(
                        if (isTop) Modifier.statusBarsPadding().padding(top = 56.dp, end = 12.dp)
                        else Modifier.navigationBarsPadding().padding(end = 12.dp, bottom = 78.dp)
                    )
                    .width(popupW)
                    .animateEnterExit(
                        enter = scaleIn(
                            animationSpec = motion.tweenSpec(200, SktEaseOut),
                            initialScale = 0.85f,
                            transformOrigin = origin
                        ) + fadeIn(motion.tweenSpec(200, SktEaseOut)),
                        exit = scaleOut(
                            animationSpec = motion.tweenSpec(150, SktEaseOut),
                            targetScale = 0.85f,
                            transformOrigin = origin
                        ) + fadeOut(motion.tweenSpec(150, SktEaseOut))
                    )
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF2A2623).copy(alpha = 0.92f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(16.dp)
            ) {
                Column(Modifier.fillMaxWidth()) {
                    PopupRow(Icons.Rounded.Shuffle, "Shuffle", if (state.shuffle) "On" else "Off") {
                        actions.toggleShuffle()
                    }
                    val rep = when (state.repeatMode) { 1 -> "All"; 2 -> "One"; else -> "Off" }
                    PopupRow(if (state.repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat", rep) {
                        actions.cycleRepeat()
                    }
                    if (lyricsEnabled) {
                        PopupRow(Icons.Rounded.FormatQuote, "Lyrics", null) {
                            onDismiss(); onOpenLyrics()
                        }
                    }
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(Color.White.copy(alpha = 0.10f)))
                    PopupRow(Icons.Rounded.Dashboard, "Player Style", null) {
                        onDismiss(); onOpenStylePicker()
                    }
                    PopupRow(Icons.Rounded.Timer, "Sleep Timer", formatSleepChipLabel(state.sleepTimer)) {
                        onDismiss(); actions.openSleepTimer()
                    }
                    PopupRow(Icons.Rounded.MoreHoriz, "More Options", null) {
                        onDismiss(); onOpenMoreOptions()
                    }
                    PopupRow(Icons.Rounded.Info, "Gesture Tips", null) {
                        onDismiss(); onOpenGestureTips()
                    }
                }
            }
        }
    }
}

@Composable
private fun PopupRow(icon: ImageVector, label: String, value: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).bounceClick(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (value != null) {
            Spacer(Modifier.width(6.dp))
            Text(value, color = Color.White.copy(alpha = 0.60f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun GestureTipsSheet(onDismiss: () -> Unit) {
    SktSheet(onDismiss) {
        Text(
            "Gesture Tips",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
        )
        SheetRow(Icons.Rounded.SwipeUp, "Swipe up on mini player to open", onClick = {})
        SheetRow(Icons.Rounded.SwipeDown, "Swipe down on player to close", onClick = {})
        SheetRow(Icons.Rounded.Swipe, "Swipe left or right on art to change song", onClick = {})
        SheetRow(Icons.Rounded.TouchApp, "Tap album art to open lyrics", onClick = {})
    }
}

/* ---------- Player style picker (live pager preview for Classic & Immersive styles) ---------- */

private val stylePreviewState = PlayerUiState(
    song = SongUi(
        id = -1L,
        title = "Song title",
        artist = "Artist name",
        album = "",
        durationMs = 198_000L,
        artUri = null,
        isFavorite = false
    ),
    isPlaying = false,
    positionMs = 62_000L,
    durationMs = 198_000L,
    qualityLabel = "SQ | AAC | 44.1 kHz",
    volume = 0.65f,
    lyrics = null
)

private val noopPlayerActions = object : PlayerActions {
    override fun playPause() {}
    override fun next() {}
    override fun previous() {}
    override fun skipToPreviousTrack() {}
    override fun seekTo(ms: Long) {}
    override fun toggleShuffle() {}
    override fun cycleRepeat() {}
    override fun toggleFavorite(songId: Long) {}
    override fun setVolume(v: Float) {}
    override fun openQueue() {}
    override fun openSleepTimer() {}
    override fun startSleepTimerMinutes(minutes: Int) {}
    override fun startSleepTimerSongs(count: Int) {}
    override fun cancelSleepTimer() {}
    override fun addSleepTime(minutes: Int) {}
    override fun playQueueIndex(index: Int) {}
    override fun removeQueueIndex(index: Int) {}
    override fun moveQueueItem(from: Int, to: Int) {}
    override fun clearUpNext() {}
    override fun stopAndClear() {}
    override fun shuffleUpNext() {}
    override fun playRelatedNow(song: SongUi) {}
}

@Composable
fun PlayerStylePicker(
    current: PlayerLayout,
    onSave: (PlayerLayout) -> Unit,
    modifier: Modifier = Modifier,
    previewState: PlayerUiState = stylePreviewState
) {
    val layouts = remember { PlayerLayout.entries }
    val initial = layouts.indexOf(current).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = initial) { layouts.size }
    val effectiveState = if (previewState.song != null) previewState else stylePreviewState

    Column(
        modifier.fillMaxWidth().background(SettingsBg).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "${layouts[pagerState.currentPage].label} Style",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(16.dp))
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 48.dp),
            pageSpacing = 14.dp,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            val layout = layouts[page]
            BoxWithConstraints(
                Modifier.fillMaxWidth().aspectRatio(0.46f).clip(RoundedCornerShape(30.dp))
                    .border(
                        width = if (layout == current) 1.5.dp else 1.dp,
                        color = if (layout == current) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(30.dp)
                    )
            ) {
                val refW = 392.dp
                val scale = (maxWidth / refW).coerceAtLeast(0.01f)
                val refH = maxHeight / scale
                Box(
                    Modifier
                        .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                        .requiredSize(refW, refH)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                ) {
                    PlayerScreen(
                        state = effectiveState,
                        actions = noopPlayerActions,
                        layout = layout,
                        progressStyle = LocalSettings.current.progressStyle,
                        onCollapse = {},
                        onPickLayout = {},
                        showChrome = false
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            layouts.indices.forEach { i ->
                val sel = i == pagerState.currentPage
                Box(
                    Modifier
                        .width(if (sel) 26.dp else 12.dp)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(if (sel) Color.White else Color.White.copy(alpha = 0.25f))
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.size(width = 200.dp, height = 60.dp)
                .clip(CircleShape)
                .background(Color.White)
                .bounceClick { onSave(layouts[pagerState.currentPage]) },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Check, null, tint = Color.Black, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text("Save", color = Color.Black, fontSize = 22.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun PlayerStyleSheet(
    current: PlayerLayout,
    onPick: (PlayerLayout) -> Unit,
    onDismiss: () -> Unit,
    previewState: PlayerUiState = stylePreviewState
) {
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(SettingsBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center
    ) {
        PlayerStylePicker(
            current = current,
            onSave = { onPick(it); onDismiss() },
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            previewState = previewState
        )
    }
}
