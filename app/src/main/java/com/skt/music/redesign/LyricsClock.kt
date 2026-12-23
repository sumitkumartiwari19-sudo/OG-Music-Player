package com.skt.music.redesign

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Built-in lead offset (ms) to compensate for audio output latency. */
internal const val LYRICS_BUILTIN_LEAD_MS = 120L

/**
 * Frame-accurate lyrics clock that extrapolates between the player's 250 ms position updates
 * using [withFrameNanos] when [useFrameClock] is enabled, or a lightweight 4 Hz tick otherwise.
 * Runs only while [Lifecycle.State.RESUMED], [isVisible], playing, and screen is on.
 *
 * Returns a [State] whose `.value` should only be read inside [derivedStateOf],
 * `graphicsLayer`, or narrow leaf composables so PlayerScreen never recomposes per frame.
 */
@Composable
fun rememberLyricsPositionMs(
    state: PlayerUiState,
    extraOffsetMs: Long,
    useFrameClock: Boolean = true,
    isVisible: Boolean = true
): State<Long> {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = remember(ctx) { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }

    val anchorPos = remember { mutableLongStateOf(state.positionMs) }
    val anchorNanos = remember { mutableLongStateOf(System.nanoTime()) }
    val rawPos = remember { mutableLongStateOf(state.positionMs) }
    val lastSongId = remember { mutableLongStateOf(state.song?.id ?: Long.MIN_VALUE) }

    val latestSpeed = rememberUpdatedState(state.playbackSpeed.coerceAtLeast(0.1f))
    val latestOffset = rememberUpdatedState(extraOffsetMs)

    val songId = state.song?.id ?: Long.MIN_VALUE
    LaunchedEffect(state.positionMs, state.isPlaying, songId) {
        val now = System.nanoTime()
        val songChanged = songId != lastSongId.longValue
        lastSongId.longValue = songId

        val current = rawPos.longValue
        val jumped = abs(state.positionMs - current) > 400L

        anchorPos.longValue = state.positionMs
        anchorNanos.longValue = now

        if (!state.isPlaying || songChanged || jumped) {
            rawPos.longValue = state.positionMs
        }
    }

    LaunchedEffect(state.isPlaying, songId, useFrameClock, isVisible, lifecycleOwner) {
        if (!state.isPlaying || !isVisible) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (powerManager?.isInteractive == false) {
                    delay(500L)
                    continue
                }
                if (useFrameClock) {
                    withFrameNanos {
                        val elapsedMs = (System.nanoTime() - anchorNanos.longValue) / 1_000_000L
                        val extrapolated = anchorPos.longValue + (elapsedMs * latestSpeed.value).toLong()
                        rawPos.longValue = extrapolated.coerceAtLeast(0L)
                    }
                } else {
                    val elapsedMs = (System.nanoTime() - anchorNanos.longValue) / 1_000_000L
                    val extrapolated = anchorPos.longValue + (elapsedMs * latestSpeed.value).toLong()
                    rawPos.longValue = extrapolated.coerceAtLeast(0L)
                    delay(250L)
                }
            }
        }
    }

    return remember {
        derivedStateOf {
            (rawPos.longValue + latestOffset.value).coerceAtLeast(0L)
        }
    }
}

/** Binary search for the latest synced lyric line starting at or before [pos]. */
internal fun binarySearchLyricLine(lines: List<LyricLine>, pos: Long): Int {
    if (lines.isEmpty()) return -1
    var lo = 0
    var hi = lines.lastIndex
    var ans = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val t = lines[mid].startMs
        if (t < 0L) {
            lo = mid + 1
        } else if (t <= pos) {
            ans = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return ans
}

/** Binary search for the latest lyric word starting at or before [pos]. */
internal fun binarySearchLyricWord(words: List<LyricWord>, pos: Long): Int {
    if (words.isEmpty()) return -1
    var lo = 0
    var hi = words.lastIndex
    var ans = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (words[mid].startMs <= pos) {
            ans = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return ans
}

/** Normalized smoothstep progress (0..1) through [word] using an 80 ms duration floor. */
internal fun lyricWordProgress(pos: Long, word: LyricWord): Float {
    val dur = (word.endMs - word.startMs).coerceAtLeast(80L).toFloat()
    val p = ((pos - word.startMs).toFloat() / dur).coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}
