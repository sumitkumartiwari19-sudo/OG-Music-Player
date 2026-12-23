package com.skt.music.redesign

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val QueueCardNowPlaying = Color(0xFF262628)
private val QueuePillBorder = Color(0xFF262628)
private val QueueReorderBorder = Color(0xFF38383A)
private val QueueInactiveTabText = Color(0xFFB5B5BA)

/**
 * Looper-style Up Next / Queue sheet with Next & Related pill tabs,
 * sliding accent pill, dice shuffle, Now playing card, Reorder mode with
 * drag handles & red remove "x" & Clear all, and Related songs scoring.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QueueSheet(
    visible: Boolean,
    state: PlayerUiState,
    actions: PlayerActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    allSongs: List<SongUi> = emptyList(),
    onSongMenu: ((SongUi, Int?) -> Unit)? = null
) {
    val motion = LocalMotion.current
    val pal = LocalPalette.current
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()

    val openProg = remember { Animatable(0f) }
    var keepMounted by remember { mutableStateOf(visible) }

    LaunchedEffect(visible) {
        if (visible) {
            keepMounted = true
            openProg.animateTo(
                1f,
                if (motion.reduce) snap() else tween(320, easing = EmphasizedDecelerate)
            )
        } else {
            openProg.animateTo(
                0f,
                if (motion.reduce) snap() else tween(260, easing = EmphasizedDecelerate)
            )
            keepMounted = false
        }
    }

    if (!keepMounted) return

    BackHandler(enabled = visible) { onDismiss() }

    val queue = state.queue
    val curIdx = state.queueIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    val currentSong = state.song ?: queue.getOrNull(curIdx)

    // Upcoming items strictly after current song
    val upNextItems = remember(queue, curIdx, state.song) {
        if (queue.isEmpty()) emptyList()
        else if (curIdx + 1 < queue.size) {
            queue.subList(curIdx + 1, queue.size).mapIndexed { offset, song ->
                (curIdx + 1 + offset) to song
            }
        } else {
            emptyList()
        }
    }

    // Related songs: (same artist * 3) + (same album * 2) + (same genre * 1), exclude current, sort desc score then title, max 50
    val relatedSongs = remember(currentSong, allSongs) {
        val cur = currentSong ?: return@remember emptyList()
        val curArtist = cur.artist.trim().lowercase()
        val curAlbum = cur.album.trim().lowercase()
        val curGenre = cur.genre.trim().lowercase()
        allSongs
            .asSequence()
            .filter { it.id != cur.id }
            .map { s ->
                val score =
                    (if (curArtist.isNotEmpty() && curArtist != "unknown artist" && s.artist.trim().lowercase() == curArtist) 3 else 0) +
                    (if (curAlbum.isNotEmpty() && curAlbum != "unknown album" && s.album.trim().lowercase() == curAlbum) 2 else 0) +
                    (if (curGenre.isNotEmpty() && curGenre != "unknown" && s.genre.trim().lowercase() == curGenre) 1 else 0)
                s to score
            }
            .sortedWith(compareByDescending<Pair<SongUi, Int>> { it.second }.thenBy { it.first.title.lowercase() })
            .take(50)
            .map { it.first }
            .toList()
    }

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Next, 1 = Related
    var reorderMode by remember { mutableStateOf(false) }

    // Turn off reorder mode when leaving Next tab or closing sheet
    LaunchedEffect(selectedTab, visible) {
        if (selectedTab != 0 || !visible) reorderMode = false
    }

    val nextListState = rememberLazyListState()
    val relatedListState = rememberLazyListState()

    // Drag reorder state
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(density) { 78.dp.toPx() }

    val sheetDragOffset = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible) sheetDragOffset.snapTo(0f)
    }

    val accentOnFill = if (pal.accent.luminance() > 0.65f) Color.Black else Color.White

    BoxWithConstraints(modifier.fillMaxSize()) {
        val totalH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val sheetFrac = 0.78f.coerceAtLeast(0.60f)
        val sheetH = totalH * sheetFrac
        val dismissThreshPx = with(density) { 120.dp.toPx() }
        val flingVelPx = with(density) { 900.dp.toPx() }

        // Scrim (black alpha 0.50)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val dragFade = (1f - (sheetDragOffset.value / sheetH)).coerceIn(0f, 1f)
                    alpha = openProg.value * dragFade
                }
                .background(Color.Black.copy(alpha = 0.50f))
                .pointerInput(Unit) {
                    detectTapGestures { onDismiss() }
                }
        )

        // Sheet surface: solid #0A0A0B, top corners 32dp
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(sheetFrac)
                .graphicsLayer {
                    translationY = (1f - openProg.value) * sheetH + sheetDragOffset.value.coerceAtLeast(0f)
                }
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))
                .background(sheetContainerColor())
                .pointerInput(Unit) {
                    // Absorb clicks behind sheet so scrim doesn't trigger
                    detectTapGestures { }
                }
        ) {
            // Drag handle area (drag down to dismiss)
            Column(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        val vt = VelocityTracker()
                        detectVerticalDragGestures(
                            onDragStart = { vt.resetTracking() },
                            onDragEnd = {
                                val vy = vt.calculateVelocity().y
                                if (sheetDragOffset.value > dismissThreshPx || vy > flingVelPx) {
                                    onDismiss()
                                } else {
                                    scope.launch {
                                        sheetDragOffset.animateTo(
                                            0f,
                                            if (motion.reduce) snap() else spring(dampingRatio = 0.85f, stiffness = 420f)
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    sheetDragOffset.animateTo(
                                        0f,
                                        if (motion.reduce) snap() else spring(dampingRatio = 0.85f, stiffness = 420f)
                                    )
                                }
                            }
                        ) { change, delta ->
                            change.consume()
                            vt.addPosition(change.uptimeMillis, change.position)
                            val next = (sheetDragOffset.value + delta).coerceAtLeast(0f)
                            scope.launch { sheetDragOffset.snapTo(next) }
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier
                        .padding(top = 12.dp, bottom = 18.dp)
                        .width(92.dp)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(SheetHandleColor)
                )

                // Top row: outlined pill tab switcher + dice shuffle button
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, start = 17.dp, end = 17.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    QueueTabPill(
                        selectedTab = selectedTab,
                        nextCount = upNextItems.size,
                        accent = pal.accent,
                        accentText = accentOnFill,
                        onSelect = { selectedTab = it }
                    )

                    Box(
                        Modifier
                            .minimumInteractiveComponentSize()
                            .size(41.dp)
                            .clip(CircleShape)
                            .background(SheetCircleBtnBg)
                            .bounceClick {
                                haptic()
                                if (upNextItems.size > 1) {
                                    actions.shuffleUpNext()
                                    Toast.makeText(ctx, "Up next shuffled", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(ctx, "Not enough songs to shuffle", Toast.LENGTH_SHORT).show()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Casino,
                            contentDescription = "Shuffle up next",
                            tint = pal.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Now playing card
            if (currentSong != null) {
                Spacer(Modifier.height(16.dp))
                Crossfade(
                    targetState = currentSong,
                    animationSpec = motion.tweenSpec(240, EmphasizedDecelerate),
                    label = "nowPlayingCard"
                ) { cur ->
                    Row(
                        Modifier
                            .padding(horizontal = 17.dp)
                            .fillMaxWidth()
                            .height(85.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(QueueCardNowPlaying)
                            .bounceClick { actions.playPause() }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArtImage(
                            uri = cur.artUri,
                            modifier = Modifier.size(52.dp),
                            shape = RoundedCornerShape(10.dp),
                            seed = "${cur.id}_${cur.title}"
                        )
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(start = 14.dp, end = 10.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(pal.accent)
                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "NOW PLAYING",
                                    color = accentOnFill,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp,
                                    maxLines = 1
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = cur.title,
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = cur.artist,
                                color = SheetSecondary,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Box(
                            Modifier
                                .minimumInteractiveComponentSize()
                                .size(38.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (state.isPlaying) {
                                QueueEqualizerBars(color = pal.accent)
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = "Play",
                                    tint = pal.accent,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Section header row
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp, start = 24.dp, end = 24.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (selectedTab == 0) "NEXT IN QUEUE" else "RELATED SONGS",
                    color = SheetSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 2.sp
                )

                if (selectedTab == 0 && upNextItems.isNotEmpty()) {
                    Row(
                        Modifier
                            .minimumInteractiveComponentSize()
                            .height(30.dp)
                            .clip(CircleShape)
                            .border(
                                width = 1.5.dp,
                                color = if (reorderMode) pal.accent.copy(alpha = 0.7f) else QueueReorderBorder,
                                shape = CircleShape
                            )
                            .bounceClick {
                                haptic()
                                reorderMode = !reorderMode
                            }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (reorderMode) Icons.Rounded.Check else Icons.Rounded.SwapVert,
                            contentDescription = if (reorderMode) "Done reordering" else "Reorder queue",
                            tint = if (reorderMode) pal.accent else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (reorderMode) "Done" else "Reorder",
                            color = if (reorderMode) pal.accent else Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Clear all button under Done row in Reorder mode
            if (selectedTab == 0 && reorderMode && upNextItems.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 2.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Text(
                        text = "Clear all",
                        color = SheetDeleteRed,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .bounceClick {
                                haptic()
                                actions.clearUpNext()
                                reorderMode = false
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            // Tab content with 250ms crossfade + 12dp horizontal slide
            val slidePx = with(density) { 12.dp.roundToPx() }
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    val forward = targetState > initialState
                    if (motion.reduce) {
                        fadeIn(tween(100)) togetherWith fadeOut(tween(100))
                    } else {
                        (fadeIn(tween(250, easing = EmphasizedDecelerate)) +
                            slideInHorizontally(tween(250, easing = EmphasizedDecelerate)) { if (forward) slidePx else -slidePx }) togetherWith
                            (fadeOut(tween(250, easing = EmphasizedDecelerate)) +
                                slideOutHorizontally(tween(250, easing = EmphasizedDecelerate)) { if (forward) -slidePx else slidePx })
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "queueTabsContent"
            ) { tab ->
                if (tab == 0) {
                    if (upNextItems.isEmpty()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = SheetSecondary,
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Nothing queued after this song",
                                    color = SheetSecondary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            state = nextListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = 4.dp,
                                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 20.dp
                            )
                        ) {
                            itemsIndexed(
                                items = upNextItems,
                                key = { idx, pair -> "q_${pair.first}_${pair.second.id}_$idx" }
                            ) { listIdx, (actualIndex, item) ->
                                val itemKey = "q_${actualIndex}_${item.id}_$listIdx"
                                val isDragging = draggedKey == itemKey
                                val scale by animateFloatAsState(
                                    targetValue = if (isDragging) 1.03f else 1f,
                                    label = "dragScale"
                                )
                                val elev by animateDpAsState(
                                    targetValue = if (isDragging) 8.dp else 0.dp,
                                    label = "dragElev"
                                )

                                // Keep live references for drag closure
                                val latestActualIndex by rememberUpdatedState(actualIndex)
                                val latestUpNextSize by rememberUpdatedState(upNextItems.size)
                                val latestBaseIndex by rememberUpdatedState(curIdx + 1)

                                val rowModifier = Modifier
                                    .then(if (!isDragging) Modifier.animateItem() else Modifier)
                                    .zIndex(if (isDragging) 4f else 0f)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationY = if (isDragging) dragOffsetY else 0f
                                    }
                                    .shadow(elev, RoundedCornerShape(14.dp))
                                    .background(if (isDragging) SheetCardDark else Color.Transparent)
                                    .fillMaxWidth()
                                    .height(78.dp)
                                    .then(
                                        if (!reorderMode) {
                                            Modifier.clickable {
                                                haptic()
                                                actions.playQueueIndex(latestActualIndex)
                                            }
                                        } else Modifier
                                    )
                                    .padding(start = 24.dp, end = 14.dp)

                                Row(
                                    modifier = rowModifier,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtImage(
                                        uri = item.artUri,
                                        modifier = Modifier.size(50.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        seed = "${item.id}_${item.title}"
                                    )
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .padding(start = 18.dp, end = 8.dp)
                                    ) {
                                        Text(
                                            text = item.title,
                                            color = Color.White,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.artist,
                                            color = SheetSecondary,
                                            fontSize = 17.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (reorderMode) {
                                        IconButton(
                                            onClick = {
                                                haptic()
                                                actions.removeQueueIndex(latestActualIndex)
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove from queue",
                                                tint = SheetDeleteRed,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }

                                        Box(
                                            Modifier
                                                .minimumInteractiveComponentSize()
                                                .size(44.dp)
                                                .pointerInput(itemKey) {
                                                    var accumulated = 0f
                                                    var currentFrom = -1
                                                    detectVerticalDragGestures(
                                                        onDragStart = {
                                                            haptic()
                                                            draggedKey = itemKey
                                                            dragOffsetY = 0f
                                                            accumulated = 0f
                                                            currentFrom = latestActualIndex
                                                        },
                                                        onDragEnd = {
                                                            draggedKey = null
                                                            dragOffsetY = 0f
                                                            accumulated = 0f
                                                            currentFrom = -1
                                                        },
                                                        onDragCancel = {
                                                            draggedKey = null
                                                            dragOffsetY = 0f
                                                            accumulated = 0f
                                                            currentFrom = -1
                                                        }
                                                    ) { change, dy ->
                                                        change.consume()
                                                        accumulated += dy
                                                        dragOffsetY = accumulated
                                                        val maxIdx = latestBaseIndex + latestUpNextSize - 1
                                                        if (accumulated > rowHeightPx * 0.72f && currentFrom < maxIdx) {
                                                            val to = currentFrom + 1
                                                            actions.moveQueueItem(currentFrom, to)
                                                            currentFrom = to
                                                            accumulated -= rowHeightPx
                                                            dragOffsetY = accumulated
                                                            haptic()
                                                        } else if (accumulated < -rowHeightPx * 0.72f && currentFrom > latestBaseIndex) {
                                                            val to = currentFrom - 1
                                                            actions.moveQueueItem(currentFrom, to)
                                                            currentFrom = to
                                                            accumulated += rowHeightPx
                                                            dragOffsetY = accumulated
                                                            haptic()
                                                        }
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DragHandle,
                                                contentDescription = "Drag to reorder",
                                                tint = SheetSecondary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                haptic()
                                                onSongMenu?.invoke(item, actualIndex)
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = "Song options",
                                                tint = Color.White.copy(alpha = 0.85f),
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Related tab
                    if (relatedSongs.isEmpty()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = SheetSecondary,
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "No related songs found",
                                    color = SheetSecondary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            state = relatedListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = 4.dp,
                                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 20.dp
                            )
                        ) {
                            itemsIndexed(
                                items = relatedSongs,
                                key = { _, song -> "rel_${song.id}" }
                            ) { _, item ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(78.dp)
                                        .clickable {
                                            haptic()
                                            actions.playRelatedNow(item)
                                        }
                                        .padding(start = 24.dp, end = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtImage(
                                        uri = item.artUri,
                                        modifier = Modifier.size(50.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        seed = "${item.id}_${item.title}"
                                    )
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .padding(start = 18.dp, end = 8.dp)
                                    ) {
                                        Text(
                                            text = item.title,
                                            color = Color.White,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.artist,
                                            color = SheetSecondary,
                                            fontSize = 17.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            haptic()
                                            onSongMenu?.invoke(item, null)
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MoreVert,
                                            contentDescription = "Song options",
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueTabPill(
    selectedTab: Int,
    nextCount: Int,
    accent: Color,
    accentText: Color,
    onSelect: (Int) -> Unit
) {
    val density = LocalDensity.current
    val haptic = rememberHaptic()
    var nextWidthPx by remember { mutableIntStateOf(0) }
    var relatedWidthPx by remember { mutableIntStateOf(0) }

    val nextWidthDp = with(density) { nextWidthPx.toDp() }
    val relatedWidthDp = with(density) { relatedWidthPx.toDp() }

    val targetOffset = if (selectedTab == 0) 0.dp else nextWidthDp
    val targetWidth = if (selectedTab == 0) nextWidthDp else relatedWidthDp

    val pillOffset by animateDpAsState(
        targetValue = targetOffset,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
        label = "queueTabOffset"
    )
    val pillWidth by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
        label = "queueTabWidth"
    )

    Box(
        Modifier
            .height(41.dp)
            .clip(CircleShape)
            .border(1.5.dp, QueuePillBorder, CircleShape)
            .padding(4.dp)
    ) {
        if (nextWidthPx > 0 && relatedWidthPx > 0) {
            Box(
                Modifier
                    .offset { IntOffset(pillOffset.roundToPx(), 0) }
                    .width(pillWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(accent)
            )
        }
        Row(
            Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier
                    .onSizeChanged { nextWidthPx = it.width }
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .clickable {
                        haptic()
                        onSelect(0)
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Next",
                    color = if (selectedTab == 0) accentText else QueueInactiveTabText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(Modifier.width(7.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (selectedTab == 0) Color.White.copy(alpha = 0.20f)
                            else Color.White.copy(alpha = 0.10f)
                        )
                        .padding(horizontal = 8.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = nextCount.toString(),
                        color = if (selectedTab == 0) accentText else QueueInactiveTabText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            Box(
                Modifier
                    .onSizeChanged { relatedWidthPx = it.width }
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .clickable {
                        haptic()
                        onSelect(1)
                    }
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Related",
                    color = if (selectedTab == 1) accentText else QueueInactiveTabText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun QueueEqualizerBars(color: Color) {
    val isResumed = rememberIsResumed()
    val animate = isResumed && LocalLite.current.animBg && !LocalMotion.current.reduce
    val b1: Float
    val b2: Float
    val b3: Float
    if (animate) {
        val inf = rememberInfiniteTransition(label = "queueEq")
        b1 = inf.animateFloat(
            initialValue = 0.28f, targetValue = 0.95f,
            animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "b1"
        ).value
        b2 = inf.animateFloat(
            initialValue = 0.85f, targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "b2"
        ).value
        b3 = inf.animateFloat(
            initialValue = 0.40f, targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(380), RepeatMode.Reverse), label = "b3"
        ).value
    } else {
        b1 = 0.60f
        b2 = 0.90f
        b3 = 0.45f
    }
    Row(
        Modifier.height(22.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        listOf(b1, b2, b3).forEach { frac ->
            Box(
                Modifier
                    .width(4.dp)
                    .fillMaxHeight(frac)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color)
            )
        }
    }
}
