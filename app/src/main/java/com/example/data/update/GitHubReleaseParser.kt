package com.example.data.update

import com.example.domain.model.RemoteReleaseInfo
import com.example.domain.model.UpdateErrorReason
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class CompanionReleaseMetadata(
    val versionCode: Long,
    val versionName: String?,
    val apkAssetName: String?,
    val apkSha256: String?,
    val signingCertSha256: String?,
    val minSdk: Int?
)

sealed interface ReleaseParseResult {
    data class Success(val release: RemoteReleaseInfo) : ReleaseParseResult
    data class Error(
        val reason: UpdateErrorReason,
        val message: String
    ) : ReleaseParseResult
}

internal data class RawGitHubAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

internal data class PreliminaryReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val rawBody: String,
    val publishedAt: String,
    val htmlUrl: String,
    val assets: List<RawGitHubAsset>,
    val metadataAssetUrl: String?
)

object GitHubReleaseParser {
    const val REPO_OWNER = "dausonfrancis36-cloud"
    const val REPO_NAME = "Dauson-"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val METADATA_ASSET_NAME = "dauson-sms-release-metadata.json"

    private val EMBEDDED_META_REGEX =
        Regex("<!--\\s*dauson-update:\\s*(\\{.*?\\})\\s*-->", setOf(RegexOption.DOT_MATCHES_ALL))
    private val BODY_VERSION_CODE_REGEX =
        Regex("""(?im)^\s*(?:version[_\s-]*code|build)\s*[:=]\s*(\d+)\b""")
    private val TAG_VERSION_CODE_REGEX =
        Regex("""(?:[+-]vc?(\d+)|\((\d+)\))$""")
    private val HEX_SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    fun isTrustedGitHubUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        return host == "github.com" ||
            host == "api.github.com" ||
            host == "githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
    }

    internal fun inspectReleasePayload(releaseJson: String): Result<PreliminaryReleaseInfo> {
        val obj = runCatching { JSONObject(releaseJson) }.getOrElse {
            return Result.failure(ReleaseParseException(UpdateErrorReason.INVALID_METADATA, "Invalid GitHub release response."))
        }

        if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) {
            return Result.failure(
                ReleaseParseException(
                    UpdateErrorReason.NO_STABLE_RELEASE,
                    "Only published stable Dauson SMS releases are eligible for updates."
                )
            )
        }

        val tagName = obj.optString("tag_name").trim()
        val releaseName = obj.optString("name").trim().ifBlank { tagName }
        val body = obj.optString("body")
        val publishedAt = obj.optString("published_at").trim()
        val htmlUrl = obj.optString("html_url").trim()
        val assetsArray = obj.optJSONArray("assets") ?: JSONArray()

        val assets = buildList {
            for (i in 0 until assetsArray.length()) {
                val item = assetsArray.optJSONObject(i) ?: continue
                val name = item.optString("name").trim()
                val downloadUrl = item.optString("browser_download_url").trim()
                val size = item.optLong("size", 0L).coerceAtLeast(0L)
                if (name.isNotBlank() && downloadUrl.isNotBlank()) {
                    add(RawGitHubAsset(name = name, downloadUrl = downloadUrl, sizeBytes = size))
                }
            }
        }

        val metadataAsset = assets.firstOrNull {
            it.name.equals(METADATA_ASSET_NAME, ignoreCase = true)
        }
        if (metadataAsset != null && !isTrustedGitHubUrl(metadataAsset.downloadUrl)) {
            return Result.failure(
                ReleaseParseException(
                    UpdateErrorReason.UNTRUSTED_SOURCE,
                    "Release metadata asset does not originate from an official HTTPS GitHub host."
                )
            )
        }

        return Result.success(
            PreliminaryReleaseInfo(
                tagName = tagName,
                releaseName = releaseName,
                rawBody = body,
                publishedAt = publishedAt,
                htmlUrl = htmlUrl,
                assets = assets,
                metadataAssetUrl = metadataAsset?.downloadUrl
            )
        )
    }

    fun parseCompanionMetadata(rawJson: String): CompanionReleaseMetadata? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val versionCode = obj.optLong("versionCode", -1L)
        if (versionCode <= 0L) return null
        val versionName = obj.optString("versionName").trim().takeIf { it.isNotEmpty() }
        val apkAssetName = obj.optString("apkAssetName").trim().takeIf { it.isNotEmpty() }
        val sha256 = normalizeHexSha256(obj.optString("apkSha256"))
        val signingCertSha256 = normalizeHexSha256(obj.optString("signingCertSha256"))
        val minSdk = obj.optInt("minSdk", 0).takeIf { it > 0 }
        return CompanionReleaseMetadata(
            versionCode = versionCode,
            versionName = versionName,
            apkAssetName = apkAssetName,
            apkSha256 = sha256,
            signingCertSha256 = signingCertSha256,
            minSdk = minSdk
        )
    }

    fun parseLatestRelease(
        releaseJson: String,
        companionMetadataJson: String? = null
    ): ReleaseParseResult {
        val preliminary = inspectReleasePayload(releaseJson).getOrElse { err ->
            val parsedErr = err as? ReleaseParseException
            return ReleaseParseResult.Error(
                reason = parsedErr?.reason ?: UpdateErrorReason.INVALID_METADATA,
                message = parsedErr?.message ?: "Could not read GitHub release details."
            )
        }

        val companionMeta = companionMetadataJson?.let { raw ->
            parseCompanionMetadata(raw) ?: return ReleaseParseResult.Error(
                reason = UpdateErrorReason.INVALID_METADATA,
                message = "Release metadata file is corrupted or missing a valid versionCode."
            )
        }

        val embeddedMeta = extractEmbeddedMetadata(preliminary.rawBody)
        val apkAssets = preliminary.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apkAssets.isEmpty()) {
            return ReleaseParseResult.Error(
                reason = UpdateErrorReason.NO_STABLE_RELEASE,
                message = "Latest GitHub release does not contain a signed APK file."
            )
        }

        val preferredAsset = selectPreferredApkAsset(apkAssets, companionMeta?.apkAssetName)
        if (!isTrustedGitHubUrl(preferredAsset.downloadUrl)) {
            return ReleaseParseResult.Error(
                reason = UpdateErrorReason.UNTRUSTED_SOURCE,
                message = "Update download URL is not from an official HTTPS GitHub host."
            )
        }
        if (preliminary.htmlUrl.isNotBlank() && !isTrustedGitHubUrl(preliminary.htmlUrl)) {
            return ReleaseParseResult.Error(
                reason = UpdateErrorReason.UNTRUSTED_SOURCE,
                message = "Release link is not from an official HTTPS GitHub host."
            )
        }

        val versionCode = resolveVersionCode(
            companionMeta = companionMeta,
            embeddedMeta = embeddedMeta,
            tagName = preliminary.tagName,
            body = preliminary.rawBody
        )
        if (versionCode == null || versionCode <= 0L) {
            return ReleaseParseResult.Error(
                reason = UpdateErrorReason.INVALID_METADATA,
                message = "Latest GitHub release is missing Android versionCode metadata."
            )
        }

        val versionName = resolveVersionName(
            companionMeta = companionMeta,
            embeddedMeta = embeddedMeta,
            tagName = preliminary.tagName,
            releaseName = preliminary.releaseName
        )

        val cleanedNotes = cleanReleaseNotes(preliminary.rawBody)

        return ReleaseParseResult.Success(
            RemoteReleaseInfo(
                tagName = preliminary.tagName.ifBlank { "v$versionName" },
                releaseName = preliminary.releaseName.ifBlank { "Dauson SMS v$versionName" },
                versionCode = versionCode,
                versionName = versionName,
                releaseNotes = cleanedNotes,
                publishedAt = preliminary.publishedAt,
                htmlUrl = preliminary.htmlUrl,
                apkDownloadUrl = preferredAsset.downloadUrl,
                apkAssetName = preferredAsset.name,
                apkSizeBytes = preferredAsset.sizeBytes,
                metadataDownloadUrl = preliminary.metadataAssetUrl,
                expectedSha256 = companionMeta?.apkSha256 ?: embeddedMeta?.apkSha256,
                expectedSigningCertSha256 = companionMeta?.signingCertSha256
                    ?: embeddedMeta?.signingCertSha256,
                minSdkVersion = companionMeta?.minSdk ?: embeddedMeta?.minSdk ?: 24
            )
        )
    }

    private fun selectPreferredApkAsset(
        apkAssets: List<RawGitHubAsset>,
        expectedName: String?
    ): RawGitHubAsset {
        if (!expectedName.isNullOrBlank()) {
            apkAssets.firstOrNull { it.name.equals(expectedName, ignoreCase = true) }?.let { return it }
        }
        return apkAssets.firstOrNull { asset ->
            val lower = asset.name.lowercase()
            "release" in lower && "unsigned" !in lower
        } ?: apkAssets.firstOrNull { asset ->
            "debug" !in asset.name.lowercase() && "unsigned" !in asset.name.lowercase()
        } ?: apkAssets.first()
    }

    private fun extractEmbeddedMetadata(body: String): CompanionReleaseMetadata? {
        val match = EMBEDDED_META_REGEX.find(body) ?: return null
        return parseCompanionMetadata(match.groupValues[1])
    }

    private fun resolveVersionCode(
        companionMeta: CompanionReleaseMetadata?,
        embeddedMeta: CompanionReleaseMetadata?,
        tagName: String,
        body: String
    ): Long? {
        companionMeta?.versionCode?.takeIf { it > 0L }?.let { return it }
        embeddedMeta?.versionCode?.takeIf { it > 0L }?.let { return it }
        TAG_VERSION_CODE_REGEX.find(tagName)?.let { match ->
            val value = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.toLongOrNull()
            if (value != null && value > 0L) return value
        }
        BODY_VERSION_CODE_REGEX.find(body)?.let { match ->
            val value = match.groupValues[1].toLongOrNull()
            if (value != null && value > 0L) return value
        }
        return null
    }

    private fun resolveVersionName(
        companionMeta: CompanionReleaseMetadata?,
        embeddedMeta: CompanionReleaseMetadata?,
        tagName: String,
        releaseName: String
    ): String {
        companionMeta?.versionName?.takeIf { it.isNotBlank() }?.let { return it }
        embeddedMeta?.versionName?.takeIf { it.isNotBlank() }?.let { return it }
        val strippedTag = tagName
            .removePrefix("v")
            .removePrefix("V")
            .replace(TAG_VERSION_CODE_REGEX, "")
            .trim()
        if (strippedTag.isNotBlank()) return strippedTag
        return releaseName.ifBlank { "Update" }
    }

    fun cleanReleaseNotes(rawBody: String): String {
        return rawBody
            .replace(EMBEDDED_META_REGEX, "")
            .trim()
            .ifBlank { "Stability, messaging, and performance improvements." }
    }

    fun normalizeHexSha256(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().replace(":", "").lowercase()
        return cleaned.takeIf { HEX_SHA256_REGEX.matches(it) }
    }

    private class ReleaseParseException(
        val reason: UpdateErrorReason,
        override val message: String
    ) : Exception(message)
}
