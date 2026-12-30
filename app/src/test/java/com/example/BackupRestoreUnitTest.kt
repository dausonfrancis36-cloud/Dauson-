package com.example

import android.app.Application
import android.net.Uri
import android.provider.Telephony
import android.util.Base64
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.PermissionSnapshot
import com.example.domain.model.BACKUP_FORMAT_ID
import com.example.domain.model.BACKUP_SCHEMA_VERSION
import com.example.domain.model.BackupConversationMeta
import com.example.domain.model.BackupMmsPart
import com.example.domain.model.BackupMmsRecord
import com.example.domain.model.BackupParseResult
import com.example.domain.model.BackupSmsRecord
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.RestorePreview
import com.example.domain.model.SmsBackupBundle
import com.example.domain.model.ThemeMode
import com.example.platform.backup.SmsBackupManager
import com.example.ui.screens.settings.SettingsSheet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupRestoreUnitTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `json round trip preserves SMS MMS attachments and conversation metadata`() {
        val sampleBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val encodedBytes = Base64.encodeToString(sampleBytes, Base64.NO_WRAP)

        val original = SmsBackupBundle(
            formatId = BACKUP_FORMAT_ID,
            schemaVersion = BACKUP_SCHEMA_VERSION,
            createdAtMillis = 1_767_100_000_000L,
            appPackage = "com.aistudio.dausonsms",
            smsMessages = listOf(
                BackupSmsRecord(
                    address = "+255712345678",
                    body = "Habari yako?",
                    timestampMillis = 1_767_090_000_000L,
                    type = Telephony.Sms.MESSAGE_TYPE_INBOX,
                    read = false,
                    status = Telephony.Sms.STATUS_NONE,
                    threadId = 4L
                ),
                BackupSmsRecord(
                    address = "+255712345678",
                    body = "Nzuri sana!",
                    timestampMillis = 1_767_090_050_000L,
                    type = Telephony.Sms.MESSAGE_TYPE_SENT,
                    read = true,
                    status = Telephony.Sms.STATUS_COMPLETE,
                    threadId = 4L
                )
            ),
            mmsMessages = listOf(
                BackupMmsRecord(
                    address = "+255712999888",
                    timestampMillis = 1_767_095_000_000L,
                    messageBox = Telephony.Mms.MESSAGE_BOX_INBOX,
                    read = true,
                    subject = "Receipt",
                    transactionId = "tx_123",
                    threadId = 9L,
                    parts = listOf(
                        BackupMmsPart(
                            seq = 0,
                            contentType = "text/plain",
                            fileName = "body.txt",
                            text = "See attached receipt"
                        ),
                        BackupMmsPart(
                            seq = 1,
                            contentType = "image/png",
                            fileName = "receipt.png",
                            dataBase64 = encodedBytes
                        )
                    )
                )
            ),
            conversationMeta = listOf(
                BackupConversationMeta(
                    conversationKey = "addr_255712345678",
                    isPinned = true,
                    isArchived = false,
                    mutedUntilMillis = ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS,
                    isMarkedUnread = false
                )
            )
        )

        val json = SmsBackupManager.encodeBundleToJson(original)
        val parsed = SmsBackupManager.parseBundleFromJson(json)
        assertTrue(parsed is BackupParseResult.Success)
        val restored = (parsed as BackupParseResult.Success).bundle

        assertEquals(original.formatId, restored.formatId)
        assertEquals(original.schemaVersion, restored.schemaVersion)
        assertEquals(original.createdAtMillis, restored.createdAtMillis)
        assertEquals(2, restored.smsMessages.size)
        assertEquals("Habari yako?", restored.smsMessages[0].body)
        assertEquals(1, restored.mmsMessages.size)
        assertEquals("Receipt", restored.mmsMessages[0].subject)
        assertEquals(2, restored.mmsMessages[0].parts.size)
        assertEquals("See attached receipt", restored.mmsMessages[0].textSummary())
        assertEquals(encodedBytes, restored.mmsMessages[0].parts[1].dataBase64)
        assertEquals(1, restored.conversationMeta.size)
        assertTrue(restored.conversationMeta[0].isPinned)
        assertEquals(
            ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS,
            restored.conversationMeta[0].mutedUntilMillis
        )
    }

    @Test
    fun `parser safely rejects empty corrupted wrong format and future version files`() {
        assertTrue(SmsBackupManager.parseBundleFromJson("") is BackupParseResult.Error)
        assertTrue(SmsBackupManager.parseBundleFromJson("{not valid json") is BackupParseResult.Error)
        assertTrue(
            SmsBackupManager.parseBundleFromJson(
                """{"formatId":"other_app","schemaVersion":1,"createdAtMillis":1000}"""
            ) is BackupParseResult.Error
        )
        assertTrue(
            SmsBackupManager.parseBundleFromJson(
                """{"formatId":"$BACKUP_FORMAT_ID","schemaVersion":99,"createdAtMillis":1000}"""
            ) is BackupParseResult.Error
        )
        assertTrue(
            SmsBackupManager.parseBundleFromJson(
                """{"formatId":"$BACKUP_FORMAT_ID","schemaVersion":1,"createdAtMillis":1000,"smsMessages":[{"address":"","timestampMillis":0}]}"""
            ) is BackupParseResult.Error
        )
        assertTrue(
            SmsBackupManager.parseBundleFromJson(
                """{"formatId":"$BACKUP_FORMAT_ID","schemaVersion":1,"createdAtMillis":1000,"mmsMessages":[{"address":"+15551234","timestampMillis":5000,"parts":[{"contentType":"image/png","dataBase64":"!!!bad-b64!!!"}]}]}"""
            ) is BackupParseResult.Error
        )
    }

    @Test
    fun `parseFromUri handles missing file safely`() = runBlocking {
        val missingUri = Uri.parse("file:///nonexistent/dauson_missing_backup.json")
        val result = SmsBackupManager.parseFromUri(app, missingUri)
        assertTrue(result is BackupParseResult.Error)
    }

    @Test
    fun `duplicate signatures normalize formatting and match identically`() {
        val smsA = SmsBackupManager.smsSignature("+255 712 345 678", 1, 1_000_000L, "Hello world")
        val smsB = SmsBackupManager.smsSignature("0712345678", 1, 1_000_000L, "  Hello world  ")
        assertEquals(smsA, smsB)

        val mmsA = SmsBackupManager.mmsSignature("+255 712 345 678", 1, 1_767_000_123L, "Photo", "Check this")
        val mmsB = SmsBackupManager.mmsSignature("0712345678", 1, 1_767_000_999L, " Photo ", "Check this")
        assertEquals(mmsA, mmsB)
    }

    @Test
    fun `mergeRestoredConversationMeta preserves existing prefs and skips expired mutes`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        prefs.clearAllForTest()

        prefs.setPinned(setOf("addr_existing"), true)
        val futureMute = System.currentTimeMillis() + 3_600_000L
        val expiredMute = System.currentTimeMillis() - 60_000L

        val merged = prefs.mergeRestoredConversationMeta(
            listOf(
                BackupConversationMeta(
                    conversationKey = "addr_restored_pin",
                    isPinned = true,
                    mutedUntilMillis = futureMute
                ),
                BackupConversationMeta(
                    conversationKey = "addr_expired_mute",
                    mutedUntilMillis = expiredMute
                )
            )
        )
        assertEquals(1, merged)

        val state = prefs.conversationManagement.first()
        assertTrue("addr_existing" in state.pinnedKeys)
        assertTrue("addr_restored_pin" in state.pinnedKeys)
        assertEquals(futureMute, state.mutedUntilByKey["addr_restored_pin"])
        assertTrue("addr_expired_mute" !in state.mutedUntilByKey)
    }

    @Test
    fun `SettingsSheet renders backup actions status message and restore confirmation dialog`() {
        var backupClicked = false
        var restorePicked = false
        var confirmClicked = false

        val bundle = SmsBackupBundle(
            createdAtMillis = 1_767_100_000_000L,
            appPackage = app.packageName
        )
        val previewState = androidx.compose.runtime.mutableStateOf<RestorePreview?>(
            RestorePreview(
                bundle = bundle,
                totalSms = 5,
                newSmsToRestore = 3,
                duplicateSmsToSkip = 2,
                totalMms = 2,
                newMmsToRestore = 1,
                duplicateMmsToSkip = 1,
                conversationMetaCount = 1,
                isDefaultSmsApp = true,
                hasReadSmsPermission = true
            )
        )

        composeRule.setContent {
            MaterialTheme {
                SettingsSheet(
                    themeMode = ThemeMode.SYSTEM,
                    chatAppearance = ChatAppearancePreferences(),
                    permissions = PermissionSnapshot(true, true, true, true, true, true),
                    onThemeModeSelected = {},
                    onApplyChatAppearance = {},
                    onRequestDefaultSms = {},
                    onRequestSmsPermissions = {},
                    onRequestContactsPermission = {},
                    onRequestPhoneStatePermission = {},
                    onCreateBackup = { backupClicked = true },
                    onPickRestoreBackup = { restorePicked = true },
                    backupRestoreMessage = "Backup saved: 5 SMS, 2 MMS.",
                    pendingRestorePreview = previewState.value,
                    onConfirmRestore = {
                        confirmClicked = true
                        previewState.value = null
                    },
                    onDismissRestorePreview = { previewState.value = null },
                    onDismiss = {}
                )
            }
        }

        // Confirmation dialog should guard restore and show exact counts
        composeRule.onNodeWithTag("restore_confirmation_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Existing messages will not be overwritten or deleted.").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_restore_button").assertIsEnabled().performClick()
        assertTrue(confirmClicked)

        // Buttons and inline status message inside SettingsSheet
        composeRule.onNodeWithTag("settings_create_backup_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_restore_backup_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_backup_status_message").performScrollTo().assertIsDisplayed()
        assertTrue(backupClicked)
        assertTrue(restorePicked)
    }
}
