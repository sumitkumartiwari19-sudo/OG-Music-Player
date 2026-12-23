package com.skt.music.widget

import android.app.ForegroundServiceStartNotAllowedException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.skt.music.MainActivity
import com.skt.music.di.ServiceLocator
import com.skt.music.service.MusicService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles interactive button clicks from the home screen music widget.
 * Uses startService() first and safely falls back to startForegroundService() on IllegalStateException.
 */
class WidgetActionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "WidgetActionReceiver"

        const val ACTION_PLAY_PAUSE = "com.skt.music.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "com.skt.music.widget.NEXT"
        const val ACTION_PREVIOUS = "com.skt.music.widget.PREVIOUS"
        const val ACTION_TOGGLE_FAVOURITE = "com.skt.music.widget.TOGGLE_FAVOURITE"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val updater = ServiceLocator.provideMusicWidgetUpdater(appContext)

        updater.scope.launch {
            try {
                val playerManager = ServiceLocator.providePlayerManager(appContext)
                val repository = ServiceLocator.provideRepository(appContext)
                val currentSong = playerManager.currentSong.value

                if (currentSong == null) {
                    try {
                        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra("open_player", true)
                        }
                        appContext.startActivity(launchIntent)
                    } catch (e: Exception) {
                        Log.e(TAG, "Unable to launch MainActivity from background receiver", e)
                    }
                    updater.requestUpdate(full = true, immediate = true)
                    return@launch
                }

                when (action) {
                    ACTION_PLAY_PAUSE -> {
                        val optimisticPlaying = !playerManager.isPlaying.value
                        updater.onOptimisticPlayPause(optimisticPlaying)
                        withContext(Dispatchers.Main.immediate) {
                            playerManager.togglePlayPause()
                            if (playerManager.isPlaying.value) {
                                startPlaybackServiceSafely(appContext)
                            }
                        }
                        updater.requestUpdate(full = false, immediate = true)
                    }

                    ACTION_NEXT -> {
                        withContext(Dispatchers.Main.immediate) {
                            playerManager.next()
                            startPlaybackServiceSafely(appContext)
                        }
                        updater.requestUpdate(full = false, immediate = true)
                    }

                    ACTION_PREVIOUS -> {
                        withContext(Dispatchers.Main.immediate) {
                            playerManager.previous()
                            startPlaybackServiceSafely(appContext)
                        }
                        updater.requestUpdate(full = false, immediate = true)
                    }

                    ACTION_TOGGLE_FAVOURITE -> {
                        updater.onOptimisticFavoriteToggle(currentSong.id)
                        repository.toggleFavorite(currentSong.id)
                        updater.requestUpdate(full = false, immediate = true)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling widget action $action", e)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private fun startPlaybackServiceSafely(context: Context) {
        val intent = Intent(context, MusicService::class.java)
        try {
            context.startService(intent)
        } catch (_: IllegalStateException) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    // Silently ignore when background foreground service start is disallowed
                } else {
                    Log.e(TAG, "Error starting foreground MusicService from widget action", e)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error starting MusicService from widget action", e)
        }
    }
}
