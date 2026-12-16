package com.example

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.data.update.GitHubReleaseInfo
import com.example.data.update.GitHubReleaseParser
import com.example.data.update.InstalledAppVersion
import com.example.data.update.UpdateCheckResult
import com.example.data.update.UpdateClient
import com.example.data.update.UpdateUiState
import com.example.data.update.VersionComparator
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.SmsMessage
import com.example.platform.update.ApkUpdateInstaller
import com.example.platform.update.ApkVerificationResult
import com.example.platform.update.UpdateInstaller
import com.example.ui.components.InboxUpdateCard
import com.example.ui.screens.inbox.InboxViewModel
import com.example.ui.screens.inbox.UpdateIntentEvent
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class InAppUpdateUnitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { it.delete() }
        tempFiles.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `version comparator accurately identifies newer versions and ignores equal or older ones`() {
        assertTrue(VersionComparator.isNewer("1.1", "1.0"))
        assertTrue(VersionComparator.isNewer("v1.0.1", "1.0"))
        assertTrue(VersionComparator.isNewer("2.0.0", "1.9.9"))
        assertFalse(VersionComparator.isNewer("1.0", "1.0"))
        assertFalse(VersionComparator.isNewer("v1.0.0", "1.0"))
        assertFalse(VersionComparator.isNewer("1.0.5", "1.1.0"))
    }

    @Test
    fun `github release parser extracts HTTPS apk asset and ignores draft or prerelease`() {
        val validJson = """
            {
              "tag_name": "v1.2.0",
              "name": "Dauson SMS 1.2.0",
              "draft": false,
              "prerelease": false,
              "body": "Bug fixes and speed improvements",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 120,
                  "browser_download_url": "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.2.0/checksums.txt"
                },
                {
                  "name": "DausonSMS-v1.2.0-release.apk",
                  "size": 8450000,
                  "browser_download_url": "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v1.2.0/DausonSMS-v1.2.0-release.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = GitHubReleaseParser.parseLatestReleaseJson(validJson)
        assertNotNull(parsed)
        assertEquals("1.2.0", parsed!!.versionName)
        assertEquals("v1.2.0", parsed.tagName)
        assertEquals("DausonSMS-v1.2.0-release.apk", parsed.apkAssetName)
        assertEquals(8450000L, parsed.apkSizeBytes)

        val draftJson = validJson.replace("\"draft\": false", "\"draft\": true")
        assertNull(GitHubReleaseParser.parseLatestReleaseJson(draftJson))

        val httpOnlyJson = validJson.replace("https://", "http://")
        assertNull(GitHubReleaseParser.parseLatestReleaseJson(httpOnlyJson))
    }

    @Test
    fun `checkForUpdates detects newer version, hides when up to date, and handles offline errors`() = runBlocking {
        val client = FakeUpdateClient()
        val installer = FakeUpdateInstaller(app)
        val viewModel = InboxViewModel(
            smsRepository = MinimalSmsRepository(),
            preferencesRepository = UserPreferencesRepository(app),
            updateClient = client,
            updateInstaller = installer,
            autoCheckUpdatesOnInit = false
        )

        // 1. Newer version available
        val release = sampleRelease("1.2.0")
        client.checkResult = UpdateCheckResult.UpdateAvailable(release)
        viewModel.checkForUpdates(manual = false)

        val available = withTimeout(5_000L) {
            viewModel.uiState.first { it.updateState is UpdateUiState.Available }
        }.updateState as UpdateUiState.Available
        assertEquals("1.2.0", available.release.versionName)
        assertEquals("1.0", available.installedVersionName)

        // 2. Later hides the card for session even on background re-check
        viewModel.dismissUpdateForNow()
        withTimeout(5_000L) { viewModel.uiState.first { it.updateState == UpdateUiState.Hidden } }
        viewModel.checkForUpdates(manual = false)
        assertEquals(UpdateUiState.Hidden, viewModel.uiState.value.updateState)

        // 3. Up to date does not show update card
        client.checkResult = UpdateCheckResult.UpToDate("1.0")
        viewModel.checkForUpdates(manual = true)
        withTimeout(5_000L) { viewModel.uiState.first { it.updateState is UpdateUiState.UpToDate } }

        viewModel.checkForUpdates(manual = false)
        withTimeout(5_000L) { viewModel.uiState.first { it.updateState == UpdateUiState.Hidden } }

        // 4. Offline error stays hidden on background check and reports gracefully on manual check
        client.checkResult = UpdateCheckResult.Error("No internet connection.")
        viewModel.checkForUpdates(manual = false)
        assertEquals(UpdateUiState.Hidden, viewModel.uiState.value.updateState)

        viewModel.checkForUpdates(manual = true)
        val err = withTimeout(5_000L) {
            viewModel.uiState.first { it.updateState is UpdateUiState.Error }
        }.updateState as UpdateUiState.Error
        assertEquals("No internet connection.", err.message)
        assertFalse(err.visibleInInbox)
    }

    @Test
    fun `update now downloads APK, verifies it, and launches official installer or permission settings`() = runBlocking {
        val client = FakeUpdateClient()
        val installer = FakeUpdateInstaller(app).also { tempFiles.add(it.destFile) }
        val viewModel = InboxViewModel(
            smsRepository = MinimalSmsRepository(),
            preferencesRepository = UserPreferencesRepository(app),
            updateClient = client,
            updateInstaller = installer,
            autoCheckUpdatesOnInit = false
        )

        val events = mutableListOf<UpdateIntentEvent>()
        val eventJob = launch(testDispatcher) {
            viewModel.updateIntentEvents.collect { events.add(it) }
        }

        val release = sampleRelease("1.2.0")
        client.checkResult = UpdateCheckResult.UpdateAvailable(release)
        installer.canInstallPackages = false
        installer.verificationResult = ApkVerificationResult.Valid(installer.destFile, "1.2.0", 2L)

        viewModel.checkForUpdates(manual = false)
        withTimeout(5_000L) { viewModel.uiState.first { it.updateState is UpdateUiState.Available } }
        viewModel.startUpdateDownload()

        // Should have requested unknown sources settings since permission wasn't granted yet
        val waitingState = withTimeout(5_000L) {
            viewModel.uiState.first { it.updateState is UpdateUiState.ReadyToInstall }
        }.updateState as UpdateUiState.ReadyToInstall
        assertTrue(waitingState.needsPermissionGrant)
        assertTrue(events.lastOrNull() is UpdateIntentEvent.OpenUnknownSourcesSettings)

        // Returning with permission granted immediately triggers official package installer
        installer.canInstallPackages = true
        viewModel.onInstallPermissionReturned()

        val readyToLaunch = withTimeout(5_000L) {
            viewModel.uiState.first {
                val st = it.updateState
                st is UpdateUiState.ReadyToInstall && !st.needsPermissionGrant
            }
        }.updateState as UpdateUiState.ReadyToInstall
        assertFalse(readyToLaunch.needsPermissionGrant)
        val installEvent = events.lastOrNull() as? UpdateIntentEvent.OpenPackageInstaller
        assertNotNull(installEvent)
        assertEquals(Intent.ACTION_VIEW, installEvent!!.intent.action)

        eventJob.cancel()
    }

    @Test
    fun `invalid APK or download error is rejected cleanly without launching installer`() = runBlocking {
        val client = FakeUpdateClient()
        val installer = FakeUpdateInstaller(app).also { tempFiles.add(it.destFile) }
        val viewModel = InboxViewModel(
            smsRepository = MinimalSmsRepository(),
            preferencesRepository = UserPreferencesRepository(app),
            updateClient = client,
            updateInstaller = installer,
            autoCheckUpdatesOnInit = false
        )

        val events = mutableListOf<UpdateIntentEvent>()
        val eventJob = launch(testDispatcher) {
            viewModel.updateIntentEvents.collect { events.add(it) }
        }

        val release = sampleRelease("1.2.0")
        client.checkResult = UpdateCheckResult.UpdateAvailable(release)

        // Case 1: Invalid / mismatched package APK
        installer.verificationResult = ApkVerificationResult.Invalid("APK package does not match Dauson SMS.")
        viewModel.checkForUpdates(manual = false)
        withTimeout(5_000L) { viewModel.uiState.first { it.updateState is UpdateUiState.Available } }
        viewModel.startUpdateDownload()

        val invalidErr = withTimeout(5_000L) {
            viewModel.uiState.first { it.updateState is UpdateUiState.Error }
        }.updateState as UpdateUiState.Error
        assertTrue(invalidErr.visibleInInbox)
        assertTrue(invalidErr.message.contains("does not match"))
        assertTrue(events.isEmpty())

        // Case 2: Download failure handles exception gracefully
        client.downloadError = IOException("Connection lost mid-download.")
        viewModel.startUpdateDownload()

        val netErr = withTimeout(5_000L) {
            viewModel.uiState.first {
                val st = it.updateState
                st is UpdateUiState.Error && st.message == "Connection lost mid-download."
            }
        }.updateState as UpdateUiState.Error
        assertTrue(netErr.visibleInInbox)
        assertEquals("Connection lost mid-download.", netErr.message)
        assertTrue(events.isEmpty())

        eventJob.cancel()
    }

    @Test
    fun `real ApkUpdateInstaller rejects missing and invalid APK files`() {
        val installer = ApkUpdateInstaller(app)
        val missing = File(app.cacheDir, "non_existent_update.apk")
        assertTrue(installer.verifyDownloadedApk(missing) is ApkVerificationResult.Invalid)

        val corrupt = File(app.cacheDir, "corrupt_update.apk").apply {
            writeText("not-a-real-apk")
        }
        tempFiles.add(corrupt)
        assertTrue(installer.verifyDownloadedApk(corrupt) is ApkVerificationResult.Invalid)
    }

    @Test
    fun `InboxUpdateCard renders Update Available title, version number, Update Now and Later buttons`() {
        var updateClicked = false
        var laterClicked = false

        composeTestRule.setContent {
            SwiftSmsTheme {
                InboxUpdateCard(
                    updateState = UpdateUiState.Available(
                        release = sampleRelease("1.2.0"),
                        installedVersionName = "1.0"
                    ),
                    onUpdateNow = { updateClicked = true },
                    onLater = { laterClicked = true },
                    onCancelDownload = {},
                    onInstallDownloaded = {},
                    onRetry = {},
                    onDismissError = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Update Available").assertIsDisplayed()
        composeTestRule.onNodeWithText("Version 1.2.0 is available (Current: v1.0).").assertIsDisplayed()
        composeTestRule.onNodeWithTag("update_now_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("update_later_button").assertIsDisplayed().performClick()

        assertTrue(updateClicked)
        assertTrue(laterClicked)
    }

    private fun sampleRelease(version: String) = GitHubReleaseInfo(
        versionName = version,
        tagName = "v$version",
        releaseNotes = "Latest Dauson SMS update",
        apkAssetName = "DausonSMS-v$version-release.apk",
        apkDownloadUrl = "https://github.com/dausonfrancis36-cloud/Dauson-/releases/download/v$version/DausonSMS-v$version-release.apk",
        apkSizeBytes = 5_000_000L
    )

    private class FakeUpdateClient : UpdateClient {
        var checkResult: UpdateCheckResult = UpdateCheckResult.UpToDate("1.0")
        var downloadError: Throwable? = null

        override suspend fun fetchLatestRelease(installedVersionName: String): UpdateCheckResult = checkResult

        override suspend fun downloadApk(
            url: String,
            destinationFile: File,
            onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
        ): Result<File> {
            downloadError?.let { return Result.failure(it) }
            destinationFile.parentFile?.mkdirs()
            destinationFile.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
            onProgress(2_500_000L, 5_000_000L)
            onProgress(5_000_000L, 5_000_000L)
            return Result.success(destinationFile)
        }
    }

    private class FakeUpdateInstaller(app: Application) : UpdateInstaller {
        val destFile = File(app.cacheDir, "test_dauson_update.apk")
        var canInstallPackages = true
        var verificationResult: ApkVerificationResult =
            ApkVerificationResult.Valid(destFile, "1.2.0", 2L)

        override fun getInstalledVersion() = InstalledAppVersion(
            packageName = "com.aistudio.swiftsms.vkmxqr",
            versionCode = 1L,
            versionName = "1.0"
        )

        override fun updateDestinationFile(): File = destFile

        override fun verifyDownloadedApk(apkFile: File): ApkVerificationResult = verificationResult

        override fun canRequestPackageInstalls(): Boolean = canInstallPackages

        override fun createUnknownSourcesIntent(): Intent = Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES")

        override fun createInstallIntent(apkFile: File): Intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    Uri.fromFile(apkFile),
                    "application/vnd.android.package-archive"
                )
            }
    }

    private class MinimalSmsRepository : SmsRepository {
        override val conversations: StateFlow<List<Conversation>> = MutableStateFlow(emptyList())
        override val allMessages: Flow<List<SmsMessage>> = emptyFlow()
        override val contacts: StateFlow<List<ContactInfo>> = MutableStateFlow(emptyList())
        override val permissions: StateFlow<PermissionSnapshot> = MutableStateFlow(
            PermissionSnapshot(
                hasReadSms = true,
                hasSendSms = true,
                hasReceiveSms = true,
                hasReadContacts = true,
                hasReadPhoneState = true,
                isDefaultSmsApp = true
            )
        )
        override val cellularStatus: StateFlow<CellularStatus> =
            MutableStateFlow(CellularStatus(CellularReadiness.READY))
        override val isLoading: StateFlow<Boolean> = MutableStateFlow(false)
        override val lastSyncError: StateFlow<String?> = MutableStateFlow(null)

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> = emptyFlow()
        override fun findThreadIdForAddress(address: String): Long? = null
        override fun resolveContactForAddress(address: String): ContactInfo? = null
        override suspend fun refreshAll() {}
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?) =
            Result.success(Unit)
        override suspend fun sendMms(address: String, body: String, attachments: List<MessageAttachment>, existingThreadId: Long, subscriptionId: Int?) =
            Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?) =
            Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {}
        override suspend fun deleteThread(threadId: Long) = false
        override suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long> = emptySet()
        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol) = false
        override suspend fun deleteMessages(messages: List<SmsMessage>): Int = 0
        override fun refreshPermissionSnapshot() {}
        override fun refreshCellularStatus() {}
        override fun clearSyncError() {}
    }
}
