package com.example.platform.update

import com.example.domain.model.AppUpdateRelease
import com.example.domain.model.UpdateCheckResult
import org.json.JSONObject
import java.net.URI
import java.util.Locale

object UpdateVersionComparator {

    private val REPO_SLUG_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val SHA256_HEX_REGEX = Regex("^[a-fA-F0-9]{64}$")
    private val BODY_SHA256_REGEX = Regex("(?i)(?:sha-?256[:=\\s]+)([a-f0-9]{64})")
    private val ALLOWED_GITHUB_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "github-releases.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    data class ParsedVersion(
        val numericParts: List<Int>,
        val isPreRelease: Boolean
    )

    fun isValidRepoSlug(repoSlug: String): Boolean {
        val trimmed = repoSlug.trim()
        return trimmed.isNotEmpty() &&
            !trimmed.contains("..") &&
            REPO_SLUG_REGEX.matches(trimmed)
    }

    fun buildLatestReleaseApiUrl(repoSlug: String): String? {
        val trimmed = repoSlug.trim()
        if (!isValidRepoSlug(trimmed)) return null
        return "https://api.github.com/repos/$trimmed/releases/latest"
    }

    fun isAllowedGitHubDownloadUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return host in ALLOWED_GITHUB_HOSTS
    }

    fun normalizeVersionString(raw: String): String {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("+")
            .trim()
    }

    fun parseVersion(raw: String): ParsedVersion? {
        val normalized = normalizeVersionString(raw)
        if (normalized.isEmpty()) return null
        val core = normalized.substringBefore("-")
        val isPreRelease = normalized.contains("-")
        val parts = core.split(".")
        if (parts.isEmpty()) return null
        val numbers = mutableListOf<Int>()
        for (part in parts) {
            if (part.isEmpty() || !part.all { it.isDigit() }) return null
            val value = part.toIntOrNull() ?: return null
            numbers.add(value)
        }
        return ParsedVersion(numericParts = numbers, isPreRelease = isPreRelease)
    }

    /**
     * Returns > 0 if [candidate] is strictly newer than [installed], 0 if equal, < 0 if older.
     * Returns null if either version string cannot be parsed safely.
     */
    fun compareVersions(candidate: String, installed: String): Int? {
        val candParsed = parseVersion(candidate) ?: return null
        val instParsed = parseVersion(installed) ?: return null
        val maxLen = maxOf(candParsed.numericParts.size, instParsed.numericParts.size)
        for (i in 0 until maxLen) {
            val c = candParsed.numericParts.getOrElse(i) { 0 }
            val inst = instParsed.numericParts.getOrElse(i) { 0 }
            if (c != inst) return c.compareTo(inst)
        }
        // Final release (1.2.0) is newer than pre-release (1.2.0-rc.1)
        if (candParsed.isPreRelease != instParsed.isPreRelease) {
            return if (candParsed.isPreRelease) -1 else 1
        }
        return 0
    }

    fun isNewerVersion(candidate: String, installed: String): Boolean {
        val cmp = compareVersions(candidate, installed) ?: return false
        return cmp > 0
    }

    fun parseLatestReleaseJson(
        rawJson: String,
        installedVersionName: String
    ): UpdateCheckResult {
        if (rawJson.isBlank()) {
            return UpdateCheckResult.Error("GitHub returned an empty response.")
        }
        val root = runCatching { JSONObject(rawJson) }.getOrElse {
            return UpdateCheckResult.Error("Unable to parse GitHub release information.")
        }

        val isDraft = root.optBoolean("draft", false)
        val isPreRelease = root.optBoolean("prerelease", false)
        val tagName = root.optString("tag_name", "").trim()

        if (tagName.isBlank()) {
            return UpdateCheckResult.Error("Latest GitHub release is missing a version tag.")
        }
        if (isDraft || isPreRelease) {
            return UpdateCheckResult.UpToDate(
                installedVersion = installedVersionName,
                latestTag = tagName
            )
        }

        val cmp = compareVersions(tagName, installedVersionName)
            ?: return UpdateCheckResult.Error(
                "Latest release tag \"$tagName\" could not be compared with v$installedVersionName."
            )
        if (cmp <= 0) {
            return UpdateCheckResult.UpToDate(
                installedVersion = installedVersionName,
                latestTag = tagName
            )
        }

        val assets = root.optJSONArray("assets")
            ?: return UpdateCheckResult.Error("Release $tagName does not contain any APK assets.")

        data class CandidateAsset(
            val name: String,
            val downloadUrl: String,
            val sizeBytes: Long,
            val sha256: String?,
            val score: Int
        )

        var bestAsset: CandidateAsset? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "").trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url", "").trim()
            if (!isAllowedGitHubDownloadUrl(url)) continue
            val size = asset.optLong("size", -1L)
            val digestField = asset.optString("digest", "").trim()
            val shaFromDigest = if (digestField.startsWith("sha256:", ignoreCase = true)) {
                digestField.substringAfter(":").trim().lowercase(Locale.ROOT)
                    .takeIf { SHA256_HEX_REGEX.matches(it) }
            } else {
                null
            }
            val lower = name.lowercase(Locale.ROOT)
            val score = when {
                lower.contains("release") && !lower.contains("unsigned") -> 3
                lower.contains("debug") -> 2
                lower.contains("unsigned") -> 0
                else -> 1
            }
            val candidate = CandidateAsset(name, url, size, shaFromDigest, score)
            if (bestAsset == null || candidate.score > bestAsset.score) {
                bestAsset = candidate
            }
        }

        val selected = bestAsset
            ?: return UpdateCheckResult.Error("Release $tagName has no downloadable APK from GitHub.")

        val body = root.optString("body", "").trim()
        val expectedSha = selected.sha256
            ?: BODY_SHA256_REGEX.find(body)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)

        val releaseTitle = root.optString("name", "").trim().ifBlank { tagName }
        val normalizedVersion = normalizeVersionString(tagName)

        return UpdateCheckResult.Available(
            AppUpdateRelease(
                tagName = tagName,
                versionName = normalizedVersion,
                releaseTitle = releaseTitle,
                releaseNotes = body,
                publishedAtIso = root.optString("published_at", "").trim().takeIf { it.isNotEmpty() },
                apkAssetName = selected.name,
                apkDownloadUrl = selected.downloadUrl,
                apkSizeBytes = selected.sizeBytes,
                expectedSha256 = expectedSha,
                htmlUrl = root.optString("html_url", "").trim().takeIf { isAllowedGitHubDownloadUrl(it) }
            )
        )
    }

    fun sanitizeFileToken(raw: String): String {
        return raw.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "latest" }
    }
}
