package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.SmsMessage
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class PinConversationsUnitTest {

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `pin and unpin persist across restart keep pinned at top and preserve sorting and unread counts`() = runBlocking {
        val c1 = Conversation(1L, "+255700000001", "+255700000001", "Amina", null, "Oldest", 1_000L, false, unreadCount = 2, messageCount = 5)
        val c2 = Conversation(2L, "+255700000002", "+255700000002", "Juma", null, "Newest", 3_000L, false, unreadCount = 0, messageCount = 3)
        val c3 = Conversation(3L, "+255700000003", "+255700000003", "Neema", null, "Middle", 2_000L, false, unreadCount = 1, messageCount = 4)

        val smsRepo = FakePinSmsRepository(listOf(c1, c2, c3))
        val prefs1 = UserPreferencesRepository(app)
        prefs1.clearAllForTest()
        val vm1 = InboxViewModel(smsRepo, prefs1)
        val job1 = launch { vm1.uiState.collect {} }

        withTimeout(5_000L) { vm1.uiState.first { it.conversations.size == 3 } }
        assertEquals(listOf(2L, 3L, 1L), vm1.uiState.value.conversations.map { it.threadId })
        assertEquals(3, vm1.uiState.value.totalUnreadCount)

        // Pin oldest (c1) and middle (c3)
        vm1.togglePin(c1)
        vm1.togglePin(c3)
        val afterPin = withTimeout(5_000L) {
            vm1.uiState.first { state ->
                state.conversations.take(2).all { it.isPinned } &&
                    state.conversations.map { it.threadId } == listOf(3L, 1L, 2L)
            }
        }
        assertEquals(3, afterPin.totalUnreadCount)
        assertFalse(afterPin.conversations[2].isPinned)
        job1.cancel()

        // Simulate closing & reopening app with brand new repository & ViewModel instances
        val prefs2 = UserPreferencesRepository(app)
        val vm2 = InboxViewModel(smsRepo, prefs2)
        val job2 = launch { vm2.uiState.collect {} }

        val reopened = withTimeout(5_000L) {
            vm2.uiState.first { state ->
                state.conversations.size == 3 && state.conversations.count { it.isPinned } == 2
            }
        }
        assertEquals(listOf(3L, 1L, 2L), reopened.conversations.map { it.threadId })
        assertEquals(3, reopened.totalUnreadCount)
        assertTrue(reopened.conversations[0].isPinned)
        assertTrue(reopened.conversations[1].isPinned)

        // Unpin c3 and confirm natural timestamp sorting returns for unpinned items
        vm2.togglePin(reopened.conversations[0])
        val afterUnpin = withTimeout(5_000L) {
            vm2.uiState.first { state ->
                state.conversations.map { it.threadId } == listOf(1L, 2L, 3L)
            }
        }
        assertTrue(afterUnpin.conversations[0].isPinned)
        assertFalse(afterUnpin.conversations[1].isPinned)
        assertFalse(afterUnpin.conversations[2].isPinned)
        assertEquals(3, afterUnpin.totalUnreadCount)
        job2.cancel()
    }

    private class FakePinSmsRepository(initial: List<Conversation>) : SmsRepository {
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
