package com.skt.music.redesign

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skt.music.data.repository.ScanResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = modifier.padding(horizontal = 20.dp, vertical = 12.dp))
}

/** Looper-style Home: Today Mix collage on top (tilted, fades down), Picks For You as 4-row horizontal pages below. */
@Composable
fun HomeScreen(
    app: AppUiState,
    songActions: SongActions,
    onMenu: (SongUi) -> Unit,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    onProfile: () -> Unit = {},
    onPullRefresh: ((onDone: (ScanResult) -> Unit) -> Unit)? = null,
    isScanning: Boolean = false,
    hasCompletedScan: Boolean = true,
    storagePermissionGranted: Boolean = true,
    enrichProgress: com.skt.music.data.repository.EnrichState? = null,
    onRescan: () -> Unit = {},
    onRequestPermission: () -> Unit = {},
    bottomPadding: PaddingValues = PaddingValues(bottom = BottomBarsInset)
) {
    val s = LocalSettings.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var refreshing by remember { mutableStateOf(false) }
    val mixList = app.picks.ifEmpty { app.songs }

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
                    finish(ScanResult())
                }
            }
        },
        topOffset = statusTop,
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = bottomPadding) {
            if (s.showMix) item {
            TodayMixCollage(
                arts = app.mixArts,
                onPlay = { if (mixList.isNotEmpty()) songActions.playSongs(mixList, 0, false) },
                onSearch = onSearch,
                onProfile = onProfile
            )
        }
        if (shouldShowEmptyLibraryState(
                songsLoaded = app.songsLoaded,
                isEmpty = app.songs.isEmpty(),
                storagePermissionGranted = storagePermissionGranted,
                isScanning = isScanning,
                hasCompletedScan = hasCompletedScan,
                isEnriching = enrichProgress != null
            )
        ) {
            item(key = "home_empty_state") {
                LibraryEmptyStateCard(
                    storagePermissionGranted = storagePermissionGranted,
                    isScanning = isScanning,
                    hasCompletedScan = hasCompletedScan,
                    onRescan = onRescan,
                    onRequestPermission = onRequestPermission,
                    modifier = Modifier.padding(
                        start = 32.dp,
                        end = 32.dp,
                        top = if (s.showMix) 24.dp else statusTop + 96.dp,
                        bottom = 36.dp
                    )
                )
            }
        }
        if (s.showPicks && app.picks.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 26.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Picks", color = Color.White.copy(alpha = 0.65f), fontSize = 21.sp)
                        Text("For You", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))
                            .bounceClick { songActions.playSongs(app.picks, 0, false) },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp)) }
                }
            }
            item {
                val pages = remember(app.picks) { app.picks.chunked(4) }
                val pagerState = rememberLazyListState()
                val snapBehavior = rememberSnapFlingBehavior(lazyListState = pagerState)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val colWidth = (maxWidth - 26.dp).coerceAtLeast(180.dp)
                    LazyRow(
                        state = pagerState,
                        flingBehavior = snapBehavior,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(pages, key = { page -> page.firstOrNull()?.id ?: page.hashCode() }) { page ->
                            Column(Modifier.width(colWidth)) {
                                page.forEach { song ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .bounceClick { songActions.playSongs(app.picks, app.picks.indexOf(song), false) }
                                            .padding(start = 26.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ArtImage(
                                            uri = song.artUri,
                                            modifier = Modifier.size(46.dp),
                                            shape = RoundedCornerShape(8.dp),
                                            seed = "${song.id}_${song.title}"
                                        )
                                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                                            TitleText(song.title, 18.sp, weight = FontWeight.Normal)
                                            SubText(listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" • "), 15.sp)
                                        }
                                        Box(Modifier.size(36.dp).bounceClick { onMenu(song) }, contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.MoreVert, null, tint = Color.White)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (app.library.recent.isNotEmpty()) {
            item { SectionHeader("Jump back in") }
            item { SongCardRow(app.library.recent, songActions) }
        }
        }
    }
}

@Composable
private fun SongCardRow(list: List<SongUi>, songActions: SongActions) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(list, key = { it.id }) { song ->
            Column(Modifier.width(150.dp).bounceClick { songActions.playSongs(list, list.indexOf(song), false) }) {
                ArtImage(
                    uri = song.artUri,
                    modifier = Modifier.size(150.dp),
                    shape = RoundedCornerShape(20.dp),
                    seed = "${song.id}_${song.title}"
                )
                Spacer(Modifier.height(8.dp))
                TitleText(song.title, 14.sp)
                SubText(song.artist, 12.sp)
            }
        }
    }
}

@Composable
fun TodayMixCollage(
    arts: List<String?>,
    onPlay: () -> Unit,
    onSearch: () -> Unit = {},
    onProfile: () -> Unit = {}
) {
    val pal = LocalPalette.current
    val s = LocalSettings.current
    val lite = LocalLite.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nonNull = remember(arts) { arts.filterNotNull().ifEmpty { listOf<String?>(null) } }
    val tiles = remember(nonNull) { List(15) { nonNull[it % nonNull.size] } }
    val bgBase = if (!lite.artTheme) LiteThemeColors.Background else lerpColor(pal.darkVibrant, Color.Black, 0.35f)
    val pageBg = if (!lite.artTheme) LiteThemeColors.Background else lerpColor(bgBase, Color.Black, s.darkHome / 100f)
    val tileSizePx = if (lite.hdArt) 256 else 160
    Box(Modifier.fillMaxWidth().height(374.dp + statusTop).clipToBounds()) {
        Column(
            Modifier.align(Alignment.TopCenter).requiredWidth(680.dp)
                .graphicsLayer { rotationZ = -22f; translationY = -48f },
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            for (r in 0 until 3) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.offset(x = if (r % 2 == 0) 0.dp else (-64).dp)
                ) {
                    for (c in 0 until 5) {
                        ArtImage(
                            uri = tiles[r * 5 + c],
                            modifier = Modifier.size(120.dp),
                            shape = RoundedCornerShape(12.dp),
                            sizePx = tileSizePx,
                            seed = "mix_${r * 5 + c}"
                        )
                    }
                }
            }
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0.0f to Color.Black.copy(alpha = 0.42f),
                    0.32f to Color.Transparent
                )
            )
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0.55f to Color.Transparent,
                    1.0f to pageBg
                )
            )
        )
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(start = 26.dp, end = 26.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Rounded.Search,
                "Search",
                tint = Color.White,
                modifier = Modifier.size(24.dp).bounceClick(onClick = onSearch)
            )
            Spacer(Modifier.width(18.dp))
            Icon(
                Icons.Rounded.Person,
                "Settings",
                tint = Color.White,
                modifier = Modifier.size(24.dp).bounceClick(onClick = onProfile)
            )
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 26.dp, end = 20.dp, bottom = 28.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    "Today Mix",
                    color = Color.White,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    lineHeight = 46.sp
                )
                Text(
                    "The Perfect Mix To Set The Tone For Your Day",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                Modifier.height(50.dp).clip(CircleShape).background(Color(0xFFECECEC)).bounceClick(onClick = onPlay).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(6.dp))
                Text("Play", color = Color.Black, fontWeight = FontWeight.Medium, fontSize = 22.sp)
            }
        }
    }
}
