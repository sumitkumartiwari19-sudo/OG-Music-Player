package com.skt.music.redesign

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.skt.music.data.repository.EnrichState
import com.skt.music.data.repository.ScanResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val SongsSortOptions = listOf(
    SortOption("date_added", "Date Added", Icons.Outlined.CalendarMonth),
    SortOption("title", "Title", Icons.Outlined.TextFields),
    SortOption("artist", "Artist", Icons.Outlined.Person),
    SortOption("album", "Album", Icons.Outlined.Album),
    SortOption("duration", "Duration", Icons.Outlined.Schedule),
    SortOption("year", "Year", Icons.Outlined.CalendarToday),
    SortOption("most_played", "Most Played", Icons.Outlined.TrendingUp),
    SortOption("recently_played", "Recently Played", Icons.Outlined.History),
    SortOption("most_fully_played", "Most Fully Played", Icons.Outlined.TaskAlt)
)

fun defaultSongsSortDirection(optionId: String): String = when (optionId) {
    "title", "artist", "album" -> "asc"
    else -> "desc"
}

@Composable
fun SongsSortSheet(
    visible: Boolean,
    selectedId: String,
    direction: String,
    onSelect: (String) -> Unit,
    onToggleDirection: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    SortSheet(
        visible = visible,
        options = SongsSortOptions,
        selectedId = selectedId,
        onSelect = onSelect,
        onDismiss = onDismiss,
        title = "Sort Order",
        directionLabel = if (direction == "asc") "Ascending" else "Descending",
        onToggleDirection = onToggleDirection,
        modifier = modifier
    )
}

private fun sortSongsList(
    songs: List<SongUi>,
    sortId: String,
    sortDir: String,
    playCounts: Map<Long, Int>,
    recentOrder: Map<Long, Int>,
    fullPlayCounts: Map<Long, Int>
): List<SongUi> {
    if (songs.isEmpty()) return songs
    val asc = sortDir == "asc"
    val comparator: Comparator<SongUi> = when (sortId) {
        "date_added" -> {
            val c = if (asc) compareBy<SongUi> { it.dateAdded } else compareByDescending<SongUi> { it.dateAdded }
            c.thenBy { it.title.lowercase() }
        }
        "title" -> {
            if (asc) compareBy<SongUi> { it.title.lowercase() } else compareByDescending<SongUi> { it.title.lowercase() }
        }
        "artist" -> {
            val c = if (asc) compareBy<SongUi> { it.artist.lowercase() } else compareByDescending<SongUi> { it.artist.lowercase() }
            c.thenBy { it.title.lowercase() }
        }
        "album" -> {
            val c = if (asc) compareBy<SongUi> { it.album.lowercase() } else compareByDescending<SongUi> { it.album.lowercase() }
            c.thenBy { it.title.lowercase() }
        }
        "duration" -> {
            val c = if (asc) compareBy<SongUi> { it.durationMs } else compareByDescending<SongUi> { it.durationMs }
            c.thenBy { it.title.lowercase() }
        }
        "year" -> {
            val c = if (asc) compareBy<SongUi> { it.year } else compareByDescending<SongUi> { it.year }
            c.thenBy { it.title.lowercase() }
        }
        "most_played" -> {
            val c = if (asc) compareBy<SongUi> { playCounts[it.id] ?: 0 } else compareByDescending<SongUi> { playCounts[it.id] ?: 0 }
            c.thenBy { it.title.lowercase() }
        }
        "recently_played" -> {
            Comparator { a, b ->
                val ra = recentOrder[a.id]
                val rb = recentOrder[b.id]
                when {
                    ra == null && rb == null -> a.title.lowercase().compareTo(b.title.lowercase())
                    ra == null -> 1
                    rb == null -> -1
                    else -> {
                        val cmp = if (asc) rb.compareTo(ra) else ra.compareTo(rb)
                        if (cmp != 0) cmp else a.title.lowercase().compareTo(b.title.lowercase())
                    }
                }
            }
        }
        "most_fully_played" -> {
            Comparator { a, b ->
                val fa = fullPlayCounts[a.id] ?: 0
                val fb = fullPlayCounts[b.id] ?: 0
                when {
                    fa <= 0 && fb <= 0 -> a.title.lowercase().compareTo(b.title.lowercase())
                    fa <= 0 -> 1
                    fb <= 0 -> -1
                    else -> {
                        val cmp = if (asc) fa.compareTo(fb) else fb.compareTo(fa)
                        if (cmp != 0) cmp else a.title.lowercase().compareTo(b.title.lowercase())
                    }
                }
            }
        }
        else -> compareByDescending<SongUi> { it.dateAdded }.thenBy { it.title.lowercase() }
    }
    return songs.sortedWith(comparator)
}

enum class EmptyLibraryMode {
    PERMISSION_DENIED,
    SCANNING,
    EMPTY_FINISHED
}

fun resolveEmptyLibraryMode(
    storagePermissionGranted: Boolean,
    isScanning: Boolean,
    hasCompletedScan: Boolean
): EmptyLibraryMode = when {
    !storagePermissionGranted -> EmptyLibraryMode.PERMISSION_DENIED
    isScanning || !hasCompletedScan -> EmptyLibraryMode.SCANNING
    else -> EmptyLibraryMode.EMPTY_FINISHED
}

fun shouldShowEmptyLibraryState(
    songsLoaded: Boolean,
    isEmpty: Boolean,
    storagePermissionGranted: Boolean,
    isScanning: Boolean,
    hasCompletedScan: Boolean,
    isEnriching: Boolean
): Boolean {
    if (!isEmpty) return false
    if (!songsLoaded) return false
    if (!storagePermissionGranted) return true
    if (isScanning || !hasCompletedScan) return true
    return !isEnriching
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongsScreen(
    songs: List<SongUi>,
    current: SongUi?,
    onPlay: (List<SongUi>, Int) -> Unit,
    onMenu: (SongUi) -> Unit,
    topInset: Dp,
    modifier: Modifier = Modifier,
    store: SktSettingsStore? = null,
    playCounts: Map<Long, Int> = emptyMap(),
    fullPlayCounts: Map<Long, Int> = emptyMap(),
    recent: List<SongUi> = emptyList(),
    onSearch: () -> Unit = {},
    onProfile: () -> Unit = {},
    onRescan: () -> Unit = {},
    onPullRefresh: ((onDone: (ScanResult) -> Unit) -> Unit)? = null,
    onOpenSort: (() -> Unit)? = null,
    songsLoaded: Boolean = true,
    isScanning: Boolean = false,
    hasCompletedScan: Boolean = true,
    storagePermissionGranted: Boolean = true,
    enrichProgress: EnrichState? = null,
    onRequestPermission: () -> Unit = {},
    extraBottomProvider: () -> Dp = { 80.dp }
) {
    val pal = LocalPalette.current
    val motion = LocalMotion.current
    val haptic = rememberHaptic()
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val hapticLevel = LocalSettings.current.haptics

    val initialSort = remember(store) {
        store?.getSongsSortInitialSync() ?: ("date_added" to "desc")
    }
    val sortId by remember(store) {
        store?.sortFlow("songs", "date_added") ?: flowOf("date_added")
    }.collectAsState(initial = initialSort.first)
    val sortDir by remember(store) {
        store?.sortFlow("songs_dir", "desc") ?: flowOf("desc")
    }.collectAsState(initial = initialSort.second)
    var localFilterOpen by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    val recentOrder = remember(recent) {
        if (recent.isEmpty()) emptyMap()
        else HashMap<Long, Int>(recent.size).apply {
            recent.forEachIndexed { idx, s -> putIfAbsent(s.id, idx) }
        }
    }

    var shown by remember {
        mutableStateOf(
            if (songs.size <= 500) sortSongsList(songs, sortId, sortDir, playCounts, recentOrder, fullPlayCounts)
            else emptyList()
        )
    }
    LaunchedEffect(songs, sortId, sortDir, playCounts, recentOrder, fullPlayCounts) {
        val sorted = withContext(Dispatchers.Default) {
            sortSongsList(songs, sortId, sortDir, playCounts, recentOrder, fullPlayCounts)
        }
        shown = sorted
    }

    val listState = rememberLazyListState()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listPadding = remember(topInset, navBottom, extraBottomProvider) {
        DynamicBottomPaddingValues(
            top = topInset,
            baseBottom = navBottom + 72.dp,
            extraBottomProvider = extraBottomProvider
        )
    }

    LooperPullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            if (!refreshing) {
                refreshing = true
                val startedAt = SystemClock.elapsedRealtime()
                val doneOnce = java.util.concurrent.atomic.AtomicBoolean(false)
                var timeoutJob: kotlinx.coroutines.Job? = null
                val finish: (ScanResult) -> Unit = { res ->
                    if (doneOnce.compareAndSet(false, true)) {
                        timeoutJob?.cancel()
                        scope.launch {
                            val elapsed = SystemClock.elapsedRealtime() - startedAt
                            if (elapsed < 600L) delay(600L - elapsed)
                            refreshing = false
                            if (res.added > 0) {
                                Toast.makeText(
                                    ctx,
                                    "${res.added} new ${if (res.added == 1) "song" else "songs"}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (res.hasChanges) {
                                Toast.makeText(ctx, "Library updated", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                timeoutJob = scope.launch {
                    delay(10_000L)
                    if (doneOnce.compareAndSet(false, true)) {
                        refreshing = false
                    }
                }
                if (onPullRefresh != null) {
                    onPullRefresh(finish)
                } else {
                    onRescan()
                    finish(ScanResult())
                }
            }
        },
        topOffset = topInset,
        modifier = modifier.fillMaxSize()
    ) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = listState, contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
                item(key = "songs_header") {
                    Row(Modifier.fillMaxWidth().padding(start = 26.dp, end = 18.dp, top = 8.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text("All", color = Color.White.copy(alpha = 0.7f), fontSize = 20.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp)
                            Text("Songs", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
                        }
                        CircleIconButton(onSearch, size = 48.dp, bg = Color.White.copy(alpha = 0.16f)) {
                            Icon(Icons.Rounded.Search, "Search", tint = Color.White)
                        }
                        Spacer(Modifier.width(8.dp))
                        CircleIconButton(onProfile, size = 48.dp, bg = Color.White.copy(alpha = 0.16f)) {
                            Icon(Icons.Rounded.Person, "Settings", tint = Color.White)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(start = 26.dp, end = 18.dp, top = 14.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val countDisplay = if (songs.isNotEmpty() && shown.isEmpty()) songs.size else shown.size
                        val animatedCount by animateIntAsState(
                            targetValue = countDisplay,
                            animationSpec = if (motion.reduce) snap() else tween(220),
                            label = "songsCount"
                        )
                        Text(
                            text = if (!songsLoaded && songs.isEmpty()) "" else "$animatedCount Songs",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 19.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("songs_count_label")
                        )
                        Spacer(Modifier.width(10.dp))
                        Spacer(Modifier.weight(1f))
                        AnimatedVisibility(
                            visible = enrichProgress != null && enrichProgress.total > 0,
                            enter = fadeIn(if (motion.reduce) snap() else tween(220)),
                            exit = fadeOut(if (motion.reduce) snap() else tween(280)),
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            val state = enrichProgress ?: EnrichState(0, 1)
                            val remaining = (state.total - state.done).coerceAtLeast(1)
                            val targetFraction = (state.done.toFloat() / state.total.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val fraction by animateFloatAsState(
                                targetValue = targetFraction,
                                animationSpec = if (motion.reduce) snap() else tween(220),
                                label = "enrichProgressFraction"
                            )
                            val pillShape = RoundedCornerShape(20.dp)
                            Box(
                                Modifier
                                    .widthIn(max = 220.dp)
                                    .height(40.dp)
                                    .clip(pillShape)
                                    .background(Color.Black.copy(alpha = 0.40f))
                                    .border(1.dp, Color.White.copy(alpha = 0.35f), pillShape)
                                    .testTag("enrich_progress_pill")
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxHeight()
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GraphicEq,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Enriching $remaining ${if (remaining == 1) "song" else "songs"}...",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Box(
                                    Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .height(2.dp)
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(fraction)
                                            .background(Color.White)
                                    )
                                }
                            }
                        }
                        CircleIconButton(
                            onClick = {
                                if (onOpenSort != null) onOpenSort() else localFilterOpen = true
                            },
                            size = 48.dp,
                            bg = Color.White.copy(alpha = 0.16f)
                        ) {
                            Icon(Icons.Rounded.FilterList, "Sort Order", tint = Color.White)
                        }
                    }
                }
                if (shouldShowEmptyLibraryState(
                        songsLoaded = songsLoaded,
                        isEmpty = songs.isEmpty(),
                        storagePermissionGranted = storagePermissionGranted,
                        isScanning = isScanning,
                        hasCompletedScan = hasCompletedScan,
                        isEnriching = enrichProgress != null
                    )
                ) {
                    item(key = "empty_songs_state") {
                        LibraryEmptyStateCard(
                            storagePermissionGranted = storagePermissionGranted,
                            isScanning = isScanning,
                            hasCompletedScan = hasCompletedScan,
                            onRescan = onRescan,
                            onRequestPermission = onRequestPermission,
                            modifier = Modifier.padding(horizontal = 32.dp, vertical = 72.dp)
                        )
                    }
                }
                itemsIndexed(shown, key = { _, song -> song.id }) { idx, song ->
                    val isCur = current?.id == song.id
                    Row(
                        Modifier.fillMaxWidth().height(78.dp)
                            .combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { haptic(); onPlay(shown, idx) },
                                onLongClick = {
                                    if (hapticLevel >= 0) SktHaptics.perform(ctx, view, 2)
                                    onMenu(song)
                                }
                            )
                            .padding(start = 26.dp, end = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArtImage(
                            uri = song.artUri,
                            modifier = Modifier.size(56.dp),
                            shape = RoundedCornerShape(10.dp),
                            seed = "${song.id}_${song.title}"
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 15.dp)) {
                            TitleText(song.title, 19.sp, color = if (isCur) pal.accent else Color.White, weight = FontWeight.Medium)
                            SubText(listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" • "), 16.sp)
                        }
                        Box(
                            Modifier.minimumInteractiveComponentSize().size(36.dp).bounceClick { onMenu(song) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.MoreVert, "Song options", tint = TextSecondary)
                        }
                    }
                }
            }
            FastScroller(listState, shown, Modifier.align(Alignment.CenterEnd).padding(top = topInset, bottom = navBottom + 72.dp))

            if (onOpenSort == null) {
                SongsSortSheet(
                    visible = localFilterOpen,
                    selectedId = sortId,
                    direction = sortDir,
                    onSelect = { newId ->
                        scope.launch {
                            store?.setSort("songs", newId)
                            if (newId != sortId) {
                                store?.setSort("songs_dir", defaultSongsSortDirection(newId))
                            }
                        }
                    },
                    onToggleDirection = {
                        val nextDir = if (sortDir == "asc") "desc" else "asc"
                        scope.launch { store?.setSort("songs_dir", nextDir) }
                    },
                    onDismiss = { localFilterOpen = false },
                    modifier = Modifier.zIndex(20f)
                )
            }
        }
    }
}

/** Right-edge fast scroll: thumb appears while scrolling, drag it to jump; shows the first letter. */
@Composable
private fun FastScroller(state: LazyListState, songs: List<SongUi>, modifier: Modifier) {
    if (songs.size < 25) return
    val pal = LocalPalette.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var trackH by remember { mutableIntStateOf(1) }
    val total = songs.size
    val idx by remember(total) { derivedStateOf { (state.firstVisibleItemIndex - 1).coerceIn(0, total - 1) } }
    val frac = idx.toFloat() / (total - 1)
    val thumbPx = with(density) { 48.dp.toPx() }
    val visible = dragging || state.isScrollInProgress

    Box(
        modifier.fillMaxHeight().width(36.dp)
            .onSizeChanged { trackH = it.height }
            .pointerInput(total) {
                detectVerticalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false }
                ) { change, _ ->
                    val f = (change.position.y / trackH).coerceIn(0f, 1f)
                    scope.launch { state.scrollToItem((f * (total - 1)).toInt() + 1) }
                }
            }
    ) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd)) {
            Row(
                Modifier.offset { IntOffset(0, ((trackH - thumbPx) * frac).toInt()) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (dragging) {
                    Box(
                        Modifier.padding(end = 8.dp).size(44.dp).clip(CircleShape).background(pal.accent),
                        contentAlignment = Alignment.Center
                    ) { Text(songs[idx].title.firstOrNull()?.uppercase() ?: "#", color = pal.onAccent, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
                }
                Box(Modifier.padding(end = 4.dp).width(6.dp).height(48.dp).clip(CircleShape).background(pal.light.copy(alpha = 0.9f)))
            }
        }
    }
}

@Composable
fun LibraryEmptyStateCard(
    storagePermissionGranted: Boolean,
    isScanning: Boolean,
    hasCompletedScan: Boolean,
    onRescan: () -> Unit,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalPalette.current
    val motion = LocalMotion.current
    val haptic = rememberHaptic()
    val mode = resolveEmptyLibraryMode(storagePermissionGranted, isScanning, hasCompletedScan)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(
                when (mode) {
                    EmptyLibraryMode.PERMISSION_DENIED -> "permission_empty_state"
                    EmptyLibraryMode.SCANNING -> "scanning_empty_state"
                    EmptyLibraryMode.EMPTY_FINISHED -> "empty_library_state"
                }
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center
        ) {
            when (mode) {
                EmptyLibraryMode.SCANNING -> {
                    val isResumed = rememberIsResumed()
                    val sweepStart = if (motion.reduce || !isResumed) {
                        -90f
                    } else {
                        val transition = rememberInfiniteTransition(label = "scanSpinner")
                        transition.animateFloat(
                            initialValue = 0f,
                            targetValue = 360f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(durationMillis = 900, easing = LinearEasing),
                                repeatMode = RepeatMode.Restart
                            ),
                            label = "scanSpinnerAngle"
                        ).value
                    }
                    Canvas(Modifier.size(34.dp)) {
                        val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(
                            color = Color.White.copy(alpha = 0.18f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = stroke
                        )
                        drawArc(
                            color = Color.White,
                            startAngle = sweepStart,
                            sweepAngle = 105f,
                            useCenter = false,
                            style = stroke
                        )
                    }
                }
                EmptyLibraryMode.PERMISSION_DENIED,
                EmptyLibraryMode.EMPTY_FINISHED -> {
                    Icon(
                        Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = when (mode) {
                EmptyLibraryMode.PERMISSION_DENIED -> "Allow music access"
                EmptyLibraryMode.SCANNING -> "Scanning your music..."
                EmptyLibraryMode.EMPTY_FINISHED -> "No songs found"
            },
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when (mode) {
                EmptyLibraryMode.PERMISSION_DENIED -> "Grant audio access to find and play music on your device."
                EmptyLibraryMode.SCANNING -> "Songs will appear here as they are found"
                EmptyLibraryMode.EMPTY_FINISHED -> "Add music files to your device and rescan your library."
            },
            color = Color.White.copy(alpha = 0.58f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        when (mode) {
            EmptyLibraryMode.PERMISSION_DENIED -> {
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(999.dp))
                        .background(pal.accent)
                        .bounceClick { haptic(); onRequestPermission() }
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                        .testTag("allow_music_access_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Allow access",
                        color = pal.onAccent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            EmptyLibraryMode.EMPTY_FINISHED -> {
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(999.dp))
                        .background(pal.accent)
                        .bounceClick { haptic(); onRescan() }
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                        .testTag("rescan_empty_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = pal.onAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Rescan",
                        color = pal.onAccent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            EmptyLibraryMode.SCANNING -> Unit
        }
    }
}

