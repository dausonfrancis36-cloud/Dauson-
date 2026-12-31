package com.example.platform.update

import android.content.Context
import com.example.domain.model.AppUpdateRelease
import org.json.JSONObject

/**
 * Persists a previously detected GitHub update release locally so the
 * "Update Available" indicator remains visible offline and across app restarts.
 * Never persists credentials or secrets.
 */
class AppUpdateStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun savePendingRelease(release: AppUpdateRelease, detectedAtMillis: Long = System.currentTimeMillis()) {
        val json = JSONObject().apply {
            put("tagName", release.tagName)
            put("versionName", release.versionName)
            put("releaseTitle", release.releaseTitle)
            put("releaseNotes", release.releaseNotes)
            if (release.publishedAtIso != null) put("publishedAtIso", release.publishedAtIso)
            put("apkAssetName", release.apkAssetName)
            put("apkDownloadUrl", release.apkDownloadUrl)
            put("apkSizeBytes", release.apkSizeBytes)
            if (release.expectedSha256 != null) put("expectedSha256", release.expectedSha256)
            if (release.htmlUrl != null) put("htmlUrl", release.htmlUrl)
            put("detectedAtMillis", detectedAtMillis)
        }.toString()

        prefs.edit().putString(KEY_PENDING_RELEASE_JSON, json).apply()
    }

    /**
     * Loads the cached update if and only if it is valid, from an official HTTPS GitHub host,
     * and strictly newer than [installedVersionName]. Automatically clears stale entries.
     */
    fun loadPendingRelease(installedVersionName: String): AppUpdateRelease? {
        val raw = prefs.getString(KEY_PENDING_RELEASE_JSON, null) ?: return null
        val release = parseStoredRelease(raw) ?: run {
            clearPendingRelease()
            return null
        }

        if (!UpdateVersionComparator.isAllowedGitHubDownloadUrl(release.apkDownloadUrl) ||
            !UpdateVersionComparator.isNewerVersion(release.tagName, installedVersionName)
        ) {
            clearPendingRelease()
            return null
        }

        return release
    }

    fun clearPendingRelease() {
        prefs.edit().remove(KEY_PENDING_RELEASE_JSON).apply()
    }

    private fun parseStoredRelease(raw: String): AppUpdateRelease? {
        return runCatching {
            val obj = JSONObject(raw)
            val tagName = obj.optString("tagName", "").trim()
            val versionName = obj.optString("versionName", "").trim()
            val assetName = obj.optString("apkAssetName", "").trim()
            val downloadUrl = obj.optString("apkDownloadUrl", "").trim()
            if (tagName.isBlank() || versionName.isBlank() || assetName.isBlank() || downloadUrl.isBlank()) {
                return null
            }
            AppUpdateRelease(
                tagName = tagName,
                versionName = versionName,
                releaseTitle = obj.optString("releaseTitle", tagName).ifBlank { tagName },
                releaseNotes = obj.optString("releaseNotes", ""),
                publishedAtIso = obj.optString("publishedAtIso", "").takeIf { it.isNotBlank() },
                apkAssetName = assetName,
                apkDownloadUrl = downloadUrl,
                apkSizeBytes = obj.optLong("apkSizeBytes", -1L),
                expectedSha256 = obj.optString("expectedSha256", "").takeIf { it.isNotBlank() },
                htmlUrl = obj.optString("htmlUrl", "").takeIf { it.isNotBlank() }
            )
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "dauson_sms_update_prefs"
        private const val KEY_PENDING_RELEASE_JSON = "pending_release_json"
    }
}
