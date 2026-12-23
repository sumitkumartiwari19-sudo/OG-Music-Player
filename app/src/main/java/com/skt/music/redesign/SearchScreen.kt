package com.skt.music.redesign

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class AlbumResult(val name: String, val artist: String, val artUri: String?, val songs: List<SongUi>)
private data class ArtistResult(val name: String, val artUri: String?, val songs: List<SongUi>)

@Composable
fun SearchScreen(
    songs: List<SongUi>,
    current: SongUi?,
    store: SktSettingsStore,
    onPlay: (List<SongUi>, Int) -> Unit,
    onMenu: (SongUi) -> Unit,
    onProfile: () -> Unit,
    onClose: () -> Unit,
    bottomInset: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    extraBottomProvider: () -> androidx.compose.ui.unit.Dp = { 0.dp }
) {
    val pal = LocalPalette.current
    val songsLoaded = LocalSongsLoaded.current
    val scope = rememberCoroutineScope()
    val recentSearches by store.collectRecentSearches()
    var query by rememberSaveable { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    BackHandler(onBack = {
        keyboard?.hide()
        onClose()
    })

    LaunchedEffect(Unit) {
        delay(120)
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val settingsManager = remember(ctx) { com.skt.music.di.ServiceLocator.provideSettingsManager(ctx.applicationContext) }
    val username by settingsManager.username.collectAsState(initial = "")
    val baseGreeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good Morning"
            in 12..16 -> "Good Afternoon"
            else -> "Good Evening"
        }
    }
    val greeting = remember(baseGreeting, username) {
        val clean = username.trim()
        if (clean.isNotEmpty() && clean != com.skt.music.data.local.SettingsManager.DEFAULT_USERNAME) {
            "$baseGreeting, $clean"
        } else baseGreeting
    }

    val isResumed = rememberIsResumed()
    val cursorAlpha = if (isResumed) {
        val inf = rememberInfiniteTransition(label = "searchCursor")
        inf.animateFloat(
            initialValue = 1f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(550, easing = LinearEasing), RepeatMode.Reverse),
            label = "cursorAlpha"
        ).value
    } else {
        1f
    }

    val q = query.trim()
    val songResults = remember(songs, q) {
        if (q.isEmpty()) emptyList()
        else songs.filter {
            it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
        }
    }
    val albumResults = remember(songs, q) {
        if (q.isEmpty()) emptyList()
        else songs
            .filter { it.album.isNotBlank() && (it.album.contains(q, true) || it.artist.contains(q, true)) }
            .groupBy { it.album }
            .map { (name, list) -> AlbumResult(name, list.firstOrNull()?.artist.orEmpty(), list.firstOrNull { it.artUri != null }?.artUri, list) }
            .sortedBy { it.name.lowercase() }
    }
    val artistResults = remember(songs, q) {
        if (q.isEmpty()) emptyList()
        else songs
            .filter { it.artist.isNotBlank() && it.artist.contains(q, true) }
            .groupBy { it.artist }
            .map { (name, list) -> ArtistResult(name, list.firstOrNull { it.artUri != null }?.artUri, list) }
            .sortedBy { it.name.lowercase() }
    }

    val saveQuery: (String) -> Unit = { raw ->
        if (raw.isNotBlank()) scope.launch { store.addRecentSearch(raw) }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .background(
                Brush.verticalGradient(
                    0.0f to pal.darkVibrant.copy(alpha = 0.14f),
                    0.40f to Color.Transparent
                )
            )
            .statusBarsPadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            // Top header: Search / Good Morning| + Back + Profile circle
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 26.dp, end = 18.dp, top = 8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        "Search",
                        color = Color.White.copy(alpha = 0.70f),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 22.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            greeting,
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 38.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(4.dp))
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(30.dp)
                                .alpha(cursorAlpha)
                                .background(Color.White)
                        )
                    }
                }
                CircleIconButton(
                    onClick = { keyboard?.hide(); onClose() },
                    size = 48.dp,
                    bg = Color.White.copy(alpha = 0.12f)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
                }
                Spacer(Modifier.width(8.dp))
                CircleIconButton(
                    onClick = { keyboard?.hide(); onProfile() },
                    size = 48.dp,
                    bg = Color.White.copy(alpha = 0.16f)
                ) {
                    Icon(Icons.Rounded.Person, "Settings", tint = Color.White)
                }
            }

            // Search input pill: 56.dp high, rounded 28.dp, Color(0xFF161616)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF161616))
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Search, "Search", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    cursorBrush = SolidColor(Color.White),
                    textStyle = TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Normal),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        saveQuery(query)
                        keyboard?.hide()
                    }),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    "Search your entire library",
                                    color = Color.White.copy(alpha = 0.40f),
                                    fontSize = 17.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier.weight(1f).focusRequester(focusRequester)
                )
                if (query.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).bounceClick { query = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, "Clear query", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(20.dp))
                    }
                }
            }

            if (q.isEmpty()) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Recent",
                                color = Color.White.copy(alpha = 0.70f),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 20.sp
                            )
                            Text(
                                "Searches",
                                color = Color.White,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 36.sp
                            )
                        }
                        if (recentSearches.isNotEmpty()) {
                            Text(
                                "Clear",
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .bounceClick { scope.launch { store.clearRecentSearches() } }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (recentSearches.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        SimpleFlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = 8.dp,
                            verticalSpacing = 8.dp
                        ) {
                            recentSearches.forEach { term ->
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color(0xFF1C1C1C))
                                        .bounceClick { query = term }
                                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        term,
                                        color = Color.White.copy(alpha = 0.90f),
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Box(
                                        Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .bounceClick { scope.launch { store.removeRecentSearch(term) } },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            "Remove $term",
                                            tint = Color.White.copy(alpha = 0.55f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))
                    Text(
                        "Titles, artists, albums, lyrics, playlists and genres",
                        color = Color.White.copy(alpha = 0.35f),
                        fontSize = 15.sp,
                        modifier = Modifier
                            .padding(bottom = bottomInset + 20.dp)
                            .graphicsLayer { translationY = -extraBottomProvider().toPx() }
                    )
                }
            } else {
                val resultsPadding = remember(bottomInset, extraBottomProvider) {
                    DynamicBottomPaddingValues(
                        baseBottom = bottomInset + 20.dp,
                        extraBottomProvider = extraBottomProvider
                    )
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().imePadding(),
                    contentPadding = resultsPadding
                ) {
                    if (songResults.isNotEmpty()) {
                        item {
                            Text(
                                "Songs",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 26.dp, vertical = 10.dp)
                            )
                        }
                        items(songResults, key = { "song_${it.id}" }) { song ->
                            val isCur = current?.id == song.id
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(74.dp)
                                    .bounceClick {
                                        saveQuery(query)
                                        keyboard?.hide()
                                        onPlay(songResults, songResults.indexOf(song))
                                    }
                                    .padding(start = 26.dp, end = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArtImage(
                                    uri = song.artUri,
                                    modifier = Modifier.size(56.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    seed = "${song.id}_${song.title}"
                                )
                                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                                    TitleText(song.title, 19.sp, color = if (isCur) pal.accent else Color.White, weight = FontWeight.Medium)
                                    SubText(listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" • "), 16.sp)
                                }
                                Box(Modifier.size(48.dp).bounceClick { onMenu(song) }, contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.MoreVert, "More", tint = TextSecondary)
                                }
                            }
                        }
                    }

                    if (albumResults.isNotEmpty()) {
                        item {
                            Text(
                                "Albums",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 16.dp, bottom = 10.dp)
                            )
                        }
                        items(albumResults, key = { "album_${it.name}" }) { album ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(74.dp)
                                    .bounceClick {
                                        saveQuery(query)
                                        keyboard?.hide()
                                        onPlay(album.songs, 0)
                                    }
                                    .padding(horizontal = 26.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArtImage(
                                    uri = album.artUri,
                                    modifier = Modifier.size(56.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    seed = "album_${album.name}_${album.artist}"
                                )
                                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                    TitleText(album.name, 19.sp, color = Color.White, weight = FontWeight.Medium)
                                    SubText("${album.artist} • ${album.songs.size} songs", 15.sp)
                                }
                            }
                        }
                    }

                    if (artistResults.isNotEmpty()) {
                        item {
                            Text(
                                "Artists",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 16.dp, bottom = 10.dp)
                            )
                        }
                        items(artistResults, key = { "artist_${it.name}" }) { artist ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(74.dp)
                                    .bounceClick {
                                        saveQuery(query)
                                        keyboard?.hide()
                                        onPlay(artist.songs, 0)
                                    }
                                    .padding(horizontal = 26.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArtImage(
                                    uri = artist.artUri,
                                    modifier = Modifier.size(56.dp),
                                    shape = CircleShape,
                                    seed = "artist_${artist.name}"
                                )
                                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                    TitleText(artist.name, 19.sp, color = Color.White, weight = FontWeight.Medium)
                                    SubText("${artist.songs.size} songs", 15.sp)
                                }
                            }
                        }
                    }

                    if (songsLoaded && songResults.isEmpty() && albumResults.isEmpty() && artistResults.isEmpty()) {
                        item {
                            Text(
                                "No matches found",
                                color = Color.White.copy(alpha = 0.45f),
                                fontSize = 17.sp,
                                modifier = Modifier.padding(horizontal = 26.dp, vertical = 24.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
