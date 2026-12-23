package com.skt.music.redesign

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skt.music.data.repository.MusicRepository
import com.skt.music.di.ServiceLocator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistPickerSheet(
    song: SongUi,
    playlists: List<PlaylistUi>? = null,
    initialContainingIds: Set<Long> = emptySet(),
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val repo = remember(appCtx) { ServiceLocator.provideRepository(appCtx) }
    val haptic = rememberHaptic()
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accentColor = rememberLyricColors().active
    val primaryText = sheetPrimaryText()

    val rawSongId by produceState(initialValue = "", song.id) {
        value = ServiceLocator.resolveRawSongId(appCtx, song.id)
    }

    val livePlaylists by remember(playlists, repo) {
        if (playlists != null) flowOf(emptyList()) else repo.allPlaylists
    }.collectAsState(initial = emptyList())
    val livePlaylistSongs by remember(playlists, repo) {
        if (playlists != null) flowOf(emptyMap<Long, List<String>>()) else {
            kotlinx.coroutines.flow.combine(repo.allPlaylistSongs, repo.allSongs) { links, allSongs ->
                val artById = allSongs.associateBy({ it.id }) { it.albumArtUri }
                links.groupBy({ it.playlistId }) { artById[it.songId] }
            }
        }
    }.collectAsState(initial = emptyMap())

    val displayPlaylists: List<PlaylistUi> = playlists ?: remember(livePlaylists, livePlaylistSongs) {
        livePlaylists.map { pl ->
            val arts = livePlaylistSongs[pl.playlistId].orEmpty()
            PlaylistUi(
                id = pl.playlistId,
                name = pl.playlistName,
                songCount = arts.size,
                durationMs = 0L,
                coverUri = pl.coverUri,
                animatedCoverUri = pl.animatedCoverUri,
                pinned = pl.pinned,
                pinOrder = pl.pinOrder,
                arts = arts
            )
        }
    }

    val dbContainingIds by remember(rawSongId, repo) {
        if (rawSongId.isBlank()) flowOf(initialContainingIds) else repo.playlistIdsContaining(rawSongId)
    }.collectAsState(initial = initialContainingIds)

    var showNewDialog by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = sheetContainerColor(),
        contentColor = primaryText,
        scrimColor = Color.Black.copy(alpha = 0.50f),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 2.dp)
                    .width(56.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(SheetHandleColor)
            )
        }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            Text(
                text = "Add to Playlists",
                color = primaryText,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 14.dp)
            )

            // "+ New Playlist" button card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0C0C0D))
                    .border(BorderStroke(1.dp, Color(0xFF262628)), RoundedCornerShape(14.dp))
                    .testTag("playlist_picker_new_button")
                    .bounceClick(enabled = !isSubmitting) { showNewDialog = true },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "New Playlist",
                        color = accentColor,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (displayPlaylists.isEmpty()) {
                Text(
                    text = "No playlists yet",
                    color = SheetSecondary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp)
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 404.dp)
                        .testTag("playlist_picker_list")
                ) {
                    items(displayPlaylists, key = { it.id }) { pl ->
                        val contains = pl.id in dbContainingIds
                        PlaylistPickerRow(
                            playlist = pl,
                            contains = contains,
                            enabled = !isSubmitting,
                            accentColor = accentColor,
                            primaryText = primaryText,
                            reduceMotion = motion.reduce,
                            onClick = {
                                if (isSubmitting) return@PlaylistPickerRow
                                isSubmitting = true
                                haptic()
                                scope.launch {
                                    val resolvedId = if (rawSongId.isNotBlank()) rawSongId
                                    else ServiceLocator.resolveRawSongId(appCtx, song.id)
                                    if (resolvedId.isBlank()) {
                                        isSubmitting = false
                                        return@launch
                                    }
                                    val added = repo.addSongToPlaylistIfAbsent(pl.id, resolvedId)
                                    Toast.makeText(
                                        ctx,
                                        if (added) "Added to ${pl.name}" else "Already in ${pl.name}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    delay(200L)
                                    try {
                                        sheetState.hide()
                                    } finally {
                                        onDismiss()
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showNewDialog) {
        var name by remember { mutableStateOf("") }
        var submitDuplicateError by remember { mutableStateOf(false) }
        val normalizedInput = MusicRepository.normalizePlaylistName(name)
        val isDuplicate = submitDuplicateError || (
            normalizedInput.isNotEmpty() && displayPlaylists.any {
                MusicRepository.normalizePlaylistName(it.name) == normalizedInput
            }
        )
        val canCreate = normalizedInput.isNotEmpty() && !isDuplicate && !isSubmitting

        val createAndAdd: () -> Unit = {
            val clean = name.trim()
            if (canCreate && clean.isNotEmpty()) {
                isSubmitting = true
                haptic()
                scope.launch {
                    val resolvedId = if (rawSongId.isNotBlank()) rawSongId
                    else ServiceLocator.resolveRawSongId(appCtx, song.id)
                    val newId = repo.createPlaylist(clean)
                    if (newId > 0L) {
                        if (resolvedId.isNotBlank()) {
                            repo.addSongToPlaylist(newId, resolvedId)
                        }
                        showNewDialog = false
                        Toast.makeText(ctx, "Added to $clean", Toast.LENGTH_SHORT).show()
                        delay(200L)
                        try {
                            sheetState.hide()
                        } finally {
                            onDismiss()
                        }
                    } else {
                        isSubmitting = false
                        submitDuplicateError = true
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { if (!isSubmitting) showNewDialog = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = SheetCardDark,
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = {
                Text(
                    text = "New playlist",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        submitDuplicateError = false
                    },
                    singleLine = true,
                    isError = isDuplicate,
                    placeholder = { Text("Playlist name", color = SheetSecondary) },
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
                    keyboardActions = KeyboardActions(onDone = { createAndAdd() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.28f),
                        errorBorderColor = Color(0xFFFF5A52),
                        errorCursorColor = Color(0xFFFF5A52),
                        cursorColor = accentColor
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_playlist_name_input")
                )
            },
            dismissButton = {
                TextButton(
                    enabled = !isSubmitting,
                    onClick = { showNewDialog = false }
                ) {
                    Text("Cancel", color = SheetSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            },
            confirmButton = {
                Button(
                    onClick = createAndAdd,
                    enabled = canCreate,
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentColor,
                        contentColor = Color.Black,
                        disabledContainerColor = Color.White.copy(alpha = 0.14f),
                        disabledContentColor = Color.White.copy(alpha = 0.38f)
                    )
                ) {
                    Text("Create", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun PlaylistPickerRow(
    playlist: PlaylistUi,
    contains: Boolean,
    enabled: Boolean,
    accentColor: Color,
    primaryText: Color,
    reduceMotion: Boolean,
    onClick: () -> Unit
) {
    val thumbUri = playlist.coverUri ?: playlist.arts.firstOrNull { !it.isNullOrBlank() }
    val checkScale by animateFloatAsState(
        targetValue = if (contains) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else tween(180, easing = SktEaseOut),
        label = "playlistCheckScale"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(12.dp))
            .bounceClick(enabled = enabled, onClick = onClick)
            .testTag("playlist_picker_row_${playlist.id}")
            .semantics {
                contentDescription = if (contains) "${playlist.name}, added" else playlist.name
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtImage(
            uri = thumbUri,
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(10.dp),
            seed = "playlist_${playlist.id}_${playlist.name}"
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = playlist.name,
                color = primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${playlist.songCount} ${if (playlist.songCount == 1) "song" else "songs"}",
                color = SheetSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier.size(22.dp),
            contentAlignment = Alignment.Center
        ) {
            if (checkScale > 0.01f) {
                Canvas(
                    Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                            alpha = checkScale.coerceIn(0f, 1f)
                        }
                ) {
                    val strokePx = 1.8.dp.toPx()
                    val r = (size.minDimension - strokePx) / 2f
                    drawCircle(
                        color = accentColor,
                        radius = r,
                        style = Stroke(width = strokePx)
                    )
                    val path = Path().apply {
                        moveTo(size.width * 0.28f, size.height * 0.52f)
                        lineTo(size.width * 0.44f, size.height * 0.68f)
                        lineTo(size.width * 0.74f, size.height * 0.35f)
                    }
                    drawPath(
                        path = path,
                        color = accentColor,
                        style = Stroke(
                            width = strokePx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            }
        }
    }
}
