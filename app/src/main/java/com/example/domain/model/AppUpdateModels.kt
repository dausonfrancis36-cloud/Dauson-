package com.example.domain.model

import java.io.File

data class AppUpdateRelease(
    val tagName: String,
    val versionName: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val publishedAtIso: String?,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String? = null,
    val htmlUrl: String? = null
)

sealed class UpdateCheckResult {
    data object NotConfigured : UpdateCheckResult()
    data class UpToDate(val installedVersion: String, val latestTag: String?) : UpdateCheckResult()
    data class Available(val release: AppUpdateRelease) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

data class VerifiedApkInfo(
    val apkFile: File,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val sha256Hex: String,
    val signerSha256Digests: Set<String>
)

sealed class ApkVerificationResult {
    data class Valid(val info: VerifiedApkInfo) : ApkVerificationResult()
    data class Invalid(val reason: String) : ApkVerificationResult()
}

sealed class UpdateStatus {
    data object Idle : UpdateStatus()
    data object NotConfigured : UpdateStatus()
    data object Checking : UpdateStatus()
    data class UpToDate(val installedVersion: String) : UpdateStatus()
    data class UpdateAvailable(
        val release: AppUpdateRelease,
        val isOfflineCached: Boolean = false
    ) : UpdateStatus()
    data class Downloading(
        val release: AppUpdateRelease,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : UpdateStatus() {
        val progressFraction: Float?
            get() = if (totalBytes > 0L) {
                (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
    }
    data class Verifying(val release: AppUpdateRelease) : UpdateStatus()
    data class ReadyToInstall(
        val release: AppUpdateRelease,
        val verifiedInfo: VerifiedApkInfo
    ) : UpdateStatus()
    data class PermissionRequired(
        val release: AppUpdateRelease,
        val verifiedInfo: VerifiedApkInfo
    ) : UpdateStatus()
    data class Installing(
        val release: AppUpdateRelease,
        val verifiedInfo: VerifiedApkInfo
    ) : UpdateStatus()
    data class Error(
        val message: String,
        val release: AppUpdateRelease? = null
    ) : UpdateStatus()

    val activeRelease: AppUpdateRelease?
        get() = when (this) {
            is UpdateAvailable -> release
            is Downloading -> release
            is Verifying -> release
            is ReadyToInstall -> release
            is PermissionRequired -> release
            is Installing -> release
            is Error -> release
            else -> null
        }

    val showsAvailableIndicator: Boolean
        get() = when (this) {
            is UpdateAvailable,
            is Downloading,
            is Verifying,
            is ReadyToInstall,
            is PermissionRequired,
            is Installing -> true
            is Error -> release != null
            else -> false
        }
}
