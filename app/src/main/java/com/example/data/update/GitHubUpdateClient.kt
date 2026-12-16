package com.example.data.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

interface UpdateClient {
    suspend fun fetchLatestRelease(installedVersionName: String): UpdateCheckResult
    suspend fun downloadApk(
        url: String,
        destinationFile: File,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
    ): Result<File>
}

object VersionComparator {

    fun normalize(rawVersion: String): String {
        val cleaned = rawVersion.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("+")
            .substringBefore("-")
            .trim()
        return cleaned.ifBlank { "0" }
    }

    fun isNewer(remoteVersion: String, installedVersion: String): Boolean {
        val remoteParts = parseSegments(remoteVersion)
        val installedParts = parseSegments(installedVersion)
        val maxLen = maxOf(remoteParts.size, installedParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0L }
            val l = installedParts.getOrElse(i) { 0L }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    private fun parseSegments(version: String): List<Long> {
        val normalized = normalize(version)
        val parts = normalized.split('.')
            .map { segment -> segment.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L }
        return if (parts.isEmpty()) listOf(0L) else parts
    }
}

object GitHubReleaseParser {

    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/dausonfrancis36-cloud/Dauson-/releases/latest"

    fun parseLatestReleaseJson(jsonBody: String): GitHubReleaseInfo? {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return null
        if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) {
            return null
        }

        val tagName = root.optString("tag_name").trim()
        val releaseName = root.optString("name").trim()
        val rawVersion = tagName.ifBlank { releaseName }
        if (rawVersion.isBlank()) return null

        val normalizedVersion = VersionComparator.normalize(rawVersion)
        val releaseNotes = root.optString("body").trim().takeIf { it.isNotBlank() }

        val assets = root.optJSONArray("assets") ?: return null
        var bestApk: GitHubReleaseInfo? = null

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim()
            val size = asset.optLong("size", -1L)

            if (name.endsWith(".apk", ignoreCase = true) &&
                url.startsWith("https://", ignoreCase = true)
            ) {
                val candidate = GitHubReleaseInfo(
                    versionName = normalizedVersion,
                    tagName = tagName.ifBlank { "v$normalizedVersion" },
                    releaseNotes = releaseNotes,
                    apkAssetName = name,
                    apkDownloadUrl = url,
                    apkSizeBytes = size
                )
                // Prefer release-named APKs over debug/other APKs if multiple exist
                if (bestApk == null || name.contains("release", ignoreCase = true)) {
                    bestApk = candidate
                }
            }
        }

        return bestApk
    }
}

class GitHubUpdateClient(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val apiUrl: String = GitHubReleaseParser.LATEST_RELEASE_API_URL
) : UpdateClient {

    override suspend fun fetchLatestRelease(installedVersionName: String): UpdateCheckResult =
        withContext(ioDispatcher) {
            if (!isInternetAvailable()) {
                return@withContext UpdateCheckResult.Error("No internet connection.")
            }

            var connection: HttpsURLConnection? = null
            try {
                connection = openHttpsConnection(
                    urlString = apiUrl,
                    accept = "application/vnd.github+json"
                )
                val code = connection.responseCode
                if (code !in 200..299) {
                    return@withContext UpdateCheckResult.Error(
                        if (code == 404) {
                            "No published release found yet."
                        } else {
                            "Unable to check for updates (HTTP $code)."
                        }
                    )
                }

                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val release = GitHubReleaseParser.parseLatestReleaseJson(body)
                    ?: return@withContext UpdateCheckResult.UpToDate(null)

                if (VersionComparator.isNewer(release.versionName, installedVersionName)) {
                    UpdateCheckResult.UpdateAvailable(release)
                } else {
                    UpdateCheckResult.UpToDate(release.versionName)
                }
            } catch (e: IOException) {
                UpdateCheckResult.Error("Unable to reach GitHub. Check your internet connection.")
            } catch (e: SecurityException) {
                UpdateCheckResult.Error("Network permission unavailable.")
            } catch (e: Exception) {
                UpdateCheckResult.Error("Update check failed.")
            } finally {
                connection?.disconnect()
            }
        }

    override suspend fun downloadApk(
        url: String,
        destinationFile: File,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(ioDispatcher) {
        if (!url.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(IllegalArgumentException("Only HTTPS downloads are allowed."))
        }
        if (!isInternetAvailable()) {
            return@withContext Result.failure(IOException("No internet connection."))
        }

        val parentDir = destinationFile.parentFile
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs()
        }
        val tempFile = File(parentDir, "${destinationFile.name}.tmp")
        if (tempFile.exists()) {
            tempFile.delete()
        }

        var connection: HttpsURLConnection? = null
        try {
            connection = openHttpsConnection(
                urlString = url,
                accept = "application/vnd.android.package-archive, application/octet-stream"
            )
            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IOException("Download failed (HTTP $code)."))
            }

            val totalBytes = connection.contentLengthLong
            var downloaded = 0L
            var lastReported = 0L
            val buffer = ByteArray(16 * 1024)

            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReported >= 64 * 1024 || (totalBytes > 0 && downloaded == totalBytes)) {
                            lastReported = downloaded
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            onProgress(downloaded, totalBytes)

            if (downloaded <= 0L || !tempFile.exists()) {
                tempFile.delete()
                return@withContext Result.failure(IOException("Downloaded APK file is empty."))
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }

            Result.success(destinationFile)
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    private fun openHttpsConnection(
        urlString: String,
        accept: String,
        redirectsRemaining: Int = 5
    ): HttpsURLConnection {
        if (!urlString.startsWith("https://", ignoreCase = true)) {
            throw IOException("Blocked non-HTTPS URL.")
        }
        val conn = (URL(urlString).openConnection() as? HttpsURLConnection)
            ?: throw IOException("HTTPS connection required.")
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.requestMethod = "GET"
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("User-Agent", "DausonSMS-Android")

        val code = conn.responseCode
        if (code in listOf(
                HttpURLConnection.HTTP_MOVED_PERM,
                HttpURLConnection.HTTP_MOVED_TEMP,
                HttpURLConnection.HTTP_SEE_OTHER,
                307,
                308
            )
        ) {
            val location = conn.getHeaderField("Location")?.trim()
            conn.disconnect()
            if (location.isNullOrBlank() || redirectsRemaining <= 0) {
                throw IOException("Too many redirects.")
            }
            return openHttpsConnection(location, accept, redirectsRemaining - 1)
        }
        return conn
    }

    private fun isInternetAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
