package com.example.platform.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.update.InstalledAppVersion
import com.example.data.update.VersionComparator
import java.io.File
import java.security.MessageDigest

sealed interface ApkVerificationResult {
    data class Valid(val apkFile: File, val versionName: String, val versionCode: Long) : ApkVerificationResult
    data class Invalid(val reason: String) : ApkVerificationResult
}

interface UpdateInstaller {
    fun getInstalledVersion(): InstalledAppVersion
    fun updateDestinationFile(): File
    fun verifyDownloadedApk(apkFile: File): ApkVerificationResult
    fun canRequestPackageInstalls(): Boolean
    fun createUnknownSourcesIntent(): Intent
    fun createInstallIntent(apkFile: File): Intent
}

class ApkUpdateInstaller(private val context: Context) : UpdateInstaller {

    override fun getInstalledVersion(): InstalledAppVersion {
        val pkgName = context.packageName
        val info = getInstalledPackageInfo()
        val versionCode = info?.let { extractVersionCode(it) } ?: BuildConfig.VERSION_CODE.toLong()
        val versionName = info?.versionName?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
        return InstalledAppVersion(
            packageName = pkgName,
            versionCode = versionCode,
            versionName = versionName
        )
    }

    override fun updateDestinationFile(): File {
        val dir = File(context.filesDir, "updates")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, "dauson-sms-update.apk")
    }

    override fun verifyDownloadedApk(apkFile: File): ApkVerificationResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return ApkVerificationResult.Invalid("Downloaded update file is missing or empty.")
        }

        val archiveInfo = getArchivePackageInfo(apkFile)
            ?: return ApkVerificationResult.Invalid("Downloaded file is not a valid Android APK.")

        val installed = getInstalledVersion()

        if (archiveInfo.packageName != installed.packageName) {
            return ApkVerificationResult.Invalid(
                "APK package (${archiveInfo.packageName}) does not match Dauson SMS."
            )
        }

        val archiveMinSdk = archiveInfo.applicationInfo?.minSdkVersion ?: 1
        if (archiveMinSdk > Build.VERSION.SDK_INT) {
            return ApkVerificationResult.Invalid(
                "This update requires Android API $archiveMinSdk or newer."
            )
        }

        val archiveVersionCode = extractVersionCode(archiveInfo)
        val archiveVersionName = archiveInfo.versionName?.takeIf { it.isNotBlank() } ?: ""

        val isCompatibleNewer = when {
            archiveVersionCode > installed.versionCode -> true
            archiveVersionCode < installed.versionCode -> false
            else -> archiveVersionName.isNotBlank() &&
                VersionComparator.isNewer(archiveVersionName, installed.versionName)
        }
        if (!isCompatibleNewer) {
            return ApkVerificationResult.Invalid(
                "Downloaded APK is not a newer version than v${installed.versionName}."
            )
        }

        val installedCerts = extractSignatureDigests(getInstalledPackageInfo())
        val archiveCerts = extractSignatureDigests(archiveInfo)
        if (installedCerts.isNotEmpty()) {
            if (archiveCerts.isEmpty() || installedCerts.intersect(archiveCerts).isEmpty()) {
                return ApkVerificationResult.Invalid(
                    "APK signing certificate does not match the installed Dauson SMS app."
                )
            }
        }

        return ApkVerificationResult.Valid(
            apkFile = apkFile,
            versionName = archiveVersionName.ifBlank { installed.versionName },
            versionCode = archiveVersionCode
        )
    }

    override fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    override fun createUnknownSourcesIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    override fun createInstallIntent(apkFile: File): Intent {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPackageInfo(): PackageInfo? {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(apkFile: File): PackageInfo? {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractVersionCode(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSignatureDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val signatures: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } else {
                info.signatures
            }
        } else {
            info.signatures
        }
        return signatures?.map { sig -> sha256Hex(sig.toByteArray()) }?.toSet() ?: emptySet()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
