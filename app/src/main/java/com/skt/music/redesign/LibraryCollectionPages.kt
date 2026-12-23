package com.skt.music.redesign

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed as lazyListItemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ==================== SHARED HERO & STAGGER HELPERS ==================== */

@Composable
private fun StaggerBox(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val reduce = LocalMotion.current.reduce
    if (reduce || index >= 12) {
        Box(modifier) { content() }
    } else {
        val progress = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            delay(index * 24L)
            progress.animateTo(1f, tween(220, easing = EmphasizedDecelerate))
        }
        val offsetPx = with(LocalDensity.current) { 10.dp.toPx() }
        Box(
            modifier.graphicsLayer {
                alpha = progress.value
                translationY = (1f - progress.value) * offsetPx
            }
        ) {
            content()
        }
    }
}

@Composable
private fun CollectionHeroHeader(
    tint: Color,
    bigIcon: ImageVector,
    eyebrow: String,
    title: String,
    subtitle: String,
    heroHeightDp: Dp,
    statusTop: Dp,
    collapseRangePx: Float,
    scrollOffsetProvider: () -> Float,
    collapseFraction: () -> Float,
    onSort: (() -> Unit)?
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(heroHeightDp)
            .background(
                Brush.verticalGradient(
                    0f to tint.copy(alpha = 0.55f),
                    0.55f to tint.copy(alpha = 0.30f),
                    1f to Color.Black
                )
            )
    ) {
        Icon(
            imageVector = bigIcon,
            contentDescription = null,
            tint = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = statusTop + 56.dp)
                .size(154.dp)
                .graphicsLayer {
                    val off = scrollOffsetProvider()
                    val c = collapseFraction()
                    translationY = -off * 0.45f
                    alpha = (1f - c * 1.4f).coerceIn(0f, 1f)
                }
        )
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .graphicsLayer {
                    val off = scrollOffsetProvider()
                    val c = collapseFraction()
                    translationY = -off * 0.5f
                    alpha = (1f - c * 1.4f).coerceIn(0f, 1f)
                },
            verticalAlignment = Alignment.Bottom
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = eyebrow,
                    color = Color.White.copy(alpha = 0.60f),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 30.sp
                )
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
                    color = Color.White.copy(alpha = 0.60f),
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onSort != null) {
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier
                        .size(48.dp)
                        .bounceClick(onClick = onSort),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "Sort",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun songWord(count: Int, cap: Boolean = false): String =
    if (count == 1) (if (cap) "1 Song" else "1 song")
    else (if (cap) "$count Songs" else "$count songs")

private fun middleEllipsize(text: String, maxChars: Int = 36): String {
    if (text.length <= maxChars || maxChars < 10) return text
    val tailLen = (maxChars * 0.34f).toInt().coerceAtLeast(6)
    val headLen = (maxChars - tailLen - 3).coerceAtLeast(6)
    if (headLen + tailLen + 3 >= text.length) return text
    return text.take(headLen) + "..." + text.takeLast(tailLen)
}

/* ==================== B. ARTISTS PAGE ==================== */

private val ArtistSortOptions = listOf(
    SortOption("alpha_asc", "Alphabetical (A-Z)", Icons.Rounded.SortByAlpha),
    SortOption("alpha_desc", "Alphabetical (Z-A)", Icons.Rounded.SortByAlpha),
    SortOption("most_songs", "Most Songs", Icons.Rounded.LibraryMusic),
    SortOption("least_songs", "Least Songs", Icons.Rounded.MusicNote),
    SortOption("recent_added", "Recently Added", Icons.Rounded.Schedule),
    SortOption("oldest_added", "Oldest Added", Icons.Rounded.History),
    SortOption("most_played", "Most Played", Icons.Rounded.TrendingUp),
    SortOption("recently_played", "Recently Played", Icons.Rounded.PlayArrow)
)

@Composable
fun ArtistsPage(
    artists: List<ArtistUi>,
    store: SktSettingsStore,
    onOpenArtist: (String) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = LocalMotion.current
    val haptic = rememberHaptic()
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()

    val sortId by remember(store) { store.sortFlow("artists", "alpha_asc") }
        .collectAsState(initial = "alpha_asc")
    val viewMode by remember(store) { store.artistsViewFlow }
        .collectAsState(initial = "grid")
    var sortOpen by remember { mutableStateOf(false) }

    val sortedArtists = remember(artists, sortId) {
        when (sortId) {
            "alpha_desc" -> artists.sortedByDescending { it.name.lowercase() }
            "most_songs" -> artists.sortedWith(compareByDescending<ArtistUi> { it.songCount }.thenBy { it.name.lowercase() })
            "least_songs" -> artists.sortedWith(compareBy<ArtistUi> { it.songCount }.thenBy { it.name.lowercase() })
            "recent_added" -> artists.sortedWith(compareByDescending<ArtistUi> { it.lastAddedAt }.thenBy { it.name.lowercase() })
            "oldest_added" -> artists.sortedWith(compareBy<ArtistUi> { it.firstAddedAt }.thenBy { it.name.lowercase() })
            "most_played" -> artists.sortedWith(compareByDescending<ArtistUi> { it.playCount }.thenBy { it.name.lowercase() })
            "recently_played" -> artists.sortedWith(compareBy<ArtistUi> { it.lastPlayedRank }.thenBy { it.name.lowercase() })
            else -> artists.sortedBy { it.name.lowercase() }
        }
    }

    val mostPlayed = remember(artists) {
        artists.filter { it.playCount > 0 }
            .sortedWith(compareByDescending<ArtistUi> { it.playCount }.thenBy { it.name.lowercase() })
            .take(10)
    }

    val tint = rememberPageTint(remember(artists) { artists.take(5).map { it.artUri } })
    val subtitle = "${artists.size} ${if (artists.size == 1) "Artist" else "Artists"}"
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroHeightDp = 300.dp + statusTop * 0.45f
    val topBarHeightDp = statusTop + 62.dp
    val collapseRangePx = with(density) { (heroHeightDp - topBarHeightDp).coerceAtLeast(1.dp).toPx() }
    val gridAvatarPx = with(density) { 105.dp.roundToPx() }
    val listAvatarPx = with(density) { 52.dp.roundToPx() }
    val chipAvatarPx = with(density) { 40.dp.roundToPx() }

    val isGrid = viewMode != "list"
    val collapseFraction: () -> Float = {
        if (isGrid) {
            if (gridState.firstVisibleItemIndex > 0) 1f
            else (gridState.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
        } else {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
        }
    }
    val scrollOffsetProvider: () -> Float = {
        if (isGrid) {
            if (gridState.firstVisibleItemIndex == 0) gridState.firstVisibleItemScrollOffset.toFloat() else collapseRangePx
        } else {
            if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else collapseRangePx
        }
    }

    val toggleView: () -> Unit = {
        haptic()
        val next = if (isGrid) "list" else "grid"
        scope.launch { store.setArtistsView(next) }
    }

    val listPadding = remember(bottomInset, extraBottomProvider) {
        DynamicBottomPaddingValues(baseBottom = bottomInset + 24.dp, extraBottomProvider = extraBottomProvider)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(
            targetState = isGrid,
            animationSpec = if (motion.reduce) snap() else tween(220, easing = EmphasizedDecelerate),
            label = "artistsViewToggle"
        ) { gridMode ->
            if (gridMode) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = gridState,
                    contentPadding = listPadding,
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                        CollectionHeroHeader(
                            tint = tint,
                            bigIcon = Icons.Rounded.Mic,
                            eyebrow = "Your",
                            title = "Artists",
                            subtitle = subtitle,
                            heroHeightDp = heroHeightDp,
                            statusTop = statusTop,
                            collapseRangePx = collapseRangePx,
                            scrollOffsetProvider = scrollOffsetProvider,
                            collapseFraction = collapseFraction,
                            onSort = { sortOpen = true }
                        )
                    }
                    item(key = "view_row", span = { GridItemSpan(maxLineSpan) }) {
                        ArtistsCountAndToggleRow(artists.size, isGrid = true, onToggle = toggleView)
                    }
                    if (mostPlayed.isNotEmpty()) {
                        item(key = "most_played", span = { GridItemSpan(maxLineSpan) }) {
                            MostPlayedArtistsSection(mostPlayed, chipAvatarPx, onOpenArtist)
                        }
                    }
                    item(key = "artists_label", span = { GridItemSpan(maxLineSpan) }) {
                        ArtistsSectionLabel(artists.size)
                    }
                    if (sortedArtists.isEmpty()) {
                        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                            LibraryEmptyState(Icons.Rounded.Mic, "No artists yet")
                        }
                    } else {
                        itemsIndexed(sortedArtists, key = { _, a -> a.name }) { idx, artist ->
                            val col = idx % 3
                            val startPad = when (col) {
                                0 -> 20.dp
                                1 -> 10.67.dp
                                else -> 1.33.dp
                            }
                            val endPad = when (col) {
                                0 -> 1.33.dp
                                1 -> 10.67.dp
                                else -> 20.dp
                            }
                            StaggerBox(
                                index = idx,
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = tween(250),
                                        placementSpec = tween(250),
                                        fadeOutSpec = tween(200)
                                    )
                                    .padding(start = startPad, end = endPad, bottom = 12.dp)
                            ) {
                                ArtistGridCell(artist, gridAvatarPx) { onOpenArtist(artist.name) }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = listPadding,
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(key = "hero") {
                        CollectionHeroHeader(
                            tint = tint,
                            bigIcon = Icons.Rounded.Mic,
                            eyebrow = "Your",
                            title = "Artists",
                            subtitle = subtitle,
                            heroHeightDp = heroHeightDp,
                            statusTop = statusTop,
                            collapseRangePx = collapseRangePx,
                            scrollOffsetProvider = scrollOffsetProvider,
                            collapseFraction = collapseFraction,
                            onSort = { sortOpen = true }
                        )
                    }
                    item(key = "view_row") {
                        ArtistsCountAndToggleRow(artists.size, isGrid = false, onToggle = toggleView)
                    }
                    if (mostPlayed.isNotEmpty()) {
                        item(key = "most_played") {
                            MostPlayedArtistsSection(mostPlayed, chipAvatarPx, onOpenArtist)
                        }
                    }
                    item(key = "artists_label") {
                        ArtistsSectionLabel(artists.size)
                    }
                    if (sortedArtists.isEmpty()) {
                        item(key = "empty") {
                            LibraryEmptyState(Icons.Rounded.Mic, "No artists yet")
                        }
                    } else {
                        lazyListItemsIndexed(sortedArtists, key = { _, a -> a.name }) { idx, artist ->
                            val isFirst = idx == 0
                            val isLast = idx == sortedArtists.lastIndex
                            val shape = when {
                                isFirst && isLast -> RoundedCornerShape(20.dp)
                                isFirst -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                                isLast -> RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
                                else -> RectangleShape
                            }
                            StaggerBox(
                                index = idx,
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = tween(250),
                                        placementSpec = tween(250),
                                        fadeOutSpec = tween(200)
                                    )
                                    .padding(horizontal = 18.dp)
                                    .clip(shape)
                                    .background(Color.White.copy(alpha = 0.06f))
                            ) {
                                Column {
                                    ArtistListRow(artist, listAvatarPx) { onOpenArtist(artist.name) }
                                    if (!isLast) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 80.dp, end = 16.dp),
                                            thickness = 0.5.dp,
                                            color = Color.White.copy(alpha = 0.07f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        LibraryTopBar(
            onBack = onBack,
            collapseFraction = collapseFraction,
            title = "Artists",
            onSort = { sortOpen = true },
            dimSortWhenCollapsed = true,
            onSearch = onSearch,
            onProfile = onProfile,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        SortSheet(
            visible = sortOpen,
            options = ArtistSortOptions,
            selectedId = sortId,
            onSelect = { id -> scope.launch { store.setSort("artists", id) } },
            onDismiss = { sortOpen = false }
        )
    }
}

@Composable
private fun ArtistsCountAndToggleRow(count: Int, isGrid: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 20.dp, top = 2.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$count ${if (count == 1) "artist" else "artists"}",
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 14.sp,
            modifier = Modifier.weight(1f)
        )
        Box(
            Modifier
                .size(48.dp)
                .bounceClick(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isGrid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                    contentDescription = if (isGrid) "Switch to list view" else "Switch to grid view",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun MostPlayedArtistsSection(
    artists: List<ArtistUi>,
    avatarPx: Int,
    onOpenArtist: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 22.dp)) {
        Text(
            text = "MOST PLAYED",
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.5.sp,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(artists, key = { it.name }) { artist ->
                Row(
                    Modifier
                        .width(170.dp)
                        .height(64.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .bounceClick { onOpenArtist(artist.name) }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ArtistAvatar(artist.artUri, 40.dp, avatarPx, iconSize = 20.dp, showRing = false, seed = "artist_${artist.name}")
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = artist.name,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = songWord(artist.songCount),
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistsSectionLabel(totalCount: Int) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "ARTISTS",
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.5.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = totalCount.toString(),
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 14.sp
        )
    }
}

@Composable
private fun ArtistAvatar(
    artUri: String?,
    size: Dp,
    sizePx: Int,
    iconSize: Dp,
    showRing: Boolean,
    seed: String = ""
) {
    val mod = if (showRing) {
        Modifier.size(size).clip(CircleShape).border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
    } else {
        Modifier.size(size).clip(CircleShape)
    }
    ArtImage(artUri, mod, CircleShape, sizePx = sizePx, seed = seed)
}

@Composable
private fun ArtistGridCell(artist: ArtistUi, avatarPx: Int, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 158.dp)
            .clip(RoundedCornerShape(16.dp))
            .bounceClick(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ArtistAvatar(artist.artUri, 105.dp, avatarPx, iconSize = 44.dp, showRing = true, seed = "artist_${artist.name}")
        Spacer(Modifier.height(8.dp))
        Text(
            text = artist.name,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
        Text(
            text = songWord(artist.songCount),
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 14.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun ArtistListRow(artist: ArtistUi, avatarPx: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(70.dp)
            .bounceClick(onClick = onClick)
            .padding(start = 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtistAvatar(artist.artUri, 52.dp, avatarPx, iconSize = 26.dp, showRing = true, seed = "artist_${artist.name}")
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = artist.name,
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = songWord(artist.songCount),
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 14.sp,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.12f))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text("Local", color = Color.White, fontSize = 13.sp, maxLines = 1)
        }
        Spacer(Modifier.width(6.dp))
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(20.dp)
        )
    }
}

/* ==================== C. ALBUMS PAGE ==================== */

private val AlbumSortOptions = listOf(
    SortOption("alpha_asc", "Alphabetical (A-Z)", Icons.Rounded.SortByAlpha),
    SortOption("alpha_desc", "Alphabetical (Z-A)", Icons.Rounded.SortByAlpha),
    SortOption("recent_added", "Recently Added", Icons.Rounded.Schedule),
    SortOption("oldest_added", "Oldest Added", Icons.Rounded.History),
    SortOption("year_desc", "Year (Newest)", Icons.Rounded.CalendarToday),
    SortOption("year_asc", "Year (Oldest)", Icons.Rounded.CalendarToday),
    SortOption("most_songs", "Most Songs", Icons.Rounded.LibraryMusic),
    SortOption("least_songs", "Least Songs", Icons.Rounded.MusicNote),
    SortOption("most_played", "Most Played", Icons.Rounded.TrendingUp),
    SortOption("recently_played", "Recently Played", Icons.Rounded.PlayArrow)
)

@Composable
fun AlbumsPage(
    albums: List<AlbumUi>,
    store: SktSettingsStore,
    onOpenAlbum: (String) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val gridState = rememberLazyGridState()

    val sortId by remember(store) { store.sortFlow("albums", "alpha_asc") }
        .collectAsState(initial = "alpha_asc")
    var sortOpen by remember { mutableStateOf(false) }

    val sortedAlbums = remember(albums, sortId) {
        when (sortId) {
            "alpha_desc" -> albums.sortedByDescending { it.name.lowercase() }
            "recent_added" -> albums.sortedWith(compareByDescending<AlbumUi> { it.lastAddedAt }.thenBy { it.name.lowercase() })
            "oldest_added" -> albums.sortedWith(compareBy<AlbumUi> { it.firstAddedAt }.thenBy { it.name.lowercase() })
            "year_desc" -> albums.sortedWith(
                compareBy<AlbumUi> { if (it.year <= 0) 1 else 0 }
                    .thenByDescending { it.year }
                    .thenBy { it.name.lowercase() }
            )
            "year_asc" -> albums.sortedWith(
                compareBy<AlbumUi> { if (it.year <= 0) 1 else 0 }
                    .thenBy { it.year }
                    .thenBy { it.name.lowercase() }
            )
            "most_songs" -> albums.sortedWith(compareByDescending<AlbumUi> { it.songCount }.thenBy { it.name.lowercase() })
            "least_songs" -> albums.sortedWith(compareBy<AlbumUi> { it.songCount }.thenBy { it.name.lowercase() })
            "most_played" -> albums.sortedWith(compareByDescending<AlbumUi> { it.playCount }.thenBy { it.name.lowercase() })
            "recently_played" -> albums.sortedWith(compareBy<AlbumUi> { it.lastPlayedRank }.thenBy { it.name.lowercase() })
            else -> albums.sortedBy { it.name.lowercase() }
        }
    }

    val tint = rememberPageTint(remember(albums) { albums.take(5).map { it.artUri } })
    val subtitle = "${albums.size} ${if (albums.size == 1) "Album" else "Albums"}"
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroHeightDp = 300.dp + statusTop * 0.45f
    val topBarHeightDp = statusTop + 62.dp
    val collapseRangePx = with(density) { (heroHeightDp - topBarHeightDp).coerceAtLeast(1.dp).toPx() }
    val artDecodePx = with(density) { 180.dp.roundToPx() }

    val collapseFraction: () -> Float = {
        if (gridState.firstVisibleItemIndex > 0) 1f
        else (gridState.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
    }
    val scrollOffsetProvider: () -> Float = {
        if (gridState.firstVisibleItemIndex == 0) gridState.firstVisibleItemScrollOffset.toFloat() else collapseRangePx
    }

    val listPadding = remember(bottomInset, extraBottomProvider) {
        DynamicBottomPaddingValues(baseBottom = bottomInset + 24.dp, extraBottomProvider = extraBottomProvider)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            contentPadding = listPadding,
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                CollectionHeroHeader(
                    tint = tint,
                    bigIcon = Icons.Rounded.Album,
                    eyebrow = "Your",
                    title = "Albums",
                    subtitle = subtitle,
                    heroHeightDp = heroHeightDp,
                    statusTop = statusTop,
                    collapseRangePx = collapseRangePx,
                    scrollOffsetProvider = scrollOffsetProvider,
                    collapseFraction = collapseFraction,
                    onSort = { sortOpen = true }
                )
            }
            if (sortedAlbums.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    LibraryEmptyState(Icons.Rounded.Album, "No albums yet")
                }
            } else {
                itemsIndexed(sortedAlbums, key = { _, a -> a.id }) { idx, album ->
                    val col = idx % 2
                    val startPad = if (col == 0) 24.dp else 8.dp
                    val endPad = if (col == 0) 8.dp else 24.dp
                    StaggerBox(
                        index = idx,
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = tween(250),
                                placementSpec = tween(250),
                                fadeOutSpec = tween(200)
                            )
                            .padding(start = startPad, end = endPad, bottom = 20.dp)
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .bounceClick { onOpenAlbum(album.id) }
                        ) {
                            ArtImage(
                                uri = album.artUri,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                shape = RoundedCornerShape(16.dp),
                                sizePx = artDecodePx,
                                seed = "album_${album.id}_${album.name}"
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = album.name,
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = album.artist,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        LibraryTopBar(
            onBack = onBack,
            collapseFraction = collapseFraction,
            title = "Albums",
            onSort = { sortOpen = true },
            dimSortWhenCollapsed = true,
            onSearch = onSearch,
            onProfile = onProfile,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        SortSheet(
            visible = sortOpen,
            options = AlbumSortOptions,
            selectedId = sortId,
            onSelect = { id -> scope.launch { store.setSort("albums", id) } },
            onDismiss = { sortOpen = false }
        )
    }
}

/* ==================== D. FOLDERS PAGE ==================== */

@Composable
fun FoldersPage(
    folders: List<FolderUi>,
    onOpenFolder: (String) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val listState = rememberLazyListState()
    val sorted = remember(folders) { folders.sortedBy { it.name.lowercase() } }
    val subtitle = "${folders.size} ${if (folders.size == 1) "Folder" else "Folders"}"

    CollapsingPage(
        tint = DefaultLibraryTint,
        bigIcon = Icons.Rounded.Folder,
        eyebrow = "Your",
        title = "Folders",
        subtitle = subtitle,
        onBack = onBack,
        bottomInset = bottomInset,
        listState = listState,
        onSort = null,
        onSearch = onSearch,
        onProfile = onProfile,
        extraBottomProvider = extraBottomProvider
    ) {
        if (sorted.isEmpty()) {
            item(key = "empty") {
                LibraryEmptyState(Icons.Rounded.Folder, "No folders yet")
            }
        } else {
            lazyListItemsIndexed(sorted, key = { _, f -> f.path }) { idx, folder ->
                StaggerBox(index = idx) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(78.dp)
                            .bounceClick { onOpenFolder(folder.path) }
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = Color(0xFFE5B93C),
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = folder.name.ifBlank { "Root" },
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = remember(folder.path) { middleEllipsize(folder.path, 38) },
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 13.sp,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = songWord(folder.songCount, cap = true),
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 14.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/* ==================== E. GENRES PAGE ==================== */

private val GenreSortOptions = listOf(
    SortOption("alpha_asc", "Alphabetical (A-Z)", Icons.Rounded.SortByAlpha),
    SortOption("alpha_desc", "Alphabetical (Z-A)", Icons.Rounded.SortByAlpha),
    SortOption("most_songs", "Most Songs", Icons.Rounded.LibraryMusic),
    SortOption("least_songs", "Least Songs", Icons.Rounded.MusicNote)
)

private val GenreGradients: List<Pair<Color, Color>> = listOf(
    Color(0xFF8A8A1C) to Color(0xFF2E7D32), // olive to green
    Color(0xFF1E8E3E) to Color(0xFF0F6B6B), // green to teal
    Color(0xFF118A8A) to Color(0xFF0E5E8F), // teal to blue
    Color(0xFF3320A0) to Color(0xFF6A1B9A), // indigo to purple
    Color(0xFFB0185B) to Color(0xFF7A1030)  // magenta to maroon
)

@Composable
fun GenresPage(
    genres: List<GenreUi>,
    store: SktSettingsStore,
    onOpenGenre: (String) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onProfile: () -> Unit,
    bottomInset: Dp,
    extraBottomProvider: () -> Dp = { 0.dp }
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val gridState = rememberLazyGridState()

    val sortId by remember(store) { store.sortFlow("genres", "alpha_asc") }
        .collectAsState(initial = "alpha_asc")
    var sortOpen by remember { mutableStateOf(false) }

    val sortedGenres = remember(genres, sortId) {
        when (sortId) {
            "alpha_desc" -> genres.sortedByDescending { it.name.lowercase() }
            "most_songs" -> genres.sortedWith(compareByDescending<GenreUi> { it.songCount }.thenBy { it.name.lowercase() })
            "least_songs" -> genres.sortedWith(compareBy<GenreUi> { it.songCount }.thenBy { it.name.lowercase() })
            else -> genres.sortedBy { it.name.lowercase() }
        }
    }

    val tint = rememberPageTint(remember(genres) { genres.take(5).map { it.artUri } })
    val subtitle = "${genres.size} ${if (genres.size == 1) "Genre" else "Genres"}"
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroHeightDp = 300.dp + statusTop * 0.45f
    val topBarHeightDp = statusTop + 62.dp
    val collapseRangePx = with(density) { (heroHeightDp - topBarHeightDp).coerceAtLeast(1.dp).toPx() }
    val thumbDecodePx = with(density) { 80.dp.roundToPx() }

    val collapseFraction: () -> Float = {
        if (gridState.firstVisibleItemIndex > 0) 1f
        else (gridState.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
    }
    val scrollOffsetProvider: () -> Float = {
        if (gridState.firstVisibleItemIndex == 0) gridState.firstVisibleItemScrollOffset.toFloat() else collapseRangePx
    }
    val listPadding = remember(bottomInset, extraBottomProvider) {
        DynamicBottomPaddingValues(baseBottom = bottomInset + 24.dp, extraBottomProvider = extraBottomProvider)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            contentPadding = listPadding,
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                CollectionHeroHeader(
                    tint = tint,
                    bigIcon = Icons.Rounded.GridView,
                    eyebrow = "Your",
                    title = "Genres",
                    subtitle = subtitle,
                    heroHeightDp = heroHeightDp,
                    statusTop = statusTop,
                    collapseRangePx = collapseRangePx,
                    scrollOffsetProvider = scrollOffsetProvider,
                    collapseFraction = collapseFraction,
                    onSort = { sortOpen = true }
                )
            }
            if (sortedGenres.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    LibraryEmptyState(Icons.Rounded.GridView, "No genres yet")
                }
            } else {
                itemsIndexed(sortedGenres, key = { _, g -> g.name }) { idx, genre ->
                    val col = idx % 2
                    val startPad = if (col == 0) 24.dp else 8.dp
                    val endPad = if (col == 0) 8.dp else 24.dp
                    val pair = GenreGradients[(genre.name.hashCode() and 0x7fffffff) % GenreGradients.size]
                    val shape = RoundedCornerShape(24.dp)

                    StaggerBox(
                        index = idx,
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = tween(250),
                                placementSpec = tween(250),
                                fadeOutSpec = tween(200)
                            )
                            .padding(start = startPad, end = endPad, bottom = 16.dp)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(115.dp)
                                .clip(shape)
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(pair.first, pair.second),
                                        start = Offset.Zero,
                                        end = Offset.Infinite
                                    )
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.15f), shape)
                                .bounceClick { onOpenGenre(genre.name) }
                        ) {
                            if (!genre.artUri.isNullOrBlank()) {
                                ArtImage(
                                    uri = genre.artUri,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(74.dp)
                                        .graphicsLayer {
                                            rotationZ = -12f
                                            translationX = 10.dp.toPx()
                                            translationY = 8.dp.toPx()
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    sizePx = thumbDecodePx
                                )
                            }
                            Text(
                                text = genre.name,
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 25.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .fillMaxWidth(0.70f)
                                    .padding(start = 16.dp, top = 16.dp)
                            )
                            Text(
                                text = songWord(genre.songCount, cap = true),
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 16.sp,
                                maxLines = 1,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 16.dp, bottom = 14.dp)
                            )
                        }
                    }
                }
            }
        }

        LibraryTopBar(
            onBack = onBack,
            collapseFraction = collapseFraction,
            title = "Genres",
            onSort = { sortOpen = true },
            dimSortWhenCollapsed = true,
            onSearch = onSearch,
            onProfile = onProfile,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        SortSheet(
            visible = sortOpen,
            options = GenreSortOptions,
            selectedId = sortId,
            onSelect = { id -> scope.launch { store.setSort("genres", id) } },
            onDismiss = { sortOpen = false }
        )
    }
}
