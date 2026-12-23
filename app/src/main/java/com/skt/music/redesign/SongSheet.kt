package com.skt.music.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal val SheetBgDark = Color(0xFF0A0A0B)
internal val SheetCardDark = Color(0xFF151516)
internal val SheetSecondary = Color(0xFF8E8E93)
internal val SheetHandleColor = Color(0xFF3A3A3C)
internal val SheetDividerColor = Color(0xFF1C1C1E)
internal val SheetCircleBtnBg = Color(0xFF1B1B1D)
internal val SheetDeleteRed = Color(0xFFFF5A52)
internal val SheetStarOrange = Color(0xFFFF7A1A)

@Composable
internal fun sheetContainerColor(): Color {
    val surface = MaterialTheme.colorScheme.surface
    return if (surface.luminance() > 0.5f) surface else SheetBgDark
}

@Composable
internal fun sheetCardColor(): Color {
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    return if (isLight) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f) else SheetCardDark
}

@Composable
internal fun sheetPrimaryText(): Color {
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    return if (isLight) Color.Black else Color.White
}

/** Shared solid bottom sheet used across the app (Looper style: solid dark, 32dp corners, long handle). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SktSheet(
    onDismiss: () -> Unit,
    containerColor: Color? = null,
    content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val dismiss: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { onDismiss() } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = containerColor ?: sheetContainerColor(),
        contentColor = sheetPrimaryText(),
        scrimColor = Color.Black.copy(alpha = 0.50f),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 18.dp)
                    .width(92.dp)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(SheetHandleColor)
            )
        }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            content(dismiss)
        }
    }
}

@Composable
fun SheetRow(icon: ImageVector, text: String, tint: Color = Color.White, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .bounceClick(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Text(text, color = tint, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LooperTile(
    icon: ImageVector,
    label: String,
    compact: Boolean,
    cardFill: Color,
    primaryText: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .height(75.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(cardFill)
            .bounceClick(onClick = onClick)
            .padding(horizontal = if (compact) 11.dp else 15.dp, vertical = if (compact) 12.dp else 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.Start
    ) {
        Icon(icon, null, tint = primaryText, modifier = Modifier.size(24.dp))
        Text(
            text = label,
            color = primaryText,
            fontSize = if (compact) 13.5.sp else 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LooperActionCard(
    icon: ImageVector,
    label: String,
    cardFill: Color,
    iconTint: Color = sheetPrimaryText(),
    textColor: Color = sheetPrimaryText(),
    trailing: String? = null,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(67.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(cardFill)
            .bounceClick(onClick = onClick)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = iconTint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            color = textColor,
            fontSize = 22.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = trailing,
                color = SheetSecondary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

/** The 3-dot song menu (Looper style). */
@Composable
fun SongMenuSheet(
    song: SongUi,
    isCurrent: Boolean,
    actions: SongActions,
    lyricsStatus: String = "Not loaded",
    coverLabel: String? = null,
    motionStatus: String = "None",
    onInfo: () -> Unit = {},
    onOpenLyrics: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onRemoveFromQueue: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val cardFill = sheetCardColor()
    val primaryText = sheetPrimaryText()
    val resolvedCover = coverLabel ?: if (song.hasEmbeddedArt) "Embedded in file" else "Not found"
    val resolvedLyricsLabel = when {
        lyricsStatus.equals("Not loaded", ignoreCase = true) ||
            lyricsStatus.equals("None", ignoreCase = true) ||
            lyricsStatus.isBlank() -> "Not loaded"
        else -> "Loaded"
    }

    SktSheet(onDismiss) { dismiss ->
        val go: (() -> Unit) -> () -> Unit = { f -> { f(); dismiss() } }

        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            // Header row
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtImage(
                    uri = song.artUri,
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(8.dp),
                    seed = "${song.id}_${song.title}"
                )
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = 16.dp, end = 12.dp)
                ) {
                    Text(
                        text = song.title,
                        color = primaryText,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist,
                        color = SheetSecondary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(SheetCircleBtnBg)
                        .bounceClick(onClick = go { onInfo() }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "i",
                        fontFamily = FontFamily.Serif,
                        fontStyle = FontStyle.Italic,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                thickness = 1.dp,
                color = SheetDividerColor
            )

            // Tile row (2 equal tiles, or 3 when current song has Equalizer)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                LooperTile(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = "Add to Playlists",
                    compact = isCurrent,
                    cardFill = cardFill,
                    primaryText = primaryText,
                    modifier = Modifier.weight(1f),
                    onClick = go { actions.addToPlaylist(song) }
                )
                LooperTile(
                    icon = Icons.Rounded.PlayArrow,
                    label = "Play Next",
                    compact = isCurrent,
                    cardFill = cardFill,
                    primaryText = primaryText,
                    modifier = Modifier.weight(1f),
                    onClick = go { actions.playNext(song) }
                )
                if (isCurrent) {
                    LooperTile(
                        icon = Icons.Rounded.Equalizer,
                        label = "Equalizer",
                        compact = true,
                        cardFill = cardFill,
                        primaryText = primaryText,
                        modifier = Modifier.weight(1f),
                        onClick = go { actions.openEqualizer() }
                    )
                }
            }

            // Artwork card
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardFill)
                    .padding(22.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = null,
                        tint = primaryText,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = "Artwork",
                        color = primaryText,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Cover", color = SheetSecondary, fontSize = 17.sp)
                    Text(resolvedCover, color = primaryText, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Motion", color = SheetSecondary, fontSize = 17.sp)
                    Text(motionStatus, color = primaryText, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
            }

            // Full-width action cards (spacing 14dp)
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                LooperActionCard(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    label = "Add to Queue",
                    cardFill = cardFill,
                    onClick = go { actions.addToQueue(song) }
                )

                LooperActionCard(
                    icon = if (song.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                    label = if (song.isFavorite) "Remove from Favorites" else "Add to Favorites",
                    cardFill = cardFill,
                    iconTint = if (song.isFavorite) SheetStarOrange else SheetSecondary,
                    textColor = primaryText,
                    onClick = go { actions.toggleFavorite(song) }
                )

                if (onOpenLyrics != null) {
                    LooperActionCard(
                        icon = Icons.Outlined.Lyrics,
                        label = "Lyrics",
                        cardFill = cardFill,
                        trailing = resolvedLyricsLabel,
                        onClick = go { onOpenLyrics() }
                    )
                }

                LooperActionCard(
                    icon = Icons.Outlined.Share,
                    label = "Share",
                    cardFill = cardFill,
                    onClick = go { actions.share(song) }
                )

                LooperActionCard(
                    icon = Icons.Outlined.Album,
                    label = "Go to Album",
                    cardFill = cardFill,
                    onClick = go { actions.goToAlbum(song) }
                )

                LooperActionCard(
                    icon = Icons.Outlined.Person,
                    label = "Go to Artist",
                    cardFill = cardFill,
                    onClick = go { actions.goToArtist(song) }
                )

                if (onRemoveFromPlaylist != null) {
                    LooperActionCard(
                        icon = Icons.Rounded.PlaylistRemove,
                        label = "Remove from playlist",
                        cardFill = cardFill,
                        onClick = go { onRemoveFromPlaylist() }
                    )
                }

                if (onRemoveFromQueue != null) {
                    LooperActionCard(
                        icon = Icons.Outlined.RemoveCircleOutline,
                        label = "Remove from queue",
                        cardFill = cardFill,
                        onClick = go { onRemoveFromQueue() }
                    )
                }

                LooperActionCard(
                    icon = Icons.Outlined.RestoreFromTrash,
                    label = "Move to Recycle Bin",
                    cardFill = cardFill,
                    onClick = go { actions.moveToRecycleBin(song) }
                )

                LooperActionCard(
                    icon = Icons.Outlined.DeleteForever,
                    label = "Delete",
                    cardFill = cardFill,
                    iconTint = SheetDeleteRed,
                    textColor = SheetDeleteRed,
                    onClick = go { actions.requestDelete(song) }
                )
            }
        }
    }
}

/** Looper-style permanent delete confirmation dialog. */
@Composable
fun DeleteSongDialog(
    song: SongUi,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val haptic = rememberHaptic()
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RoundedCornerShape(28.dp),
        containerColor = SheetCardDark,
        titleContentColor = Color.White,
        textContentColor = SheetSecondary,
        title = {
            Text(
                text = "Delete song?",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        },
        text = {
            Text(
                text = "\"${song.title}\" will be permanently deleted from your device. This can't be undone.",
                fontSize = 16.sp,
                color = SheetSecondary,
                lineHeight = 22.sp
            )
        },
        dismissButton = {
            TextButton(onClick = { haptic(); onCancel() }) {
                Text("Cancel", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
        },
        confirmButton = {
            Button(
                onClick = { haptic(); onConfirm() },
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SheetDeleteRed,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text("Delete", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
