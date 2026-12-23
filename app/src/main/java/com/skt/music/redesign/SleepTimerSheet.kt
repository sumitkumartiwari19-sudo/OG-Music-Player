package com.skt.music.redesign

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val SleepSheetBg = Color(0xFF000000)
private val SleepCardBg = Color(0xFF0B0B0C)
private val SleepCardBorder = Color(0xFF1E1E20)
private val SleepStepperBg = Color(0xFF1F1F21)
private val SleepChipBg = Color(0xFF151516)
private val SleepOrangeIcon = Color(0xFFE8781A)
private val SleepOrangeFill = Color(0xFFC96A00)
private val SleepOrangeText = Color(0xFF1A0E00)
private val SleepCancelRed = Color(0xFFFF5A52)

private val MINUTE_STEPS = listOf(1, 5, 10, 15, 20, 30, 45, 60, 90, 120)
private val MINUTE_CHIPS = listOf(1, 5, 10, 30, 45, 60, 90)
private val SONG_CHIPS = listOf(1, 2, 3, 5, 10)

internal fun formatSleepChipLabel(state: SleepState): String? = when (state) {
    SleepState.None -> null
    is SleepState.Minutes -> {
        val totalSec = ((state.remainingMs + 999L) / 1000L).coerceAtLeast(0L)
        "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
    }
    is SleepState.Songs -> "${state.songsLeft} ${if (state.songsLeft == 1) "song" else "songs"}"
}

/** Looper-style SleepTimerSheet (pure black 32dp sheet, stepper cards, quick chips, and live countdown card). */
@Composable
fun SleepTimerSheet(
    sleepState: SleepState,
    actions: PlayerActions,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val haptics = LocalSettings.current.haptics

    var selectedMinutes by remember { mutableIntStateOf(15) }
    var highlightedMinChip by remember { mutableStateOf<Int?>(null) }

    var selectedSongs by remember { mutableIntStateOf(5) }
    var highlightedSongChip by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(highlightedMinChip) {
        if (highlightedMinChip != null) {
            delay(900L)
            highlightedMinChip = null
        }
    }
    LaunchedEffect(highlightedSongChip) {
        if (highlightedSongChip != null) {
            delay(900L)
            highlightedSongChip = null
        }
    }

    SktSheet(
        onDismiss = onDismiss,
        containerColor = SleepSheetBg
    ) { dismiss ->
        Column(Modifier.fillMaxWidth()) {
            // Header row
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Timer,
                        contentDescription = null,
                        tint = SleepOrangeIcon,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Sleep Timer",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Select when to pause music playback",
                    color = SheetSecondary,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (sleepState !is SleepState.None) {
                // Active state card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, top = 22.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(SleepCardBg)
                        .border(1.dp, SleepCardBorder, RoundedCornerShape(20.dp))
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "TIMER RUNNING",
                        color = SheetSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    val mainText = when (sleepState) {
                        is SleepState.Minutes -> {
                            val totalSec = ((sleepState.remainingMs + 999L) / 1000L).coerceAtLeast(0L)
                            "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
                        }
                        is SleepState.Songs -> {
                            "${sleepState.songsLeft} ${if (sleepState.songsLeft == 1) "song" else "songs"} left"
                        }
                        SleepState.None -> ""
                    }
                    Text(
                        text = mainText,
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.testTag("sleep_timer_countdown")
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val addLabel = if (sleepState is SleepState.Minutes) "Add 5 min" else "+1 song"
                        val addAmount = if (sleepState is SleepState.Minutes) 5 else 1
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(SleepStepperBg)
                                .bounceClick { actions.addSleepTime(addAmount) }
                                .testTag("sleep_timer_add_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = addLabel,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .border(1.5.dp, SleepCancelRed, RoundedCornerShape(13.dp))
                                .bounceClick {
                                    actions.cancelSleepTimer()
                                    dismiss()
                                }
                                .testTag("sleep_timer_cancel_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cancel timer",
                                color = SleepCancelRed,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            } else {
                // STOP BY TIME
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                    Text(
                        text = "STOP BY TIME",
                        color = SheetSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp,
                        modifier = Modifier.padding(top = 22.dp, bottom = 10.dp)
                    )
                    StepperControlCard(
                        valueText = if (selectedMinutes == 1) "1 Min" else "$selectedMinutes Mins",
                        canDecrement = selectedMinutes > MINUTE_STEPS.first(),
                        canIncrement = selectedMinutes < MINUTE_STEPS.last(),
                        onDecrement = {
                            val idx = MINUTE_STEPS.indexOfFirst { it >= selectedMinutes }
                            val prev = when {
                                idx < 0 -> MINUTE_STEPS.last()
                                idx > 0 -> MINUTE_STEPS[idx - 1]
                                else -> MINUTE_STEPS.first()
                            }
                            if (prev != selectedMinutes) {
                                selectedMinutes = prev
                                SktHaptics.perform(ctx, view, haptics)
                            }
                        },
                        onIncrement = {
                            val next = MINUTE_STEPS.firstOrNull { it > selectedMinutes } ?: MINUTE_STEPS.last()
                            if (next != selectedMinutes) {
                                selectedMinutes = next
                                SktHaptics.perform(ctx, view, haptics)
                            }
                        },
                        onStart = {
                            actions.startSleepTimerMinutes(selectedMinutes)
                            Toast.makeText(
                                ctx,
                                "Sleep timer set for $selectedMinutes ${if (selectedMinutes == 1) "minute" else "minutes"}",
                                Toast.LENGTH_SHORT
                            ).show()
                            dismiss()
                        },
                        startTestTag = "sleep_start_minutes_button"
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MINUTE_CHIPS.forEach { mins ->
                        SleepQuickChip(
                            label = "$mins Min",
                            highlighted = highlightedMinChip == mins,
                            onClick = {
                                selectedMinutes = mins
                                highlightedMinChip = mins
                            }
                        )
                    }
                }

                // STOP BY SONG COUNT
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                    Text(
                        text = "STOP BY SONG COUNT",
                        color = SheetSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp,
                        modifier = Modifier.padding(top = 24.dp, bottom = 10.dp)
                    )
                    StepperControlCard(
                        valueText = if (selectedSongs == 1) "1 Song" else "$selectedSongs Songs",
                        canDecrement = selectedSongs > 1,
                        canIncrement = selectedSongs < 30,
                        onDecrement = {
                            if (selectedSongs > 1) {
                                selectedSongs -= 1
                                SktHaptics.perform(ctx, view, haptics)
                            }
                        },
                        onIncrement = {
                            if (selectedSongs < 30) {
                                selectedSongs += 1
                                SktHaptics.perform(ctx, view, haptics)
                            }
                        },
                        onStart = {
                            actions.startSleepTimerSongs(selectedSongs)
                            Toast.makeText(
                                ctx,
                                "Sleep timer set for $selectedSongs ${if (selectedSongs == 1) "song" else "songs"}",
                                Toast.LENGTH_SHORT
                            ).show()
                            dismiss()
                        },
                        startTestTag = "sleep_start_songs_button"
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SONG_CHIPS.forEach { count ->
                        SleepQuickChip(
                            label = if (count == 1) "1 Song" else "$count Songs",
                            highlighted = highlightedSongChip == count,
                            onClick = {
                                selectedSongs = count
                                highlightedSongChip = count
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepperControlCard(
    valueText: String,
    canDecrement: Boolean,
    canIncrement: Boolean,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    onStart: () -> Unit,
    startTestTag: String
) {
    var fontSizeSp by remember(valueText) { mutableFloatStateOf(19f) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(SleepCardBg)
            .border(1.dp, SleepCardBorder, RoundedCornerShape(20.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RepeatStepperButton(
            icon = Icons.Rounded.Remove,
            contentDescription = "Decrease",
            enabled = canDecrement,
            onStep = onDecrement
        )
        Text(
            text = valueText,
            color = Color.White,
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            style = TextStyle(fontFeatureSettings = "tnum"),
            onTextLayout = { result ->
                if (result.hasVisualOverflow && fontSizeSp > 15f) {
                    fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(15f)
                }
            },
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp)
        )
        RepeatStepperButton(
            icon = Icons.Rounded.Add,
            contentDescription = "Increase",
            enabled = canIncrement,
            onStep = onIncrement
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .width(76.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(SleepOrangeFill)
                .bounceClick(onClick = onStart)
                .testTag(startTestTag),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Start",
                color = SleepOrangeText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun RepeatStepperButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onStep: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val onStepState = rememberUpdatedState(onStep)
    val enabledState = rememberUpdatedState(enabled)

    Box(
        modifier = Modifier
            .size(width = 42.dp, height = 48.dp)
            .clip(RoundedCornerShape(11.dp))
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
                onClick(label = contentDescription) {
                    if (enabledState.value) {
                        onStepState.value()
                        true
                    } else false
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    if (!enabledState.value) {
                        waitForUpOrCancellation()
                        return@awaitEachGesture
                    }
                    onStepState.value()
                    var activeHold = true
                    val holdJob = scope.launch {
                        delay(360L)
                        while (isActive && activeHold && enabledState.value) {
                            onStepState.value()
                            delay(105L)
                        }
                    }
                    waitForUpOrCancellation()
                    activeHold = false
                    holdJob.cancel()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(SleepStepperBg.copy(alpha = if (enabled) 1f else 0.45f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SleepQuickChip(
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .height(38.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(SleepChipBg)
                .then(
                    if (highlighted) {
                        Modifier.border(1.5.dp, SleepOrangeIcon, RoundedCornerShape(14.dp))
                    } else Modifier
                )
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    }
}
