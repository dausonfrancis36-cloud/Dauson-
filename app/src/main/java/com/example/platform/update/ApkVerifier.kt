package com.example.platform.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.example.data.update.GitHubReleaseParser
import com.example.domain.model.InstalledAppInfo
import com.example.domain.model.UpdateErrorReason
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

sealed interface ApkVerificationResult {
    data class Valid(
        val apkFile: File,
        val versionCode: Long,
        val versionName: String,
        val sha256Hex: String
    ) : ApkVerificationResult

    data class Invalid(
        val reason: UpdateErrorReason,
        val message: String
    ) : ApkVerificationResult
}

interface PackageApkVerifier {
    fun getInstalledAppInfo(): InstalledAppInfo
    fun verifyDownloadedApk(
        apkFile: File,
        expectedVersionCode: Long? = null,
        expectedSha256: String? = null,
        expectedSigningCertSha256: String? = null
    ): ApkVerificationResult
}

class AndroidApkVerifier(private val context: Context) : PackageApkVerifier {

    override fun getInstalledAppInfo(): InstalledAppInfo {
        val pm = context.packageManager
        val pkgName = context.packageName
        val pkgInfo = getInstalledPackageInfoWithSigners(pm, pkgName)
        val versionCode = pkgInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 1L
        val versionName = pkgInfo?.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
        val signingDigests = pkgInfo?.let { extractSigningSha256Digests(it) }.orEmpty()
        return InstalledAppInfo(
            packageName = pkgName,
            versionCode = versionCode,
            versionName = versionName,
            signingSha256Digests = signingDigests
        )
    }

    override fun verifyDownloadedApk(
        apkFile: File,
        expectedVersionCode: Long?,
        expectedSha256: String?,
        expectedSigningCertSha256: String?
    ): ApkVerificationResult {
        if (!apkFile.exists() || !apkFile.isFile || apkFile.length() <= 4L) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.INVALID_APK,
                message = "Downloaded update file is missing or empty."
            )
        }

        if (!hasValidApkZipStructure(apkFile)) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.INVALID_APK,
                message = "Downloaded file is corrupted or not a valid Android APK."
            )
        }

        val actualSha256 = computeFileSha256(apkFile)
        val normalizedExpectedSha = GitHubReleaseParser.normalizeHexSha256(expectedSha256)
        if (normalizedExpectedSha != null && actualSha256 != normalizedExpectedSha) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.INVALID_APK,
                message = "Downloaded APK failed SHA-256 verification and was removed."
            )
        }

        val installed = getInstalledAppInfo()
        val archiveInfo = getPackageArchiveInfoWithSigners(context.packageManager, apkFile.absolutePath)
            ?: return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.INVALID_APK,
                message = "Could not read Android package metadata from downloaded APK."
            )

        val archivePkg = archiveInfo.packageName.orEmpty()
        if (archivePkg != installed.packageName) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.PACKAGE_MISMATCH,
                message = "Downloaded APK package ($archivePkg) does not match Dauson SMS (${installed.packageName})."
            )
        }

        val archiveVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        val archiveVersionName = archiveInfo.versionName?.takeIf { it.isNotBlank() } ?: archiveVersionCode.toString()

        if (archiveVersionCode <= installed.versionCode) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.DOWNGRADE_REJECTED,
                message = "Downloaded APK build ($archiveVersionCode) is not newer than installed build (${installed.versionCode})."
            )
        }

        if (expectedVersionCode != null && expectedVersionCode > 0L && archiveVersionCode != expectedVersionCode) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.INVALID_APK,
                message = "Downloaded APK build ($archiveVersionCode) does not match release build ($expectedVersionCode)."
            )
        }

        val archiveSigners = extractSigningSha256Digests(archiveInfo)
        if (archiveSigners.isEmpty()) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.SIGNATURE_MISMATCH,
                message = "Downloaded APK does not contain a valid signing certificate."
            )
        }

        val normalizedExpectedCert = GitHubReleaseParser.normalizeHexSha256(expectedSigningCertSha256)
        if (normalizedExpectedCert != null && normalizedExpectedCert !in archiveSigners) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.SIGNATURE_MISMATCH,
                message = "Downloaded APK signing certificate does not match release metadata."
            )
        }

        if (installed.signingSha256Digests.isNotEmpty() &&
            archiveSigners.intersect(installed.signingSha256Digests).isEmpty()
        ) {
            return ApkVerificationResult.Invalid(
                reason = UpdateErrorReason.SIGNATURE_MISMATCH,
                message = "Update APK certificate does not match this installation. Installation blocked to protect your messages."
            )
        }

        return ApkVerificationResult.Valid(
            apkFile = apkFile,
            versionCode = archiveVersionCode,
            versionName = archiveVersionName,
            sha256Hex = actualSha256
        )
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPackageInfoWithSigners(
        pm: PackageManager,
        packageName: String
    ): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
            } else {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNATURES
                )
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getPackageArchiveInfoWithSigners(
        pm: PackageManager,
        archivePath: String
    ): PackageInfo? {
        return runCatching {
            val primary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(
                    archivePath,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
            } else {
                pm.getPackageArchiveInfo(
                    archivePath,
                    PackageManager.GET_SIGNATURES
                )
            }
            if (primary != null && extractSigningSha256Digests(primary).isNotEmpty()) {
                primary
            } else {
                pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNATURES) ?: primary
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractSigningSha256Digests(info: PackageInfo): Set<String> {
        val rawCerts = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.let { signingInfo ->
                    signingInfo.apkContentsSigners?.forEach { add(it.toByteArray()) }
                    signingInfo.signingCertificateHistory?.forEach { add(it.toByteArray()) }
                }
            }
            if (isEmpty()) {
                info.signatures?.forEach { add(it.toByteArray()) }
            }
        }
        return rawCerts.mapNotNull { certBytes ->
            runCatching { sha256Hex(certBytes) }.getOrNull()
        }.toSet()
    }

    private fun hasValidApkZipStructure(file: File): Boolean {
        return runCatching {
            val header = ByteArray(4)
            FileInputStream(file).use { input ->
                if (input.read(header) < 4) return false
            }
            if (header[0] != 0x50.toByte() ||
                header[1] != 0x4B.toByte() ||
                header[2] != 0x03.toByte() ||
                header[3] != 0x04.toByte()
            ) {
                return false
            }
            ZipFile(file).use { zip ->
                zip.getEntry("AndroidManifest.xml") != null
            }
        }.getOrDefault(false)
    }

    private fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
