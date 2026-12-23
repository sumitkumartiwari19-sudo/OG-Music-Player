package com.skt.music.redesign

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/* ==================== PLAYLIST DETAIL PAGE ==================== */

private val PlaylistSortOptions = listOf(
    SortOption("custom", "Custom order", Icons.Rounded.DragIndicator),
    SortOption("title_asc", "Title A-Z", Icons.Rounded.SortByAlpha),
    SortOption("title_desc", "Title Z-A", Icons.Rounded.SortByAlpha),
    SortOption("artist_asc", "Artist A-Z", Icons.Rounded.Person),
    SortOption("recent_added", "Recently Added", Icons.Rounded.Schedule),
    SortOption("dur_desc", "Duration", Icons.Rounded.Timer)
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaylistDetailPage(
    playlist: PlaylistUi,
    songs: List<SongUi>,
    allSongs: List<SongUi>,
    current: SongUi?,
    store: SktSettingsStore,
    libraryActions: LibraryActions,
    onPlay: (List<SongUi>, Int) -> Unit,
    onShufflePlay: (List<SongUi>) -> Unit,
    onMenuForPlaylistSong: (SongUi, PlaylistUi) -> Unit,
    onBack: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = rememberHaptic()
    val listState = rememberLazyListState()

    val sortId by remember(store) { store.sortFlow("playlist", "custom") }
        .collectAsState(initial = "custom")
    var sortOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroH = 330.dp
    val topBarH = statusTop + 62.dp
    val collapseRangePx = with(density) { (heroH - topBarH).coerceAtLeast(1.dp).toPx() }
    val collapseFraction: () -> Float = {
        if (listState.firstVisibleItemIndex > 0) 1f
        else (listState.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
    }

    val viewSongs = remember(songs, sortId) {
        when (sortId) {
            "title_asc" -> songs.sortedBy { it.title.lowercase() }
            "title_desc" -> songs.sortedByDescending { it.title.lowercase() }
            "artist_asc" -> songs.sortedBy { it.artist.lowercase() }
            "recent_added" -> songs.reversed()
            "dur_desc" -> songs.sortedByDescending { it.durationMs }
            else -> songs
        }
    }

    // Local list for instant drag-reorder when in custom order
    var localOrder by remember { mutableStateOf(songs) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragDeltaY by remember { mutableFloatStateOf(0f) }
    var dragIdx by remember { mutableIntStateOf(-1) }
    var rowHeightPx by remember { mutableFloatStateOf(with(density) { 78.dp.toPx() }) }

    LaunchedEffect(songs, draggingId) {
        if (draggingId == null) localOrder = songs
    }

    val displayed = if (sortId == "custom") localOrder else viewSongs
    val totalMin = remember(songs) { (songs.sumOf { it.durationMs } / 60_000L).coerceAtLeast(0L) }
    val heroSubtitle = "Playlist • ${songs.size} ${if (songs.size == 1) "song" else "songs"} • $totalMin Mins"

    val listPadding = remember(bottomInset, extraBottomProvider) {
        DynamicBottomPaddingValues(baseBottom = bottomInset + 24.dp, extraBottomProvider = extraBottomProvider)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LazyColumn(
            state = listState,
            contentPadding = listPadding,
            modifier = Modifier.fillMaxSize()
        ) {
            // Full-bleed hero art (330 dp behind status bar)
            item(key = "pl_hero") {
                Box(Modifier.fillMaxWidth().height(heroH)) {
                    PlaylistArtTile(
                        playlist = playlist,
                        modifier = Modifier.fillMaxSize(),
                        shape = RectangleShape,
                        iconSize = 84.dp,
                        preferAnimated = true
                    )
                    // Bottom gradient to black from 40% to 100%
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Black.copy(alpha = 0.22f),
                                    0.40f to Color.Transparent,
                                    1.0f to Color.Black
                                )
                            )
                    )
                    Column(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 14.dp)
                            .graphicsLayer {
                                val c = collapseFraction()
                                alpha = (1f - c * 1.4f).coerceIn(0f, 1f)
                            }
                    ) {
                        Text(
                            text = playlist.name,
                            color = Color.White,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 40.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = heroSubtitle,
                            color = Color.White.copy(alpha = 0.60f),
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            item(key = "pl_action_row") {
                Spacer(Modifier.height(8.dp))
                ActionRow(
                    onPlay = { if (displayed.isNotEmpty()) onPlay(displayed, 0) },
                    onShuffle = { if (displayed.isNotEmpty()) onShufflePlay(displayed) },
                    onSort = { sortOpen = true },
                    onMore = { optionsOpen = true },
                    onInfo = { infoOpen = true }
                )
                Spacer(Modifier.height(10.dp))
            }

            if (displayed.isEmpty()) {
                item(key = "pl_detail_empty") {
                    LibraryEmptyState(
                        icon = Icons.Rounded.QueueMusic,
                        title = "This playlist is empty",
                        subtitle = "Tap + to add songs from your library"
                    )
                }
            } else {
                itemsIndexed(displayed, key = { _, s -> s.id }) { idx, song ->
                    val isDragged = sortId == "custom" && draggingId == song.id
                    val rowMod = if (isDragged) {
                        Modifier
                            .zIndex(5f)
                            .graphicsLayer {
                                translationY = dragDeltaY
                                scaleX = 1.02f
                                scaleY = 1.02f
                            }
                            .background(Color.White.copy(alpha = 0.12f))
                    } else {
                        Modifier.animateItem()
                    }

                    val indexDragMod = if (sortId == "custom") {
                        Modifier.pointerInput(song.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    haptic()
                                    draggingId = song.id
                                    dragDeltaY = 0f
                                    dragIdx = localOrder.indexOfFirst { it.id == song.id }
                                },
                                onDrag = { change, amount ->
                                    if (draggingId != song.id) return@detectDragGesturesAfterLongPress
                                    change.consume()
                                    dragDeltaY += amount.y
                                    val rh = rowHeightPx.coerceAtLeast(1f)
                                    val steps = (dragDeltaY / rh).toInt()
                                    if (steps != 0 && dragIdx >= 0) {
                                        val to = (dragIdx + steps).coerceIn(0, localOrder.lastIndex)
                                        if (to != dragIdx) {
                                            val mut = localOrder.toMutableList()
                                            val moved = mut.removeAt(dragIdx)
                                            mut.add(to, moved)
                                            localOrder = mut
                                            dragDeltaY -= (to - dragIdx) * rh
                                            dragIdx = to
                                            haptic()
                                        }
                                    }
                                },
                                onDragEnd = {
                                    val ids = localOrder.map { it.id }
                                    draggingId = null
                                    dragDeltaY = 0f
                                    dragIdx = -1
                                    libraryActions.reorderPlaylistSongs(playlist.id, ids)
                                },
                                onDragCancel = {
                                    draggingId = null
                                    dragDeltaY = 0f
                                    dragIdx = -1
                                    localOrder = songs
                                }
                            )
                        }
                    } else Modifier

                    SongRowLib(
                        song = song,
                        isCurrent = current?.id == song.id,
                        index = idx + 1,
                        showIndex = true,
                        showStar = true,
                        indexModifier = indexDragMod,
                        onClick = { onPlay(displayed, idx) },
                        onToggleFavorite = { libraryActions.toggleFavorite(song.id) },
                        onMore = { onMenuForPlaylistSong(song, playlist) },
                        modifier = rowMod.onSizeChanged { if (it.height > 0) rowHeightPx = it.height.toFloat() }
                    )
                }
            }
        }

        // Collapsing top bar with 45 dp art thumbnail + title + subtitle + "+" button
        LibraryTopBar(
            onBack = onBack,
            collapseFraction = collapseFraction,
            collapsedContent = {
                PlaylistArtTile(
                    playlist = playlist,
                    modifier = Modifier.size(45.dp),
                    shape = RoundedCornerShape(6.dp),
                    iconSize = 20.dp,
                    preferAnimated = false
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = playlist.name,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = heroSubtitle,
                        color = Color.White.copy(alpha = 0.60f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            onAdd = { pickerOpen = true },
            modifier = Modifier.align(Alignment.TopCenter)
        )

        SortSheet(
            visible = sortOpen,
            options = PlaylistSortOptions,
            selectedId = sortId,
            onSelect = { id -> scope.launch { store.setSort("playlist", id) } },
            onDismiss = { sortOpen = false },
            modifier = Modifier.zIndex(10f)
        )

        PlaylistOptionsSheet(
            visible = optionsOpen,
            playlist = playlist,
            libraryActions = libraryActions,
            onDismiss = { optionsOpen = false },
            onDeleted = {
                optionsOpen = false
                onBack()
            },
            modifier = Modifier.zIndex(12f)
        )

        if (infoOpen) {
            val createdStr = remember(playlist.createdAt) {
                if (playlist.createdAt > 0L) {
                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(playlist.createdAt))
                } else "Unknown"
            }
            AlertDialog(
                onDismissRequest = { infoOpen = false },
                containerColor = Color(0xFF1E1E1E),
                titleContentColor = Color.White,
                textContentColor = Color.White.copy(alpha = 0.78f),
                title = { Text(playlist.name, fontWeight = FontWeight.SemiBold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Songs: ${songs.size}")
                        Text("Total time: $totalMin min")
                        Text("Created: $createdStr")
                    }
                },
                confirmButton = {
                    TextButton(onClick = { infoOpen = false }) {
                        Text("Close", color = Color.White)
                    }
                }
            )
        }

        if (pickerOpen) {
            AddSongsPickerPage(
                allSongs = allSongs,
                existingIds = remember(songs) { songs.mapTo(HashSet()) { it.id } },
                onAdd = { pickedIds ->
                    libraryActions.addSongsToPlaylist(playlist.id, pickedIds)
                    pickerOpen = false
                },
                onClose = { pickerOpen = false },
                bottomInset = bottomInset,
                extraBottomProvider = extraBottomProvider,
                modifier = Modifier.zIndex(14f)
            )
        }
    }
}

@Composable
private fun AddSongsPickerPage(
    allSongs: List<SongUi>,
    existingIds: Set<Long>,
    onAdd: (List<Long>) -> Unit,
    onClose: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp },
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val filtered = remember(allSongs, query, existingIds) {
        val q = query.trim().lowercase()
        allSongs.filter { s ->
            s.id !in existingIds && (q.isEmpty() ||
                s.title.lowercase().contains(q) ||
                s.artist.lowercase().contains(q) ||
                s.album.lowercase().contains(q))
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(top = statusTop)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(62.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))
                    .bounceClick(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close", tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                "Add songs",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(if (selected.isNotEmpty()) LooperOrange else Color.White.copy(alpha = 0.12f))
                    .bounceClick(enabled = selected.isNotEmpty()) { onAdd(selected.toList()) }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (selected.isEmpty()) "Add" else "Add (${selected.size})",
                    color = if (selected.isNotEmpty()) Color(0xFF120C08) else Color.White.copy(alpha = 0.45f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Color.White.copy(alpha = 0.55f)) },
            placeholder = { Text("Search songs", color = Color.White.copy(alpha = 0.45f)) },
            shape = CircleShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedContainerColor = Color.White.copy(alpha = 0.08f),
                unfocusedContainerColor = Color.White.copy(alpha = 0.06f),
                focusedBorderColor = Color.White.copy(alpha = 0.25f),
                unfocusedBorderColor = Color.Transparent,
                cursorColor = LooperOrange
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )

        val pickerPadding = remember(bottomInset, extraBottomProvider) {
            DynamicBottomPaddingValues(baseBottom = bottomInset + 24.dp, extraBottomProvider = extraBottomProvider)
        }
        LazyColumn(
            contentPadding = pickerPadding,
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            if (filtered.isEmpty()) {
                item {
                    LibraryEmptyState(
                        icon = Icons.Rounded.MusicNote,
                        title = "No songs to add"
                    )
                }
            } else {
                itemsIndexed(filtered, key = { _, s -> s.id }) { _, song ->
                    val checked = song.id in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .bounceClick {
                                selected = if (checked) selected - song.id else selected + song.id
                            }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArtImage(
                            uri = song.artUri,
                            modifier = Modifier.size(50.dp),
                            shape = RoundedCornerShape(8.dp),
                            seed = "${song.id}_${song.title}"
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(song.title, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist, color = Color.White.copy(alpha = 0.60f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = LooperOrange,
                                uncheckedColor = Color.White.copy(alpha = 0.45f),
                                checkmarkColor = Color(0xFF120C08)
                            )
                        )
                    }
                }
            }
        }
    }
}

/* ==================== "..." PLAYLIST OPTIONS SHEET ==================== */

@Composable
fun PlaylistOptionsSheet(
    visible: Boolean,
    playlist: PlaylistUi?,
    libraryActions: LibraryActions,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit,
    modifier: Modifier = Modifier,
    existingPlaylists: List<PlaylistUi>? = null
) {
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dragY = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 80.dp.toPx() }
    val dismissVelPx = with(density) { 750.dp.toPx() }

    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }

    val staticCoverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val pl = playlist
        if (uri != null && pl != null) {
            libraryActions.setPlaylistCover(pl.id, uri.toString())
        }
    }

    val animCoverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val pl = playlist
        if (uri != null && pl != null) {
            libraryActions.setAnimatedCover(pl.id, uri.toString())
        }
    }

    LaunchedEffect(visible) { if (visible) dragY.snapTo(0f) }
    BackHandler(enabled = visible && !showRename && !showDelete, onBack = onDismiss)

    val fadeSpec = if (motion.reduce) snap<Float>() else tween(220, easing = EmphasizedDecelerate)
    val slideInSpec = if (motion.reduce) snap() else tween<IntOffset>(300, easing = EmphasizedDecelerate)
    val slideOutSpec = if (motion.reduce) snap() else tween<IntOffset>(240, easing = SktEaseInOut)

    AnimatedVisibility(
        visible = visible && playlist != null,
        enter = fadeIn(fadeSpec),
        exit = fadeOut(fadeSpec),
        modifier = modifier.fillMaxSize()
    ) {
        val pl = playlist ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.50f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .animateEnterExit(
                        enter = slideInVertically(slideInSpec) { it },
                        exit = slideOutVertically(slideOutSpec) { it }
                    )
                    .graphicsLayer { translationY = dragY.value.coerceAtLeast(0f) }
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(Color(0xFF1B1B1B))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .navigationBarsPadding()
                    .padding(bottom = 18.dp)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            val vt = VelocityTracker()
                            detectVerticalDragGestures(
                                onDragStart = { vt.resetTracking() },
                                onDragEnd = {
                                    val vy = vt.calculateVelocity().y
                                    if (dragY.value >= dismissThresholdPx || vy >= dismissVelPx) onDismiss()
                                    else scope.launch { dragY.animateTo(0f, if (motion.reduce) snap() else spring(0.8f, 420f)) }
                                },
                                onDragCancel = {
                                    scope.launch { dragY.animateTo(0f, if (motion.reduce) snap() else spring(0.8f, 420f)) }
                                }
                            ) { change, dy ->
                                change.consume()
                                vt.addPosition(change.uptimeMillis, change.position)
                                scope.launch { dragY.snapTo((dragY.value + dy).coerceAtLeast(0f)) }
                            }
                        }
                ) {
                    Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.25f)))
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlaylistArtTile(
                            playlist = pl,
                            modifier = Modifier.size(52.dp),
                            shape = RoundedCornerShape(10.dp),
                            iconSize = 24.dp,
                            preferAnimated = true
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                pl.name,
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${pl.songCount} ${if (pl.songCount == 1) "song" else "songs"}",
                                color = Color.White.copy(alpha = 0.60f),
                                fontSize = 15.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 3 equal action tiles
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PlaylistSheetTile(
                        icon = Icons.Rounded.Edit,
                        label = "Rename Playlist",
                        modifier = Modifier.weight(1f)
                    ) { showRename = true }
                    PlaylistSheetTile(
                        icon = Icons.Rounded.Image,
                        label = "Change Cover",
                        modifier = Modifier.weight(1f)
                    ) {
                        staticCoverPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                    PlaylistSheetTile(
                        icon = Icons.Rounded.Gif,
                        label = "Link animated cover",
                        modifier = Modifier.weight(1f)
                    ) {
                        animCoverPicker.launch(arrayOf("image/gif", "image/webp"))
                    }
                }

                Spacer(Modifier.height(12.dp))

                SheetRow(
                    icon = Icons.Rounded.PushPin,
                    text = if (pl.pinned) "Unpin from Library" else "Pin to Library",
                    onClick = {
                        libraryActions.pinPlaylist(pl.id, !pl.pinned)
                        onDismiss()
                    }
                )
                SheetRow(
                    icon = Icons.Rounded.DeleteOutline,
                    text = "Delete Playlist",
                    tint = Color(0xFFFF5A52),
                    onClick = { showDelete = true }
                )
            }
        }
    }

    if (showRename && playlist != null) {
        PlaylistNameDialog(
            title = "Rename playlist",
            initial = playlist.name,
            confirmLabel = "Save",
            existingNames = existingPlaylists?.let { list ->
                remember(list) { list.map { it.id to it.name } }
            },
            excludePlaylistId = playlist.id,
            currentName = playlist.name,
            onDismiss = { showRename = false },
            onConfirm = { newName ->
                showRename = false
                libraryActions.renamePlaylist(playlist.id, newName)
            }
        )
    }

    if (showDelete && playlist != null) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            containerColor = Color(0xFF1E1E1E),
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.78f),
            title = { Text("Delete playlist?", fontWeight = FontWeight.SemiBold) },
            text = { Text("Delete '${playlist.name}'? The songs stay in your library.") },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    libraryActions.deletePlaylist(playlist.id)
                    onDeleted()
                }) {
                    Text("Delete", color = Color(0xFFFF5A52), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) {
                    Text("Cancel", color = Color.White.copy(alpha = 0.65f))
                }
            }
        )
    }
}

@Composable
private fun PlaylistSheetTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .height(76.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .bounceClick(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            lineHeight = 13.sp,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/* ==================== CUSTOMIZE LIBRARY SHEET ==================== */

private data class PinRowItem(
    val key: String,
    val isFavorites: Boolean,
    val name: String,
    val playlist: PlaylistUi?,
    val pinned: Boolean,
    val order: Int
)

private fun buildPinRowItems(
    playlists: List<PlaylistUi>,
    favoritesPinned: Boolean,
    favoritesPinOrder: Int
): List<PinRowItem> {
    val all = ArrayList<PinRowItem>(playlists.size + 1)
    all.add(
        PinRowItem(
            key = "favorites",
            isFavorites = true,
            name = "Favorites",
            playlist = null,
            pinned = favoritesPinned,
            order = favoritesPinOrder
        )
    )
    playlists.forEach { pl ->
        all.add(
            PinRowItem(
                key = "pl_${pl.id}",
                isFavorites = false,
                name = pl.name,
                playlist = pl,
                pinned = pl.pinned,
                order = pl.pinOrder
            )
        )
    }
    val pinned = all.filter { it.pinned }.sortedWith(compareBy({ it.order }, { it.name.lowercase() }))
    val unpinned = all.filterNot { it.pinned }.sortedBy { it.name.lowercase() }
    return pinned + unpinned
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CustomizeLibrarySheet(
    visible: Boolean,
    playlists: List<PlaylistUi>,
    favoritesPinned: Boolean,
    favoritesPinOrder: Int,
    libraryActions: LibraryActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val dragY = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 80.dp.toPx() }
    val dismissVelPx = with(density) { 750.dp.toPx() }

    LaunchedEffect(visible) { if (visible) dragY.snapTo(0f) }
    BackHandler(enabled = visible, onBack = onDismiss)

    val serverItems = remember(playlists, favoritesPinned, favoritesPinOrder) {
        buildPinRowItems(playlists, favoritesPinned, favoritesPinOrder)
    }
    var localItems by remember { mutableStateOf(serverItems) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragDeltaY by remember { mutableFloatStateOf(0f) }
    var dragIdx by remember { mutableIntStateOf(-1) }
    var rowHeightPx by remember { mutableFloatStateOf(with(density) { 64.dp.toPx() }) }

    LaunchedEffect(serverItems, draggingKey) {
        if (draggingKey == null) localItems = serverItems
    }

    val fadeSpec = if (motion.reduce) snap<Float>() else tween(300, easing = EmphasizedDecelerate)
    val slideInSpec = if (motion.reduce) snap() else tween<IntOffset>(300, easing = EmphasizedDecelerate)
    val slideOutSpec = if (motion.reduce) snap() else tween<IntOffset>(260, easing = SktEaseInOut)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(fadeSpec),
        exit = fadeOut(fadeSpec),
        modifier = modifier.fillMaxSize()
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sheetH = maxHeight * 0.70f

            // Scrim
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(sheetH)
                    .animateEnterExit(
                        enter = slideInVertically(slideInSpec) { it },
                        exit = slideOutVertically(slideOutSpec) { it }
                    )
                    .graphicsLayer { translationY = dragY.value.coerceAtLeast(0f) }
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(Color(0xFF1C1C1C))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .navigationBarsPadding()
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            val vt = VelocityTracker()
                            detectVerticalDragGestures(
                                onDragStart = { vt.resetTracking() },
                                onDragEnd = {
                                    val vy = vt.calculateVelocity().y
                                    if (dragY.value >= dismissThresholdPx || vy >= dismissVelPx) onDismiss()
                                    else scope.launch { dragY.animateTo(0f, if (motion.reduce) snap() else spring(0.8f, 420f)) }
                                },
                                onDragCancel = {
                                    scope.launch { dragY.animateTo(0f, if (motion.reduce) snap() else spring(0.8f, 420f)) }
                                }
                            ) { change, dy ->
                                change.consume()
                                vt.addPosition(change.uptimeMillis, change.position)
                                scope.launch { dragY.snapTo((dragY.value + dy).coerceAtLeast(0f)) }
                            }
                        }
                        .padding(horizontal = 24.dp)
                ) {
                    Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.25f)))
                    }
                    Text(
                        "Customize Library",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Pin playlists or Favorites to the top of Library and drag them into order.",
                        color = Color.White.copy(alpha = 0.60f),
                        fontSize = 16.sp,
                        lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "PIN TO LIBRARY",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp
                    )
                    Spacer(Modifier.height(8.dp))
                }

                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    itemsIndexed(localItems, key = { _, it -> it.key }) { _, item ->
                        val isDragged = draggingKey == item.key
                        val rowMod = if (isDragged) {
                            Modifier
                                .zIndex(5f)
                                .graphicsLayer {
                                    translationY = dragDeltaY
                                    scaleX = 1.02f
                                    scaleY = 1.02f
                                }
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                        } else {
                            Modifier.animateItem()
                        }

                        val dragMod = if (item.pinned) {
                            Modifier.pointerInput(item.key) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptic()
                                        draggingKey = item.key
                                        dragDeltaY = 0f
                                        dragIdx = localItems.indexOfFirst { it.key == item.key }
                                    },
                                    onDrag = { change, amount ->
                                        if (draggingKey != item.key) return@detectDragGesturesAfterLongPress
                                        change.consume()
                                        val pinnedCount = localItems.count { it.pinned }
                                        if (pinnedCount <= 1) return@detectDragGesturesAfterLongPress
                                        dragDeltaY += amount.y
                                        val rh = rowHeightPx.coerceAtLeast(1f)
                                        val steps = (dragDeltaY / rh).toInt()
                                        if (steps != 0 && dragIdx >= 0) {
                                            val to = (dragIdx + steps).coerceIn(0, pinnedCount - 1)
                                            if (to != dragIdx) {
                                                val mut = localItems.toMutableList()
                                                val moved = mut.removeAt(dragIdx)
                                                mut.add(to, moved)
                                                localItems = mut
                                                dragDeltaY -= (to - dragIdx) * rh
                                                dragIdx = to
                                                haptic()
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        val orderedPins = localItems
                                            .filter { it.pinned }
                                            .map { PinOrderEntry(it.isFavorites, it.playlist?.id ?: -1L) }
                                        draggingKey = null
                                        dragDeltaY = 0f
                                        dragIdx = -1
                                        libraryActions.setPinOrder(orderedPins)
                                    },
                                    onDragCancel = {
                                        draggingKey = null
                                        dragDeltaY = 0f
                                        dragIdx = -1
                                        localItems = serverItems
                                    }
                                )
                            }
                        } else Modifier

                        CustomizePinRow(
                            item = item,
                            onToggle = {
                                if (item.isFavorites) {
                                    libraryActions.pinFavorites(!item.pinned)
                                } else if (item.playlist != null) {
                                    libraryActions.pinPlaylist(item.playlist.id, !item.pinned)
                                }
                            },
                            modifier = rowMod
                                .then(dragMod)
                                .onSizeChanged { if (it.height > 0) rowHeightPx = it.height.toFloat() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomizePinRow(
    item: PinRowItem,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    val pinScale = remember { Animatable(1f) }

    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .bounceClick {
                scope.launch {
                    if (!motion.reduce) {
                        pinScale.animateTo(1.22f, tween(90))
                        pinScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
                    }
                }
                onToggle()
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (item.isFavorites) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.Bookmark,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        } else if (item.playlist != null) {
            PlaylistArtTile(
                playlist = item.playlist,
                modifier = Modifier.size(44.dp),
                shape = RoundedCornerShape(8.dp),
                iconSize = 22.dp,
                preferAnimated = false
            )
        }
        Spacer(Modifier.width(14.dp))
        Text(
            text = item.name,
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = if (item.pinned) Icons.Rounded.PushPin else Icons.Rounded.PushPin,
            contentDescription = if (item.pinned) "Unpin" else "Pin",
            tint = if (item.pinned) Color.White else Color.White.copy(alpha = 0.35f),
            modifier = Modifier
                .size(26.dp)
                .graphicsLayer {
                    scaleX = pinScale.value
                    scaleY = pinScale.value
                    if (!item.pinned) rotationZ = 45f
                }
        )
    }
}
