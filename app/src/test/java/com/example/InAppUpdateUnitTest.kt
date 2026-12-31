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
import com.example.platform.update.AppUpdateStore
import com.example.platform.update.UpdateVersionComparator
import com.example.ui.components.UpdateAvailableDialog
import com.example.ui.components.UpdateAvailableIndicator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    private lateinit var store: AppUpdateStore

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        store = AppUpdateStore(app)
        store.clearPendingRelease()
    }

    @Test
    fun `version comparison and asset selection skip unsigned and prefer release over debug APK`() {
        assertTrue(UpdateVersionComparator.isNewerVersion("v1.1.0", "1.0"))
        assertTrue(UpdateVersionComparator.isNewerVersion("1.10.0", "1.2.0"))
        assertTrue(UpdateVersionComparator.isNewerVersion("1.2.0", "1.2.0-rc.1"))
        assertFalse(UpdateVersionComparator.isNewerVersion("v1.0.0", "1.0"))
        assertFalse(UpdateVersionComparator.isNewerVersion("0.9.9", "1.0"))
        assertEquals(null, UpdateVersionComparator.compareVersions("nightly", "1.0"))

        val validSha = "a".repeat(64)
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "Dauson SMS 1.2.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "dauson-sms-unsigned.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/example/dauson-sms/releases/download/v1.2.0/dauson-sms-unsigned.apk"
                },
                {
                  "name": "dauson-sms-debug.apk",
                  "size": 2000,
                  "browser_download_url": "https://github.com/example/dauson-sms/releases/download/v1.2.0/dauson-sms-debug.apk"
                },
                {
                  "name": "dauson-sms-v1.2.0.apk",
                  "size": 3000,
                  "digest": "sha256:$validSha",
                  "browser_download_url": "https://github.com/example/dauson-sms/releases/download/v1.2.0/dauson-sms-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val result = UpdateVersionComparator.parseLatestReleaseJson(json, "1.0")
        assertTrue(result is UpdateCheckResult.Available)
        val release = (result as UpdateCheckResult.Available).release
        assertEquals("dauson-sms-v1.2.0.apk", release.apkAssetName)
        assertEquals(validSha, release.expectedSha256)

        // Unsigned-only release is rejected
        val unsignedOnly = """
            {
              "tag_name": "v1.3.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "dauson-sms-unsigned.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/example/dauson-sms/releases/download/v1.3.0/dauson-sms-unsigned.apk"
                }
              ]
            }
        """.trimIndent()
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(unsignedOnly, "1.0") is UpdateCheckResult.Error)
    }

    @Test
    fun `official GitHub repository is configured and filters drafts prereleases and older or equal tags`() {
        assertEquals("dausonfrancis36-cloud/Dauson-", BuildConfig.UPDATE_GITHUB_REPO)
        assertTrue(UpdateVersionComparator.isValidRepoSlug(BuildConfig.UPDATE_GITHUB_REPO))
        assertEquals(
            "https://api.github.com/repos/dausonfrancis36-cloud/Dauson-/releases/latest",
            UpdateVersionComparator.buildLatestReleaseApiUrl(BuildConfig.UPDATE_GITHUB_REPO)
        )

        val defaultManager = AppUpdateManager(
            context = app,
            isOnlineChecker = { false },
            updateStore = store
        )
        assertTrue(defaultManager.isRepositoryConfigured)
        assertEquals("dausonfrancis36-cloud/Dauson-", defaultManager.configuredRepository)

        val draftJson = """{"tag_name":"v2.0.0","draft":true,"prerelease":false,"assets":[]}"""
        val prereleaseJson = """{"tag_name":"v2.0.0","draft":false,"prerelease":true,"assets":[]}"""
        val equalJson = """{"tag_name":"v1.0","draft":false,"prerelease":false,"assets":[]}"""
        val olderJson = """{"tag_name":"v0.9.0","draft":false,"prerelease":false,"assets":[]}"""

        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(draftJson, "1.0") is UpdateCheckResult.UpToDate)
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(prereleaseJson, "1.0") is UpdateCheckResult.UpToDate)
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(equalJson, "1.0") is UpdateCheckResult.UpToDate)
        assertTrue(UpdateVersionComparator.parseLatestReleaseJson(olderJson, "1.0") is UpdateCheckResult.UpToDate)
    }

    @Test
    fun `scenario 1 - online and newer release exists saves locally and shows indicator`() = runBlocking {
        val release = sampleRelease()
        val manager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "example/dauson-sms" },
            installedVersionProvider = { "1.0" },
            isOnlineChecker = { true },
            updateStore = store,
            releaseFetcherFn = { _, _ -> UpdateCheckResult.Available(release) }
        )

        val check = manager.checkForUpdates(force = true)
        assertTrue(check is UpdateCheckResult.Available)
        assertTrue(manager.status.value.showsAvailableIndicator)
        val state = manager.status.value as UpdateStatus.UpdateAvailable
        assertFalse(state.isOfflineCached)
        assertEquals("1.2.0", store.loadPendingRelease("1.0")?.versionName)
    }

    @Test
    fun `scenario 2 - online and no newer release clears cached update and hides indicator`() = runBlocking {
        store.savePendingRelease(sampleRelease())
        val manager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "example/dauson-sms" },
            installedVersionProvider = { "1.0" },
            isOnlineChecker = { true },
            updateStore = store,
            releaseFetcherFn = { _, _ -> UpdateCheckResult.UpToDate("1.0", "v1.0") }
        )

        val check = manager.checkForUpdates(force = true)
        assertTrue(check is UpdateCheckResult.UpToDate)
        assertFalse(manager.status.value.showsAvailableIndicator)
        assertNull(store.loadPendingRelease("1.0"))
    }

    @Test
    fun `scenario 3 - offline after update detected persists indicator across restart and handles transient error`() = runBlocking {
        val release = sampleRelease()
        // First session (online): detect update and persist locally
        val onlineManager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "example/dauson-sms" },
            installedVersionProvider = { "1.0" },
            isOnlineChecker = { true },
            updateStore = store,
            releaseFetcherFn = { _, _ -> UpdateCheckResult.Available(release) }
        )
        onlineManager.checkForUpdates(force = true)

        // Second session (cold start while offline): indicator is visible immediately without internet
        val offlineManager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "example/dauson-sms" },
            installedVersionProvider = { "1.0" },
            isOnlineChecker = { false },
            updateStore = store,
            releaseFetcherFn = { _, _ -> throw AssertionError("Should not hit network while offline") }
        )
        assertTrue(offlineManager.status.value.showsAvailableIndicator)
        val initial = offlineManager.status.value as UpdateStatus.UpdateAvailable
        assertTrue(initial.isOfflineCached)
        assertEquals("1.2.0", initial.release.versionName)

        // Calling checkForUpdates while offline still preserves the indicator
        val checkResult = offlineManager.checkForUpdates(force = true)
        assertTrue(checkResult is UpdateCheckResult.Available)
        assertTrue(offlineManager.status.value.showsAvailableIndicator)

        // Attempting download while offline shows clear retryable error AND keeps indicator visible
        offlineManager.downloadAndVerifyUpdate(release)
        assertTrue(offlineManager.status.value is UpdateStatus.Error)
        assertTrue(offlineManager.status.value.showsAvailableIndicator)

        // Transient network error while online also preserves cached update
        val flakyManager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "example/dauson-sms" },
            installedVersionProvider = { "1.0" },
            isOnlineChecker = { true },
            updateStore = store,
            releaseFetcherFn = { _, _ -> UpdateCheckResult.Error("Timeout") }
        )
        flakyManager.checkForUpdates(force = true)
        assertTrue(flakyManager.status.value.showsAvailableIndicator)

        // After upgrading installed app to v1.2.0, stale cached update is automatically cleared
        assertNull(store.loadPendingRelease("1.2.0"))
    }

    @Test
    fun `scenario 4 - offline before any update detected shows no false indicator`() = runBlocking {
        val manager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "example/dauson-sms" },
            installedVersionProvider = { "1.0" },
            isOnlineChecker = { false },
            updateStore = store,
            releaseFetcherFn = { _, _ -> throw AssertionError("Should not hit network while offline") }
        )

        assertFalse(manager.status.value.showsAvailableIndicator)
        val result = manager.checkForUpdates(force = true)
        assertTrue(result is UpdateCheckResult.Error)
        assertFalse(manager.status.value.showsAvailableIndicator)
    }

    @Test
    fun `scenario 5 - download interrupted cleans partial file keeps indicator and succeeds on retry`() = runBlocking {
        val release = sampleRelease()
        var attempt = 0
        val verified = VerifiedApkInfo(
            apkFile = File(app.cacheDir, "updates/dummy.apk"),
            packageName = app.packageName,
            versionName = "1.2.0",
            versionCode = 2L,
            sha256Hex = "a".repeat(64),
            signerSha256Digests = setOf("b".repeat(64))
        )

        val manager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "example/dauson-sms" },
            installedVersionProvider = { "1.0" },
            isOnlineChecker = { true },
            canInstallChecker = { true },
            updateStore = store,
            apkVerifierFn = { _, f, _ -> ApkVerificationResult.Valid(verified.copy(apkFile = f)) },
            downloaderFn = { _, partFile, finalFile, onProgress ->
                attempt++
                if (attempt == 1) {
                    partFile.parentFile?.mkdirs()
                    partFile.writeBytes(byteArrayOf(0x50, 0x4B))
                    onProgress(2L, 100L)
                    Result.failure(IllegalStateException("Connection dropped mid-download."))
                } else {
                    finalFile.parentFile?.mkdirs()
                    finalFile.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02))
                    onProgress(100L, 100L)
                    Result.success(finalFile)
                }
            }
        )

        // Attempt 1: interrupted download
        manager.downloadAndVerifyUpdate(release)
        assertTrue(manager.status.value is UpdateStatus.Error)
        assertTrue(manager.status.value.showsAvailableIndicator)
        val partFile = File(app.cacheDir, "updates/dauson_sms_v1.2.0.apk.part")
        assertFalse(partFile.exists())

        // Attempt 2: retry succeeds and passes verification
        manager.downloadAndVerifyUpdate(release)
        assertTrue(manager.status.value is UpdateStatus.ReadyToInstall)
        assertTrue(manager.status.value.showsAvailableIndicator)
    }

    @Test
    fun `scenario 6 - APK verification and FileProvider install compatibility`() = runBlocking {
        val updatesDir = File(app.cacheDir, "updates").apply { mkdirs() }
        val nonZip = File(updatesDir, "bad.apk").apply { writeText("not an apk") }
        assertTrue(ApkVerifier.verifyDownloadedApk(app, nonZip) is ApkVerificationResult.Invalid)

        val validZip = File(updatesDir, "compat.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00))
        }
        val sha = ApkVerifier.computeFileSha256(validZip)
        assertTrue(ApkVerifier.verifyDownloadedApk(app, validZip, expectedSha256 = "0".repeat(64)) is ApkVerificationResult.Invalid)

        val signerA = "1".repeat(64)
        val signerB = "2".repeat(64)
        val pkg = app.packageName

        // Compatible upgrade succeeds
        assertTrue(
            ApkVerifier.validatePackageInfos(validZip, sha, pkg, 1L, setOf(signerA), pkg, "1.2.0", 2L, setOf(signerA))
                is ApkVerificationResult.Valid
        )
        // Package mismatch, downgrade, and signer mismatch are blocked
        assertTrue(
            ApkVerifier.validatePackageInfos(validZip, sha, pkg, 1L, setOf(signerA), "com.other.app", "1.2.0", 2L, setOf(signerA))
                is ApkVerificationResult.Invalid
        )
        assertTrue(
            ApkVerifier.validatePackageInfos(validZip, sha, pkg, 5L, setOf(signerA), pkg, "1.0", 5L, setOf(signerA))
                is ApkVerificationResult.Invalid
        )
        assertTrue(
            ApkVerifier.validatePackageInfos(validZip, sha, pkg, 1L, setOf(signerA), pkg, "1.2.0", 2L, setOf(signerB))
                is ApkVerificationResult.Invalid
        )

        var canInstall = false
        val release = sampleRelease()
        val verified = VerifiedApkInfo(validZip, pkg, "1.2.0", 2L, sha, setOf(signerA))
        val manager = AppUpdateManager(
            context = app,
            repositorySlugProvider = { "" },
            installedVersionProvider = { "1.0" },
            canInstallChecker = { canInstall },
            updateStore = store,
            apkVerifierFn = { _, f, _ -> ApkVerificationResult.Valid(verified.copy(apkFile = f)) }
        )

        manager.setStatusForTest(UpdateStatus.PermissionRequired(release, verified))
        assertFalse(manager.launchInstaller(release, verified).isSuccess)
        canInstall = true
        manager.onAppResumed()
        assertTrue(manager.status.value is UpdateStatus.ReadyToInstall)

        val intent = manager.buildInstallIntent(verified).getOrThrow()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertEquals("$pkg.fileprovider", intent.data?.authority)

        nonZip.delete()
        validZip.delete()
        Unit
    }

    @Test
    fun `indicator hides when up to date and glows when update is available`() {
        val statusState = androidx.compose.runtime.mutableStateOf<UpdateStatus>(UpdateStatus.UpToDate("1.0"))
        var clicked = false

        composeRule.setContent {
            MaterialTheme {
                UpdateAvailableIndicator(
                    updateStatus = statusState.value,
                    onClick = { clicked = true }
                )
            }
        }

        composeRule.onAllNodesWithTag("update_available_indicator").assertCountEquals(0)
        composeRule.runOnIdle {
            statusState.value = UpdateStatus.UpdateAvailable(sampleRelease(), isOfflineCached = true)
        }
        composeRule.onNodeWithTag("update_available_indicator").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("update_glowing_dot", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Update Available").assertIsDisplayed()
        assertTrue(clicked)
    }

    @Test
    fun `dialog shows offline notice progress retry and install confirmation`() {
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
            UpdateStatus.UpdateAvailable(release, isOfflineCached = true)
        )
        var downloadTapped = false
        var installTapped = false

        composeRule.setContent {
            MaterialTheme {
                UpdateAvailableDialog(
                    installedVersionName = "1.0",
                    updateStatus = dialogState.value,
                    onDownloadClick = { downloadTapped = true },
                    onCancelDownloadClick = {},
                    onInstallClick = { installTapped = true },
                    onGrantInstallPermissionClick = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("Saved offline · Connect to the internet to download this update.").assertIsDisplayed()
        composeRule.onNodeWithTag("download_update_button").performClick()
        assertTrue(downloadTapped)

        composeRule.runOnIdle {
            dialogState.value = UpdateStatus.Downloading(release, 5_000_000L, 10_000_000L)
        }
        composeRule.onNodeWithTag("update_download_progress").assertIsDisplayed()

        composeRule.runOnIdle {
            dialogState.value = UpdateStatus.Error("Connection dropped.", release)
        }
        composeRule.onNodeWithTag("retry_update_button").assertIsDisplayed()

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
        apkAssetName = "dauson-sms-v1.2.0.apk",
        apkDownloadUrl = "https://github.com/example/dauson-sms/releases/download/v1.2.0/dauson-sms-v1.2.0.apk",
        apkSizeBytes = 10_000_000L,
        expectedSha256 = "a".repeat(64)
    )
}
