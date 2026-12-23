package com.skt.music.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.MainActivity
import com.skt.music.R
import com.skt.music.data.local.SettingsManager
import com.skt.music.util.UpdateChecker
import com.skt.music.util.UpdateInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface UpdateState {
    object Idle : UpdateState
    object Checking : UpdateState
    object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(
        val info: UpdateInfo,
        val progress: Float,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L
    ) : UpdateState
    data class ReadyToInstall(val info: UpdateInfo, val file: File) : UpdateState
    object Installing : UpdateState
    data class Error(
        val message: String,
        val installInfo: UpdateInfo? = null,
        val installFile: File? = null,
        val isDownloadFailure: Boolean = false
    ) : UpdateState
}

class AppUpdateManager(
    private val context: Context,
    private val settingsManager: SettingsManager
) {
    companion object {
        private const val TAG = "AppUpdateManager"
        const val CHANNEL_ID = "app_updates_channel"
        const val NOTIFICATION_ID = 4001
        internal const val ERROR_INCOMPATIBLE_SIGNING_KEY =
            "This update is signed with a different key, so Android cannot install it. Uninstall the app and install the latest APK from GitHub Releases. Favourites and playlists will be reset."
        internal const val ERROR_VERSION_DOWNGRADE =
            "The update is older than the installed version"

        internal fun mapInstallErrorMessage(status: Int, statusMessage: String?): String {
            val msg = statusMessage?.trim().orEmpty()
            if (status == PackageInstaller.STATUS_FAILURE_CONFLICT ||
                msg.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", ignoreCase = true) ||
                msg.contains("STATUS_FAILURE_CONFLICT", ignoreCase = true)
            ) {
                return ERROR_INCOMPATIBLE_SIGNING_KEY
            }
            if (msg.contains("INSTALL_FAILED_VERSION_DOWNGRADE", ignoreCase = true)) {
                return ERROR_VERSION_DOWNGRADE
            }
            val detail = msg.ifEmpty { "status code $status" }
            return "Install failed: $detail"
        }
    }

    private enum class FailedPhase { CHECK, DOWNLOAD, INSTALL }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()
    private val _latestInfo = MutableStateFlow<UpdateInfo?>(null)
    val latestInfo: StateFlow<UpdateInfo?> = _latestInfo.asStateFlow()
    @Volatile
    private var lastReadyInstall: Pair<UpdateInfo, File>? = null
    @Volatile
    private var lastDownloadInfo: UpdateInfo? = null
    @Volatile
    private var failedPhase: FailedPhase = FailedPhase.CHECK
    @Volatile
    private var downloadJob: Job? = null
    @Volatile
    private var activeCall: okhttp3.Call? = null
    @Volatile
    private var downloadCancelledByUser: Boolean = false

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    init {
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "App updates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications for downloaded and ready app updates"
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    fun checkForUpdates(isManual: Boolean = false) {
        scope.launch {
            val cur = _updateState.value
            if (cur is UpdateState.Checking || cur is UpdateState.Downloading || cur is UpdateState.Installing) {
                return@launch
            }
            if (!isManual) {
                val wifiOnly = try {
                    SktSettingsStore(context).boolFlow("wifi_only", false).first()
                } catch (_: Exception) {
                    settingsManager.wifiOnlyUpdates.first()
                }
                if (wifiOnly && !isNetworkUnmetered(context)) {
                    return@launch
                }
            }

            _updateState.value = UpdateState.Checking
            try {
                try {
                    settingsManager.setLastUpdateCheckTime(System.currentTimeMillis())
                } catch (_: Exception) {}

                val info = UpdateChecker.checkForUpdate()
                if (info.error != null) {
                    failedPhase = FailedPhase.CHECK
                    _updateState.value = UpdateState.Error(info.error)
                    return@launch
                }
                _latestInfo.value = info

                if (!info.isUpdateAvailable) {
                    _updateState.value = UpdateState.UpToDate
                    return@launch
                }

                // Check if already downloaded and verified
                val updatesDir = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
                val targetFile = File(updatesDir, "og-update-${info.latestVersion}.apk")
                if (targetFile.exists() && verifyApkFile(info, targetFile) == null) {
                    lastReadyInstall = Pair(info, targetFile)
                    _updateState.value = UpdateState.ReadyToInstall(info, targetFile)
                    postReadyNotification(info)
                    return@launch
                }

                _updateState.value = UpdateState.Available(info)
            } catch (e: Exception) {
                Log.e(TAG, "Update check failed", e)
                failedPhase = FailedPhase.CHECK
                _updateState.value = UpdateState.Error(e.message ?: "Failed to check for updates")
            }
        }
    }

    fun checkAndDownload(forceDownload: Boolean = false) {
        if (!forceDownload) {
            checkForUpdates(isManual = false)
            return
        }
        scope.launch {
            if (_updateState.value is UpdateState.Checking || _updateState.value is UpdateState.Downloading || _updateState.value is UpdateState.Installing) {
                return@launch
            }
            _updateState.value = UpdateState.Checking
            try {
                try {
                    settingsManager.setLastUpdateCheckTime(System.currentTimeMillis())
                } catch (_: Exception) {}

                val info = UpdateChecker.checkForUpdate()
                if (info.error != null) {
                    failedPhase = FailedPhase.CHECK
                    _updateState.value = UpdateState.Error(info.error)
                    return@launch
                }
                _latestInfo.value = info

                if (!info.isUpdateAvailable) {
                    _updateState.value = UpdateState.UpToDate
                    return@launch
                }

                val updatesDir = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
                val targetFile = File(updatesDir, "og-update-${info.latestVersion}.apk")
                if (targetFile.exists() && verifyApkFile(info, targetFile) == null) {
                    lastReadyInstall = Pair(info, targetFile)
                    _updateState.value = UpdateState.ReadyToInstall(info, targetFile)
                    postReadyNotification(info)
                    return@launch
                }
                download(info)
            } catch (e: Exception) {
                Log.e(TAG, "Update check failed", e)
                failedPhase = FailedPhase.CHECK
                _updateState.value = UpdateState.Error(e.message ?: "Failed to check for updates")
            }
        }
    }

    fun cancelDownload() {
        val info = (_updateState.value as? UpdateState.Downloading)?.info ?: lastDownloadInfo ?: _latestInfo.value
        downloadCancelledByUser = true
        try { activeCall?.cancel() } catch (_: Exception) {}
        downloadJob?.cancel()
        downloadJob = null
        activeCall = null
        if (info != null && _updateState.value is UpdateState.Downloading) {
            _updateState.value = UpdateState.Available(info)
        }
    }

    fun retry() {
        val cur = _updateState.value
        if (cur is UpdateState.Error && cur.installInfo != null && cur.installFile != null && cur.installFile.exists()) {
            install()
            return
        }
        val dlInfo = lastDownloadInfo
        if (failedPhase == FailedPhase.DOWNLOAD && dlInfo != null) {
            download(dlInfo)
            return
        }
        checkForUpdates(isManual = true)
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
    }

    fun openUnknownSourcesSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun download(info: UpdateInfo) {
        if (_updateState.value is UpdateState.Downloading || _updateState.value is UpdateState.Installing) {
            return
        }
        _latestInfo.value = info
        lastDownloadInfo = info
        failedPhase = FailedPhase.DOWNLOAD
        downloadCancelledByUser = false
        downloadJob?.cancel()
        downloadJob = scope.launch(Dispatchers.IO) {
            val updatesDir = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
            if (!updatesDir.exists()) updatesDir.mkdirs()

            val targetFinalName = "og-update-${info.latestVersion}.apk"
            val targetPartName = "og-update-${info.latestVersion}.apk.part"
            val targetFinalFile = File(updatesDir, targetFinalName)
            val targetPartFile = File(updatesDir, targetPartName)

            // Delete older update files first
            updatesDir.listFiles()?.forEach { file ->
                if (file.name != targetPartName && file.name != targetFinalName) {
                    try { file.delete() } catch (_: Exception) {}
                }
            }

            // Check if final file already exists and valid
            if (targetFinalFile.exists()) {
                val err = verifyApkFile(info, targetFinalFile)
                if (err == null) {
                    lastReadyInstall = Pair(info, targetFinalFile)
                    _updateState.value = UpdateState.ReadyToInstall(info, targetFinalFile)
                    postReadyNotification(info)
                    return@launch
                } else {
                    targetFinalFile.delete()
                }
            }

            val existingBytes = if (targetPartFile.exists()) targetPartFile.length() else 0L
            val initialTotal = info.apkSize.coerceAtLeast(0L)
            val initialProg = if (initialTotal > 0L) (existingBytes.toFloat() / initialTotal).coerceIn(0f, 1f) else 0f
            _updateState.value = UpdateState.Downloading(info, initialProg, existingBytes, initialTotal)

            try {
                val requestBuilder = Request.Builder().url(info.downloadUrl)
                if (existingBytes > 0) {
                    requestBuilder.header("Range", "bytes=$existingBytes-")
                }
                val request = requestBuilder.build()
                val call = httpClient.newCall(request)
                activeCall = call
                val response = call.execute()

                if (response.code == 416) {
                    response.close()
                    targetPartFile.delete()
                    val retryRequest = Request.Builder().url(info.downloadUrl).build()
                    val retryCall = httpClient.newCall(retryRequest)
                    activeCall = retryCall
                    val retryResponse = retryCall.execute()
                    handleDownloadStream(info, retryResponse, targetPartFile, targetFinalFile, 0L)
                } else if (!response.isSuccessful && response.code != 206) {
                    response.close()
                    throw IOException("HTTP error ${response.code}: ${response.message}")
                } else {
                    handleDownloadStream(info, response, targetPartFile, targetFinalFile, existingBytes)
                }
            } catch (ce: CancellationException) {
                if (_updateState.value is UpdateState.Downloading || downloadCancelledByUser) {
                    _updateState.value = UpdateState.Available(info)
                }
            } catch (e: Exception) {
                if (downloadCancelledByUser) {
                    _updateState.value = UpdateState.Available(info)
                } else {
                    Log.e(TAG, "Download error", e)
                    failedPhase = FailedPhase.DOWNLOAD
                    _updateState.value = UpdateState.Error(e.message ?: "Download failed", isDownloadFailure = true)
                }
            } finally {
                activeCall = null
            }
        }
    }

    private suspend fun handleDownloadStream(
        info: UpdateInfo,
        response: okhttp3.Response,
        partFile: File,
        finalFile: File,
        existingBytes: Long
    ) {
        val append = (response.code == 206)
        val body = response.body ?: throw IOException("Empty response body")
        val contentLength = body.contentLength()
        val totalBytes = if (append) {
            existingBytes + (if (contentLength > 0) contentLength else 0L)
        } else {
            if (contentLength > 0) contentLength else info.apkSize
        }

        var downloadedBytes = if (append) existingBytes else 0L
        val inputStream = body.byteStream()
        val outputStream = FileOutputStream(partFile, append)
        val buffer = ByteArray(8192)
        var lastReportTime = 0L

        response.use {
            inputStream.use { input ->
                outputStream.use { output ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        if (downloadCancelledByUser) throw CancellationException("Cancelled")
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportTime > 120L || (totalBytes > 0 && downloadedBytes >= totalBytes)) {
                            lastReportTime = now
                            val progress = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
                            _updateState.value = UpdateState.Downloading(info, progress, downloadedBytes, totalBytes)
                        }
                    }
                    output.flush()
                }
            }
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            throw IOException("Failed to rename temporary download to final APK")
        }

        // Verification before ReadyToInstall
        val verificationError = verifyApkFile(info, finalFile)
        if (verificationError != null) {
            finalFile.delete()
            failedPhase = FailedPhase.DOWNLOAD
            _updateState.value = UpdateState.Error(verificationError, isDownloadFailure = true)
            return
        }

        lastReadyInstall = Pair(info, finalFile)
        _updateState.value = UpdateState.ReadyToInstall(info, finalFile)
        postReadyNotification(info)
    }

    internal fun verifyApkFile(info: UpdateInfo, file: File): String? {
        if (!file.exists()) return "File does not exist"

        // 1. Length == asset size (when known)
        if (info.apkSize > 0 && file.length() != info.apkSize) {
            return "Downloaded file size mismatch (${file.length()} != ${info.apkSize})"
        }

        // 2. PackageManager.getPackageArchiveInfo
        val pm = context.packageManager
        val archiveInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } catch (e: Exception) {
            null
        } ?: return "Corrupt or invalid APK package archive"

        // Check packageName equals ours
        if (archiveInfo.packageName != context.packageName) {
            return "Package name mismatch (${archiveInfo.packageName} != ${context.packageName})"
        }

        // Check versionCode is higher than installed one
        val currentVersionCode = try {
            val installed = pm.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) installed.longVersionCode
            else @Suppress("DEPRECATION") installed.versionCode.toLong()
        } catch (e: Exception) {
            0L
        }

        val newVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }

        if (newVersionCode <= currentVersionCode) {
            return "Downloaded version code ($newVersionCode) is not newer than installed ($currentVersionCode)"
        }

        // Check signing certificate equals the installed app's certificate
        val installedInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } catch (e: Exception) {
            null
        } ?: return "Unable to inspect installed package certificate"

        val installedCerts = getSignatures(installedInfo)
        val archiveCerts = getSignatures(archiveInfo)

        if (installedCerts.isEmpty() || archiveCerts.isEmpty()) {
            return "Unable to read signing certificates"
        }

        val certMatches = installedCerts.any { inst ->
            archiveCerts.any { arch -> inst.contentEquals(arch) }
        }

        if (!certMatches) {
            return ERROR_INCOMPATIBLE_SIGNING_KEY
        }

        return null
    }

    private fun getSignatures(packageInfo: PackageInfo): List<ByteArray> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = packageInfo.signingInfo ?: return emptyList()
            val signers = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            return signers?.map { it.toByteArray() } ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            return packageInfo.signatures?.map { it.toByteArray() } ?: emptyList()
        }
    }

    fun install() {
        val current = _updateState.value
        val (info, file) = when (current) {
            is UpdateState.ReadyToInstall -> Pair(current.info, current.file)
            is UpdateState.Error -> {
                val retryInfo = current.installInfo
                val retryFile = current.installFile
                if (retryInfo != null && retryFile != null && retryFile.exists()) {
                    Pair(retryInfo, retryFile)
                } else {
                    return
                }
            }
            else -> return
        }
        lastReadyInstall = Pair(info, file)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        context,
                        "Allow installs from this app, then tap Install again",
                        Toast.LENGTH_LONG
                    ).show()
                }
                return
            }
        }

        _updateState.value = UpdateState.Installing

        scope.launch(Dispatchers.IO) {
            try {
                val packageInstaller = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }

                val sessionId = packageInstaller.createSession(params)
                val session = packageInstaller.openSession(sessionId)

                session.use { s ->
                    file.inputStream().use { input ->
                        s.openWrite("package", 0, file.length()).use { output ->
                            input.copyTo(output)
                            s.fsync(output)
                        }
                    }

                    val intent = Intent(context, InstallResultReceiver::class.java).apply {
                        setPackage(context.packageName)
                        putExtra("apk_path", file.absolutePath)
                    }
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pendingIntent = PendingIntent.getBroadcast(context, sessionId, intent, flags)
                    s.commit(pendingIntent.intentSender)
                }
            } catch (e: Exception) {
                Log.e(TAG, "PackageInstaller session error", e)
                val friendly = mapInstallErrorMessage(PackageInstaller.STATUS_FAILURE, e.message)
                _updateState.value = UpdateState.Error(friendly, info, file)
            }
        }
    }

    fun onInstallSuccess() {
        lastReadyInstall = null
        _updateState.value = UpdateState.UpToDate
    }

    fun onInstallError(message: String) {
        onInstallError(PackageInstaller.STATUS_FAILURE, message)
    }

    fun onInstallError(status: Int, statusMessage: String?) {
        val friendly = mapInstallErrorMessage(status, statusMessage)
        val current = _updateState.value
        val (retryInfo, retryFile) = when {
            current is UpdateState.ReadyToInstall -> Pair(current.info, current.file)
            current is UpdateState.Error && current.installInfo != null && current.installFile != null ->
                Pair(current.installInfo, current.installFile)
            else -> lastReadyInstall ?: Pair(null, null)
        }
        val validFile = retryFile?.takeIf { it.exists() }
        _updateState.value = UpdateState.Error(
            message = friendly,
            installInfo = if (validFile != null) retryInfo else null,
            installFile = validFile
        )
    }

    private fun postReadyNotification(info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissionCheck = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            if (permissionCheck != PackageManager.PERMISSION_GRANTED) {
                return
            }
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_music)
            .setContentTitle("OG Music Player update")
            .setContentText("Update v${info.latestVersion} ready, tap to install")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission missing", e)
        }
    }

    private fun isNetworkUnmetered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val notMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return hasInternet && notMetered
    }
}
