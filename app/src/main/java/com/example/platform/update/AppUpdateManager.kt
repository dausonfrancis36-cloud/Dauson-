package com.example.platform.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.domain.model.ApkVerificationResult
import com.example.domain.model.AppUpdateRelease
import com.example.domain.model.UpdateCheckResult
import com.example.domain.model.UpdateStatus
import com.example.domain.model.VerifiedApkInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AppUpdateManager(
    private val context: Context,
    private val repositorySlugProvider: () -> String = { BuildConfig.UPDATE_GITHUB_REPO },
    private val installedVersionProvider: () -> String = { BuildConfig.VERSION_NAME },
    private val canInstallChecker: (Context) -> Boolean = ::defaultCanRequestPackageInstalls,
    private val isOnlineChecker: (Context) -> Boolean = ::defaultIsOnline,
    private val updateStore: AppUpdateStore = AppUpdateStore(context),
    private val apkVerifierFn: (Context, File, String?) -> ApkVerificationResult = ApkVerifier::verifyDownloadedApk,
    private val releaseFetcherFn: ((apiUrl: String, installedVersion: String) -> UpdateCheckResult)? = null,
    private val downloaderFn: (suspend (AppUpdateRelease, File, File, (Long, Long) -> Unit) -> Result<File>)? = null
) {

    private val _status = MutableStateFlow<UpdateStatus>(
        updateStore.loadPendingRelease(installedVersionProvider())?.let { cached ->
            UpdateStatus.UpdateAvailable(cached, isOfflineCached = true)
        } ?: UpdateStatus.Idle
    )
    val status: StateFlow<UpdateStatus> = _status.asStateFlow()

    private var activeDownloadJob: Job? = null
    private var lastCheckedAtMillis: Long = 0L

    val installedVersionName: String
        get() = installedVersionProvider()

    val configuredRepository: String
        get() = repositorySlugProvider().trim()

    val isRepositoryConfigured: Boolean
        get() = UpdateVersionComparator.isValidRepoSlug(configuredRepository)

    suspend fun checkForUpdates(force: Boolean = false): UpdateCheckResult {
        val installed = installedVersionName
        val cachedRelease = updateStore.loadPendingRelease(installed)

        val repo = configuredRepository
        if (!UpdateVersionComparator.isValidRepoSlug(repo)) {
            if (cachedRelease != null) {
                _status.value = UpdateStatus.UpdateAvailable(cachedRelease, isOfflineCached = true)
                return UpdateCheckResult.Available(cachedRelease)
            }
            _status.value = UpdateStatus.NotConfigured
            return UpdateCheckResult.NotConfigured
        }

        val current = _status.value
        if (!force && (current is UpdateStatus.Downloading ||
                current is UpdateStatus.Verifying ||
                current is UpdateStatus.ReadyToInstall ||
                current is UpdateStatus.PermissionRequired)
        ) {
            return current.activeRelease?.let { UpdateCheckResult.Available(it) }
                ?: UpdateCheckResult.UpToDate(installed, null)
        }

        // Offline handling: preserve any previously detected update without showing errors,
        // and never show a false update notification if nothing was detected before.
        if (!isOnlineChecker(context)) {
            return if (cachedRelease != null) {
                _status.value = UpdateStatus.UpdateAvailable(cachedRelease, isOfflineCached = true)
                UpdateCheckResult.Available(cachedRelease)
            } else {
                if (current !is UpdateStatus.UpToDate) {
                    _status.value = UpdateStatus.Idle
                }
                UpdateCheckResult.Error("Offline. Connect to the internet to check for updates.")
            }
        }

        val now = System.currentTimeMillis()
        if (!force && lastCheckedAtMillis > 0L && (now - lastCheckedAtMillis) < CHECK_COOLDOWN_MS) {
            return when (current) {
                is UpdateStatus.UpdateAvailable -> UpdateCheckResult.Available(current.release)
                is UpdateStatus.UpToDate -> UpdateCheckResult.UpToDate(current.installedVersion, null)
                else -> cachedRelease?.let { UpdateCheckResult.Available(it) }
                    ?: UpdateCheckResult.UpToDate(installed, null)
            }
        }

        val apiUrl = UpdateVersionComparator.buildLatestReleaseApiUrl(repo)
            ?: run {
                _status.value = UpdateStatus.NotConfigured
                return UpdateCheckResult.NotConfigured
            }

        // Avoid flickering away a known update indicator while refreshing in the background
        if (cachedRelease == null) {
            _status.value = UpdateStatus.Checking
        }

        val result = withContext(Dispatchers.IO) {
            releaseFetcherFn?.invoke(apiUrl, installed) ?: fetchLatestRelease(apiUrl, installed)
        }

        when (result) {
            is UpdateCheckResult.NotConfigured -> {
                if (cachedRelease == null) {
                    _status.value = UpdateStatus.NotConfigured
                }
            }
            is UpdateCheckResult.UpToDate -> {
                lastCheckedAtMillis = System.currentTimeMillis()
                updateStore.clearPendingRelease()
                _status.value = UpdateStatus.UpToDate(result.installedVersion)
            }
            is UpdateCheckResult.Available -> {
                lastCheckedAtMillis = System.currentTimeMillis()
                updateStore.savePendingRelease(result.release)
                _status.value = UpdateStatus.UpdateAvailable(result.release, isOfflineCached = false)
            }
            is UpdateCheckResult.Error -> {
                // Keep previously detected update visible on transient network failures
                if (cachedRelease != null) {
                    _status.value = UpdateStatus.UpdateAvailable(cachedRelease, isOfflineCached = true)
                } else {
                    _status.value = UpdateStatus.Error(result.message)
                }
            }
        }
        return result
    }

    suspend fun downloadAndVerifyUpdate(release: AppUpdateRelease) {
        if (!UpdateVersionComparator.isAllowedGitHubDownloadUrl(release.apkDownloadUrl)) {
            _status.value = UpdateStatus.Error(
                message = "Update download blocked: URL is not an official HTTPS GitHub release host.",
                release = release
            )
            return
        }

        if (!isOnlineChecker(context)) {
            _status.value = UpdateStatus.Error(
                message = "Internet connection is required to download this update. Connect and tap Retry.",
                release = release
            )
            return
        }

        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        val safeToken = UpdateVersionComparator.sanitizeFileToken(release.tagName)
        val partFile = File(updatesDir, "dauson_sms_$safeToken.apk.part")
        val finalApk = File(updatesDir, "dauson_sms_$safeToken.apk")

        // Remove older cached APKs safely without touching app data
        cleanupStaleUpdates(updatesDir, keepFileName = finalApk.name)

        activeDownloadJob = currentCoroutineContext()[Job]
        _status.value = UpdateStatus.Downloading(
            release = release,
            bytesDownloaded = 0L,
            totalBytes = release.apkSizeBytes
        )

        val downloadResult = withContext(Dispatchers.IO) {
            val progressCallback: (Long, Long) -> Unit = { downloaded, total ->
                _status.value = UpdateStatus.Downloading(
                    release = release,
                    bytesDownloaded = downloaded,
                    totalBytes = total
                )
            }
            if (downloaderFn != null) {
                downloaderFn.invoke(release, partFile, finalApk, progressCallback)
            } else {
                downloadFileFromGitHub(
                    urlString = release.apkDownloadUrl,
                    expectedSizeBytes = release.apkSizeBytes,
                    partFile = partFile,
                    finalFile = finalApk,
                    onProgress = progressCallback
                )
            }
        }

        if (downloadResult.isFailure) {
            partFile.delete()
            finalApk.delete()
            val error = downloadResult.exceptionOrNull()
            if (error is CancellationException) {
                _status.value = UpdateStatus.UpdateAvailable(release)
                throw error
            }
            _status.value = UpdateStatus.Error(
                message = error?.localizedMessage ?: "Failed to download the update APK.",
                release = release
            )
            return
        }

        _status.value = UpdateStatus.Verifying(release)
        val verification = withContext(Dispatchers.IO) {
            apkVerifierFn(context, finalApk, release.expectedSha256)
        }

        when (verification) {
            is ApkVerificationResult.Invalid -> {
                finalApk.delete()
                _status.value = UpdateStatus.Error(
                    message = verification.reason,
                    release = release
                )
            }
            is ApkVerificationResult.Valid -> {
                if (canInstallChecker(context)) {
                    _status.value = UpdateStatus.ReadyToInstall(release, verification.info)
                } else {
                    _status.value = UpdateStatus.PermissionRequired(release, verification.info)
                }
            }
        }
    }

    fun cancelDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        val current = _status.value
        if (current is UpdateStatus.Downloading) {
            _status.value = UpdateStatus.UpdateAvailable(current.release)
        }
    }

    fun onAppResumed() {
        val current = _status.value
        if (current is UpdateStatus.PermissionRequired) {
            if (canInstallChecker(context)) {
                _status.value = UpdateStatus.ReadyToInstall(current.release, current.verifiedInfo)
            }
        } else if (current is UpdateStatus.Installing) {
            // If user canceled out of the system installer dialog, let them tap Install Update again
            if (current.verifiedInfo.apkFile.exists()) {
                _status.value = UpdateStatus.ReadyToInstall(current.release, current.verifiedInfo)
            }
        }
    }

    fun createUnknownSourcesPermissionIntent(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            null
        }
    }

    fun buildInstallIntent(verifiedInfo: VerifiedApkInfo): Result<Intent> {
        if (!verifiedInfo.apkFile.exists()) {
            return Result.failure(IllegalStateException("Downloaded APK file is no longer available."))
        }
        if (verifiedInfo.packageName != context.packageName) {
            return Result.failure(SecurityException("Package ID mismatch. Installation blocked."))
        }
        return runCatching {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                verifiedInfo.apkFile
            )
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun launchInstaller(release: AppUpdateRelease, verifiedInfo: VerifiedApkInfo): Result<Unit> {
        if (!canInstallChecker(context)) {
            _status.value = UpdateStatus.PermissionRequired(release, verifiedInfo)
            return Result.failure(SecurityException("Install permission required."))
        }

        // Re-verify right before launching system installer so nothing tampered with cache in the meantime
        val recheck = apkVerifierFn(context, verifiedInfo.apkFile, release.expectedSha256)
        if (recheck is ApkVerificationResult.Invalid) {
            verifiedInfo.apkFile.delete()
            _status.value = UpdateStatus.Error(recheck.reason, release)
            return Result.failure(SecurityException(recheck.reason))
        }

        val intentResult = buildInstallIntent(verifiedInfo)
        val intent = intentResult.getOrElse { error ->
            _status.value = UpdateStatus.Error(
                message = error.localizedMessage ?: "Unable to start Android package installer.",
                release = release
            )
            return Result.failure(error)
        }

        return runCatching {
            _status.value = UpdateStatus.Installing(release, verifiedInfo)
            context.startActivity(intent)
        }.onFailure { error ->
            _status.value = UpdateStatus.Error(
                message = "Unable to open installer: ${error.localizedMessage ?: "unknown error"}.",
                release = release
            )
        }
    }

    internal fun setStatusForTest(newStatus: UpdateStatus) {
        _status.value = newStatus
    }

    private fun fetchLatestRelease(apiUrl: String, installedVersion: String): UpdateCheckResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = openGitHubConnection(apiUrl, accept = "application/vnd.github+json")
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    UpdateVersionComparator.parseLatestReleaseJson(body, installedVersion)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> {
                    UpdateCheckResult.UpToDate(installedVersion, latestTag = null)
                }
                403, 429 -> {
                    UpdateCheckResult.Error("GitHub rate limit reached. Please try again later.")
                }
                else -> {
                    UpdateCheckResult.Error("Could not check for updates (HTTP $code).")
                }
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(
                "Network error while checking for updates: ${e.localizedMessage ?: "check your connection"}."
            )
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun downloadFileFromGitHub(
        urlString: String,
        expectedSizeBytes: Long,
        partFile: File,
        finalFile: File,
        onProgress: (Long, Long) -> Unit
    ): Result<File> {
        var currentUrl = urlString
        var redirects = 0
        var connection: HttpURLConnection? = null

        return try {
            while (true) {
                if (!UpdateVersionComparator.isAllowedGitHubDownloadUrl(currentUrl)) {
                    return Result.failure(
                        SecurityException("Blocked redirect to untrusted host.")
                    )
                }
                connection = openGitHubConnection(currentUrl, accept = "application/octet-stream")
                connection.instanceFollowRedirects = false
                val code = connection.responseCode
                if (code in listOf(
                        HttpURLConnection.HTTP_MOVED_PERM,
                        HttpURLConnection.HTTP_MOVED_TEMP,
                        HttpURLConnection.HTTP_SEE_OTHER,
                        307,
                        308
                    )
                ) {
                    val location = connection.getHeaderField("Location").orEmpty()
                    connection.disconnect()
                    connection = null
                    if (location.isBlank() || ++redirects > MAX_REDIRECTS) {
                        return Result.failure(IllegalStateException("Too many redirects while downloading APK."))
                    }
                    currentUrl = location
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    return Result.failure(IllegalStateException("Download failed (HTTP $code)."))
                }
                break
            }

            val conn = connection
            val contentType = conn.contentType.orEmpty().lowercase()
            if (contentType.contains("text/html")) {
                return Result.failure(IllegalStateException("Server returned HTML instead of an APK file."))
            }

            val contentLength = conn.contentLengthLong
            val totalBytes = when {
                contentLength > 0L -> contentLength
                expectedSizeBytes > 0L -> expectedSizeBytes
                else -> -1L
            }
            if (totalBytes > MAX_APK_BYTES) {
                return Result.failure(IllegalStateException("Update APK exceeds safe download limit (200 MB)."))
            }

            partFile.delete()
            var downloaded = 0L
            val buffer = ByteArray(16 * 1024)
            var lastReportMs = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        downloaded += read
                        if (downloaded > MAX_APK_BYTES) {
                            return Result.failure(IllegalStateException("Update APK exceeded safe size limit."))
                        }
                        output.write(buffer, 0, read)
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 80L || (totalBytes > 0L && downloaded >= totalBytes)) {
                            lastReportMs = now
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            if (contentLength > 0L && downloaded != contentLength) {
                partFile.delete()
                return Result.failure(
                    IllegalStateException("Download was interrupted ($downloaded of $contentLength bytes received).")
                )
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                return Result.failure(IllegalStateException("Could not finalize downloaded APK file."))
            }
            Result.success(finalFile)
        } catch (ce: CancellationException) {
            partFile.delete()
            throw ce
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(
                IllegalStateException("Download error: ${e.localizedMessage ?: "network interrupted"}.")
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun openGitHubConnection(urlString: String, accept: String): HttpURLConnection {
        val url = URL(urlString)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "DausonSMS-Android/${installedVersionName}")
        }
        return conn
    }

    private fun cleanupStaleUpdates(dir: File, keepFileName: String) {
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name != keepFileName) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        private const val UPDATES_DIR_NAME = "updates"
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_APK_BYTES = 200L * 1024L * 1024L
        private const val CHECK_COOLDOWN_MS = 15L * 60L * 1000L

        private fun defaultCanRequestPackageInstalls(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.packageManager.canRequestPackageInstalls()
            } else {
                true
            }
        }

        private fun defaultIsOnline(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }
}
