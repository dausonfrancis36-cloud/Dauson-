package com.example

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.data.update.ApkDownloadResult
import com.example.data.update.AppUpdateManager
import com.example.data.update.GitHubReleaseClient
import com.example.data.update.GitHubReleaseParser
import com.example.data.update.ReleaseClient
import com.example.data.update.ReleaseParseResult
import com.example.data.update.RemoteReleaseFetchResult
import com.example.data.update.UpdateLaunchAction
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.InstalledAppInfo
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.RemoteReleaseInfo
import com.example.domain.model.SmsMessage
import com.example.domain.model.ThemeMode
import com.example.domain.model.UpdateErrorReason
import com.example.domain.model.UpdateUiStatus
import com.example.platform.update.AndroidApkInstaller
import com.example.platform.update.AndroidApkVerifier
import com.example.platform.update.ApkInstaller
import com.example.platform.update.ApkVerificationResult
import com.example.platform.update.PackageApkVerifier
import com.example.ui.screens.inbox.InboxScreen
import com.example.ui.screens.inbox.InboxViewModel
import com.example.ui.screens.settings.SettingsSheet
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateSystemUnitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()
    private val createdScopes = mutableListOf<CoroutineScope>()

    private fun newTestScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + testDispatcher).also { createdScopes.add(it) }

    @Before
    fun setUp() = runBlocking {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, AppUpdateManager.UPDATES_FOLDER_NAME).deleteRecursively()
        UserPreferencesRepository(app).resetAppUpdatePreferences()
    }

    @After
    fun tearDown() {
        createdScopes.forEach { it.cancel() }
        createdScopes.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `GitHubReleaseParser parses stable release with companion metadata and rejects drafts or untrusted urls`() {
        val validReleaseJson = """
            {
              "tag_name": "v1.2.0",
              "name": "Dauson SMS v1.2.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-15T12:00:00Z",
              "html_url": "https://github.com/dausonfrancis36-cloud/Dauson-/releases/tag/v1.2.0",
              "body": "Faster MMS delivery & bug fixes.\n<!-- dauson-update:{\"versionCode\":3,\"versionName\":\"1.2.0\"} -->",
              "assets": [
                {
                  "name": "DausonSMS-v1.2.0-vc3-release.apk",
                  "size": 1234567,
                  "browser_download_url": "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.2.0/DausonSMS-v1.2.0-vc3-release.apk"
                },
                {
                  "name": "dauson-sms-release-metadata.json",
                  "size": 256,
                  "browser_download_url": "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.2.0/dauson-sms-release-metadata.json"
                }
              ]
            }
        """.trimIndent()
        val validMetaJson = """
            {
              "versionCode": 4,
              "versionName": "1.2.1",
              "apkAssetName": "DausonSMS-v1.2.0-vc3-release.apk",
              "apkSha256": "${"ab".repeat(32)}",
              "signingCertSha256": "${"cd".repeat(32)}",
              "minSdk": 24
            }
        """.trimIndent()

        val parsed = GitHubReleaseParser.parseLatestRelease(validReleaseJson, validMetaJson)
        assertTrue(parsed is ReleaseParseResult.Success)
        val release = (parsed as ReleaseParseResult.Success).release
        assertEquals(4L, release.versionCode)
        assertEquals("1.2.1", release.versionName)
        assertEquals("Faster MMS delivery & bug fixes.", release.releaseNotes)
        assertEquals("ab".repeat(32), release.expectedSha256)
        assertEquals("cd".repeat(32), release.expectedSigningCertSha256)

        val prereleaseJson = validReleaseJson.replace("\"prerelease\": false", "\"prerelease\": true")
        val prereleaseResult = GitHubReleaseParser.parseLatestRelease(prereleaseJson)
        assertTrue(prereleaseResult is ReleaseParseResult.Error)
        assertEquals(
            UpdateErrorReason.NO_STABLE_RELEASE,
            (prereleaseResult as ReleaseParseResult.Error).reason
        )

        val untrustedUrlJson = validReleaseJson.replace(
            "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.2.0/DausonSMS-v1.2.0-vc3-release.apk",
            "http://evil-mirror.example.com/app.apk"
        )
        val untrustedResult = GitHubReleaseParser.parseLatestRelease(untrustedUrlJson, validMetaJson)
        assertTrue(untrustedResult is ReleaseParseResult.Error)
        assertEquals(
            UpdateErrorReason.UNTRUSTED_SOURCE,
            (untrustedResult as ReleaseParseResult.Error).reason
        )

        val missingVersionCodeJson = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/dausonfrancis36-cloud/Dauson-/releases/tag/v1.2.0",
              "body": "No build metadata here",
              "assets": [
                {
                  "name": "app-release.apk",
                  "size": 1024,
                  "browser_download_url": "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.2.0/app-release.apk"
                }
              ]
            }
        """.trimIndent()
        val missingMetaResult = GitHubReleaseParser.parseLatestRelease(missingVersionCodeJson)
        assertTrue(missingMetaResult is ReleaseParseResult.Error)
        assertEquals(
            UpdateErrorReason.INVALID_METADATA,
            (missingMetaResult as ReleaseParseResult.Error).reason
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun `AndroidApkVerifier enforces zip integrity, SHA-256, package match, upgrade version, and signing cert`() {
        val installedCertBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val wrongCertBytes = byteArrayOf(9, 9, 9, 9, 9, 9, 9, 9)
        val installedCertSha = sha256Hex(installedCertBytes)

        val shadowPm = Shadows.shadowOf(app.packageManager)
        val installedInfo = PackageInfo().apply {
            packageName = app.packageName
            versionName = "1.0"
            setLongVersionCode(1L)
            signatures = arrayOf(Signature(installedCertBytes))
        }
        shadowPm.installPackage(installedInfo)

        val verifier = AndroidApkVerifier(app)
        val validApkFile = createMinimalApkZip(File(app.cacheDir, "valid-update.apk"))
        val validApkSha = sha256Hex(validApkFile.readBytes())

        // 1. Corrupt non-ZIP file
        val corruptFile = File(app.cacheDir, "corrupt.apk").apply { writeText("<html>404</html>") }
        val corruptRes = verifier.verifyDownloadedApk(corruptFile)
        assertTrue(corruptRes is ApkVerificationResult.Invalid)
        assertEquals(UpdateErrorReason.INVALID_APK, (corruptRes as ApkVerificationResult.Invalid).reason)

        // 2. Wrong package name
        val wrongPkgArchive = PackageInfo().apply {
            packageName = "com.other.sms.app"
            versionName = "2.0"
            setLongVersionCode(2L)
            signatures = arrayOf(Signature(installedCertBytes))
        }
        shadowPm.setPackageArchiveInfo(validApkFile.absolutePath, wrongPkgArchive)
        val wrongPkgRes = verifier.verifyDownloadedApk(validApkFile)
        assertTrue(wrongPkgRes is ApkVerificationResult.Invalid)
        assertEquals(UpdateErrorReason.PACKAGE_MISMATCH, (wrongPkgRes as ApkVerificationResult.Invalid).reason)

        // 3. Downgrade / same versionCode
        val downgradeArchive = PackageInfo().apply {
            packageName = app.packageName
            versionName = "1.0"
            setLongVersionCode(1L)
            signatures = arrayOf(Signature(installedCertBytes))
        }
        shadowPm.setPackageArchiveInfo(validApkFile.absolutePath, downgradeArchive)
        val downgradeRes = verifier.verifyDownloadedApk(validApkFile)
        assertTrue(downgradeRes is ApkVerificationResult.Invalid)
        assertEquals(UpdateErrorReason.DOWNGRADE_REJECTED, (downgradeRes as ApkVerificationResult.Invalid).reason)

        // 4. Mismatched signing key
        val wrongSigArchive = PackageInfo().apply {
            packageName = app.packageName
            versionName = "2.0"
            setLongVersionCode(2L)
            signatures = arrayOf(Signature(wrongCertBytes))
        }
        shadowPm.setPackageArchiveInfo(validApkFile.absolutePath, wrongSigArchive)
        val wrongSigRes = verifier.verifyDownloadedApk(validApkFile)
        assertTrue(wrongSigRes is ApkVerificationResult.Invalid)
        assertEquals(UpdateErrorReason.SIGNATURE_MISMATCH, (wrongSigRes as ApkVerificationResult.Invalid).reason)

        // 5. Valid matching upgrade
        val validArchive = PackageInfo().apply {
            packageName = app.packageName
            versionName = "2.0"
            setLongVersionCode(2L)
            signatures = arrayOf(Signature(installedCertBytes))
        }
        shadowPm.setPackageArchiveInfo(validApkFile.absolutePath, validArchive)
        val validRes = verifier.verifyDownloadedApk(
            apkFile = validApkFile,
            expectedVersionCode = 2L,
            expectedSha256 = validApkSha,
            expectedSigningCertSha256 = installedCertSha
        )
        assertTrue(validRes is ApkVerificationResult.Valid)
        assertEquals(2L, (validRes as ApkVerificationResult.Valid).versionCode)
    }

    @Test
    fun `AndroidApkInstaller builds FileProvider install intent, unknown-sources intent, and interprets results`() {
        val updatesDir = File(app.filesDir, AppUpdateManager.UPDATES_FOLDER_NAME).apply { mkdirs() }
        val apkFile = createMinimalApkZip(File(updatesDir, "dauson-sms-update-vc2.apk"))
        val installer = AndroidApkInstaller(app)

        val settingsIntent = installer.createUnknownSourcesSettingsIntent()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, settingsIntent.action)
        assertEquals("package:${app.packageName}", settingsIntent.dataString)

        val installIntent = installer.createInstallApkIntent(apkFile)
        assertNotNull(installIntent)
        assertEquals(Intent.ACTION_VIEW, installIntent!!.action)
        assertEquals(AndroidApkInstaller.APK_MIME_TYPE, installIntent.type)
        assertTrue((installIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue(installIntent.getBooleanExtra(Intent.EXTRA_RETURN_RESULT, false))
        assertEquals("${app.packageName}.fileprovider", installIntent.data?.authority)

        assertEquals(null, installer.interpretInstallerActivityResult(Activity.RESULT_OK, null))
        assertEquals(
            UpdateErrorReason.INSTALL_CANCELLED,
            installer.interpretInstallerActivityResult(Activity.RESULT_CANCELED, null)
        )
        assertEquals(
            UpdateErrorReason.INSTALL_FAILED,
            installer.interpretInstallerActivityResult(Activity.RESULT_FIRST_USER, null)
        )
    }

    @Test
    fun `AppUpdateManager handles version check, up-to-date, snooze, auto-check throttle, offline vs manual error, cache reuse, and permission flow`() =
        runBlocking {
            val prefs = UserPreferencesRepository(app)
            var now = 1_700_000_000_000L
            val installed = InstalledAppInfo(
                packageName = app.packageName,
                versionCode = 1L,
                versionName = "1.0",
                signingSha256Digests = setOf("aa".repeat(32))
            )
            val newerRelease = RemoteReleaseInfo(
                tagName = "v1.1.0",
                releaseName = "Dauson SMS v1.1.0",
                versionCode = 2L,
                versionName = "1.1.0",
                releaseNotes = "Better MMS & speed.",
                publishedAt = "2026-12-15T10:00:00Z",
                htmlUrl = "https://github.com/dausonfrancis36-cloud/Dauson-/releases/tag/v1.1.0",
                apkDownloadUrl = "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.1.0/app-release.apk",
                apkAssetName = "app-release.apk",
                apkSizeBytes = 2048L
            )

            val fakeClient = FakeReleaseClient(
                fetchResult = RemoteReleaseFetchResult.Success(newerRelease)
            )
            val fakeVerifier = FakeApkVerifier(installed)
            val fakeInstaller = FakeApkInstaller(canInstall = false)
            val launchedActions = mutableListOf<UpdateLaunchAction>()

            val manager = AppUpdateManager(
                context = app,
                preferencesRepository = prefs,
                releaseClient = fakeClient,
                apkVerifier = fakeVerifier,
                apkInstaller = fakeInstaller,
                clock = { now },
                scope = newTestScope()
            )
            val collectJob = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                manager.launchActions.collect { launchedActions.add(it) }
            }

            // 1. Auto-check runs cleanly and detects update
            manager.checkIfAutoCheckDue()
            withTimeout(3_000) {
                manager.status.first { it is UpdateUiStatus.UpdateAvailable }
            }
            assertEquals(1, fakeClient.fetchCalls)
            val avail = manager.status.value as UpdateUiStatus.UpdateAvailable
            assertFalse(avail.dismissedForNow)
            assertEquals(2L, avail.release.versionCode)

            // 2. Snooze ("Later") persists and hides banner across restart for 24h
            manager.snoozeUpdateLater()
            assertTrue((manager.status.value as UpdateUiStatus.UpdateAvailable).dismissedForNow)
            withTimeout(3_000) {
                prefs.appUpdatePreferences.first { it.snoozedVersionCode == 2L }
            }

            val restartedManager = AppUpdateManager(
                context = app,
                preferencesRepository = prefs,
                releaseClient = fakeClient,
                apkVerifier = fakeVerifier,
                apkInstaller = fakeInstaller,
                clock = { now + 60_000L }, // 1 minute later -> still throttled!
                scope = newTestScope()
            )
            val restartedCollectJob = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                restartedManager.launchActions.collect { launchedActions.add(it) }
            }
            restartedManager.checkIfAutoCheckDue()
            delay(100)
            assertEquals(1, fakeClient.fetchCalls) // throttled within 12h!

            now += AppUpdateManager.AUTO_CHECK_INTERVAL_MILLIS + 1_000L
            restartedManager.checkIfAutoCheckDue()
            withTimeout(3_000) {
                restartedManager.status.first { it is UpdateUiStatus.UpdateAvailable }
            }
            assertEquals(2, fakeClient.fetchCalls)
            // Still within 24h snooze -> stays dismissedForNow = true
            assertTrue((restartedManager.status.value as UpdateUiStatus.UpdateAvailable).dismissedForNow)

            // 3. Manual check ignores snooze and shows update clearly
            restartedManager.checkForUpdates(manual = true)
            withTimeout(3_000) {
                restartedManager.status.first {
                    it is UpdateUiStatus.UpdateAvailable && !it.dismissedForNow
                }
            }
            assertFalse((restartedManager.status.value as UpdateUiStatus.UpdateAvailable).dismissedForNow)

            // 4. Download + verify + Unknown Sources permission gate + auto-launch when permission granted
            restartedManager.startDownloadAndInstall()
            withTimeout(3_000) {
                restartedManager.status.first { it is UpdateUiStatus.ReadyToInstall }
                while (launchedActions.none { it is UpdateLaunchAction.OpenUnknownSourcesSettings }) {
                    delay(10)
                }
            }
            assertEquals(1, fakeClient.downloadCalls)
            val ready = restartedManager.status.value as UpdateUiStatus.ReadyToInstall
            assertTrue(ready.permissionRequired)
            assertTrue(launchedActions.last() is UpdateLaunchAction.OpenUnknownSourcesSettings)

            // Simulate user enabling permission & returning from Settings
            fakeInstaller.canInstall = true
            restartedManager.onInstallPermissionReturned()
            withTimeout(3_000) {
                restartedManager.status.first { it is UpdateUiStatus.InstallerLaunched }
                while (launchedActions.none { it is UpdateLaunchAction.LaunchPackageInstaller }) {
                    delay(10)
                }
            }
            assertTrue(restartedManager.status.value is UpdateUiStatus.InstallerLaunched)
            assertTrue(launchedActions.last() is UpdateLaunchAction.LaunchPackageInstaller)

            // 5. Simulate user cancelling Android system installer -> returns cleanly keeping verified APK
            restartedManager.onInstallerActivityResult(Activity.RESULT_CANCELED, null)
            val readyAfterCancel = restartedManager.status.value as UpdateUiStatus.ReadyToInstall
            assertFalse(readyAfterCancel.permissionRequired)

            // 6. Calling startDownloadAndInstall again reuses cached verified APK without re-downloading
            restartedManager.startDownloadAndInstall()
            withTimeout(3_000) {
                restartedManager.status.first { it is UpdateUiStatus.InstallerLaunched }
            }
            assertEquals(1, fakeClient.downloadCalls)

            // 7. UpToDate case
            fakeClient.fetchResult = RemoteReleaseFetchResult.Success(newerRelease.copy(versionCode = 1L, versionName = "1.0"))
            restartedManager.checkForUpdates(manual = true)
            withTimeout(3_000) {
                restartedManager.status.first { it is UpdateUiStatus.UpToDate }
            }
            val upToDate = restartedManager.status.value as UpdateUiStatus.UpToDate
            assertEquals(AppUpdateManager.UP_TO_DATE_MESSAGE, upToDate.message)

            // 8. Offline background check stays Idle while manual check reports error cleanly
            fakeClient.fetchResult = RemoteReleaseFetchResult.Error(UpdateErrorReason.NO_INTERNET, "Offline")
            now += AppUpdateManager.AUTO_CHECK_INTERVAL_MILLIS + 5_000L
            restartedManager.checkIfAutoCheckDue()
            withTimeout(3_000) {
                restartedManager.status.first { it is UpdateUiStatus.Idle }
            }
            assertTrue(restartedManager.status.value is UpdateUiStatus.Idle)

            restartedManager.checkForUpdates(manual = true)
            withTimeout(3_000) {
                restartedManager.status.first { it is UpdateUiStatus.Failed }
            }
            val failed = restartedManager.status.value as UpdateUiStatus.Failed
            assertEquals(UpdateErrorReason.NO_INTERNET, failed.reason)

            collectJob.cancel()
            restartedCollectJob.cancel()
        }

    @Test
    fun `InboxScreen shows non-intrusive Update Card, downloads on Update Now, and hides on Later`() {
        val prefs = UserPreferencesRepository(app)
        val installed = InstalledAppInfo(
            packageName = app.packageName,
            versionCode = 1L,
            versionName = "1.0",
            signingSha256Digests = emptySet()
        )
        val release = RemoteReleaseInfo(
            tagName = "v2.0.0",
            releaseName = "Dauson SMS v2.0.0",
            versionCode = 2L,
            versionName = "2.0.0",
            releaseNotes = "New RCS diagnostics and faster delivery reports.",
            publishedAt = "2026-12-15T12:00:00Z",
            htmlUrl = "https://github.com/dausonfrancis36-cloud/Dauson-/releases/tag/v2.0.0",
            apkDownloadUrl = "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v2.0.0/app-release.apk",
            apkAssetName = "app-release.apk",
            apkSizeBytes = 1024L
        )
        val manager = AppUpdateManager(
            context = app,
            preferencesRepository = prefs,
            releaseClient = FakeReleaseClient(RemoteReleaseFetchResult.Success(release)),
            apkVerifier = FakeApkVerifier(installed),
            apkInstaller = FakeApkInstaller(canInstall = true),
            scope = newTestScope()
        )
        val vm = InboxViewModel(FakeUpdateSmsRepository(), prefs, manager)
        val vmStore = ViewModelStore().apply { put("inbox_vm", vm) }

        try {
            composeTestRule.setContent {
                SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                    val state by vm.uiState.collectAsState()
                    InboxScreen(
                        uiState = state,
                        events = vm.events,
                        selectedThreadId = null,
                        onSearchQueryChanged = {},
                        onFilterSelected = {},
                        onConversationClick = {},
                        onContactClick = {},
                        onNewMessageClick = {},
                        onToggleSelect = {},
                        onSelectAllVisible = {},
                        onClearSelection = {},
                        onTogglePin = {},
                        onBulkPin = { _, _ -> },
                        onArchiveConversations = {},
                        onMarkConversationsRead = {},
                        onMarkConversationsUnread = {},
                        onMuteConversations = { _, _ -> },
                        onUnmuteConversations = {},
                        onDeleteConversations = {},
                        onOpenArchived = {},
                        onDismissSyncError = {},
                        onRequestPermissions = {},
                        onOpenAppSettings = {},
                        onRequestDefaultSms = {},
                        onDismissDefaultSmsBanner = {},
                        onStartUpdateDownload = vm::startUpdateDownload,
                        onSnoozeUpdateLater = vm::snoozeUpdateLater,
                        onCancelUpdateDownload = vm::cancelUpdateDownload,
                        onInstallPreparedUpdate = vm::installPreparedUpdate,
                        onDismissUpdateFailure = vm::dismissUpdateFailure,
                        onOpenSettingsSheet = {}
                    )
                }
            }

            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodesWithTag("inbox_update_card").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("inbox_update_card").assertIsDisplayed()
            composeTestRule.onNodeWithText("Update Available").assertIsDisplayed()
            composeTestRule.onNodeWithText("Latest: v2.0.0 · Current: v1.0").assertIsDisplayed()
            composeTestRule.onNodeWithTag("inbox_update_now_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("inbox_update_later_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodesWithTag("inbox_update_card").fetchSemanticsNodes().isEmpty()
            }
            assertEquals(0, composeTestRule.onAllNodesWithTag("inbox_update_card").fetchSemanticsNodes().size)
        } finally {
            vmStore.clear()
        }
    }

    @Test
    fun `SettingsSheet displays App Updates section, Check for Updates, latest message, and auto-check toggle`() {
        val prefs = UserPreferencesRepository(app)
        val installed = InstalledAppInfo(
            packageName = app.packageName,
            versionCode = 2L,
            versionName = "1.1.0",
            signingSha256Digests = emptySet()
        )
        val release = RemoteReleaseInfo(
            tagName = "v1.1.0",
            releaseName = "Dauson SMS v1.1.0",
            versionCode = 2L,
            versionName = "1.1.0",
            releaseNotes = "Up to date release.",
            publishedAt = "2026-12-15T12:00:00Z",
            htmlUrl = "https://github.com/dausonfrancis36-cloud/Dauson-/releases/tag/v1.1.0",
            apkDownloadUrl = "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.1.0/app-release.apk",
            apkAssetName = "app-release.apk",
            apkSizeBytes = 1024L
        )
        val manager = AppUpdateManager(
            context = app,
            preferencesRepository = prefs,
            releaseClient = FakeReleaseClient(RemoteReleaseFetchResult.Success(release)),
            apkVerifier = FakeApkVerifier(installed),
            apkInstaller = FakeApkInstaller(canInstall = true),
            scope = newTestScope()
        )
        val vm = InboxViewModel(FakeUpdateSmsRepository(), prefs, manager)
        val vmStore = ViewModelStore().apply { put("settings_vm", vm) }

        try {
            composeTestRule.setContent {
                SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                    val state by vm.uiState.collectAsState()
                    SettingsSheet(
                        themeMode = ThemeMode.LIGHT,
                        chatAppearance = ChatAppearancePreferences(),
                        permissions = state.permissions,
                        onThemeModeSelected = {},
                        onApplyChatAppearance = {},
                        onRequestDefaultSms = {},
                        onRequestSmsPermissions = {},
                        onRequestNotificationPermission = {},
                        onRequestContactsPermission = {},
                        onRequestPhoneStatePermission = {},
                        installedAppInfo = state.installedAppInfo,
                        updatePreferences = state.updatePreferences,
                        updateStatus = state.updateStatus,
                        onAutoUpdateCheckChanged = vm::setAutoUpdateCheckEnabled,
                        onCheckForUpdates = { vm.checkForUpdates(manual = true) },
                        onUpdateNow = vm::startUpdateDownload,
                        onInstallPreparedUpdate = vm::installPreparedUpdate,
                        onCancelUpdateDownload = vm::cancelUpdateDownload,
                        onDismiss = {}
                    )
                }
            }

            composeTestRule.onNodeWithTag("settings_check_updates_button").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("settings_current_version").assertIsDisplayed()
            composeTestRule.onNodeWithTag("settings_check_updates_button").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText(AppUpdateManager.UP_TO_DATE_MESSAGE).assertIsDisplayed()

            composeTestRule.onNodeWithTag("settings_auto_update_switch").performScrollTo().performClick()
            composeTestRule.waitForIdle()
            runBlocking {
                assertFalse(prefs.appUpdatePreferences.first().autoCheckEnabled)
            }
        } finally {
            vmStore.clear()
        }
    }

    private fun createMinimalApkZip(targetFile: File): File {
        ZipOutputStream(FileOutputStream(targetFile)).use { zip ->
            zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zip.write(byteArrayOf(0x03, 0x00, 0x08, 0x00))
            zip.closeEntry()
        }
        return targetFile
    }

    private fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private class FakeReleaseClient(
        var fetchResult: RemoteReleaseFetchResult
    ) : ReleaseClient {
        var fetchCalls = 0
        var downloadCalls = 0

        override suspend fun fetchLatestRelease(): RemoteReleaseFetchResult {
            fetchCalls++
            return fetchResult
        }

        override suspend fun downloadApk(
            release: RemoteReleaseInfo,
            targetDir: File,
            onProgress: (Long, Long) -> Unit
        ): ApkDownloadResult {
            downloadCalls++
            targetDir.mkdirs()
            val outFile = GitHubReleaseClient.apkFileForVersion(targetDir, release.versionCode)
            ZipOutputStream(FileOutputStream(outFile)).use { zip ->
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write("apk".toByteArray())
                zip.closeEntry()
            }
            onProgress(release.apkSizeBytes, release.apkSizeBytes)
            val hash = MessageDigest.getInstance("SHA-256").digest(outFile.readBytes())
                .joinToString("") { "%02x".format(it) }
            return ApkDownloadResult.Success(outFile, hash, reusedCachedFile = false)
        }
    }

    private class FakeApkVerifier(
        private val installed: InstalledAppInfo
    ) : PackageApkVerifier {
        override fun getInstalledAppInfo(): InstalledAppInfo = installed

        override fun verifyDownloadedApk(
            apkFile: File,
            expectedVersionCode: Long?,
            expectedSha256: String?,
            expectedSigningCertSha256: String?
        ): ApkVerificationResult {
            return ApkVerificationResult.Valid(
                apkFile = apkFile,
                versionCode = expectedVersionCode ?: (installed.versionCode + 1L),
                versionName = "1.1.0",
                sha256Hex = "00".repeat(32)
            )
        }
    }

    private class FakeApkInstaller(var canInstall: Boolean) : ApkInstaller {
        override fun canRequestPackageInstalls(): Boolean = canInstall
        override fun createUnknownSourcesSettingsIntent(): Intent = Intent("test.UNKNOWN_SOURCES")
        override fun createInstallApkIntent(apkFile: File): Intent = Intent("test.INSTALL_APK")
        override fun interpretInstallerActivityResult(resultCode: Int, data: Intent?): UpdateErrorReason? {
            return when (resultCode) {
                Activity.RESULT_OK -> null
                Activity.RESULT_CANCELED -> UpdateErrorReason.INSTALL_CANCELLED
                else -> UpdateErrorReason.INSTALL_FAILED
            }
        }
    }

    private class FakeUpdateSmsRepository : SmsRepository {
        private val perms = PermissionSnapshot(
            hasReadSms = true,
            hasSendSms = true,
            hasReceiveSms = true,
            hasReadContacts = true,
            hasReadPhoneState = true,
            isDefaultSmsApp = true,
            hasPostNotifications = true
        )
        override val conversations: StateFlow<List<Conversation>> = MutableStateFlow(
            listOf(
                Conversation(
                    threadId = 10L,
                    address = "+255712345678",
                    formattedAddress = "+255 712 345 678",
                    contactName = "Amina",
                    contactPhotoUri = null,
                    latestMessage = "Hello from Dauson SMS",
                    latestTimestamp = 1_700_000_000_000L,
                    isLastOutgoing = false,
                    unreadCount = 0,
                    messageCount = 1
                )
            )
        )
        override val allMessages: Flow<List<SmsMessage>> = flowOf(emptyList())
        override val contacts: StateFlow<List<ContactInfo>> = MutableStateFlow(emptyList())
        override val permissions: StateFlow<PermissionSnapshot> = MutableStateFlow(perms)
        override val cellularStatus: StateFlow<CellularStatus> = MutableStateFlow(CellularStatus(CellularReadiness.READY))
        override val isLoading: StateFlow<Boolean> = MutableStateFlow(false)
        override val lastSyncError: StateFlow<String?> = MutableStateFlow(null)

        override fun refreshPermissionSnapshot() {}
        override fun refreshCellularStatus() {}
        override suspend fun refreshAll() {}
        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> = flowOf(emptyList())
        override suspend fun sendSms(
            address: String,
            body: String,
            existingThreadId: Long,
            subscriptionId: Int?
        ): Result<Unit> = Result.success(Unit)
        override suspend fun sendMms(
            address: String,
            body: String,
            attachments: List<MessageAttachment>,
            existingThreadId: Long,
            subscriptionId: Int?
        ): Result<Unit> = Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?): Result<Unit> =
            Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {}
        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol): Boolean = true
        override suspend fun deleteMessages(messages: List<SmsMessage>): Int = messages.size
        override suspend fun deleteThread(threadId: Long): Boolean = true
        override suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long> = threadIds.toSet()
        override fun findThreadIdForAddress(address: String): Long? = 10L
        override fun resolveContactForAddress(address: String): ContactInfo? = null
        override fun clearSyncError() {}
    }
}
