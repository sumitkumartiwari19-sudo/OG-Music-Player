package com.skt.music.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class PinnedTileUi(
    val key: String,
    val label: String,
    val count: Int,
    val arts: List<String?>,
    val order: Int,
    val isFavorites: Boolean,
    val playlist: PlaylistUi?
)

/** onOpen keys: recent, favorites, playlists, artists, albums, folders, genres, customize */
@Composable
fun LibraryScreen(
    library: LibraryUi,
    onOpen: (String) -> Unit,
    onPlay: (List<SongUi>, Int) -> Unit,
    topInset: Dp,
    modifier: Modifier = Modifier,
    playlists: List<PlaylistUi> = emptyList(),
    favoritesCount: Int = library.favoriteArts.size,
    favoritesPinned: Boolean = false,
    favoritesPinOrder: Int = 0,
    onOpenPlaylist: (Long) -> Unit = {},
    onSearch: () -> Unit = {},
    onProfile: () -> Unit = {},
    extraBottomProvider: () -> Dp = { 80.dp }
) {
    val playlistArts = remember(playlists) {
        playlists.flatMap { listOfNotNull(it.coverUri) + it.arts.filterNotNull() }.distinct().take(3)
    }

    val pinnedTiles = remember(playlists, favoritesPinned, favoritesPinOrder, library.favoriteArts, favoritesCount) {
        val list = ArrayList<PinnedTileUi>()
        if (favoritesPinned) {
            list.add(
                PinnedTileUi(
                    key = "pin_favorites",
                    label = "Favorites",
                    count = favoritesCount,
                    arts = library.favoriteArts,
                    order = favoritesPinOrder,
                    isFavorites = true,
                    playlist = null
                )
            )
        }
        playlists.filter { it.pinned }.forEach { pl ->
            list.add(
                PinnedTileUi(
                    key = "pin_pl_${pl.id}",
                    label = pl.name,
                    count = pl.songCount,
                    arts = if (!pl.coverUri.isNullOrBlank()) listOf(pl.coverUri) else pl.arts.take(3),
                    order = pl.pinOrder,
                    isFavorites = false,
                    playlist = pl
                )
            )
        }
        list.sortedWith(compareBy({ it.order }, { it.label.lowercase() }))
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listPadding = remember(topInset, navBottom, extraBottomProvider) {
        DynamicBottomPaddingValues(
            top = topInset,
            start = 16.dp,
            end = 16.dp,
            baseBottom = navBottom + 72.dp,
            extraBottomProvider = extraBottomProvider
        )
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = listPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Your",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 20.sp
                    )
                    Text(
                        "Library",
                        color = Color.White,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 36.sp
                    )
                }
                CircleIconButton(onSearch, size = 48.dp, bg = Color.White.copy(alpha = 0.16f)) {
                    Icon(Icons.Rounded.Search, "Search", tint = Color.White)
                }
                Spacer(Modifier.width(8.dp))
                CircleIconButton(onProfile, size = 48.dp, bg = Color.White.copy(alpha = 0.16f)) {
                    Icon(Icons.Rounded.Person, "Settings", tint = Color.White)
                }
            }
        }

        item {
            Box(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .bounceClick { onOpen("recent") }
            ) {
                Icon(
                    Icons.Rounded.History,
                    null,
                    tint = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-8).dp).size(84.dp)
                )
                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Recently Played",
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("›", color = Color.White.copy(alpha = 0.65f), fontSize = 22.sp, lineHeight = 22.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))
                    Spacer(Modifier.height(12.dp))
                    if (library.recent.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(library.recent.take(12), key = { it.id }) { song ->
                                Row(
                                    Modifier.width(215.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .bounceClick { onPlay(library.recent, library.recent.indexOf(song)) }
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ArtImage(
                                        uri = song.artUri,
                                        modifier = Modifier.size(44.dp),
                                        shape = RoundedCornerShape(6.dp),
                                        seed = "${song.id}_${song.title}"
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            song.title,
                                            color = Color.White,
                                            fontSize = 17.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            song.artist,
                                            color = TextSecondary,
                                            fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }

        // Pinned tiles section (shown at the top of the grid in pinned order)
        if (pinnedTiles.isNotEmpty()) {
            item(key = "pinned_grid") {
                val rows = pinnedTiles.chunked(2)
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.White.copy(alpha = 0.07f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rows.forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { tile ->
                                GridTile(
                                    label = tile.label,
                                    count = tile.count,
                                    showPin = true,
                                    modifier = Modifier.weight(1f).height(130.dp),
                                    onClick = {
                                        if (tile.isFavorites) onOpen("favorites")
                                        else tile.playlist?.let { onOpenPlaylist(it.id) }
                                    }
                                ) {
                                    if (tile.arts.any { !it.isNullOrBlank() }) {
                                        ArtStrip(
                                            arts = tile.arts,
                                            count = 3,
                                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(46.dp)
                                        )
                                    } else {
                                        Icon(
                                            if (tile.isFavorites) Icons.Rounded.Star else Icons.Rounded.QueueMusic,
                                            null,
                                            tint = Color.White.copy(alpha = 0.12f),
                                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(48.dp)
                                        )
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GridTile(
                        label = "Favorites",
                        count = favoritesCount,
                        modifier = Modifier.weight(1f).height(130.dp),
                        onClick = { onOpen("favorites") }
                    ) {
                        ArtStrip(
                            arts = library.favoriteArts,
                            count = 3,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(46.dp)
                        )
                    }
                    GridTile(
                        label = "Playlists",
                        count = library.playlistsCount,
                        modifier = Modifier.weight(1f).height(130.dp),
                        onClick = { onOpen("playlists") }
                    ) {
                        ArtStrip(
                            arts = playlistArts,
                            count = 3,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(46.dp)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GridTile(
                        label = "Artists",
                        count = library.artistsCount,
                        modifier = Modifier.weight(1f).height(130.dp),
                        onClick = { onOpen("artists") }
                    ) {
                        if (library.artistArts.any { !it.isNullOrBlank() }) {
                            ArtStrip(
                                arts = library.artistArts,
                                count = 3,
                                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(46.dp)
                            )
                        } else {
                            FadedCount(
                                library.artistsCount,
                                Modifier.align(Alignment.BottomStart).offset(x = 8.dp, y = 12.dp)
                            )
                        }
                    }
                    GridTile(
                        label = "Albums",
                        count = library.albumsCount,
                        modifier = Modifier.weight(1f).height(130.dp),
                        onClick = { onOpen("albums") }
                    ) {
                        Icon(
                            Icons.Rounded.Album,
                            null,
                            tint = Color.White.copy(alpha = 0.10f),
                            modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-8).dp).size(72.dp)
                        )
                        ArtStrip(
                            arts = library.albumArts,
                            count = 3,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(46.dp)
                        )
                    }
                }
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallTile(
                    label = "Folders",
                    count = library.foldersCount,
                    icon = Icons.Rounded.Folder,
                    onClick = { onOpen("folders") }
                )
                SmallTile(
                    label = "Genres",
                    count = library.genresCount,
                    icon = Icons.Rounded.Category,
                    onClick = { onOpen("genres") }
                )
            }
        }

        item {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .bounceClick { onOpen("customize") }
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.PushPin, null, tint = Color.White.copy(alpha = 0.70f), modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Text("Customize Library", color = Color.White.copy(alpha = 0.70f), fontSize = 20.sp)
            }
        }
    }
}

@Composable
private fun GridTile(
    label: String,
    count: Int? = null,
    showPin: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .bounceClick(onClick = onClick)
    ) {
        content()
        Column(Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 12.dp, end = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (showPin) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.Rounded.PushPin,
                        contentDescription = "Pinned",
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            if (count != null) {
                Text(
                    count.toString(),
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun SmallTile(label: String, count: Int, icon: ImageVector, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(98.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .bounceClick(onClick = onClick)
    ) {
        FadedCount(count, Modifier.align(Alignment.BottomStart).offset(x = 12.dp, y = 14.dp))
        Icon(
            icon,
            null,
            tint = Color.White.copy(alpha = 0.10f),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(64.dp)
        )
        Text(
            label,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 12.dp)
        )
    }
}

@Composable
private fun FadedCount(count: Int, modifier: Modifier = Modifier) {
    Text(
        count.toString(),
        color = Color.White.copy(alpha = 0.20f),
        fontSize = 56.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 56.sp,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
    )
}

@Composable
private fun ArtStrip(arts: List<String?>, count: Int, modifier: Modifier = Modifier) {
    val nonNull = arts.filterNotNull()
    if (nonNull.isEmpty()) return
    Row(modifier) {
        for (i in 0 until count) {
            ArtImage(nonNull[i % nonNull.size], Modifier.weight(1f).fillMaxHeight(), RectangleShape)
        }
    }
}
