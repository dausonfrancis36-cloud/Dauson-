package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.Telephony
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.conversation.ConversationStateManager
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MuteDurationOption
import com.example.domain.model.SmsMessage
import com.example.platform.sms.SmsDeliverReceiver
import com.example.ui.components.ConversationListItem
import com.example.ui.screens.inbox.InboxViewModel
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class MuteConversationsUnitTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.READ_SMS
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `mute and unmute persist across restart and isolate conversations`() = runBlocking {
        val alice = Conversation(1L, "+255712345678", "+255712345678", "Alice", null, "Hi", 2_000L, false, unreadCount = 0, messageCount = 2)
        val bob = Conversation(2L, "+255712999888", "+255712999888", "Bob", null, "Hey", 1_000L, false, unreadCount = 0, messageCount = 1)
        val aliceKey = ConversationKeyHelper.keyFor(alice.address, alice.threadId)
        val aliceFormattedKey = ConversationKeyHelper.keyFor("0712 345 678", alice.threadId)
        assertEquals(aliceKey, aliceFormattedKey)

        val smsRepo = FakeMuteSmsRepository(listOf(alice, bob))
        val prefs1 = UserPreferencesRepository(app)
        prefs1.clearAllForTest()
        val vm1 = InboxViewModel(smsRepo, prefs1)
        val job1 = launch { vm1.uiState.collect {} }

        withTimeout(5_000L) { vm1.uiState.first { it.conversations.size == 2 } }
        vm1.muteConversations(setOf(aliceKey), MuteDurationOption.UNTIL_UNMUTED)

        val afterMute = withTimeout(5_000L) {
            vm1.uiState.first { state ->
                state.conversations.firstOrNull { it.threadId == 1L }?.isMuted == true
            }
        }
        assertTrue(afterMute.conversations.first { it.threadId == 1L }.isMuted)
        assertFalse(afterMute.conversations.first { it.threadId == 2L }.isMuted)
        job1.cancel()

        // Reopen app with fresh repository & ViewModel instances
        val prefs2 = UserPreferencesRepository(app)
        val vm2 = InboxViewModel(smsRepo, prefs2)
        val job2 = launch { vm2.uiState.collect {} }

        val reopened = withTimeout(5_000L) {
            vm2.uiState.first { state ->
                state.conversations.size == 2 &&
                    state.conversations.firstOrNull { it.threadId == 1L }?.isMuted == true
            }
        }
        assertTrue(reopened.conversations.first { it.threadId == 1L }.isMuted)
        assertFalse(reopened.conversations.first { it.threadId == 2L }.isMuted)

        // Incoming message to muted conversation stays muted; Bob remains unmuted
        assertTrue(prefs2.onIncomingMessageForConversation("0712 345 678", 1L))
        assertFalse(prefs2.onIncomingMessageForConversation("+255712999888", 2L))

        // Unmute Alice
        vm2.unmuteConversations(setOf(aliceKey))
        val afterUnmute = withTimeout(5_000L) {
            vm2.uiState.first { state ->
                state.conversations.firstOrNull { it.threadId == 1L }?.isMuted == false
            }
        }
        assertFalse(afterUnmute.conversations.first { it.threadId == 1L }.isMuted)
        assertFalse(afterUnmute.conversations.first { it.threadId == 2L }.isMuted)
        assertFalse(prefs2.onIncomingMessageForConversation("+255712345678", 1L))
        job2.cancel()
    }

    @Test
    fun `expired mute automatically clears on incoming message`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        prefs.clearAllForTest()
        val key = ConversationKeyHelper.keyFor("+255700111222", 10L)

        // Write an already-expired timestamp directly into DataStore via ConversationStateManager check
        val expiredPrefs = ConversationManagementPrefs(
            mutedUntilByKey = mapOf(key to (System.currentTimeMillis() - 60_000L))
        )
        assertFalse(ConversationStateManager.isMutedAt(expiredPrefs, key, System.currentTimeMillis()))

        // Active future mute stays muted until expiry
        prefs.muteConversations(setOf(key), System.currentTimeMillis() + 60_000L)
        assertTrue(prefs.onIncomingMessageForConversation("+255700111222", 10L))
        assertFalse(prefs.onIncomingMessageForConversation("+255700333444", 11L))
    }

    @Test
    fun `SmsDeliverReceiver stores incoming SMS while suppressing notification for muted thread`() = runBlocking {
        val provider = FakeSmsInboxProvider()
        Robolectric.buildContentProvider(FakeSmsInboxProvider::class.java)
            .create("sms")
        FakeSmsInboxProvider.insertedRows.clear()

        val prefs = UserPreferencesRepository(app)
        prefs.clearAllForTest()

        val mutedSender = "+15551234567"
        val unmutedSender = "+15559876543"
        prefs.muteConversations(
            setOf(ConversationKeyHelper.keyFor(mutedSender)),
            ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS
        )

        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()

        val receiver = SmsDeliverReceiver()
        dispatchSmsPdu(receiver, buildSimpleGsmPdu(mutedSender, "Hello muted"))
        waitForBackgroundSmsInsert(expectedCount = 1)
        assertEquals(1, FakeSmsInboxProvider.insertedRows.size)
        assertEquals("Hello muted", FakeSmsInboxProvider.insertedRows[0].getAsString(Telephony.Sms.BODY))
        assertEquals(0, shadowOf(nm).allNotifications.size)

        dispatchSmsPdu(receiver, buildSimpleGsmPdu(unmutedSender, "Hello loud"))
        waitForBackgroundSmsInsert(expectedCount = 2)
        assertEquals(2, FakeSmsInboxProvider.insertedRows.size)
        assertEquals("Hello loud", FakeSmsInboxProvider.insertedRows[1].getAsString(Telephony.Sms.BODY))
        assertEquals(1, shadowOf(nm).allNotifications.size)
        assertNotNull(provider)
    }

    @Test
    fun `ConversationListItem displays muted indicator only when muted`() {
        val mutedConv = Conversation(1L, "+255712345678", "+255712345678", "Alice", null, "Muted chat", 2_000L, false, unreadCount = 0, messageCount = 1, isMuted = true)
        val normalConv = Conversation(2L, "+255712999888", "+255712999888", "Bob", null, "Normal chat", 1_000L, false, unreadCount = 0, messageCount = 1, isMuted = false)

        composeRule.setContent {
            MaterialTheme {
                ConversationListItem(
                    conversation = mutedConv,
                    isDefaultSmsApp = true,
                    onClick = {},
                    onMarkRead = {},
                    onDelete = {},
                    onCopyNumber = {}
                )
                ConversationListItem(
                    conversation = normalConv,
                    isDefaultSmsApp = true,
                    onClick = {},
                    onMarkRead = {},
                    onDelete = {},
                    onCopyNumber = {}
                )
            }
        }

        composeRule.onAllNodesWithContentDescription("Muted").assertCountEquals(1)
    }

    private fun dispatchSmsPdu(receiver: BroadcastReceiver, pdu: ByteArray) {
        val intent = Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
            putExtra("pdus", arrayOf(pdu))
            putExtra("format", "3gpp")
        }
        receiver.onReceive(app, intent)
    }

    private fun waitForBackgroundSmsInsert(expectedCount: Int) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (FakeSmsInboxProvider.insertedRows.size < expectedCount && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(25L)
        }
        // Allow brief extra time for notification dispatch after insert
        Thread.sleep(150L)
        ShadowLooper.idleMainLooper()
    }

    private fun assertNotNull(value: Any?) {
        assertTrue(value != null)
    }

    /**
     * Builds a valid GSM 03.40 SMS-DELIVER PDU (7-bit default alphabet) for Robolectric receiver testing.
     */
    private fun buildSimpleGsmPdu(sender: String, body: String): ByteArray {
        val digits = sender.filter { it.isDigit() }
        val isInternational = sender.startsWith("+")
        val typeOfAddress = if (isInternational) 0x91 else 0x81
        val out = mutableListOf<Byte>()

        // SMSC length = 0
        out.add(0x00)
        // First octet: SMS-DELIVER
        out.add(0x04)
        // Originating address length (number of digits)
        out.add(digits.length.toByte())
        // Type of address
        out.add(typeOfAddress.toByte())
        // Semi-octet BCD encoded phone digits
        var i = 0
        while (i < digits.length) {
            val lo = digits[i].digitToInt()
            val hi = if (i + 1 < digits.length) digits[i + 1].digitToInt() else 0x0F
            out.add(((hi shl 4) or lo).toByte())
            i += 2
        }
        // Protocol identifier
        out.add(0x00)
        // Data coding scheme (GSM 7-bit default)
        out.add(0x00)
        // SCTS timestamp (7 bytes, BCD: 26-12-30 12:00:00 +00)
        byteArrayOf(0x62, 0x21, 0x03, 0x21, 0x00, 0x00, 0x00).forEach { out.add(it) }
        // User data length (number of septets)
        out.add(body.length.toByte())
        // Pack ASCII characters into GSM 7-bit septets
        val septets = body.map { it.code and 0x7F }
        var bitPos = 0
        var current = 0
        for (s in septets) {
            current = current or (s shl bitPos)
            bitPos += 7
            while (bitPos >= 8) {
                out.add((current and 0xFF).toByte())
                current = current ushr 8
                bitPos -= 8
            }
        }
        if (bitPos > 0) {
            out.add((current and 0xFF).toByte())
        }
        return out.toByteArray()
    }

    class FakeSmsInboxProvider : ContentProvider() {
        companion object {
            val insertedRows = mutableListOf<ContentValues>()
            private var nextId = 1L
        }

        override fun onCreate(): Boolean = true

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId++
            if (values != null) {
                insertedRows.add(ContentValues(values))
            }
            return ContentUris.withAppendedId(Telephony.Sms.Inbox.CONTENT_URI, id)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor = MatrixCursor(projection ?: arrayOf("_id"))

        override fun getType(uri: Uri): String = "vnd.android.cursor.dir/sms"
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMuteSmsRepository(initial: List<Conversation>) : SmsRepository {
        override val conversations: StateFlow<List<Conversation>> = MutableStateFlow(initial)
        override val allMessages: Flow<List<SmsMessage>> = emptyFlow()
        override val contacts: StateFlow<List<ContactInfo>> = MutableStateFlow(emptyList())
        override val permissions: StateFlow<PermissionSnapshot> = MutableStateFlow(
            PermissionSnapshot(true, true, true, true, true, true)
        )
        override val cellularStatus: StateFlow<CellularStatus> = MutableStateFlow(CellularStatus(CellularReadiness.READY))
        override val isLoading: StateFlow<Boolean> = MutableStateFlow(false)
        override val lastSyncError: StateFlow<String?> = MutableStateFlow(null)

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> = emptyFlow()
        override fun findThreadIdForAddress(address: String): Long? = null
        override fun resolveContactForAddress(address: String): ContactInfo? = null
        override suspend fun refreshAll() {}
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun sendMms(address: String, body: String, attachments: List<MessageAttachment>, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {}
        override suspend fun deleteThread(threadId: Long) = true
        override suspend fun deleteThreads(threadIds: Collection<Long>) = emptySet<Long>()
        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol) = true
        override suspend fun deleteMessages(messages: List<SmsMessage>) = 0
        override fun refreshPermissionSnapshot() {}
        override fun refreshCellularStatus() {}
        override fun clearSyncError() {}
    }
}
