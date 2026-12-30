package com.example.platform.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.example.domain.model.ApkVerificationResult
import com.example.domain.model.VerifiedApkInfo
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

object ApkVerifier {

    private val ZIP_LOCAL_FILE_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    fun verifyDownloadedApk(
        context: Context,
        apkFile: File,
        expectedSha256: String? = null
    ): ApkVerificationResult {
        if (!apkFile.exists() || !apkFile.isFile || apkFile.length() <= 4L) {
            return ApkVerificationResult.Invalid("Downloaded APK file is missing or empty.")
        }

        if (!hasZipMagicBytes(apkFile)) {
            return ApkVerificationResult.Invalid("Downloaded file is not a valid APK package.")
        }

        val actualSha256 = runCatching { computeFileSha256(apkFile) }.getOrElse {
            return ApkVerificationResult.Invalid("Unable to compute APK checksum.")
        }

        if (!expectedSha256.isNullOrBlank()) {
            val normalizedExpected = expectedSha256.trim().lowercase(Locale.ROOT)
            if (actualSha256 != normalizedExpected) {
                return ApkVerificationResult.Invalid(
                    "APK checksum mismatch. The download may be corrupted or tampered with."
                )
            }
        }

        val pm = context.packageManager
        val installedInfo = getInstalledPackageInfo(pm, context.packageName)
            ?: return ApkVerificationResult.Invalid("Could not inspect the currently installed app.")

        val archiveInfo = getArchivePackageInfo(pm, apkFile.absolutePath)
            ?: return ApkVerificationResult.Invalid("Downloaded APK could not be parsed by Android.")

        return validatePackageInfos(
            apkFile = apkFile,
            actualSha256 = actualSha256,
            installedPackageName = context.packageName,
            installedVersionCode = getLongVersionCodeCompat(installedInfo),
            installedSignerDigests = extractSignerSha256Digests(installedInfo),
            archivePackageName = archiveInfo.packageName,
            archiveVersionName = archiveInfo.versionName.orEmpty(),
            archiveVersionCode = getLongVersionCodeCompat(archiveInfo),
            archiveSignerDigests = extractSignerSha256Digests(archiveInfo)
        )
    }

    /**
     * Pure validation core (directly unit-testable with synthetic or real package metadata).
     */
    fun validatePackageInfos(
        apkFile: File,
        actualSha256: String,
        installedPackageName: String,
        installedVersionCode: Long,
        installedSignerDigests: Set<String>,
        archivePackageName: String?,
        archiveVersionName: String,
        archiveVersionCode: Long,
        archiveSignerDigests: Set<String>
    ): ApkVerificationResult {
        if (archivePackageName.isNullOrBlank() || archivePackageName != installedPackageName) {
            return ApkVerificationResult.Invalid(
                "Package ID mismatch (expected $installedPackageName, found ${archivePackageName ?: "unknown"})."
            )
        }

        if (archiveVersionCode <= installedVersionCode) {
            return ApkVerificationResult.Invalid(
                "Downloaded APK version code ($archiveVersionCode) is not newer than installed ($installedVersionCode)."
            )
        }

        if (installedSignerDigests.isEmpty() || archiveSignerDigests.isEmpty()) {
            return ApkVerificationResult.Invalid(
                "Signing certificate could not be verified for this APK."
            )
        }

        val signerCompatible = archiveSignerDigests.any { it in installedSignerDigests }
        if (!signerCompatible) {
            return ApkVerificationResult.Invalid(
                "Signing certificate does not match the installed app. Update blocked to protect your data."
            )
        }

        return ApkVerificationResult.Valid(
            VerifiedApkInfo(
                apkFile = apkFile,
                packageName = archivePackageName,
                versionName = archiveVersionName.ifBlank { archiveVersionCode.toString() },
                versionCode = archiveVersionCode,
                sha256Hex = actualSha256,
                signerSha256Digests = archiveSignerDigests
            )
        )
    }

    fun hasZipMagicBytes(file: File): Boolean {
        return runCatching {
            val header = ByteArray(4)
            FileInputStream(file).use { input ->
                val read = input.read(header)
                read == 4 && header.contentEquals(ZIP_LOCAL_FILE_MAGIC)
            }
        }.getOrDefault(false)
    }

    fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun computeBytesSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPackageInfo(pm: PackageManager, packageName: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(pm: PackageManager, archivePath: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getLongVersionCodeCompat(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSignerSha256Digests(info: PackageInfo): Set<String> {
        val rawSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
            }
        } else {
            info.signatures
        } ?: return emptySet()

        return rawSigs.mapNotNull { sig ->
            runCatching { computeBytesSha256(sig.toByteArray()) }.getOrNull()
        }.toSet()
    }
}
