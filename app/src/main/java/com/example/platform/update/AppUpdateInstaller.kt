package com.example.platform.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.domain.model.UpdateErrorReason
import java.io.File

interface ApkInstaller {
    fun canRequestPackageInstalls(): Boolean
    fun createUnknownSourcesSettingsIntent(): Intent
    fun createInstallApkIntent(apkFile: File): Intent?
    fun interpretInstallerActivityResult(resultCode: Int, data: Intent?): UpdateErrorReason?
}

class AndroidApkInstaller(private val context: Context) : ApkInstaller {

    override fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    override fun createUnknownSourcesSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }
    }

    override fun createInstallApkIntent(apkFile: File): Intent? {
        if (!apkFile.exists() || !apkFile.isFile) return null
        val contentUri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
        }.getOrNull() ?: return null

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, context.packageName)
        }
    }

    override fun interpretInstallerActivityResult(resultCode: Int, data: Intent?): UpdateErrorReason? {
        return when (resultCode) {
            Activity.RESULT_OK -> null
            Activity.RESULT_CANCELED -> UpdateErrorReason.INSTALL_CANCELLED
            else -> UpdateErrorReason.INSTALL_FAILED
        }
    }

    companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
