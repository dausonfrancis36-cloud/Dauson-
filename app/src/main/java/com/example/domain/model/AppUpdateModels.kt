package com.example.domain.model

data class InstalledAppInfo(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingSha256Digests: Set<String>
)

data class RemoteReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val versionCode: Long,
    val versionName: String,
    val releaseNotes: String,
    val publishedAt: String,
    val htmlUrl: String,
    val apkDownloadUrl: String,
    val apkAssetName: String,
    val apkSizeBytes: Long,
    val metadataDownloadUrl: String? = null,
    val expectedSha256: String? = null,
    val expectedSigningCertSha256: String? = null,
    val minSdkVersion: Int = 24
)

data class AppUpdatePreferences(
    val autoCheckEnabled: Boolean = true,
    val lastCheckedAtMillis: Long = 0L,
    val remindLaterUntilMillis: Long = 0L,
    val snoozedVersionCode: Long = 0L,
    val latestKnownVersionCode: Long = 0L,
    val latestKnownVersionName: String? = null
)

enum class UpdateErrorReason {
    NO_INTERNET,
    GITHUB_UNAVAILABLE,
    RATE_LIMITED,
    NO_STABLE_RELEASE,
    INVALID_METADATA,
    UNTRUSTED_SOURCE,
    DOWNLOAD_INTERRUPTED,
    INSUFFICIENT_STORAGE,
    INVALID_APK,
    PACKAGE_MISMATCH,
    SIGNATURE_MISMATCH,
    DOWNGRADE_REJECTED,
    INSTALL_PERMISSION_REQUIRED,
    INSTALL_CANCELLED,
    INSTALL_FAILED
}

sealed interface UpdateCheckResult {
    data class UpdateAvailable(
        val release: RemoteReleaseInfo,
        val installed: InstalledAppInfo
    ) : UpdateCheckResult

    data class UpToDate(
        val installed: InstalledAppInfo,
        val latestVersionName: String?,
        val checkedAtMillis: Long
    ) : UpdateCheckResult

    data class Error(
        val reason: UpdateErrorReason,
        val message: String
    ) : UpdateCheckResult
}

sealed interface UpdateUiStatus {
    data object Idle : UpdateUiStatus
    data object Checking : UpdateUiStatus

    data class UpToDate(
        val installed: InstalledAppInfo,
        val checkedAtMillis: Long,
        val message: String = "You are using the latest version of Dauson SMS."
    ) : UpdateUiStatus

    data class UpdateAvailable(
        val release: RemoteReleaseInfo,
        val installed: InstalledAppInfo,
        val dismissedForNow: Boolean = false
    ) : UpdateUiStatus

    data class Downloading(
        val release: RemoteReleaseInfo,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressPercent: Int?
    ) : UpdateUiStatus

    data class Verifying(
        val release: RemoteReleaseInfo
    ) : UpdateUiStatus

    data class ReadyToInstall(
        val release: RemoteReleaseInfo,
        val apkFilePath: String,
        val permissionRequired: Boolean
    ) : UpdateUiStatus

    data class InstallerLaunched(
        val release: RemoteReleaseInfo,
        val apkFilePath: String
    ) : UpdateUiStatus

    data class Failed(
        val reason: UpdateErrorReason,
        val message: String,
        val release: RemoteReleaseInfo? = null,
        val canRetryDownload: Boolean = false
    ) : UpdateUiStatus
}
