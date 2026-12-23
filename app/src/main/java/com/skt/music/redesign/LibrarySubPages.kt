package com.skt.music.redesign

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.skt.music.data.repository.MusicRepository
import com.skt.music.di.ServiceLocator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/* ==================== D. RECENTLY PLAYED PAGE ==================== */

@Composable
fun RecentlyPlayedPage(
    recent: List<SongUi>,
    current: SongUi?,
    onPlay: (List<SongUi>, Int) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onMenu: (SongUi) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val tint = rememberPageTint(remember(recent) { recent.map { it.artUri } })
    CollapsingPage(
        tint = tint,
        bigIcon = Icons.Rounded.History,
        eyebrow = "Your",
        title = "Recently Played",
        subtitle = "${recent.size} ${if (recent.size == 1) "Song" else "Songs"}",
        onBack = onBack,
        bottomInset = bottomInset,
        onSort = null,
        onSearch = onSearch,
        onProfile = onProfile,
        extraBottomProvider = extraBottomProvider
    ) {
        if (recent.isEmpty()) {
            item(key = "recent_empty") {
                LibraryEmptyState(
                    icon = Icons.Rounded.History,
                    title = "Nothing played yet"
                )
            }
        } else {
            itemsIndexed(recent, key = { _, s -> s.id }) { idx, song ->
                SongRowLib(
                    song = song,
                    isCurrent = current?.id == song.id,
                    onClick = { onPlay(recent, idx) },
                    onToggleFavorite = { onToggleFavorite(song.id) },
                    onMore = { onMenu(song) },
                    showIndex = false,
                    showStar = true
                )
            }
        }
    }
}

/* ==================== E. FAVORITES PAGE ==================== */

private val FavoritesSortOptions = listOf(
    SortOption("recent_added", "Recently Added", Icons.Rounded.Schedule),
    SortOption("oldest_added", "Oldest Added", Icons.Rounded.HistoryToggleOff),
    SortOption("title_asc", "Title A-Z", Icons.Rounded.SortByAlpha),
    SortOption("title_desc", "Title Z-A", Icons.Rounded.SortByAlpha),
    SortOption("artist_asc", "Artist A-Z", Icons.Rounded.Person),
    SortOption("album_asc", "Album A-Z", Icons.Rounded.Album),
    SortOption("dur_desc", "Duration (Longest)", Icons.Rounded.Timer),
    SortOption("dur_asc", "Duration (Shortest)", Icons.Rounded.Timer),
    SortOption("most_played", "Most Played", Icons.Rounded.TrendingUp),
    SortOption("recently_played", "Recently Played", Icons.Rounded.History)
)

@Composable
fun FavoritesPage(
    favorites: List<SongUi>,
    recent: List<SongUi>,
    playCounts: Map<Long, Int>,
    current: SongUi?,
    store: SktSettingsStore,
    onPlay: (List<SongUi>, Int) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onMenu: (SongUi) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    val sortId by remember(store) { store.sortFlow("favorites", "recent_added") }
        .collectAsState(initial = "recent_added")
    var sortOpen by remember { mutableStateOf(false) }
    var removingIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    val sorted = remember(favorites, sortId, recent, playCounts) {
        when (sortId) {
            "oldest_added" -> favorites.reversed()
            "title_asc" -> favorites.sortedBy { it.title.lowercase() }
            "title_desc" -> favorites.sortedByDescending { it.title.lowercase() }
            "artist_asc" -> favorites.sortedBy { it.artist.lowercase() }
            "album_asc" -> favorites.sortedBy { it.album.lowercase() }
            "dur_desc" -> favorites.sortedByDescending { it.durationMs }
            "dur_asc" -> favorites.sortedBy { it.durationMs }
            "most_played" -> favorites.sortedByDescending { playCounts[it.id] ?: 0 }
            "recently_played" -> {
                val order = recent.withIndex().associate { it.value.id to it.index }
                favorites.sortedBy { order[it.id] ?: Int.MAX_VALUE }
            }
            else -> favorites
        }
    }

    val totalMin = remember(favorites) { (favorites.sumOf { it.durationMs } / 60_000L).coerceAtLeast(0L) }
    val tint = rememberPageTint(remember(favorites) { favorites.map { it.artUri } })

    Box(Modifier.fillMaxSize()) {
        CollapsingPage(
            tint = tint,
            bigIcon = Icons.Rounded.Star,
            eyebrow = "Your",
            title = "Favorites",
            subtitle = "${favorites.size} ${if (favorites.size == 1) "Song" else "Songs"} · $totalMin Min",
            onBack = onBack,
            bottomInset = bottomInset,
            onSort = { sortOpen = true },
            onSearch = onSearch,
            onProfile = onProfile,
            extraBottomProvider = extraBottomProvider
        ) {
            if (sorted.isEmpty()) {
                item(key = "fav_empty") {
                    LibraryEmptyState(
                        icon = Icons.Rounded.StarBorder,
                        title = "No favorites yet",
                        subtitle = "Tap the star on any song"
                    )
                }
            } else {
                itemsIndexed(sorted, key = { _, s -> s.id }) { idx, song ->
                    val isRemoving = song.id in removingIds
                    val fade = remember(song.id) { Animatable(1f) }
                    LaunchedEffect(isRemoving) {
                        if (isRemoving) {
                            fade.animateTo(0f, if (motion.reduce) snap() else tween(200))
                        }
                    }
                    SongRowLib(
                        song = song,
                        isCurrent = current?.id == song.id,
                        onClick = { onPlay(sorted, idx) },
                        onToggleFavorite = {
                            if (song.id !in removingIds) {
                                removingIds = removingIds + song.id
                                scope.launch {
                                    delay(if (motion.reduce) 0L else 200L)
                                    onToggleFavorite(song.id)
                                    removingIds = removingIds - song.id
                                }
                            }
                        },
                        onMore = { onMenu(song) },
                        showIndex = false,
                        showStar = true,
                        modifier = Modifier.graphicsLayer { alpha = fade.value }
                    )
                }
            }
        }

        SortSheet(
            visible = sortOpen,
            options = FavoritesSortOptions,
            selectedId = sortId,
            onSelect = { id -> scope.launch { store.setSort("favorites", id) } },
            onDismiss = { sortOpen = false },
            modifier = Modifier.zIndex(10f)
        )
    }
}

/* ==================== PLAYLISTS PAGE ==================== */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaylistsPage(
    playlists: List<PlaylistUi>,
    libraryActions: LibraryActions,
    onOpenPlaylist: (Long) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val motion = LocalMotion.current
    val haptic = rememberHaptic()
    val tint = rememberPageTint(remember(playlists) {
        playlists.flatMap { listOf(it.coverUri) + it.arts }
    })

    var showNewDialog by remember { mutableStateOf(false) }
    var optionsPlaylist by remember { mutableStateOf<PlaylistUi?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            libraryActions.importPlaylist(uri) { newId ->
                if (newId != null) onOpenPlaylist(newId)
            }
        }
    }

    val rows = remember(playlists) { playlists.chunked(2) }

    Box(Modifier.fillMaxSize()) {
        CollapsingPage(
            tint = tint,
            bigIcon = Icons.Rounded.QueueMusic,
            eyebrow = "Your",
            title = "Playlists",
            subtitle = "${playlists.size} ${if (playlists.size == 1) "Playlist" else "Playlists"}",
            onBack = onBack,
            bottomInset = bottomInset,
            onSort = null,
            onSearch = onSearch,
            onProfile = onProfile,
            extraBottomProvider = extraBottomProvider
        ) {
            item(key = "pl_actions") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // + New Playlist filled orange button
                    Row(
                        Modifier
                            .weight(1f)
                            .height(50.dp)
                            .clip(CircleShape)
                            .background(LooperOrange)
                            .bounceClick { showNewDialog = true },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.Add, null, tint = Color(0xFF120C08), modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "New Playlist",
                            color = Color(0xFF120C08),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    // Import button
                    Row(
                        Modifier
                            .weight(1f)
                            .height(50.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .bounceClick {
                                importLauncher.launch(
                                    arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl", "*/*")
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.FileDownload, null, tint = Color.White, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Import",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }

            if (playlists.isEmpty()) {
                item(key = "pl_empty") {
                    LibraryEmptyState(
                        icon = Icons.Rounded.QueueMusic,
                        title = "No playlists yet",
                        subtitle = "Tap New Playlist or Import an .m3u file"
                    )
                }
            } else {
                itemsIndexed(rows, key = { _, pair -> pair.joinToString("-") { it.id.toString() } }) { rowIdx, pair ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        pair.forEachIndexed { colIdx, pl ->
                            val cardIndex = rowIdx * 2 + colIdx
                            PlaylistGridCard(
                                playlist = pl,
                                staggerIndex = cardIndex,
                                reduceMotion = motion.reduce,
                                onClick = {
                                    haptic()
                                    onOpenPlaylist(pl.id)
                                },
                                onLongClick = {
                                    haptic()
                                    optionsPlaylist = pl
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (showNewDialog) {
            PlaylistNameDialog(
                title = "New playlist",
                initial = "",
                confirmLabel = "Create",
                existingNames = remember(playlists) { playlists.map { it.id to it.name } },
                onDismiss = { showNewDialog = false },
                onConfirm = { name ->
                    showNewDialog = false
                    libraryActions.createPlaylist(name)
                }
            )
        }

        val liveOptionsPlaylist = optionsPlaylist?.let { old -> playlists.firstOrNull { it.id == old.id } ?: old }
        PlaylistOptionsSheet(
            visible = optionsPlaylist != null,
            playlist = liveOptionsPlaylist,
            libraryActions = libraryActions,
            existingPlaylists = playlists,
            onDismiss = { optionsPlaylist = null },
            onDeleted = { optionsPlaylist = null },
            modifier = Modifier.zIndex(12f)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistGridCard(
    playlist: PlaylistUi,
    staggerIndex: Int,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val slidePx = with(density) { 18.dp.toPx() }
    val enter = remember { Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(playlist.id) {
        if (!reduceMotion && enter.value < 1f) {
            delay((staggerIndex.coerceAtMost(10) * 40L))
            enter.animateTo(1f, tween(280, easing = EmphasizedDecelerate))
        }
    }

    Column(
        modifier
            .graphicsLayer {
                val p = enter.value.coerceIn(0f, 1f)
                alpha = p
                translationY = (1f - p) * slidePx
            }
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        PlaylistArtTile(
            playlist = playlist,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            shape = RoundedCornerShape(16.dp),
            iconSize = 48.dp,
            preferAnimated = false
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = playlist.name,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${playlist.songCount} ${if (playlist.songCount == 1) "song" else "songs"}",
            color = Color.White.copy(alpha = 0.60f),
            fontSize = 14.sp,
            maxLines = 1
        )
    }
}

@Composable
fun PlaylistNameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    existingNames: List<Pair<Long, String>>? = null,
    excludePlaylistId: Long? = null,
    currentName: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val repo = remember(appCtx) { ServiceLocator.provideRepository(appCtx) }
    val livePlaylists by remember(existingNames, repo) {
        if (existingNames != null) flowOf(emptyList()) else repo.allPlaylists
    }.collectAsState(initial = emptyList())
    val candidateNames = existingNames ?: remember(livePlaylists) {
        livePlaylists.map { it.playlistId to it.playlistName }
    }

    var text by remember(initial) { mutableStateOf(initial) }
    val normInput = MusicRepository.normalizePlaylistName(text)
    val normCurrent = currentName?.let { MusicRepository.normalizePlaylistName(it) }
    val isDuplicate = normInput.isNotEmpty() &&
        normInput != normCurrent &&
        candidateNames.any { (id, plName) ->
            id != excludePlaylistId && MusicRepository.normalizePlaylistName(plName) == normInput
        }
    val canConfirm = text.isNotBlank() && !isDuplicate

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80L)
        try { focus.requestFocus() } catch (_: Exception) {}
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1E1E1E),
        titleContentColor = Color.White,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                isError = isDuplicate,
                placeholder = { Text("Playlist name", color = Color.White.copy(alpha = 0.40f)) },
                supportingText = if (isDuplicate) {
                    {
                        Text(
                            text = MusicRepository.DUPLICATE_PLAYLIST_ERROR,
                            color = Color(0xFFFF5A52),
                            fontSize = 12.sp
                        )
                    }
                } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (canConfirm) onConfirm(text.trim())
                }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = LooperOrange,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                    errorBorderColor = Color(0xFFFF5A52),
                    errorCursorColor = Color(0xFFFF5A52),
                    cursorColor = LooperOrange
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = { onConfirm(text.trim()) }
            ) {
                Text(confirmLabel, color = if (canConfirm) LooperOrange else Color.White.copy(alpha = 0.35f))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color.White.copy(alpha = 0.65f))
            }
        }
    )
}
