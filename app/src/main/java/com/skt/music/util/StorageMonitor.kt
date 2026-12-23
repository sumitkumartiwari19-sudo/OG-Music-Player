package com.skt.music.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

/**
 * Monitors mounted storage volumes (SD cards / USB OTG) and MediaStore audio changes,
 * exposing debounced state so songs on removed volumes are hidden without deleting DB rows.
 */
class StorageMonitor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val storageManager = appContext.getSystemService(Context.STORAGE_SERVICE) as? StorageManager

    private val _mountedVolumeRoots = MutableStateFlow<Set<String>>(DEFAULT_MOUNTED_ROOTS)
    val mountedVolumeRoots: StateFlow<Set<String>> = _mountedVolumeRoots.asStateFlow()

    private val _mediaStoreChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val mediaStoreChanges: SharedFlow<Unit> = _mediaStoreChanges.asSharedFlow()

    private var volumeDebounceJob: Job? = null
    private var mediaDebounceJob: Job? = null
    private var volumeCallbackExecutor = Executors.newSingleThreadExecutor()
    private var volumeCallback: StorageManager.StorageVolumeCallback? = null
    private var mediaReceiverRegistered = false
    private var contentObserverRegistered = false

    private val mediaBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_MEDIA_MOUNTED,
                Intent.ACTION_MEDIA_UNMOUNTED,
                Intent.ACTION_MEDIA_REMOVED,
                Intent.ACTION_MEDIA_BAD_REMOVAL,
                Intent.ACTION_MEDIA_EJECT -> scheduleVolumeRefresh()
            }
        }
    }

    private val mediaContentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleMediaStoreChange()
        }
    }

    init {
        registerCallbacks()
        scope.launch { refreshMountedVolumesNow() }
    }

    private fun registerCallbacks() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManager != null) {
            try {
                val cb = object : StorageManager.StorageVolumeCallback() {
                    override fun onStateChanged(volume: StorageVolume) {
                        scheduleVolumeRefresh()
                    }
                }
                volumeCallback = cb
                storageManager.registerStorageVolumeCallback(volumeCallbackExecutor, cb)
            } catch (_: Exception) {
                // Fall back to broadcast receiver registered below
            }
        }

        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_MOUNTED)
                addAction(Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(Intent.ACTION_MEDIA_REMOVED)
                addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
                addAction(Intent.ACTION_MEDIA_EJECT)
                addDataScheme("file")
            }
            ContextCompat.registerReceiver(
                appContext,
                mediaBroadcastReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            mediaReceiverRegistered = true
        } catch (_: Exception) {
        }

        try {
            appContext.contentResolver.registerContentObserver(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaContentObserver
            )
            contentObserverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun scheduleVolumeRefresh() {
        volumeDebounceJob?.cancel()
        volumeDebounceJob = scope.launch {
            delay(DEBOUNCE_MS)
            refreshMountedVolumesNow()
            _mediaStoreChanges.tryEmit(Unit)
        }
    }

    private fun scheduleMediaStoreChange() {
        mediaDebounceJob?.cancel()
        mediaDebounceJob = scope.launch {
            delay(DEBOUNCE_MS)
            refreshMountedVolumesNow()
            _mediaStoreChanges.tryEmit(Unit)
        }
    }

    fun refreshMountedVolumesNow() {
        val roots = queryMountedVolumeRoots()
        if (_mountedVolumeRoots.value != roots) {
            _mountedVolumeRoots.value = roots
        }
    }

    private fun queryMountedVolumeRoots(): Set<String> {
        val roots = LinkedHashSet<String>()
        roots.add("/storage/emulated/0")
        try {
            val sm = storageManager
            if (sm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                for (vol in sm.storageVolumes) {
                    if (vol.state != Environment.MEDIA_MOUNTED && vol.state != Environment.MEDIA_MOUNTED_READ_ONLY) {
                        continue
                    }
                    val path = resolveVolumePath(vol)
                    if (!path.isNullOrBlank()) {
                        roots.add(normalizeRoot(path))
                    }
                }
            }
        } catch (_: Exception) {
        }
        try {
            @Suppress("DEPRECATION")
            val primary = Environment.getExternalStorageDirectory()?.absolutePath
            if (!primary.isNullOrBlank()) {
                roots.add(normalizeRoot(primary))
            }
        } catch (_: Exception) {
        }
        return roots
    }

    private fun resolveVolumePath(volume: StorageVolume): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val dir = volume.directory
                if (dir != null) return dir.absolutePath
            } catch (_: Exception) {
            }
        }
        return try {
            val method = volume.javaClass.getMethod("getPath")
            method.invoke(volume) as? String
        } catch (_: Exception) {
            volume.uuid?.let { "/storage/$it" }
        }
    }

    fun release() {
        volumeDebounceJob?.cancel()
        mediaDebounceJob?.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManager != null) {
            volumeCallback?.let { cb ->
                try {
                    storageManager.unregisterStorageVolumeCallback(cb)
                } catch (_: Exception) {
                }
            }
            volumeCallback = null
        }
        if (mediaReceiverRegistered) {
            try {
                appContext.unregisterReceiver(mediaBroadcastReceiver)
            } catch (_: Exception) {
            }
            mediaReceiverRegistered = false
        }
        if (contentObserverRegistered) {
            try {
                appContext.contentResolver.unregisterContentObserver(mediaContentObserver)
            } catch (_: Exception) {
            }
            contentObserverRegistered = false
        }
        volumeCallbackExecutor.shutdownNow()
        scope.cancel()
    }

    companion object {
        private const val DEBOUNCE_MS = 500L
        private val DEFAULT_MOUNTED_ROOTS = setOf("/storage/emulated/0", "/sdcard")

        private fun normalizeRoot(raw: String): String = raw.trimEnd('/').ifEmpty { raw }

        /**
         * Returns true when [filePath] resides on a removable storage volume under `/storage/<vol>`
         * that is not currently present in [mountedRoots].
         */
        fun isPathOnUnmountedVolume(filePath: String, mountedRoots: Set<String>): Boolean {
            if (filePath.isBlank() || mountedRoots.isEmpty()) return false
            if (filePath.startsWith("http://", ignoreCase = true) ||
                filePath.startsWith("https://", ignoreCase = true) ||
                filePath.startsWith("content://", ignoreCase = true)
            ) {
                return false
            }
            val path = if (filePath.startsWith("file://", ignoreCase = true)) {
                Uri.parse(filePath).path.orEmpty()
            } else {
                filePath
            }
            if (!path.startsWith("/storage/")) return false
            if (path.startsWith("/storage/emulated/")) return false
            if (path.startsWith("/storage/self/")) return false

            val secondSlash = path.indexOf('/', startIndex = "/storage/".length)
            val volRoot = if (secondSlash > 0) path.substring(0, secondSlash) else path
            return mountedRoots.none { root ->
                root.equals(volRoot, ignoreCase = true) ||
                    path.equals(root, ignoreCase = true) ||
                    path.startsWith("$root/", ignoreCase = true)
            }
        }
    }
}
