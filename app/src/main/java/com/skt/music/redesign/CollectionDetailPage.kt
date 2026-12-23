package com.skt.music.redesign

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/* ==================== F. GENERIC COLLECTION DETAIL PAGE ==================== */

private val CollectionSortOptions = listOf(
    SortOption("default", "Default order", Icons.Rounded.QueueMusic),
    SortOption("title_asc", "Title A-Z", Icons.Rounded.SortByAlpha),
    SortOption("title_desc", "Title Z-A", Icons.Rounded.SortByAlpha),
    SortOption("artist_asc", "Artist A-Z", Icons.Rounded.Person),
    SortOption("album_asc", "Album A-Z", Icons.Rounded.Album),
    SortOption("recent_added", "Recently Added", Icons.Rounded.Schedule),
    SortOption("oldest_added", "Oldest Added", Icons.Rounded.History),
    SortOption("dur_desc", "Duration (Longest)", Icons.Rounded.Timer),
    SortOption("dur_asc", "Duration (Shortest)", Icons.Rounded.Timer)
)

@Composable
fun CollectionDetailPage(
    title: String,
    subtitle: String,
    artUri: String?,
    songs: List<SongUi>,
    current: SongUi?,
    isFolder: Boolean,
    isAlbum: Boolean,
    folderPath: String? = null,
    store: SktSettingsStore,
    onPlay: (List<SongUi>, Int) -> Unit,
    onShufflePlay: (List<SongUi>) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onMenu: (SongUi) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    val sortKey = if (isFolder) "folder_songs" else "collection"
    val sortId by remember(store, sortKey) { store.sortFlow(sortKey, "default") }
        .collectAsState(initial = "default")
    var sortOpen by remember { mutableStateOf(false) }

    val displayed = remember(songs, sortId, isAlbum) {
        when (sortId) {
            "title_asc" -> songs.sortedBy { it.title.lowercase() }
            "title_desc" -> songs.sortedByDescending { it.title.lowercase() }
            "artist_asc" -> songs.sortedWith(compareBy<SongUi> { it.artist.lowercase() }.thenBy { it.title.lowercase() })
            "album_asc" -> songs.sortedWith(compareBy<SongUi> { it.album.lowercase() }.thenBy { it.title.lowercase() })
            "recent_added" -> songs.sortedWith(compareByDescending<SongUi> { it.dateAdded }.thenBy { it.title.lowercase() })
            "oldest_added" -> songs.sortedWith(compareBy<SongUi> { it.dateAdded }.thenBy { it.title.lowercase() })
            "dur_desc" -> songs.sortedByDescending { it.durationMs }
            "dur_asc" -> songs.sortedBy { it.durationMs }
            else -> {
                if (isAlbum) {
                    songs.sortedWith(
                        compareBy<SongUi> { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE }
                            .thenBy { it.title.lowercase() }
                    )
                } else {
                    songs.sortedBy { it.title.lowercase() }
                }
            }
        }
    }

    val tint = rememberPageTint(remember(artUri) { listOf(artUri) })
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroH = 330.dp
    val topBarH = statusTop + 62.dp
    val collapseRangePx = with(density) {
        if (isFolder) 110.dp.toPx() else (heroH - topBarH).coerceAtLeast(1.dp).toPx()
    }
    val heroArtDecodePx = with(density) { 420.dp.roundToPx() }
    val miniArtDecodePx = with(density) { 48.dp.roundToPx() }

    val collapseFraction: () -> Float = {
        if (listState.firstVisibleItemIndex > 0) 1f
        else (listState.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
    }

    val listPadding = remember(bottomInset, extraBottomProvider) {
        DynamicBottomPaddingValues(baseBottom = bottomInset + 24.dp, extraBottomProvider = extraBottomProvider)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LazyColumn(
            state = listState,
            contentPadding = listPadding,
            modifier = Modifier.fillMaxSize()
        ) {
            if (isFolder) {
                item(key = "folder_header") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                top = statusTop + 66.dp,
                                start = 24.dp,
                                end = 24.dp,
                                bottom = 12.dp
                            )
                            .graphicsLayer {
                                val c = collapseFraction()
                                alpha = (1f - c * 1.4f).coerceIn(0f, 1f)
                            }
                    ) {
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 36.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!folderPath.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = folderPath,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else {
                item(key = "hero") {
                    Box(Modifier.fillMaxWidth().height(heroH)) {
                        ArtImage(
                            uri = artUri,
                            modifier = Modifier.fillMaxSize(),
                            shape = RectangleShape,
                            sizePx = heroArtDecodePx,
                            seed = title
                        )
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
                                text = title,
                                color = Color.White,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 40.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = subtitle,
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            item(key = "action_row") {
                Spacer(Modifier.height(8.dp))
                ActionRow(
                    onPlay = { if (displayed.isNotEmpty()) onPlay(displayed, 0) },
                    onShuffle = { if (displayed.isNotEmpty()) onShufflePlay(displayed) },
                    onSort = { sortOpen = true }
                )
                Spacer(Modifier.height(10.dp))
            }

            if (displayed.isEmpty()) {
                item(key = "empty") {
                    LibraryEmptyState(
                        icon = Icons.Rounded.MusicNote,
                        title = "No songs"
                    )
                }
            } else {
                itemsIndexed(displayed, key = { _, s -> s.id }) { idx, song ->
                    SongRowLib(
                        song = song,
                        isCurrent = song.id == current?.id,
                        index = idx + 1,
                        showIndex = true,
                        showStar = true,
                        onClick = { onPlay(displayed, idx) },
                        onToggleFavorite = { onToggleFavorite(song.id) },
                        onMore = { onMenu(song) },
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(250),
                            placementSpec = tween(250),
                            fadeOutSpec = tween(200)
                        )
                    )
                }
            }
        }

        LibraryTopBar(
            onBack = onBack,
            collapseFraction = collapseFraction,
            title = if (isFolder) title else null,
            collapsedContent = if (isFolder) null else {
                {
                    ArtImage(
                        uri = artUri,
                        modifier = Modifier.size(45.dp),
                        shape = RoundedCornerShape(6.dp),
                        sizePx = miniArtDecodePx,
                        seed = title
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitle,
                            color = Color.White.copy(alpha = 0.60f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            onSearch = onSearch,
            onProfile = onProfile,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        SortSheet(
            visible = sortOpen,
            options = CollectionSortOptions,
            selectedId = sortId,
            onSelect = { id -> scope.launch { store.setSort(sortKey, id) } },
            onDismiss = { sortOpen = false }
        )
    }
}
