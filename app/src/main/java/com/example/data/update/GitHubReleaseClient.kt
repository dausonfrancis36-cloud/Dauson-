package com.example.data.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import com.example.domain.model.RemoteReleaseInfo
import com.example.domain.model.UpdateErrorReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

sealed interface RemoteReleaseFetchResult {
    data class Success(val release: RemoteReleaseInfo) : RemoteReleaseFetchResult
    data class Error(
        val reason: UpdateErrorReason,
        val message: String
    ) : RemoteReleaseFetchResult
}

sealed interface ApkDownloadResult {
    data class Success(
        val file: File,
        val sha256Hex: String,
        val reusedCachedFile: Boolean
    ) : ApkDownloadResult

    data class Error(
        val reason: UpdateErrorReason,
        val message: String
    ) : ApkDownloadResult
}

interface ReleaseClient {
    suspend fun fetchLatestRelease(): RemoteReleaseFetchResult
    suspend fun downloadApk(
        release: RemoteReleaseInfo,
        targetDir: File,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
    ): ApkDownloadResult
}

class GitHubReleaseClient(
    private val context: Context,
    private val releaseApiUrl: String = GitHubReleaseParser.LATEST_RELEASE_API_URL,
    private val networkAvailabilityCheck: (() -> Boolean)? = null
) : ReleaseClient {

    override suspend fun fetchLatestRelease(): RemoteReleaseFetchResult = withContext(Dispatchers.IO) {
        if (!isNetworkAvailable()) {
            return@withContext RemoteReleaseFetchResult.Error(
                reason = UpdateErrorReason.NO_INTERNET,
                message = "No internet connection. Connect to Wi-Fi or mobile data and try again."
            )
        }

        if (!GitHubReleaseParser.isTrustedGitHubUrl(releaseApiUrl)) {
            return@withContext RemoteReleaseFetchResult.Error(
                reason = UpdateErrorReason.UNTRUSTED_SOURCE,
                message = "Update source URL is not an official HTTPS GitHub endpoint."
            )
        }

        val releaseResponse = when (val httpResult = executeHttpGetText(releaseApiUrl, acceptHeader = "application/vnd.github+json")) {
            is HttpTextResult.Success -> httpResult
            is HttpTextResult.Error -> {
                return@withContext RemoteReleaseFetchResult.Error(httpResult.reason, httpResult.message)
            }
        }

        val preliminary = GitHubReleaseParser.inspectReleasePayload(releaseResponse.body).getOrElse { err ->
            return@withContext when (val parsed = GitHubReleaseParser.parseLatestRelease(releaseResponse.body, null)) {
                is ReleaseParseResult.Error -> RemoteReleaseFetchResult.Error(parsed.reason, parsed.message)
                is ReleaseParseResult.Success -> RemoteReleaseFetchResult.Success(parsed.release)
            }
        }

        val companionJson: String? = if (!preliminary.metadataAssetUrl.isNullOrBlank()) {
            when (val metaHttp = executeHttpGetText(preliminary.metadataAssetUrl, acceptHeader = "application/json")) {
                is HttpTextResult.Success -> metaHttp.body
                is HttpTextResult.Error -> {
                    return@withContext RemoteReleaseFetchResult.Error(metaHttp.reason, metaHttp.message)
                }
            }
        } else {
            null
        }

        when (val parsed = GitHubReleaseParser.parseLatestRelease(releaseResponse.body, companionJson)) {
            is ReleaseParseResult.Success -> RemoteReleaseFetchResult.Success(parsed.release)
            is ReleaseParseResult.Error -> RemoteReleaseFetchResult.Error(parsed.reason, parsed.message)
        }
    }

    override suspend fun downloadApk(
        release: RemoteReleaseInfo,
        targetDir: File,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
    ): ApkDownloadResult = withContext(Dispatchers.IO) {
        if (!isNetworkAvailable()) {
            return@withContext ApkDownloadResult.Error(
                reason = UpdateErrorReason.NO_INTERNET,
                message = "No internet connection. Connect to Wi-Fi or mobile data to download this update."
            )
        }

        if (!GitHubReleaseParser.isTrustedGitHubUrl(release.apkDownloadUrl)) {
            return@withContext ApkDownloadResult.Error(
                reason = UpdateErrorReason.UNTRUSTED_SOURCE,
                message = "Blocked update download from untrusted URL."
            )
        }

        if (!targetDir.exists() && !targetDir.mkdirs()) {
            return@withContext ApkDownloadResult.Error(
                reason = UpdateErrorReason.INSUFFICIENT_STORAGE,
                message = "Unable to prepare storage folder for the update download."
            )
        }

        val finalFile = apkFileForVersion(targetDir, release.versionCode)
        val partFile = File(targetDir, "${finalFile.name}.part")
        if (partFile.exists()) {
            partFile.delete()
        }

        val requiredBytes = maxOf(release.apkSizeBytes, MIN_FALLBACK_APK_SIZE_BYTES) + STORAGE_SAFETY_MARGIN_BYTES
        val availableBytes = runCatching { StatFs(targetDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (availableBytes < requiredBytes) {
            return@withContext ApkDownloadResult.Error(
                reason = UpdateErrorReason.INSUFFICIENT_STORAGE,
                message = "Not enough free device storage to download Dauson SMS v${release.versionName}."
            )
        }

        var connection: HttpsURLConnection? = null
        try {
            connection = openTrustedHttpsConnection(
                rawUrl = release.apkDownloadUrl,
                acceptHeader = "application/vnd.android.package-archive, application/octet-stream"
            )
            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext mapHttpErrorToDownloadResult(code, connection)
            }

            val expectedContentLength = connection.contentLengthLong
                .takeIf { it > 0L }
                ?: release.apkSizeBytes.takeIf { it > 0L }
                ?: -1L

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastReportedBytes = -1L

            connection.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReportedBytes >= PROGRESS_REPORT_STEP_BYTES ||
                            (expectedContentLength > 0 && downloaded >= expectedContentLength)
                        ) {
                            lastReportedBytes = downloaded
                            onProgress(downloaded, expectedContentLength)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return@withContext ApkDownloadResult.Error(
                    reason = UpdateErrorReason.DOWNLOAD_INTERRUPTED,
                    message = "Downloaded update file was empty. Please try again."
                )
            }

            if (expectedContentLength > 0L && downloaded != expectedContentLength) {
                partFile.delete()
                return@withContext ApkDownloadResult.Error(
                    reason = UpdateErrorReason.DOWNLOAD_INTERRUPTED,
                    message = "Download was interrupted before finishing ($downloaded / $expectedContentLength bytes)."
                )
            }

            val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val expectedSha = release.expectedSha256?.lowercase()
            if (expectedSha != null && actualSha256 != expectedSha) {
                partFile.delete()
                return@withContext ApkDownloadResult.Error(
                    reason = UpdateErrorReason.INVALID_APK,
                    message = "Downloaded APK checksum did not match official release metadata."
                )
            }

            cleanupStaleUpdateFiles(targetDir, keepFileName = finalFile.name)
            if (finalFile.exists()) {
                finalFile.delete()
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            ApkDownloadResult.Success(
                file = finalFile,
                sha256Hex = actualSha256,
                reusedCachedFile = false
            )
        } catch (cancel: CancellationException) {
            partFile.delete()
            throw cancel
        } catch (e: UntrustedRedirectException) {
            partFile.delete()
            ApkDownloadResult.Error(
                reason = UpdateErrorReason.UNTRUSTED_SOURCE,
                message = e.message ?: "Blocked redirect to untrusted update host."
            )
        } catch (e: UnknownHostException) {
            partFile.delete()
            ApkDownloadResult.Error(
                reason = UpdateErrorReason.NO_INTERNET,
                message = "Unable to reach GitHub. Check your internet connection and retry."
            )
        } catch (e: ConnectException) {
            partFile.delete()
            ApkDownloadResult.Error(
                reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                message = "Could not connect to GitHub release servers. Try again shortly."
            )
        } catch (e: SocketTimeoutException) {
            partFile.delete()
            ApkDownloadResult.Error(
                reason = UpdateErrorReason.DOWNLOAD_INTERRUPTED,
                message = "Download timed out due to slow or unstable network. Tap Retry to try again."
            )
        } catch (e: IOException) {
            partFile.delete()
            val msg = e.message.orEmpty()
            if ("ENOSPC" in msg || "No space left" in msg || "space" in msg.lowercase()) {
                ApkDownloadResult.Error(
                    reason = UpdateErrorReason.INSUFFICIENT_STORAGE,
                    message = "Device ran out of storage while saving the update."
                )
            } else {
                ApkDownloadResult.Error(
                    reason = UpdateErrorReason.DOWNLOAD_INTERRUPTED,
                    message = "Download interrupted before completion. Tap Retry when your connection is stable."
                )
            }
        } finally {
            connection?.disconnect()
        }
    }

    private fun executeHttpGetText(rawUrl: String, acceptHeader: String): HttpTextResult {
        var connection: HttpsURLConnection? = null
        return try {
            connection = openTrustedHttpsConnection(rawUrl, acceptHeader)
            val code = connection.responseCode
            when (code) {
                in 200..299 -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    HttpTextResult.Success(body)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> {
                    HttpTextResult.Error(
                        reason = UpdateErrorReason.NO_STABLE_RELEASE,
                        message = "No published stable Dauson SMS release was found on GitHub yet."
                    )
                }
                403, 429 -> {
                    val rateRemaining = connection.getHeaderField("X-RateLimit-Remaining")
                    val errorBody = runCatching {
                        connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    }.getOrDefault("")
                    if (code == 429 || rateRemaining == "0" || "rate limit" in errorBody.lowercase()) {
                        HttpTextResult.Error(
                            reason = UpdateErrorReason.RATE_LIMITED,
                            message = "GitHub API rate limit reached. Please wait a bit and check again later."
                        )
                    } else {
                        HttpTextResult.Error(
                            reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                            message = "GitHub temporarily rejected the update request (HTTP $code)."
                        )
                    }
                }
                else -> {
                    HttpTextResult.Error(
                        reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                        message = "GitHub update service returned HTTP $code. Try again later."
                    )
                }
            }
        } catch (e: UntrustedRedirectException) {
            HttpTextResult.Error(
                reason = UpdateErrorReason.UNTRUSTED_SOURCE,
                message = e.message ?: "Blocked redirect to untrusted update source."
            )
        } catch (e: UnknownHostException) {
            HttpTextResult.Error(
                reason = UpdateErrorReason.NO_INTERNET,
                message = "Could not reach GitHub. Check your internet connection."
            )
        } catch (e: SocketTimeoutException) {
            HttpTextResult.Error(
                reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                message = "GitHub took too long to respond. Try again shortly."
            )
        } catch (e: IOException) {
            HttpTextResult.Error(
                reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                message = "Could not fetch release information from GitHub."
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun mapHttpErrorToDownloadResult(
        code: Int,
        connection: HttpsURLConnection
    ): ApkDownloadResult.Error {
        return when (code) {
            HttpURLConnection.HTTP_NOT_FOUND -> ApkDownloadResult.Error(
                reason = UpdateErrorReason.NO_STABLE_RELEASE,
                message = "Release APK file is no longer available on GitHub."
            )
            403, 429 -> {
                val rateRemaining = connection.getHeaderField("X-RateLimit-Remaining")
                if (code == 429 || rateRemaining == "0") {
                    ApkDownloadResult.Error(
                        reason = UpdateErrorReason.RATE_LIMITED,
                        message = "GitHub download limit reached temporarily. Please try again soon."
                    )
                } else {
                    ApkDownloadResult.Error(
                        reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                        message = "GitHub rejected the APK download request (HTTP $code)."
                    )
                }
            }
            else -> ApkDownloadResult.Error(
                reason = UpdateErrorReason.GITHUB_UNAVAILABLE,
                message = "GitHub could not serve the update file right now (HTTP $code)."
            )
        }
    }

    private fun openTrustedHttpsConnection(
        rawUrl: String,
        acceptHeader: String
    ): HttpsURLConnection {
        var currentUrl = rawUrl.trim()
        for (hop in 0 until MAX_REDIRECTS) {
            if (!GitHubReleaseParser.isTrustedGitHubUrl(currentUrl)) {
                throw UntrustedRedirectException("Blocked non-HTTPS or untrusted update URL.")
            }
            val conn = (URL(currentUrl).openConnection() as? HttpsURLConnection)
                ?: throw UntrustedRedirectException("Update URL did not establish an HTTPS connection.")
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty("User-Agent", "DausonSMS-Android-Updater")
            conn.setRequestProperty("Accept", acceptHeader)

            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (location.isBlank()) {
                    throw IOException("Empty redirect location from GitHub.")
                }
                val resolved = URL(URL(currentUrl), location).toString()
                if (!GitHubReleaseParser.isTrustedGitHubUrl(resolved)) {
                    throw UntrustedRedirectException("Redirected to untrusted host.")
                }
                currentUrl = resolved
                continue
            }
            return conn
        }
        throw IOException("Too many redirects while contacting GitHub.")
    }

    private fun isNetworkAvailable(): Boolean {
        networkAvailabilityCheck?.let { return it() }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private sealed interface HttpTextResult {
        data class Success(val body: String) : HttpTextResult
        data class Error(val reason: UpdateErrorReason, val message: String) : HttpTextResult
    }

    private class UntrustedRedirectException(message: String) : IOException(message)

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 25_000
        private const val MAX_REDIRECTS = 6
        private const val PROGRESS_REPORT_STEP_BYTES = 32 * 1024L
        private const val MIN_FALLBACK_APK_SIZE_BYTES = 5L * 1024L * 1024L
        private const val STORAGE_SAFETY_MARGIN_BYTES = 10L * 1024L * 1024L

        fun apkFileForVersion(targetDir: File, versionCode: Long): File =
            File(targetDir, "dauson-sms-update-vc$versionCode.apk")

        fun cleanupStaleUpdateFiles(targetDir: File, keepFileName: String? = null) {
            targetDir.listFiles()?.forEach { child ->
                if (child.isFile && child.name != keepFileName) {
                    child.delete()
                }
            }
        }
    }
}
