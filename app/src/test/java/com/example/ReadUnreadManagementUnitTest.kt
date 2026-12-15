package com.example

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.SearchCriteria
import com.example.domain.model.SmsMessage
import com.example.domain.model.ThemeMode
import com.example.domain.search.SmartSearchEngine
import com.example.ui.components.MessageBubble
import com.example.ui.components.resolveRenderStatus
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.inbox.InboxScreen
import com.example.ui.screens.inbox.InboxViewModel
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class ReadUnreadManagementUnitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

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

    private fun SemanticsNodeInteraction.readTextFontWeight(): FontWeight? {
        val node = fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config[SemanticsActions.GetTextLayoutResult]
        action.action?.invoke(results)
        return results.firstOrNull()?.layoutInput?.style?.fontWeight
    }

    @Test
    fun `unread conversations show bold text and badge while read conversations use normal font weight`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        val now = 1_765_600_000_000L
        val unreadConv = Conversation(
            threadId = 10L,
            address = "+255712345678",
            formattedAddress = "+255712345678",
            contactName = "Amina Juma",
            contactPhotoUri = null,
            latestMessage = "Please check the invoice",
            latestTimestamp = now,
            isLastOutgoing = false,
            unreadCount = 3,
            messageCount = 4
        )
        val readConv = Conversation(
            threadId = 20L,
            address = "+255754111222",
            formattedAddress = "+255754111222",
            contactName = "Baraka Said",
            contactPhotoUri = null,
            latestMessage = "See you tomorrow",
            latestTimestamp = now - 60_000L,
            isLastOutgoing = false,
            unreadCount = 0,
            messageCount = 2
        )

        val repo = FakeReadUnreadRepository(
            isDefaultSms = true,
            initialConversations = listOf(unreadConv, readConv)
        )
        val viewModel = InboxViewModel(repo, prefs)

        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                val state by viewModel.uiState.collectAsState()
                InboxScreen(
                    uiState = state,
                    events = viewModel.events,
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
                    onOpenSettingsSheet = {}
                )
            }
        }

        withTimeout(3_000) {
            viewModel.uiState.first { it.conversations.size == 2 }
        }
        composeTestRule.waitForIdle()

        // Unread conversation uses Bold and shows count badge
        assertEquals(
            FontWeight.Bold,
            composeTestRule.onNodeWithTag("conversation_title_10", useUnmergedTree = true).readTextFontWeight()
        )
        assertEquals(
            FontWeight.Bold,
            composeTestRule.onNodeWithTag("conversation_preview_10", useUnmergedTree = true).readTextFontWeight()
        )
        assertEquals(
            FontWeight.Bold,
            composeTestRule.onNodeWithTag("conversation_time_10", useUnmergedTree = true).readTextFontWeight()
        )
        composeTestRule.onNodeWithTag("conversation_unread_badge_10", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextEquals("3")

        // Read conversation uses Normal font weight and has no unread badge
        assertEquals(
            FontWeight.Normal,
            composeTestRule.onNodeWithTag("conversation_title_20", useUnmergedTree = true).readTextFontWeight()
        )
        assertEquals(
            FontWeight.Normal,
            composeTestRule.onNodeWithTag("conversation_preview_20", useUnmergedTree = true).readTextFontWeight()
        )
        assertEquals(
            FontWeight.Normal,
            composeTestRule.onNodeWithTag("conversation_time_20", useUnmergedTree = true).readTextFontWeight()
        )
        composeTestRule.onNodeWithTag("conversation_unread_badge_20", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `opening unread conversation marks it read and persists across app restart even when not default SMS app`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        val t1 = 1_765_600_010_000L
        val address = "+255712999888"
        val unreadMsg = SmsMessage(
            id = 101L,
            threadId = 55L,
            address = address,
            body = "Are you home?",
            timestamp = t1,
            type = MessageType.INBOX,
            isRead = false
        )
        val conv = Conversation(
            threadId = 55L,
            address = address,
            formattedAddress = address,
            contactName = "Neema",
            contactPhotoUri = null,
            latestMessage = unreadMsg.body,
            latestTimestamp = t1,
            isLastOutgoing = false,
            unreadCount = 2,
            messageCount = 2
        )

        // NOT default SMS app -> Telephony cannot write READ=1
        val repo = FakeReadUnreadRepository(
            isDefaultSms = false,
            initialConversations = listOf(conv),
            initialMessages = listOf(unreadMsg)
        )
        val inboxVm = InboxViewModel(repo, prefs)
        val beforeOpen = withTimeout(3_000) {
            inboxVm.uiState.first { it.conversations.isNotEmpty() }
        }
        assertEquals(2, beforeOpen.totalUnreadCount)
        assertTrue(beforeOpen.conversations.first().hasUnread)

        // User opens the conversation -> ChatViewModel marks it read locally & persists watermark
        val chatVm = ChatViewModel(
            initialThreadId = 55L,
            address = address,
            initialDraft = null,
            smsRepository = repo,
            preferencesRepository = prefs
        )
        assertFalse(repo.markThreadAsReadCalled)

        val afterOpen = withTimeout(3_000) {
            inboxVm.uiState.first { it.totalUnreadCount == 0 && !it.conversations.first().hasUnread }
        }
        assertEquals(0, afterOpen.conversations.first().unreadCount)

        // Simulate closing and reopening the app (fresh UserPreferencesRepository & InboxViewModel)
        // Even though carrier DB still reports unreadCount = 2, conversation stays read!
        val reopenedPrefs = UserPreferencesRepository(app)
        val reopenedInboxVm = InboxViewModel(repo, reopenedPrefs)
        val afterReopen = withTimeout(3_000) {
            reopenedInboxVm.uiState.first { it.conversations.isNotEmpty() }
        }
        assertEquals(0, afterReopen.totalUnreadCount)
        assertFalse(afterReopen.conversations.first().hasUnread)

        // A genuinely newer message arrives at t2 > t1 -> becomes unread again
        val t2 = t1 + 30_000L
        val newerMsg = SmsMessage(
            id = 102L,
            threadId = 55L,
            address = address,
            body = "Just arrived!",
            timestamp = t2,
            type = MessageType.INBOX,
            isRead = false
        )
        repo.pushMessagesAndConversations(
            messages = listOf(unreadMsg, newerMsg),
            conversations = listOf(
                conv.copy(latestMessage = newerMsg.body, latestTimestamp = t2, unreadCount = 1, messageCount = 3)
            )
        )

        val afterNewMsg = withTimeout(3_000) {
            reopenedInboxVm.uiState.first { it.totalUnreadCount == 1 && it.conversations.first().hasUnread }
        }
        assertEquals(1, afterNewMsg.conversations.first().unreadCount)
        chatVm.clearMessageSelection()
    }

    @Test
    fun `mark as unread and bulk mark as read persist across restarts and match SmartSearch`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        val t1 = 1_765_600_020_000L
        val addr = "+255765444333"
        val msg = SmsMessage(
            id = 201L,
            threadId = 77L,
            address = addr,
            body = "Meeting confirmed for Friday",
            timestamp = t1,
            type = MessageType.INBOX,
            isRead = true
        )
        val conv = Conversation(
            threadId = 77L,
            address = addr,
            formattedAddress = addr,
            contactName = "Juma",
            contactPhotoUri = null,
            latestMessage = msg.body,
            latestTimestamp = t1,
            isLastOutgoing = false,
            unreadCount = 0,
            messageCount = 1
        )
        val repo = FakeReadUnreadRepository(
            isDefaultSms = false,
            initialConversations = listOf(conv),
            initialMessages = listOf(msg)
        )
        val inboxVm = InboxViewModel(repo, prefs)
        withTimeout(3_000) { inboxVm.uiState.first { it.conversations.isNotEmpty() } }

        // Mark unread via Inbox
        inboxVm.markConversationsAsUnread(setOf(conv.conversationKey))
        withTimeout(3_000) {
            inboxVm.uiState.first { it.totalUnreadCount == 1 && it.conversations.first().isMarkedUnread }
        }

        // Verify SmartSearch reflects the same unread indicator
        val mgmtPrefs = prefs.conversationManagement.first()
        val searchOutput = SmartSearchEngine.search(
            messages = listOf(msg),
            contacts = emptyList(),
            criteria = SearchCriteria(query = "Friday"),
            conversationManagement = mgmtPrefs
        )
        assertEquals(1, searchOutput.results.size)
        assertTrue(searchOutput.results.first().isUnread)

        // Recreate InboxViewModel -> manual unread persists
        val restartedVm = InboxViewModel(repo, UserPreferencesRepository(app))
        val afterRestart = withTimeout(3_000) {
            restartedVm.uiState.first { it.conversations.isNotEmpty() && it.conversations.first().isMarkedUnread }
        }
        assertEquals(1, afterRestart.totalUnreadCount)

        // Now mark as read via InboxViewModel -> clears and persists
        restartedVm.markConversationsAsRead(afterRestart.conversations)
        withTimeout(3_000) {
            restartedVm.uiState.first { it.totalUnreadCount == 0 && !it.conversations.first().hasUnread }
        }
        val searchAfterRead = SmartSearchEngine.search(
            messages = listOf(msg),
            contacts = emptyList(),
            criteria = SearchCriteria(query = "Friday"),
            conversationManagement = UserPreferencesRepository(app).conversationManagement.first()
        )
        assertFalse(searchAfterRead.results.first().isUnread)
    }

    @Test
    fun `delivery status SENT and DELIVERED remain distinct from READ for SMS and MMS`() {
        assertEquals(DeliveryStatus.SENT, resolveRenderStatus(DeliveryStatus.SENT, MessageProtocol.SMS))
        assertEquals(DeliveryStatus.DELIVERED, resolveRenderStatus(DeliveryStatus.DELIVERED, MessageProtocol.SMS))
        assertEquals(DeliveryStatus.DELIVERED, resolveRenderStatus(DeliveryStatus.READ, MessageProtocol.SMS))
        assertEquals(DeliveryStatus.DELIVERED, resolveRenderStatus(DeliveryStatus.READ, MessageProtocol.MMS))
        assertEquals(DeliveryStatus.READ, resolveRenderStatus(DeliveryStatus.READ, MessageProtocol.RCS))

        val sentSms = SmsMessage(
            id = 1L,
            threadId = 1L,
            address = "+255712345678",
            body = "Sent SMS",
            timestamp = 1_765_600_000_000L,
            type = MessageType.SENT,
            deliveryStatus = DeliveryStatus.SENT,
            protocol = MessageProtocol.SMS
        )
        val deliveredMms = SmsMessage(
            id = 2L,
            threadId = 1L,
            address = "+255712345678",
            body = "Delivered MMS",
            timestamp = 1_765_600_010_000L,
            type = MessageType.SENT,
            deliveryStatus = DeliveryStatus.READ, // even if mislabeled READ, must render DELIVERED on MMS
            protocol = MessageProtocol.MMS
        )

        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                androidx.compose.foundation.layout.Column {
                    MessageBubble(
                        message = sentSms,
                        isFirstInGroup = true,
                        isLastInGroup = true,
                        canDelete = true,
                        onCopy = {},
                        onDelete = {},
                        onRetry = {}
                    )
                    MessageBubble(
                        message = deliveredMms,
                        isFirstInGroup = true,
                        isLastInGroup = true,
                        canDelete = true,
                        onCopy = {},
                        onDelete = {},
                        onRetry = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Sent").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Delivered").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Read").assertDoesNotExist()
    }

    private class FakeReadUnreadRepository(
        isDefaultSms: Boolean,
        initialConversations: List<Conversation>,
        initialMessages: List<SmsMessage> = emptyList()
    ) : SmsRepository {
        var markThreadAsReadCalled = false

        private val _conversations = MutableStateFlow(initialConversations)
        override val conversations: StateFlow<List<Conversation>> = _conversations
        private val _messages = MutableStateFlow(initialMessages)
        override val allMessages: Flow<List<SmsMessage>> = _messages
        override val contacts: StateFlow<List<ContactInfo>> = MutableStateFlow(emptyList())
        override val permissions: StateFlow<PermissionSnapshot> = MutableStateFlow(
            PermissionSnapshot(
                hasReadSms = true,
                hasSendSms = true,
                hasReceiveSms = true,
                hasReadContacts = true,
                hasReadPhoneState = true,
                isDefaultSmsApp = isDefaultSms,
                hasPostNotifications = true
            )
        )
        override val cellularStatus: StateFlow<CellularStatus> = MutableStateFlow(CellularStatus(CellularReadiness.READY))
        override val isLoading: StateFlow<Boolean> = MutableStateFlow(false)
        override val lastSyncError: StateFlow<String?> = MutableStateFlow(null)

        fun pushMessagesAndConversations(messages: List<SmsMessage>, conversations: List<Conversation>) {
            _messages.value = messages
            _conversations.value = conversations
        }

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> =
            _messages.map { list -> list.filter { it.threadId == threadId || it.address == address } }

        override fun findThreadIdForAddress(address: String): Long? =
            _conversations.value.firstOrNull { it.address == address }?.threadId

        override fun resolveContactForAddress(address: String): ContactInfo? = null
        override suspend fun refreshAll() {}
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun sendMms(address: String, body: String, attachments: List<MessageAttachment>, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {
            if (!permissions.value.isDefaultSmsApp) return
            markThreadAsReadCalled = true
            _messages.value = _messages.value.map {
                if (it.threadId == threadId) it.copy(isRead = true) else it
            }
            _conversations.value = _conversations.value.map {
                if (it.threadId == threadId) it.copy(unreadCount = 0) else it
            }
        }
        override suspend fun deleteThread(threadId: Long): Boolean = true
        override suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long> = threadIds.toSet()
        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol): Boolean = true
        override suspend fun deleteMessages(messages: List<SmsMessage>): Int = messages.size
        override fun refreshPermissionSnapshot() {}
        override fun refreshCellularStatus() {}
        override fun clearSyncError() {}
    }
}
