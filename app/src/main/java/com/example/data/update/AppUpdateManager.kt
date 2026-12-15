package com.example.data.update

import android.content.Context
import android.content.Intent
import com.example.data.preferences.UserPreferencesRepository
import com.example.domain.model.AppUpdatePreferences
import com.example.domain.model.InstalledAppInfo
import com.example.domain.model.RemoteReleaseInfo
import com.example.domain.model.UpdateCheckResult
import com.example.domain.model.UpdateErrorReason
import com.example.domain.model.UpdateUiStatus
import com.example.platform.update.AndroidApkInstaller
import com.example.platform.update.AndroidApkVerifier
import com.example.platform.update.ApkInstaller
import com.example.platform.update.ApkVerificationResult
import com.example.platform.update.PackageApkVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

sealed interface UpdateLaunchAction {
    data class OpenUnknownSourcesSettings(val intent: Intent) : UpdateLaunchAction
    data class LaunchPackageInstaller(val intent: Intent, val apkFilePath: String) : UpdateLaunchAction
}

class AppUpdateManager(
    private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val releaseClient: ReleaseClient = GitHubReleaseClient(context),
    private val apkVerifier: PackageApkVerifier = AndroidApkVerifier(context),
    private val apkInstaller: ApkInstaller = AndroidApkInstaller(context),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {

    val installedAppInfo: InstalledAppInfo = apkVerifier.getInstalledAppInfo()

    val updatePreferences: Flow<AppUpdatePreferences> = preferencesRepository.appUpdatePreferences

    private val _status = MutableStateFlow<UpdateUiStatus>(UpdateUiStatus.Idle)
    val status: StateFlow<UpdateUiStatus> = _status.asStateFlow()

    private val _launchActions = MutableSharedFlow<UpdateLaunchAction>(extraBufferCapacity = 4)
    val launchActions: Flow<UpdateLaunchAction> = _launchActions.asSharedFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: Flow<String> = _events.asSharedFlow()

    private var activeCheckJob: Job? = null
    private var activeDownloadJob: Job? = null
    private var pendingAutoInstallAfterPermissionGrant = false

    fun updatesDirectory(): File = File(context.filesDir, UPDATES_FOLDER_NAME)

    fun checkIfAutoCheckDue() {
        scope.launch {
            val current = _status.value
            if (current is UpdateUiStatus.Checking ||
                current is UpdateUiStatus.Downloading ||
                current is UpdateUiStatus.Verifying ||
                current is UpdateUiStatus.ReadyToInstall ||
                current is UpdateUiStatus.InstallerLaunched
            ) {
                return@launch
            }
            val prefs = preferencesRepository.appUpdatePreferences.first()
            if (!prefs.autoCheckEnabled) return@launch
            val elapsed = clock() - prefs.lastCheckedAtMillis
            if (prefs.lastCheckedAtMillis > 0L && elapsed in 0L until AUTO_CHECK_INTERVAL_MILLIS) {
                return@launch
            }
            checkForUpdatesInternal(manual = false)
        }
    }

    fun checkForUpdates(manual: Boolean = true) {
        val current = _status.value
        if (current is UpdateUiStatus.Downloading || current is UpdateUiStatus.Verifying) {
            return
        }
        if (activeCheckJob?.isActive == true) {
            return
        }
        activeCheckJob = scope.launch {
            checkForUpdatesInternal(manual = manual)
        }
    }

    private suspend fun checkForUpdatesInternal(manual: Boolean): UpdateCheckResult {
        val current = _status.value
        if (current is UpdateUiStatus.Downloading || current is UpdateUiStatus.Verifying) {
            return UpdateCheckResult.Error(
                reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                message = "An update download is already in progress."
            )
        }

        _status.value = UpdateUiStatus.Checking
        val now = clock()
        val prefs = preferencesRepository.appUpdatePreferences.first()

        return when (val fetched = releaseClient.fetchLatestRelease()) {
            is RemoteReleaseFetchResult.Error -> {
                if (manual) {
                    _status.value = UpdateUiStatus.Failed(
                        reason = fetched.reason,
                        message = fetched.message,
                        release = null,
                        canRetryDownload = false
                    )
                } else {
                    // Do not disrupt offline SMS users on background checks.
                    _status.value = UpdateUiStatus.Idle
                }
                UpdateCheckResult.Error(fetched.reason, fetched.message)
            }

            is RemoteReleaseFetchResult.Success -> {
                val release = fetched.release
                preferencesRepository.recordUpdateCheck(
                    checkedAtMillis = now,
                    latestKnownVersionCode = release.versionCode,
                    latestKnownVersionName = release.versionName
                )

                val latestInstalled = apkVerifier.getInstalledAppInfo()
                if (release.versionCode > latestInstalled.versionCode) {
                    val isSnoozed = !manual &&
                        prefs.snoozedVersionCode == release.versionCode &&
                        now < prefs.remindLaterUntilMillis
                    _status.value = UpdateUiStatus.UpdateAvailable(
                        release = release,
                        installed = latestInstalled,
                        dismissedForNow = isSnoozed
                    )
                    UpdateCheckResult.UpdateAvailable(release = release, installed = latestInstalled)
                } else {
                    preferencesRepository.clearUpdateSnooze()
                    _status.value = UpdateUiStatus.UpToDate(
                        installed = latestInstalled,
                        checkedAtMillis = now,
                        message = UP_TO_DATE_MESSAGE
                    )
                    UpdateCheckResult.UpToDate(
                        installed = latestInstalled,
                        latestVersionName = release.versionName,
                        checkedAtMillis = now
                    )
                }
            }
        }
    }

    fun startDownloadAndInstall(releaseOverride: RemoteReleaseInfo? = null) {
        val targetRelease = releaseOverride ?: extractReleaseFromStatus(_status.value) ?: return
        if (activeDownloadJob?.isActive == true) return

        activeDownloadJob = scope.launch {
            downloadVerifyAndPrepareInstall(targetRelease)
        }
    }

    private suspend fun downloadVerifyAndPrepareInstall(release: RemoteReleaseInfo) {
        val dir = updatesDirectory()
        if (!dir.exists()) {
            dir.mkdirs()
        }

        val cachedApk = GitHubReleaseClient.apkFileForVersion(dir, release.versionCode)
        if (cachedApk.exists() && cachedApk.length() > 0L) {
            _status.value = UpdateUiStatus.Verifying(release)
            val cachedResult = apkVerifier.verifyDownloadedApk(
                apkFile = cachedApk,
                expectedVersionCode = release.versionCode,
                expectedSha256 = release.expectedSha256,
                expectedSigningCertSha256 = release.expectedSigningCertSha256
            )
            if (cachedResult is ApkVerificationResult.Valid) {
                GitHubReleaseClient.cleanupStaleUpdateFiles(dir, keepFileName = cachedApk.name)
                transitionToReadyAndTriggerInstall(release, cachedApk)
                return
            } else {
                cachedApk.delete()
            }
        }

        _status.value = UpdateUiStatus.Downloading(
            release = release,
            bytesDownloaded = 0L,
            totalBytes = release.apkSizeBytes,
            progressPercent = if (release.apkSizeBytes > 0L) 0 else null
        )

        val downloadResult = try {
            releaseClient.downloadApk(
                release = release,
                targetDir = dir,
                onProgress = { downloaded, total ->
                    val resolvedTotal = if (total > 0L) total else release.apkSizeBytes
                    val pct = if (resolvedTotal > 0L) {
                        ((downloaded * 100L) / resolvedTotal).toInt().coerceIn(0, 100)
                    } else {
                        null
                    }
                    _status.value = UpdateUiStatus.Downloading(
                        release = release,
                        bytesDownloaded = downloaded,
                        totalBytes = resolvedTotal,
                        progressPercent = pct
                    )
                }
            )
        } catch (cancel: CancellationException) {
            val installed = apkVerifier.getInstalledAppInfo()
            _status.value = UpdateUiStatus.UpdateAvailable(
                release = release,
                installed = installed,
                dismissedForNow = false
            )
            throw cancel
        }

        when (downloadResult) {
            is ApkDownloadResult.Error -> {
                _status.value = UpdateUiStatus.Failed(
                    reason = downloadResult.reason,
                    message = downloadResult.message,
                    release = release,
                    canRetryDownload = true
                )
            }

            is ApkDownloadResult.Success -> {
                _status.value = UpdateUiStatus.Verifying(release)
                when (
                    val verified = apkVerifier.verifyDownloadedApk(
                        apkFile = downloadResult.file,
                        expectedVersionCode = release.versionCode,
                        expectedSha256 = release.expectedSha256,
                        expectedSigningCertSha256 = release.expectedSigningCertSha256
                    )
                ) {
                    is ApkVerificationResult.Invalid -> {
                        downloadResult.file.delete()
                        _status.value = UpdateUiStatus.Failed(
                            reason = verified.reason,
                            message = verified.message,
                            release = release,
                            canRetryDownload = verified.reason == UpdateErrorReason.INVALID_APK
                        )
                    }

                    is ApkVerificationResult.Valid -> {
                        transitionToReadyAndTriggerInstall(release, verified.apkFile)
                    }
                }
            }
        }
    }

    private suspend fun transitionToReadyAndTriggerInstall(
        release: RemoteReleaseInfo,
        apkFile: File
    ) {
        val canInstall = apkInstaller.canRequestPackageInstalls()
        _status.value = UpdateUiStatus.ReadyToInstall(
            release = release,
            apkFilePath = apkFile.absolutePath,
            permissionRequired = !canInstall
        )
        launchInstallFlow(release, apkFile)
    }

    fun installPreparedApk() {
        val current = _status.value
        val (release, path) = when (current) {
            is UpdateUiStatus.ReadyToInstall -> current.release to current.apkFilePath
            is UpdateUiStatus.Failed -> {
                val rel = current.release ?: return
                val cached = GitHubReleaseClient.apkFileForVersion(updatesDirectory(), rel.versionCode)
                if (!cached.exists()) {
                    startDownloadAndInstall(rel)
                    return
                }
                rel to cached.absolutePath
            }
            else -> return
        }
        val apkFile = File(path)
        if (!apkFile.exists()) {
            startDownloadAndInstall(release)
            return
        }
        scope.launch {
            launchInstallFlow(release, apkFile)
        }
    }

    private suspend fun launchInstallFlow(release: RemoteReleaseInfo, apkFile: File) {
        if (!apkInstaller.canRequestPackageInstalls()) {
            pendingAutoInstallAfterPermissionGrant = true
            _status.value = UpdateUiStatus.ReadyToInstall(
                release = release,
                apkFilePath = apkFile.absolutePath,
                permissionRequired = true
            )
            _launchActions.emit(
                UpdateLaunchAction.OpenUnknownSourcesSettings(
                    apkInstaller.createUnknownSourcesSettingsIntent()
                )
            )
            return
        }

        val intent = apkInstaller.createInstallApkIntent(apkFile)
        if (intent == null) {
            _status.value = UpdateUiStatus.Failed(
                reason = UpdateErrorReason.INSTALL_FAILED,
                message = "Could not prepare system installer URI for the update APK.",
                release = release,
                canRetryDownload = true
            )
            return
        }

        pendingAutoInstallAfterPermissionGrant = false
        _status.value = UpdateUiStatus.InstallerLaunched(
            release = release,
            apkFilePath = apkFile.absolutePath
        )
        _launchActions.emit(
            UpdateLaunchAction.LaunchPackageInstaller(
                intent = intent,
                apkFilePath = apkFile.absolutePath
            )
        )
    }

    fun onInstallPermissionReturned() {
        val current = _status.value
        val (release, apkPath) = when (current) {
            is UpdateUiStatus.ReadyToInstall -> current.release to current.apkFilePath
            is UpdateUiStatus.Failed -> {
                val rel = current.release ?: return
                val cached = GitHubReleaseClient.apkFileForVersion(updatesDirectory(), rel.versionCode)
                if (!cached.exists()) return
                rel to cached.absolutePath
            }
            else -> return
        }

        val granted = apkInstaller.canRequestPackageInstalls()
        _status.value = UpdateUiStatus.ReadyToInstall(
            release = release,
            apkFilePath = apkPath,
            permissionRequired = !granted
        )
        if (granted && pendingAutoInstallAfterPermissionGrant) {
            pendingAutoInstallAfterPermissionGrant = false
            scope.launch {
                val file = File(apkPath)
                if (file.exists()) {
                    launchInstallFlow(release, file)
                }
            }
        } else if (!granted) {
            pendingAutoInstallAfterPermissionGrant = false
            _events.tryEmit("Allow \"Install unknown apps\" for Dauson SMS to complete the update.")
        }
    }

    fun onInstallerActivityResult(resultCode: Int, data: Intent?) {
        val current = _status.value
        val (release, apkPath) = when (current) {
            is UpdateUiStatus.InstallerLaunched -> current.release to current.apkFilePath
            is UpdateUiStatus.ReadyToInstall -> current.release to current.apkFilePath
            else -> return
        }
        val reason = apkInstaller.interpretInstallerActivityResult(resultCode, data)
        if (reason == null) {
            _events.tryEmit("Update installer completed.")
            return
        }
        val message = when (reason) {
            UpdateErrorReason.INSTALL_CANCELLED ->
                "Installation was cancelled. The verified update is still ready when you want to install it."
            else ->
                "Android package installer could not complete the update. Make sure the release uses the same Dauson SMS signing key and tap Install Update to retry."
        }
        _status.value = UpdateUiStatus.ReadyToInstall(
            release = release,
            apkFilePath = apkPath,
            permissionRequired = !apkInstaller.canRequestPackageInstalls()
        )
        _events.tryEmit(message)
    }

    fun cancelDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
    }

    fun snoozeUpdateLater() {
        val current = _status.value
        val available = current as? UpdateUiStatus.UpdateAvailable ?: return
        _status.value = available.copy(dismissedForNow = true)
        scope.launch {
            preferencesRepository.snoozeUpdateReminder(
                versionCode = available.release.versionCode,
                remindLaterUntilMillis = clock() + REMIND_LATER_DURATION_MILLIS
            )
        }
    }

    fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        scope.launch {
            preferencesRepository.setAutoUpdateCheckEnabled(enabled)
        }
    }

    fun dismissFailure() {
        val failed = _status.value as? UpdateUiStatus.Failed ?: return
        val release = failed.release
        if (release != null) {
            _status.value = UpdateUiStatus.UpdateAvailable(
                release = release,
                installed = apkVerifier.getInstalledAppInfo(),
                dismissedForNow = false
            )
        } else {
            _status.value = UpdateUiStatus.Idle
        }
    }

    private fun extractReleaseFromStatus(status: UpdateUiStatus): RemoteReleaseInfo? {
        return when (status) {
            is UpdateUiStatus.UpdateAvailable -> status.release
            is UpdateUiStatus.ReadyToInstall -> status.release
            is UpdateUiStatus.Failed -> status.release
            is UpdateUiStatus.Downloading -> status.release
            is UpdateUiStatus.Verifying -> status.release
            is UpdateUiStatus.InstallerLaunched -> status.release
            else -> null
        }
    }

    companion object {
        const val UPDATES_FOLDER_NAME = "app_updates"
        const val AUTO_CHECK_INTERVAL_MILLIS = 12L * 60L * 60L * 1000L
        const val REMIND_LATER_DURATION_MILLIS = 24L * 60L * 60L * 1000L
        const val UP_TO_DATE_MESSAGE = "You are using the latest version of Dauson SMS."
    }
}
