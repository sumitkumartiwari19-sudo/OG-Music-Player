package com.skt.music.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.skt.music.di.ServiceLocator
import java.io.File

class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            ?: "Installation failed with status code $status"
        val apkPath = intent.getStringExtra("apk_path")
        val updateManager = ServiceLocator.provideAppUpdateManager(context)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmationIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmationIntent != null) {
                    confirmationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirmationIntent)
                } else {
                    updateManager.onInstallError("Confirmation dialog could not be launched")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                if (apkPath != null) {
                    try {
                        File(apkPath).delete()
                    } catch (e: Exception) {
                        Log.w("InstallResultReceiver", "Failed to delete APK after success", e)
                    }
                }
                updateManager.onInstallSuccess()
            }
            else -> {
                updateManager.onInstallError(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: message)
            }
        }
    }
}
