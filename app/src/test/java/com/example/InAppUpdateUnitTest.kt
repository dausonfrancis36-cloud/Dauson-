package com.example

import android.app.Application
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.ApkVerificationResult
import com.example.domain.model.AppUpdateRelease
import com.example.domain.model.UpdateCheckResult
import com.example.domain.model.UpdateStatus
import com.example.domain.model.VerifiedApkInfo
import com.example.platform.update.ApkVerifier
import com.example.platform.update.AppUpdateManager
import com.example.platform.update.UpdateVersionComparator
import com.example.ui.components.UpdateAvailableDialog
import com.example.ui.components.UpdateAvailableIndicator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InAppUpdateUnitTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `version comparison handles semver numeric and prerelease tags accurately`() {
        assertTrue(UpdateVersionComparator.isNewerVersion("v1.1.0", "1.0"))
        assertTrue(UpdateVersionComparator.isNewerVersion("1.10.0", "1.2.0"))
        assertTrue(UpdateVersionComparator.isNewerVersion("1.2.0", "1.2.0-rc.1"))
        assertFalse(UpdateVersionComparator.isNewerVersion("v1.0.0", "1.0"))
        assertFalse(UpdateVersionComparator.isNewerVersion("0.9.9", "1.0"))
        assertFalse(UpdateVersionComparator.isNewerVersion("1.0-beta.1", "1.0"))
        assertEquals(null, UpdateVersionComparator.compareVersions("nightly", "1.0"))
    }

    @Test
    fun `repo slug and GitHub download URL validation enforce official HTTPS hosts`() {
        assertTrue(UpdateVersionComparator.isValidRepoSlug("owner/dauson-sms"))
        assertFalse(UpdateVersionComparator.isValidRepoSlug(""))
        assertFalse(UpdateVersionComparator.isValidRepoSlug("owner/../evil"))
        assertFalse(UpdateVersionComparator.isValidRepoSlug("https://github.com/owner/repo"))

        assertTrue(
            UpdateVersionComparator.isAllowedGitHubDownloadUrl(
                "https://github.com/owner/repo/releases/download/v1.1.0/app-release.apk"
            )
        )
        assertTrue(
            UpdateVersionComparator.isAllowedGitHubDownloadUrl(
                "https://objects.githubusercontent.com/some/path/app.apk"
            )
        )
        assertFalse(
            UpdateVersionComparator.isAllowedGitHubDownloadUrl(
                "http://github.com/owner/repo/releases/download/v1.1.0/app.apk"
            )
        )
        assertFalse(
            UpdateVersionComparator.isAllowedGitHubDownloadUrl(
                "https://github.com.evil.example/app.apk"
            )
        )
    }

    @Test
    fun `release JSON parser detects newer release selects signed APK and extracts sha256`() {
        val validSha = "a".repeat(64)
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "Dauson SMS 1.2.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-30T10:00:00Z",
              "body": "Bug fixes and faster search.",
              "html_url": "https://github.com/example/dauson-sms/releases/tag/v1.2.0",
              "assets": [
                {
                  "name": "dauson-sms-unsigned.apk",
                  "size": 10000000,
                  "browser_download_url": "https://github.com/example/dauson-sms/releases/download/v1.2.0/dauson-sms-unsigned.apk"
                },
                {
                  "name": "dauson-sms-release.apk",
                  "size": 12582912,
                  "digest": "sha256:$validSha",
                  "browser_download_url": "https://github.com/example/dauson-sms/releases/download/v1.2.0/dauson-sms-release.apk"
                }
              ]
            }
        """.trimIndent()

        val result = UpdateVersionComparator.parseLatestReleaseJson(json, "1.0")
        assertTrue(result is UpdateCheckResult.Available)
        val release = (result as UpdateCheckResult.Available).release
        assertEquals("1.2.0", release.versionName)
        assertEquals("dauson-sms-release.apk", release.apkAssetName)
        assertEquals(validSha, release.expectedSha256)
        assertEquals(12582912L, release.apkSizeBytes)
    }

    @Test
    fun `release JSON parser ignores equal older draft prerelease and untrusted URLs`() {
        val sameVersion = """{"tag_name":"v1.0.0","draft":false,"prerelease":false,"assets":[]}"""
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(sameVersion, "1.0") is UpdateCheckResult.UpToDate)

        val prerelease = """{"tag_name":"v2.0.0-beta.1","draft":false,"prerelease":true,"assets":[]}"""
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(prerelease, "1.0") is UpdateCheckResult.UpToDate)

        val draft = """{"tag_name":"v2.0.0","draft":true,"prerelease":false,"assets":[]}"""
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(draft, "1.0") is UpdateCheckResult.UpToDate)

        val untrustedAsset = """
            {
              "tag_name": "v2.0.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "evil.apk",
                  "size": 1234,
                  "browser_download_url": "https://attacker.example/evil.apk"
                }
              ]
            }
        """.trimIndent()
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(untrustedAsset, "1.0") is UpdateCheckResult.Error)
    }

    @Test
    fun `ApkVerifier rejects invalid bytes mismatched checksum package ID downgrade and signer mismatch`() {
        val updatesDir = File(app.cacheDir, "updates").apply { mkdirs() }
        val nonZip = File(updatesDir, "bad.apk").apply { writeText("not an apk") }
        assertTrue(ApkVerifier.verifyDownloadedApk(app, nonZip) is ApkVerificationResult.Invalid)

        val fakeZip = File(updatesDir, "zip.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02, 0x03, 0x04))
        }
        val actualSha = ApkVerifier.computeFileSha256(fakeZip)
        val wrongShaResult = ApkVerifier.verifyDownloadedApk(app, fakeZip, expectedSha256 = "0".repeat(64))
        assertTrue(wrongShaResult is ApkVerificationResult.Invalid)

        val signerA = "1".repeat(64)
        val signerB = "2".repeat(64)
        val pkg = app.packageName

        // Valid upgrade
        assertTrue(
            ApkVerifier.validatePackageInfos(
                apkFile = fakeZip,
                actualSha256 = actualSha,
                installedPackageName = pkg,
                installedVersionCode = 1L,
                installedSignerDigests = setOf(signerA),
                archivePackageName = pkg,
                archiveVersionName = "1.1.0",
                archiveVersionCode = 2L,
                archiveSignerDigests = setOf(signerA)
            ) is ApkVerificationResult.Valid
        )

        // Package ID mismatch
        assertTrue(
            ApkVerifier.validatePackageInfos(
                apkFile = fakeZip,
                actualSha256 = actualSha,
                installedPackageName = pkg,
                installedVersionCode = 1L,
                installedSignerDigests = setOf(signerA),
                archivePackageName = "com.other.app",
                archiveVersionName = "1.1.0",
                archiveVersionCode = 2L,
                archiveSignerDigests = setOf(signerA)
            ) is ApkVerificationResult.Invalid
        )

        // Downgrade / same versionCode
        assertTrue(
            ApkVerifier.validatePackageInfos(
                apkFile = fakeZip,
                actualSha256 = actualSha,
                installedPackageName = pkg,
                installedVersionCode = 5L,
                installedSignerDigests = setOf(signerA),
                archivePackageName = pkg,
                archiveVersionName = "1.0",
                archiveVersionCode = 5L,
                archiveSignerDigests = setOf(signerA)
            ) is ApkVerificationResult.Invalid
        )

        // Signing certificate mismatch
        assertTrue(
            ApkVerifier.validatePackageInfos(
                apkFile = fakeZip,
                actualSha256 = actualSha,
                installedPackageName = pkg,
                installedVersionCode = 1L,
                installedSignerDigests = setOf(signerA),
                archivePackageName = pkg,
                archiveVersionName = "1.1.0",
                archiveVersionCode = 2L,
                archiveSignerDigests = setOf(signerB)
            ) is ApkVerificationResult.Invalid
        )

        nonZip.delete()
        fakeZip.delete()
    }

    @Test
    fun `AppUpdateManager reports NotConfigured without false indicator and builds valid FileProvider install intent`() = runBlocking {
        var canInstall = false
        val updatesDir = File(app.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, "test_update.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00))
        }
        val release = sampleRelease()
        val verified = VerifiedApkInfo(
            apkFile = apkFile,
            packageName = app.packageName,
            versionName = "1.2.0",
            versionCode = 2L,
            sha256Hex = ApkVerifier.computeFileSha256(apkFile),
            signerSha256Digests = setOf("a".repeat(64))
        )

        val manager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "" },
            installedVersionProvider = { "1.0" },
            canInstallChecker = { canInstall },
            apkVerifierFn = { _, f, _ ->
                ApkVerificationResult.Valid(verified.copy(apkFile = f))
            }
        )

        assertTrue(manager.checkForUpdates(force = true) is UpdateCheckResult.NotConfigured)
        assertFalse(manager.status.value.showsAvailableIndicator)

        // Untrusted download URL is blocked cleanly
        manager.downloadAndVerifyUpdate(
            release.copy(apkDownloadUrl = "https://untrusted.example/app.apk")
        )
        assertTrue(manager.status.value is UpdateStatus.Error)

        // PermissionRequired transitions to ReadyToInstall on resume without auto-installing
        manager.setStatusForTest(UpdateStatus.PermissionRequired(release, verified))
        assertFalse(manager.launchInstaller(release, verified).isSuccess)
        canInstall = true
        manager.onAppResumed()
        assertTrue(manager.status.value is UpdateStatus.ReadyToInstall)

        // FileProvider install intent uses proper MIME type and read URI grant flag
        val intentResult = manager.buildInstallIntent(verified)
        assertTrue(intentResult.isSuccess)
        val intent = intentResult.getOrThrow()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertEquals("${app.packageName}.fileprovider", intent.data?.authority)

        apkFile.delete()
        Unit
    }

    @Test
    fun `UpdateAvailableIndicator hides when up to date and glows when update is available`() {
        val statusState = androidx.compose.runtime.mutableStateOf<UpdateStatus>(UpdateStatus.UpToDate("1.0"))
        var indicatorClicked = false

        composeRule.setContent {
            MaterialTheme {
                UpdateAvailableIndicator(
                    updateStatus = statusState.value,
                    onClick = { indicatorClicked = true }
                )
            }
        }

        composeRule.onAllNodesWithTag("update_available_indicator").assertCountEquals(0)

        composeRule.runOnIdle {
            statusState.value = UpdateStatus.UpdateAvailable(sampleRelease())
        }

        composeRule.onNodeWithTag("update_available_indicator").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("update_glowing_dot", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Update Available").assertIsDisplayed()
        assertTrue(indicatorClicked)
    }

    @Test
    fun `UpdateAvailableDialog displays version download progress and install approval steps`() {
        val release = sampleRelease()
        val verified = VerifiedApkInfo(
            apkFile = File(app.cacheDir, "dummy.apk"),
            packageName = app.packageName,
            versionName = "1.2.0",
            versionCode = 2L,
            sha256Hex = "abcdef1234567890".repeat(4),
            signerSha256Digests = setOf("1".repeat(64))
        )
        val dialogState = androidx.compose.runtime.mutableStateOf<UpdateStatus>(
            UpdateStatus.UpdateAvailable(release)
        )
        var downloadTapped = false
        var installTapped = false
        var permissionTapped = false

        composeRule.setContent {
            MaterialTheme {
                UpdateAvailableDialog(
                    installedVersionName = "1.0",
                    updateStatus = dialogState.value,
                    onDownloadClick = { downloadTapped = true },
                    onCancelDownloadClick = {},
                    onInstallClick = { installTapped = true },
                    onGrantInstallPermissionClick = { permissionTapped = true },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("Version 1.2.0").assertIsDisplayed()
        composeRule.onNodeWithTag("download_update_button").performClick()
        assertTrue(downloadTapped)

        composeRule.runOnIdle {
            dialogState.value = UpdateStatus.Downloading(release, 5_000_000L, 10_000_000L)
        }
        composeRule.onNodeWithTag("update_download_progress").assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_update_download_button").assertIsDisplayed()

        composeRule.runOnIdle {
            dialogState.value = UpdateStatus.PermissionRequired(release, verified)
        }
        composeRule.onNodeWithTag("grant_install_permission_button").performClick()
        assertTrue(permissionTapped)

        composeRule.runOnIdle {
            dialogState.value = UpdateStatus.ReadyToInstall(release, verified)
        }
        composeRule.onNodeWithTag("install_update_button").performClick()
        assertTrue(installTapped)
    }

    private fun sampleRelease() = AppUpdateRelease(
        tagName = "v1.2.0",
        versionName = "1.2.0",
        releaseTitle = "Dauson SMS 1.2.0",
        releaseNotes = "Improved reliability and bug fixes.",
        publishedAtIso = "2026-12-30T10:00:00Z",
        apkAssetName = "dauson-sms-release.apk",
        apkDownloadUrl = "https://github.com/example/dauson-sms/releases/download/v1.2.0/dauson-sms-release.apk",
        apkSizeBytes = 10_000_000L,
        expectedSha256 = "a".repeat(64)
    )
}
