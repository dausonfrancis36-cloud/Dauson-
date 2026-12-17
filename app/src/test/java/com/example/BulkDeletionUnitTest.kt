package com.example

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.AndroidSmsRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageReactionType
import com.example.domain.model.MessageType
import com.example.domain.model.MuteDurationOption
import com.example.domain.model.SmsMessage
import com.example.platform.sms.SmsDeliveryTracker
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.inbox.InboxScreen
import com.example.ui.screens.inbox.InboxViewModel
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class BulkDeletionUnitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        clearPendingTracker()
        runBlocking { UserPreferencesRepository(app).clearAllForTest() }
    }

    @After
    fun tearDown() {
        clearPendingTracker()
        runBlocking { UserPreferencesRepository(app).clearAllForTest() }
        Dispatchers.resetMain()
    }

    private fun clearPendingTracker() {
        SmsDeliveryTracker.pendingMessages.value
            .mapNotNull { it.localTag }
            .forEach { SmsDeliveryTracker.removeByTag(it) }
    }

    @Test
    fun `chat bulk selection supports 7, 10, 15, 20, 25+ messages and deletes only selected items`() = runBlocking {
        val totalMessages = 35
        val baseTime = 1_765_600_000_000L
        val messages = (1..totalMessages).map { index ->
            val protocol = if (index % 5 == 0) MessageProtocol.MMS else MessageProtocol.SMS
            SmsMessage(
                id = index.toLong(),
                threadId = 42L,
                address = "+255712345678",
                body = "Message #$index",
                timestamp = baseTime + index * 1_000L,
                type = if (index % 2 == 0) MessageType.SENT else MessageType.INBOX,
                protocol = protocol,
                deliveryStatus = if (index % 2 == 0) DeliveryStatus.SENT else DeliveryStatus.NONE
            )
        }
        val fakeRepo = FakeBulkRepository(initialMessages = messages, isDefaultSms = true)
        val prefsRepo = UserPreferencesRepository(app)
        val chatVm = ChatViewModel(
            initialThreadId = 42L,
            address = "+255712345678",
            initialDraft = null,
            smsRepository = fakeRepo,
            preferencesRepository = prefsRepo
        )
        val collectorJob = launch(testDispatcher) { chatVm.uiState.collect {} }

        val loaded = withTimeout(5_000L) {
            chatVm.uiState.first { it.messages.size == totalMessages }
        }
        assertFalse(loaded.isSelectionMode)

        // Long press first message to enter selection mode
        chatVm.enterMessageSelection(messages[0])
        assertEquals(1, chatVm.uiState.value.selectedMessageKeys.size)
        assertTrue(chatVm.uiState.value.isSelectionMode)

        // Toggle through 7, 10, 15, 20, 25 messages
        val milestones = listOf(7, 10, 15, 20, 25)
        var nextIndex = 1
        for (targetCount in milestones) {
            while (nextIndex < targetCount) {
                chatVm.toggleMessageSelection(messages[nextIndex])
                nextIndex++
            }
            val state = withTimeout(5_000L) {
                chatVm.uiState.first { it.selectedMessageKeys.size == targetCount }
            }
            assertEquals(targetCount, state.selectedMessageKeys.size)
        }

        // Toggle one off and back on to verify deselection/reselection
        chatVm.toggleMessageSelection(messages[0])
        assertEquals(24, chatVm.uiState.value.selectedMessageKeys.size)
        chatVm.toggleMessageSelection(messages[0])
        assertEquals(25, chatVm.uiState.value.selectedMessageKeys.size)

        val expectedDeletedKeys = messages.take(25).map { it.selectionKey }.toSet()
        val expectedRemainingKeys = messages.drop(25).map { it.selectionKey }

        chatVm.deleteSelectedMessages()

        val afterDelete = withTimeout(5_000L) {
            chatVm.uiState.first { it.messages.size == 10 && !it.isSelectionMode }
        }
        assertEquals(expectedRemainingKeys, afterDelete.messages.map { it.selectionKey })
        assertTrue(afterDelete.selectedMessageKeys.isEmpty())
        assertEquals(expectedDeletedKeys, fakeRepo.deletedMessageKeys)

        // Verify Select All and Clear Selection on remaining 10 messages
        chatVm.selectAllMessages()
        val afterSelectAll = withTimeout(5_000L) {
            chatVm.uiState.first { it.selectedMessageKeys.size == 10 }
        }
        assertEquals(10, afterSelectAll.selectedMessageKeys.size)
        chatVm.clearMessageSelection()
        val afterClear = withTimeout(5_000L) {
            chatVm.uiState.first { !it.isSelectionMode }
        }
        assertFalse(afterClear.isSelectionMode)

        collectorJob.cancel()
    }

    @Test
    fun `chat bulk deletion respects default sms restriction while permitting local pending cleanup`() = runBlocking {
        val persistedMsg = SmsMessage(
            id = 101L,
            threadId = 77L,
            address = "0712345678",
            body = "Persisted carrier SMS",
            timestamp = 10_000L,
            type = MessageType.INBOX,
            protocol = MessageProtocol.SMS
        )
        val pendingMsg = SmsMessage(
            id = -10L,
            threadId = 77L,
            address = "0712345678",
            body = "Pending local message",
            timestamp = 11_000L,
            type = MessageType.FAILED,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.FAILED,
            localTag = "local_pending_1"
        )
        val keepPendingMsg = SmsMessage(
            id = -11L,
            threadId = 77L,
            address = "0712345678",
            body = "Keep local message",
            timestamp = 12_000L,
            type = MessageType.FAILED,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.FAILED,
            localTag = "local_pending_2"
        )

        val fakeRepo = FakeBulkRepository(
            initialMessages = listOf(persistedMsg, pendingMsg, keepPendingMsg),
            isDefaultSms = false
        )
        val prefsRepo = UserPreferencesRepository(app)
        val chatVm = ChatViewModel(
            initialThreadId = 77L,
            address = "0712345678",
            initialDraft = null,
            smsRepository = fakeRepo,
            preferencesRepository = prefsRepo
        )
        val collectedEvents = mutableListOf<String>()
        val collectorJob = launch(testDispatcher) { chatVm.uiState.collect {} }
        val eventJob = launch(testDispatcher) { chatVm.events.collect { collectedEvents.add(it) } }

        withTimeout(5_000L) { chatVm.uiState.first { it.messages.size == 3 } }

        // Selecting persisted message while not default SMS app must not delete anything
        chatVm.enterMessageSelection(persistedMsg)
        chatVm.deleteSelectedMessages()
        assertEquals(3, chatVm.uiState.value.messages.size)
        assertTrue(collectedEvents.any { it.contains("default app", ignoreCase = true) })

        // Selecting only the local pending message is allowed and leaves persisted + unselected pending intact
        chatVm.clearMessageSelection()
        chatVm.enterMessageSelection(pendingMsg)
        chatVm.deleteSelectedMessages()

        val afterLocalDelete = withTimeout(5_000L) {
            chatVm.uiState.first { it.messages.size == 2 }
        }
        assertEquals(listOf(persistedMsg.selectionKey, keepPendingMsg.selectionKey), afterLocalDelete.messages.map { it.selectionKey })

        // Mixed selection (persisted + local pending) while NOT default SMS app deletes only pending
        // and MUST preserve annotations/reactions on the kept persisted message.
        prefsRepo.toggleMessageReaction(persistedMsg.selectionKey, MessageReactionType.LOVE)
        prefsRepo.toggleMessageReaction(keepPendingMsg.selectionKey, MessageReactionType.FIRE)
        withTimeout(5_000L) {
            chatVm.uiState.first {
                it.reactionsByMessageKey[persistedMsg.selectionKey] == MessageReactionType.LOVE &&
                    it.reactionsByMessageKey[keepPendingMsg.selectionKey] == MessageReactionType.FIRE
            }
        }
        chatVm.clearMessageSelection()
        chatVm.enterMessageSelection(persistedMsg)
        chatVm.toggleMessageSelection(keepPendingMsg)
        chatVm.deleteSelectedMessages()

        val afterMixedDelete = withTimeout(5_000L) {
            chatVm.uiState.first {
                it.messages.size == 1 && !it.isSelectionMode
            }
        }
        assertEquals(listOf(persistedMsg.selectionKey), afterMixedDelete.messages.map { it.selectionKey })
        assertEquals(MessageReactionType.LOVE, afterMixedDelete.reactionsByMessageKey[persistedMsg.selectionKey])

        eventJob.cancel()
        collectorJob.cancel()
    }

    @Test
    fun `inbox bulk deletion deletes only selected conversations and preserves unselected conversations and prefs`() = runBlocking {
        val baseTime = 1_765_600_000_000L
        val messages = (1..6).map { idx ->
            SmsMessage(
                id = idx.toLong(),
                threadId = idx * 10L,
                address = "+25571234560$idx",
                body = "Thread $idx message",
                timestamp = baseTime + idx * 1_000L,
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        }
        val fakeRepo = FakeBulkRepository(initialMessages = messages, isDefaultSms = true)
        val prefsRepo = UserPreferencesRepository(app)

        val keyToKeepPinned = ConversationKeyHelper.keyFor("+255712345604", 40L)
        val keyToDeletePinned = ConversationKeyHelper.keyFor("+255712345601", 10L)
        prefsRepo.setPinned(listOf(keyToKeepPinned, keyToDeletePinned), pinned = true)

        val inboxVm = InboxViewModel(fakeRepo, prefsRepo)
        val collectorJob = launch(testDispatcher) { inboxVm.uiState.collect {} }

        val initialState = withTimeout(5_000L) {
            inboxVm.uiState.first { it.conversations.size == 6 }
        }

        val targets = initialState.conversations.filter { it.threadId in setOf(10L, 30L, 50L) }
        assertEquals(3, targets.size)
        targets.forEach { inboxVm.toggleSelection(it.conversationKey) }
        assertEquals(3, inboxVm.uiState.value.selectedKeys.size)

        inboxVm.deleteConversations(targets)

        val afterDelete = withTimeout(5_000L) {
            inboxVm.uiState.first { it.conversations.size == 3 && !it.isSelectionMode }
        }
        val remainingIds = afterDelete.conversations.map { it.threadId }.toSet()
        assertEquals(setOf(20L, 40L, 60L), remainingIds)
        assertTrue(afterDelete.conversations.first { it.threadId == 40L }.isPinned)

        val mgmtPrefs = withTimeout(5_000L) {
            prefsRepo.conversationManagement.first { keyToDeletePinned !in it.pinnedKeys }
        }
        assertTrue(keyToKeepPinned in mgmtPrefs.pinnedKeys)
        assertFalse(keyToDeletePinned in mgmtPrefs.pinnedKeys)

        collectorJob.cancel()
    }

    @Test
    fun `inbox bulk deletion blocks persisted thread deletion when not default sms app`() = runBlocking {
        val messages = (1..3).map { idx ->
            SmsMessage(
                id = idx.toLong(),
                threadId = idx.toLong(),
                address = "+25575500000$idx",
                body = "Msg $idx",
                timestamp = 1_000L + idx,
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        }
        val fakeRepo = FakeBulkRepository(initialMessages = messages, isDefaultSms = false)
        val prefsRepo = UserPreferencesRepository(app)
        val inboxVm = InboxViewModel(fakeRepo, prefsRepo)

        val events = mutableListOf<String>()
        val collectorJob = launch(testDispatcher) { inboxVm.uiState.collect {} }
        val eventJob = launch(testDispatcher) { inboxVm.events.collect { events.add(it) } }

        val state = withTimeout(5_000L) { inboxVm.uiState.first { it.conversations.size == 3 } }
        inboxVm.deleteConversations(state.conversations.take(2))

        withTimeout(5_000L) {
            while (events.none { it.contains("default app", ignoreCase = true) }) {
                kotlinx.coroutines.delay(20L)
            }
        }
        assertEquals(3, inboxVm.uiState.value.conversations.size)
        assertTrue(fakeRepo.deletedThreadIds.isEmpty())
        assertTrue(events.any { it.contains("default app", ignoreCase = true) })

        eventJob.cancel()
        collectorJob.cancel()
    }

    @Test
    fun `android sms repository batch deleteMessages and deleteThreads respect uri boundaries and default role`() = runBlocking {
        val smsMap = linkedMapOf<Long, MutableSmsRow>()
        // Thread 100: 8 SMS messages
        for (i in 1..8) {
            smsMap[i.toLong()] = MutableSmsRow(i.toLong(), 100L, "+255712345678", "SMS $i", 1_000L + i)
        }
        // Thread 200: 2 SMS messages
        smsMap[201L] = MutableSmsRow(201L, 200L, "+255755111222", "Thread 200 A", 2_000L)
        smsMap[202L] = MutableSmsRow(202L, 200L, "+255755111222", "Thread 200 B", 2_001L)
        // Thread 300: 2 SMS messages
        smsMap[301L] = MutableSmsRow(301L, 300L, "+255788333444", "Thread 300 A", 3_000L)

        val smsProvider = MutableSmsProvider(smsMap)
        val mmsProvider = MutableMmsProvider(
            linkedMapOf(
                10L to MutableSmsRow(10L, 100L, "+255712345678", "MMS 10", 1_500L),
                11L to MutableSmsRow(11L, 100L, "+255712345678", "MMS 11", 1_501L)
            )
        )
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority!!, smsProvider)
        ShadowContentResolver.registerProviderInternal("mms", mmsProvider)
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, EmptyCursorProvider())

        val shadowApp = Shadows.shadowOf(app)
        shadowApp.grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS
        )

        val roleManager = app.getSystemService(RoleManager::class.java)
        val shadowRole = Shadows.shadowOf(roleManager)
        shadowRole.addHeldRole(RoleManager.ROLE_SMS)

        val repo = AndroidSmsRepository(app, ContactsDataSource(app))
        repo.refreshAll()

        // Delete 5 SMS + 1 MMS inside thread 100, leaving 3 SMS + 1 MMS in thread 100
        val toDelete = (1..5).map { id ->
            SmsMessage(
                id = id.toLong(),
                threadId = 100L,
                address = "+255712345678",
                body = "SMS $id",
                timestamp = 1_000L + id,
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        } + SmsMessage(
            id = 10L,
            threadId = 100L,
            address = "+255712345678",
            body = "MMS 10",
            timestamp = 1_500L,
            type = MessageType.INBOX,
            protocol = MessageProtocol.MMS
        )

        val deletedMsgCount = repo.deleteMessages(toDelete)
        assertEquals(6, deletedMsgCount)
        assertEquals(setOf(6L, 7L, 8L, 201L, 202L, 301L), smsMap.keys)
        assertEquals(setOf(11L), mmsProvider.rows.keys)

        // Delete threads 200 and 300 while leaving thread 100 untouched
        val deletedThreads = repo.deleteThreads(listOf(200L, 300L))
        assertEquals(setOf(200L, 300L), deletedThreads)
        assertEquals(setOf(6L, 7L, 8L), smsMap.keys)
        assertEquals(setOf(11L), mmsProvider.rows.keys)

        // Removing ROLE_SMS prevents stored deletions
        shadowRole.removeHeldRole(RoleManager.ROLE_SMS)
        val blockedMsgDelete = repo.deleteMessages(
            listOf(
                SmsMessage(
                    id = 6L,
                    threadId = 100L,
                    address = "+255712345678",
                    body = "SMS 6",
                    timestamp = 1_006L,
                    type = MessageType.INBOX,
                    protocol = MessageProtocol.SMS
                )
            )
        )
        assertEquals(0, blockedMsgDelete)
        assertTrue(smsMap.containsKey(6L))
        assertTrue(repo.deleteThreads(listOf(100L)).isEmpty())
        assertEquals(setOf(6L, 7L, 8L), smsMap.keys)
    }

    @Test
    fun `chat screen UI long press enters selection mode, shows circles & count, confirms deletion and preserves unselected`() {
        val baseTime = 1_765_600_000_000L
        val messages = (1..8).map { i ->
            SmsMessage(
                id = i.toLong(),
                threadId = 90L,
                address = "+255712345678",
                body = "Chat message $i",
                timestamp = baseTime + i * 1_000L,
                type = if (i % 2 == 0) MessageType.SENT else MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        }
        val fakeRepo = FakeBulkRepository(initialMessages = messages, isDefaultSms = true)
        val prefsRepo = UserPreferencesRepository(app)
        val chatVm = ChatViewModel(
            initialThreadId = 90L,
            address = "+255712345678",
            initialDraft = null,
            smsRepository = fakeRepo,
            preferencesRepository = prefsRepo
        )

        composeTestRule.setContent {
            val state by chatVm.uiState.collectAsState()
            SwiftSmsTheme {
                ChatScreen(
                    uiState = state,
                    events = chatVm.events,
                    showBackButton = true,
                    onBackClick = {},
                    onInputChanged = {},
                    onSimSelected = {},
                    onSendClick = {},
                    onRetryMessage = {},
                    onDeleteMessage = chatVm::deleteMessage,
                    onDeleteConversation = {},
                    onEnterMessageSelection = chatVm::enterMessageSelection,
                    onToggleMessageSelection = chatVm::toggleMessageSelection,
                    onSelectAllMessages = chatVm::selectAllMessages,
                    onClearMessageSelection = chatVm::clearMessageSelection,
                    onDeleteSelectedMessages = chatVm::deleteSelectedMessages
                )
            }
        }

        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("message_bubble_SMS_8").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        // Selection circles are hidden before long-press
        composeTestRule.onNodeWithTag("message_select_circle_SMS_8").assertDoesNotExist()

        // Long-press SMS_8 to enter selection mode
        composeTestRule.onNodeWithTag("chat_messages_list").performScrollToNode(hasTestTag("message_bubble_SMS_8"))
        composeTestRule.onNodeWithTag("message_bubble_SMS_8").performTouchInput { longClick() }
        composeTestRule.waitForIdle()

        // Selection header, count, actions, and circular indicators appear
        composeTestRule.onNodeWithTag("chat_selected_count").assertTextEquals("1 selected")
        composeTestRule.onNodeWithTag("chat_selection_close").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_selection_select_all").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_selection_delete").assertIsDisplayed()
        composeTestRule.onNodeWithTag("message_select_circle_SMS_8").assertIsDisplayed()

        // Select All -> 8 selected
        composeTestRule.onNodeWithTag("chat_selection_select_all").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_selected_count").assertTextEquals("8 selected")

        // Deselect SMS_8 so 7 messages remain selected
        composeTestRule.onNodeWithTag("chat_messages_list").performScrollToNode(hasTestTag("message_select_circle_SMS_8"))
        composeTestRule.onNodeWithTag("message_select_circle_SMS_8").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_selected_count").assertTextEquals("7 selected")

        // Delete button opens confirmation dialog before deleting
        composeTestRule.onNodeWithTag("chat_selection_delete").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Delete 7 messages?").assertIsDisplayed()

        // Cancelling keeps all 8 messages intact
        composeTestRule.onNodeWithTag("cancel_delete_messages").performClick()
        composeTestRule.waitForIdle()
        assertEquals(8, chatVm.uiState.value.messages.size)

        // Confirming deletes ONLY the 7 selected messages and keeps SMS_8
        composeTestRule.onNodeWithTag("chat_selection_delete").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_delete_messages").performClick()
        composeTestRule.waitUntil(5_000L) {
            chatVm.uiState.value.messages.size == 1 && !chatVm.uiState.value.isSelectionMode
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("message_bubble_SMS_8").assertIsDisplayed()
        composeTestRule.onNodeWithTag("message_bubble_SMS_1").assertDoesNotExist()
        composeTestRule.onNodeWithTag("chat_selection_close").assertDoesNotExist()

        // Enter selection on remaining message and test Cancel button exits selection mode cleanly
        composeTestRule.onNodeWithTag("message_bubble_SMS_8").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_selected_count").assertTextEquals("1 selected")
        composeTestRule.onNodeWithTag("chat_selection_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_selection_close").assertDoesNotExist()
        assertEquals(1, chatVm.uiState.value.messages.size)
    }

    @Test
    fun `inbox screen UI multi-select shows circles & count, confirms bulk deletion, and preserves unselected threads`() {
        val baseTime = 1_765_600_000_000L
        val messages = (1..4).map { idx ->
            SmsMessage(
                id = idx.toLong(),
                threadId = idx * 100L,
                address = "+25571234561$idx",
                body = "Inbox thread $idx",
                timestamp = baseTime + idx * 1_000L,
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        }
        val fakeRepo = FakeBulkRepository(initialMessages = messages, isDefaultSms = true)
        val prefsRepo = UserPreferencesRepository(app)
        val inboxVm = InboxViewModel(fakeRepo, prefsRepo)

        composeTestRule.setContent {
            val state by inboxVm.uiState.collectAsState()
            SwiftSmsTheme {
                InboxScreen(
                    uiState = state,
                    events = inboxVm.events,
                    selectedThreadId = null,
                    onSearchQueryChanged = inboxVm::onSearchQueryChanged,
                    onFilterSelected = inboxVm::onFilterSelected,
                    onConversationClick = {},
                    onContactClick = {},
                    onNewMessageClick = {},
                    onToggleSelect = inboxVm::toggleSelection,
                    onSelectAllVisible = inboxVm::selectAllVisibleInbox,
                    onClearSelection = inboxVm::clearSelection,
                    onTogglePin = inboxVm::togglePin,
                    onBulkPin = inboxVm::pinConversations,
                    onArchiveConversations = inboxVm::archiveConversations,
                    onMarkConversationsRead = inboxVm::markConversationsAsRead,
                    onMarkConversationsUnread = inboxVm::markConversationsAsUnread,
                    onMuteConversations = inboxVm::muteConversations,
                    onUnmuteConversations = inboxVm::unmuteConversations,
                    onDeleteConversations = { targets -> inboxVm.deleteConversations(targets) },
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

        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("conversation_item_400").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        // Selection circles are hidden before long-press
        composeTestRule.onAllNodesWithTag("conversation_select_circle_100").assertCountEquals(0)

        // Sustained 4-second long-press on conversation_item_100 enters selection mode cleanly with 1 selected
        composeTestRule.onNodeWithTag("conversations_list")
            .performScrollToNode(hasTestTag("conversation_item_100"))
        composeTestRule.onNodeWithTag("conversation_item_100").performTouchInput {
            down(center)
            advanceEventTime(4_000L)
            up()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("inbox_selected_count").assertTextEquals("1 selected")
        composeTestRule.onNodeWithTag("conversation_select_circle_100").assertIsDisplayed()

        // Cancel button exits selection mode cleanly without deleting anything
        composeTestRule.onNodeWithTag("inbox_selection_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("inbox_selected_count").assertCountEquals(0)
        assertEquals(4, inboxVm.uiState.value.conversations.size)

        // Re-enter selection via standard UI long-press on thread 100 and tap thread 300 to select both
        composeTestRule.onNodeWithTag("conversations_list")
            .performScrollToNode(hasTestTag("conversation_item_100"))
        composeTestRule.onNodeWithTag("conversation_item_100").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("conversations_list")
            .performScrollToNode(hasTestTag("conversation_item_300"))
        composeTestRule.onNodeWithTag("conversation_item_300").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("inbox_selected_count").assertTextEquals("2 selected")
        listOf(400L, 300L, 200L, 100L).forEach { tid ->
            composeTestRule.onNodeWithTag("conversations_list")
                .performScrollToNode(hasTestTag("conversation_select_circle_$tid"))
            composeTestRule.onNodeWithTag("conversation_select_circle_$tid").assertIsDisplayed()
        }

        composeTestRule.onNodeWithTag("inbox_bulk_delete").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Delete 2 conversations?").assertIsDisplayed()

        composeTestRule.onNodeWithTag("confirm_delete_conversation").performClick()
        composeTestRule.waitUntil(5_000L) {
            inboxVm.uiState.value.conversations.size == 2 && !inboxVm.uiState.value.isSelectionMode
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("conversation_item_200").assertIsDisplayed()
        composeTestRule.onNodeWithTag("conversation_item_400").assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("conversation_item_100").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("conversation_item_300").assertCountEquals(0)
    }

    @Test
    fun `chat screen UI sustained 4-second long press enters selection mode cleanly without freeze or double-toggle`() {
        val messages = (1..3).map { i ->
            SmsMessage(
                id = i.toLong(),
                threadId = 95L,
                address = "+255712345678",
                body = "Hold test message $i",
                timestamp = 1_765_600_000_000L + i * 1_000L,
                type = if (i % 2 == 0) MessageType.SENT else MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        }
        val fakeRepo = FakeBulkRepository(initialMessages = messages, isDefaultSms = true)
        val prefsRepo = UserPreferencesRepository(app)
        val chatVm = ChatViewModel(
            initialThreadId = 95L,
            address = "+255712345678",
            initialDraft = null,
            smsRepository = fakeRepo,
            preferencesRepository = prefsRepo
        )

        composeTestRule.setContent {
            val state by chatVm.uiState.collectAsState()
            SwiftSmsTheme {
                ChatScreen(
                    uiState = state,
                    events = chatVm.events,
                    showBackButton = true,
                    onBackClick = {},
                    onInputChanged = {},
                    onSimSelected = {},
                    onSendClick = {},
                    onRetryMessage = {},
                    onDeleteMessage = chatVm::deleteMessage,
                    onDeleteConversation = {},
                    onEnterMessageSelection = chatVm::enterMessageSelection,
                    onToggleMessageSelection = chatVm::toggleMessageSelection,
                    onSelectAllMessages = chatVm::selectAllMessages,
                    onClearMessageSelection = chatVm::clearMessageSelection,
                    onDeleteSelectedMessages = chatVm::deleteSelectedMessages
                )
            }
        }

        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("message_bubble_SMS_3").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        // Hold for 4 full seconds (within requested 3-5 second hold window)
        composeTestRule.onNodeWithTag("message_bubble_SMS_3").performTouchInput {
            down(center)
            advanceEventTime(4_000L)
            up()
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("chat_selected_count").assertTextEquals("1 selected")
        composeTestRule.onNodeWithTag("message_select_circle_SMS_3").assertIsDisplayed()
        composeTestRule.onNodeWithTag("message_select_circle_SMS_1").assertIsDisplayed()
    }

    private class FakeBulkRepository(
        initialMessages: List<SmsMessage>,
        isDefaultSms: Boolean
    ) : SmsRepository {
        override val contacts = MutableStateFlow<List<ContactInfo>>(emptyList())
        private val _messages = MutableStateFlow(initialMessages)
        override val allMessages: Flow<List<SmsMessage>> = _messages
        override val permissions = MutableStateFlow(
            PermissionSnapshot(
                hasReadSms = true,
                hasSendSms = true,
                hasReceiveSms = true,
                hasReadContacts = true,
                hasReadPhoneState = true,
                isDefaultSmsApp = isDefaultSms
            )
        )
        override val cellularStatus = MutableStateFlow(CellularStatus(CellularReadiness.READY))
        override val isLoading = MutableStateFlow(false)
        override val lastSyncError = MutableStateFlow<String?>(null)

        val deletedMessageKeys = mutableSetOf<String>()
        val deletedThreadIds = mutableSetOf<Long>()

        private val _conversations = MutableStateFlow(buildConversations(initialMessages))
        override val conversations: StateFlow<List<Conversation>> = _conversations

        private fun buildConversations(list: List<SmsMessage>): List<Conversation> {
            return list.groupBy { it.threadId }
                .values
                .map { threadMsgs ->
                    val latest = threadMsgs.maxByOrNull { it.timestamp }!!
                    Conversation(
                        threadId = latest.threadId,
                        address = latest.address,
                        formattedAddress = ContactsDataSource.formatDisplayNumber(latest.address),
                        contactName = null,
                        contactPhotoUri = null,
                        latestMessage = latest.body,
                        latestTimestamp = latest.timestamp,
                        isLastOutgoing = latest.type.isOutgoing,
                        unreadCount = 0,
                        messageCount = threadMsgs.size
                    )
                }
                .sortedByDescending { it.latestTimestamp }
        }

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> =
            _messages.map { list ->
                val targetKey = ContactsDataSource.normalizePhoneKey(address)
                list.filter {
                    (threadId > 0L && it.threadId == threadId) ||
                        ContactsDataSource.normalizePhoneKey(it.address) == targetKey
                }.sortedBy { it.timestamp }
            }

        override fun findThreadIdForAddress(address: String): Long? {
            val key = ContactsDataSource.normalizePhoneKey(address)
            return _conversations.value.firstOrNull {
                ContactsDataSource.normalizePhoneKey(it.address) == key
            }?.threadId
        }

        override fun resolveContactForAddress(address: String): ContactInfo? = null
        override suspend fun refreshAll() {}
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun sendMms(address: String, body: String, attachments: List<MessageAttachment>, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {}

        override suspend fun deleteThread(threadId: Long): Boolean =
            deleteThreads(listOf(threadId)).contains(threadId)

        override suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long> {
            val ids = threadIds.filter { it > 0L }.toSet()
            if (ids.isEmpty() || !permissions.value.isDefaultSmsApp) return emptySet()
            deletedThreadIds.addAll(ids)
            val remaining = _messages.value.filterNot { it.threadId in ids }
            _messages.value = remaining
            _conversations.value = buildConversations(remaining)
            return ids
        }

        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol): Boolean {
            val match = _messages.value.firstOrNull {
                (localTag != null && it.localTag == localTag) || (messageId > 0L && it.id == messageId && it.protocol == protocol)
            } ?: return false
            return deleteMessages(listOf(match)) > 0
        }

        override suspend fun deleteMessages(messages: List<SmsMessage>): Int {
            val isDefault = permissions.value.isDefaultSmsApp
            val toRemove = messages.distinctBy { it.selectionKey }.filter { msg ->
                val isLocal = msg.id <= 0L && !msg.localTag.isNullOrBlank()
                isLocal || isDefault
            }
            if (toRemove.isEmpty()) return 0
            val removeKeys = toRemove.map { it.selectionKey }.toSet()
            deletedMessageKeys.addAll(removeKeys)
            val remaining = _messages.value.filterNot { it.selectionKey in removeKeys }
            _messages.value = remaining
            _conversations.value = buildConversations(remaining)
            return toRemove.size
        }

        override fun refreshPermissionSnapshot() {}
        override fun refreshCellularStatus() {}
        override fun clearSyncError() {}
    }

    private data class MutableSmsRow(
        val id: Long,
        val threadId: Long,
        val address: String,
        val body: String,
        val date: Long
    )

    private class MutableSmsProvider(
        val rows: LinkedHashMap<Long, MutableSmsRow>
    ) : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cursor = MatrixCursor(
                arrayOf(
                    Telephony.Sms._ID,
                    Telephony.Sms.THREAD_ID,
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE,
                    Telephony.Sms.TYPE,
                    Telephony.Sms.READ,
                    Telephony.Sms.STATUS
                )
            )
            for (row in rows.values) {
                cursor.addRow(
                    arrayOf<Any?>(
                        row.id,
                        row.threadId,
                        row.address,
                        row.body,
                        row.date,
                        Telephony.Sms.MESSAGE_TYPE_INBOX,
                        1,
                        Telephony.Sms.STATUS_NONE
                    )
                )
            }
            return cursor
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            val uriStr = uri.toString()
            if (uriStr.startsWith(Telephony.Sms.Conversations.CONTENT_URI.toString())) {
                val threadId = uri.lastPathSegment?.toLongOrNull() ?: return 0
                val targets = rows.values.filter { it.threadId == threadId }.map { it.id }
                targets.forEach { rows.remove(it) }
                return targets.size
            }
            val itemId = uri.lastPathSegment?.toLongOrNull()
            if (itemId != null && uriStr == Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, itemId.toString()).toString()) {
                return if (rows.remove(itemId) != null) 1 else 0
            }
            if (selection?.contains(Telephony.Sms.THREAD_ID) == true && selectionArgs?.isNotEmpty() == true) {
                val threadId = selectionArgs[0].toLongOrNull() ?: return 0
                val targets = rows.values.filter { it.threadId == threadId }.map { it.id }
                targets.forEach { rows.remove(it) }
                return targets.size
            }
            return 0
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private class MutableMmsProvider(
        val rows: LinkedHashMap<Long, MutableSmsRow>
    ) : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val uriStr = uri.toString()
            if (uriStr.endsWith("/part")) {
                return MatrixCursor(arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.TEXT, Telephony.Mms.Part.NAME, Telephony.Mms.Part._DATA))
            }
            if (uriStr.endsWith("/addr")) {
                return MatrixCursor(arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE))
            }
            val cursor = MatrixCursor(
                arrayOf(
                    Telephony.Mms._ID,
                    Telephony.Mms.THREAD_ID,
                    Telephony.Mms.DATE,
                    Telephony.Mms.MESSAGE_BOX,
                    Telephony.Mms.READ,
                    Telephony.Mms.SUBJECT
                )
            )
            for (row in rows.values) {
                cursor.addRow(
                    arrayOf<Any?>(
                        row.id,
                        row.threadId,
                        row.date / 1000L,
                        Telephony.Mms.MESSAGE_BOX_INBOX,
                        1,
                        null
                    )
                )
            }
            return cursor
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            val itemId = uri.lastPathSegment?.toLongOrNull()
            if (itemId != null && uri.toString() == "content://mms/$itemId") {
                return if (rows.remove(itemId) != null) 1 else 0
            }
            if (selection?.contains(Telephony.Mms.THREAD_ID) == true && selectionArgs?.isNotEmpty() == true) {
                val threadId = selectionArgs[0].toLongOrNull() ?: return 0
                val targets = rows.values.filter { it.threadId == threadId }.map { it.id }
                targets.forEach { rows.remove(it) }
                return targets.size
            }
            return 0
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private class EmptyCursorProvider : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor =
            MatrixCursor(arrayOf("_id"))
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
