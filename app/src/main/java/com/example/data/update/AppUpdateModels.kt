package com.example.data.update

data class InstalledAppVersion(
    val packageName: String,
    val versionCode: Long,
    val versionName: String
)

data class GitHubReleaseInfo(
    val versionName: String,
    val tagName: String,
    val releaseNotes: String?,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: GitHubReleaseInfo) : UpdateCheckResult
    data class UpToDate(val latestVersionName: String?) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

sealed interface UpdateUiState {
    data object Hidden : UpdateUiState
    data object Checking : UpdateUiState

    data class Available(
        val release: GitHubReleaseInfo,
        val installedVersionName: String
    ) : UpdateUiState

    data class Downloading(
        val release: GitHubReleaseInfo,
        val progress: Float?,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : UpdateUiState

    data class ReadyToInstall(
        val release: GitHubReleaseInfo,
        val apkFilePath: String,
        val needsPermissionGrant: Boolean = false
    ) : UpdateUiState

    data class UpToDate(
        val installedVersionName: String
    ) : UpdateUiState

    data class Error(
        val message: String,
        val release: GitHubReleaseInfo? = null,
        val visibleInInbox: Boolean = false
    ) : UpdateUiState
}
