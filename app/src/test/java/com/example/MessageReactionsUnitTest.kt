package com.example

import android.app.Application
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
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageReactionType
import com.example.domain.model.MessageType
import com.example.domain.model.SmsMessage
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import org.junit.Assert.assertNull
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
class MessageReactionsUnitTest {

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

    @Test
    fun `long press opens 6-emoji reaction selector and supports adding, changing, and removing reactions on sent and received messages`() {
        val baseTime = 1_765_700_000_000L
        val receivedSms = SmsMessage(
            id = 101L,
            threadId = 55L,
            address = "+255712345678",
            body = "Received hello!",
            timestamp = baseTime,
            type = MessageType.INBOX,
            protocol = MessageProtocol.SMS
        )
        val sentSms = SmsMessage(
            id = 102L,
            threadId = 55L,
            address = "+255712345678",
            body = "Sent reply back!",
            timestamp = baseTime + 5_000L,
            type = MessageType.SENT,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.SENT
        )
        val fakeRepo = FakeReactionsSmsRepository(listOf(receivedSms, sentSms))
        val prefsRepo = UserPreferencesRepository(app)
        val chatVm = ChatViewModel(
            initialThreadId = 55L,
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
                    onDeleteSelectedMessages = chatVm::deleteSelectedMessages,
                    onToggleReaction = chatVm::toggleReaction,
                    onRemoveReaction = chatVm::removeReaction
                )
            }
        }

        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("message_bubble_SMS_101").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        // Long-press received message opens reaction bar with all 6 emojis & honest local notice
        composeTestRule.onNodeWithTag("message_bubble_SMS_101").performTouchInput { longClick() }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("reaction_picker_bar").assertIsDisplayed()
        MessageReactionType.entries.forEach { reaction ->
            composeTestRule.onNodeWithTag("reaction_emoji_${reaction.name.lowercase()}").assertIsDisplayed()
        }
        composeTestRule.onNodeWithTag("reaction_local_notice").assertIsDisplayed()
        composeTestRule.onNodeWithText("Device reaction · Standard SMS/MMS does not send reactions").assertIsDisplayed()

        // Tap ❤️ Love on received message
        composeTestRule.onNodeWithTag("reaction_emoji_love").performClick()
        composeTestRule.waitUntil(5_000L) {
            chatVm.uiState.value.reactionsByMessageKey["SMS_101"] == MessageReactionType.LOVE
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("message_reaction_badge_SMS_101").assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("message_reaction_badge_SMS_102").assertCountEquals(0)

        // Long-press sent message and react with 🔥 Fire
        composeTestRule.onNodeWithTag("chat_messages_list").performScrollToNode(hasTestTag("message_bubble_SMS_102"))
        composeTestRule.onNodeWithTag("message_bubble_SMS_102").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reaction_emoji_fire").performClick()
        composeTestRule.waitUntil(5_000L) {
            chatVm.uiState.value.reactionsByMessageKey["SMS_102"] == MessageReactionType.FIRE
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("message_reaction_badge_SMS_101").assertIsDisplayed()
        composeTestRule.onNodeWithTag("message_reaction_badge_SMS_102").assertIsDisplayed()

        // Tap SMS_102 badge to change reaction from 🔥 Fire to 😂 Laugh (no duplicate!)
        composeTestRule.onNodeWithTag("message_reaction_badge_SMS_102").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reaction_remove_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reaction_emoji_laugh").performClick()
        composeTestRule.waitUntil(5_000L) {
            chatVm.uiState.value.reactionsByMessageKey["SMS_102"] == MessageReactionType.LAUGH
        }
        composeTestRule.waitForIdle()
        assertEquals(
            mapOf("SMS_101" to MessageReactionType.LOVE, "SMS_102" to MessageReactionType.LAUGH),
            chatVm.uiState.value.reactionsByMessageKey
        )

        // Tap SMS_102 badge and use Remove button to remove reaction cleanly
        composeTestRule.onNodeWithTag("message_reaction_badge_SMS_102").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reaction_remove_button").performClick()
        composeTestRule.waitUntil(5_000L) {
            "SMS_102" !in chatVm.uiState.value.reactionsByMessageKey
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("message_reaction_badge_SMS_102").assertCountEquals(0)
        composeTestRule.onNodeWithTag("message_reaction_badge_SMS_101").assertIsDisplayed()

        // Tapping same active emoji (❤️) also removes the reaction cleanly
        composeTestRule.onNodeWithTag("message_reaction_badge_SMS_101").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reaction_emoji_love").performClick()
        composeTestRule.waitUntil(5_000L) {
            chatVm.uiState.value.reactionsByMessageKey.isEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("message_reaction_badge_SMS_101").assertCountEquals(0)
    }

    @Test
    fun `reactions persist across repository and ViewModel recreation and migrate from pending tag to persisted ID`() = runBlocking {
        val baseTime = 1_765_700_000_000L
        val incomingMms = SmsMessage(
            id = 20L,
            threadId = 88L,
            address = "+255755123456",
            body = "Look at this photo",
            timestamp = baseTime,
            type = MessageType.INBOX,
            protocol = MessageProtocol.MMS
        )
        val pendingOutgoing = SmsMessage(
            id = -999L,
            threadId = 88L,
            address = "+255755123456",
            body = "Just sent!",
            timestamp = baseTime + 2_000L,
            type = MessageType.OUTBOX,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.SENDING,
            localTag = "pending_uuid_1"
        )

        val repo1 = FakeReactionsSmsRepository(listOf(incomingMms, pendingOutgoing))
        val prefs1 = UserPreferencesRepository(app)
        val vm1 = ChatViewModel(
            initialThreadId = 88L,
            address = "+255755123456",
            initialDraft = null,
            smsRepository = repo1,
            preferencesRepository = prefs1
        )
        val job1 = launch { vm1.uiState.collect {} }

        withTimeout(5_000L) { vm1.uiState.first { it.messages.size == 2 } }
        vm1.toggleReaction(incomingMms, MessageReactionType.SURPRISED)
        vm1.toggleReaction(pendingOutgoing, MessageReactionType.LIKE)

        val afterToggle = withTimeout(5_000L) {
            vm1.uiState.first {
                it.reactionsByMessageKey["MMS_20"] == MessageReactionType.SURPRISED &&
                    it.reactionsByMessageKey["tag_pending_uuid_1"] == MessageReactionType.LIKE
            }
        }
        assertEquals(2, afterToggle.reactionsByMessageKey.size)

        // Simulate Telephony persisting the pending outgoing SMS with real id = 505L
        val persistedOutgoing = pendingOutgoing.copy(
            id = 505L,
            localTag = null,
            type = MessageType.SENT,
            deliveryStatus = DeliveryStatus.SENT
        )
        repo1.replaceMessages(listOf(incomingMms, persistedOutgoing))

        val afterMigration = withTimeout(5_000L) {
            vm1.uiState.first { it.reactionsByMessageKey["SMS_505"] == MessageReactionType.LIKE }
        }
        assertEquals(MessageReactionType.SURPRISED, afterMigration.reactionsByMessageKey["MMS_20"])
        assertNull(afterMigration.reactionsByMessageKey["tag_pending_uuid_1"])
        job1.cancel()

        // Recreate PreferencesRepository and ChatViewModel to verify persistence after restart
        val prefs2 = UserPreferencesRepository(app)
        val vm2 = ChatViewModel(
            initialThreadId = 88L,
            address = "+255755123456",
            initialDraft = null,
            smsRepository = repo1,
            preferencesRepository = prefs2
        )
        val job2 = launch { vm2.uiState.collect {} }

        val reopenedState = withTimeout(5_000L) {
            vm2.uiState.first { it.reactionsByMessageKey.size == 2 }
        }
        assertEquals(MessageReactionType.SURPRISED, reopenedState.reactionsByMessageKey["MMS_20"])
        assertEquals(MessageReactionType.LIKE, reopenedState.reactionsByMessageKey["SMS_505"])

        // Deleting a reacted message cleans up its reaction
        vm2.deleteMessage(persistedOutgoing)
        val afterDelete = withTimeout(5_000L) {
            vm2.uiState.first { it.messages.size == 1 && "SMS_505" !in it.reactionsByMessageKey }
        }
        assertTrue(afterDelete.reactionsByMessageKey.size == 1)
        assertEquals(MessageReactionType.SURPRISED, afterDelete.reactionsByMessageKey["MMS_20"])
        job2.cancel()
    }

    @Test
    fun `reactions on identical pending messages migrate to separate persisted IDs without colliding`() = runBlocking {
        val baseTime = 1_765_700_000_000L
        val pendingFirst = SmsMessage(
            id = -101L,
            threadId = 90L,
            address = "+255755999000",
            body = "Ok",
            timestamp = baseTime,
            type = MessageType.OUTBOX,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.SENDING,
            localTag = "dup_1"
        )
        val pendingSecond = SmsMessage(
            id = -102L,
            threadId = 90L,
            address = "+255755999000",
            body = "Ok",
            timestamp = baseTime + 1_000L,
            type = MessageType.OUTBOX,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.SENDING,
            localTag = "dup_2"
        )

        val repo = FakeReactionsSmsRepository(listOf(pendingFirst, pendingSecond))
        val prefs = UserPreferencesRepository(app)
        val vm = ChatViewModel(
            initialThreadId = 90L,
            address = "+255755999000",
            initialDraft = null,
            smsRepository = repo,
            preferencesRepository = prefs
        )
        val job = launch { vm.uiState.collect {} }

        withTimeout(5_000L) { vm.uiState.first { it.messages.size == 2 } }
        vm.toggleReaction(pendingFirst, MessageReactionType.LOVE)
        vm.toggleReaction(pendingSecond, MessageReactionType.FIRE)

        withTimeout(5_000L) {
            vm.uiState.first {
                it.reactionsByMessageKey["tag_dup_1"] == MessageReactionType.LOVE &&
                    it.reactionsByMessageKey["tag_dup_2"] == MessageReactionType.FIRE
            }
        }

        val persistedFirst = pendingFirst.copy(id = 701L, localTag = null, type = MessageType.SENT, deliveryStatus = DeliveryStatus.SENT)
        val persistedSecond = pendingSecond.copy(id = 702L, localTag = null, type = MessageType.SENT, deliveryStatus = DeliveryStatus.SENT)
        repo.replaceMessages(listOf(persistedFirst, persistedSecond))

        val migrated = withTimeout(5_000L) {
            vm.uiState.first {
                it.reactionsByMessageKey.containsKey("SMS_701") &&
                    it.reactionsByMessageKey.containsKey("SMS_702")
            }
        }
        assertEquals(2, migrated.reactionsByMessageKey.size)
        assertEquals(MessageReactionType.LOVE, migrated.reactionsByMessageKey["SMS_701"])
        assertEquals(MessageReactionType.FIRE, migrated.reactionsByMessageKey["SMS_702"])
        assertNull(migrated.reactionsByMessageKey["tag_dup_1"])
        assertNull(migrated.reactionsByMessageKey["tag_dup_2"])
        job.cancel()
    }

    private class FakeReactionsSmsRepository(
        initialMessages: List<SmsMessage>
    ) : SmsRepository {
        override val contacts = MutableStateFlow<List<ContactInfo>>(emptyList())
        private val _messages = MutableStateFlow(initialMessages)
        override val allMessages: Flow<List<SmsMessage>> = _messages
        override val conversations: StateFlow<List<Conversation>> = MutableStateFlow(emptyList())
        override val permissions = MutableStateFlow(
            PermissionSnapshot(
                hasReadSms = true,
                hasSendSms = true,
                hasReceiveSms = true,
                hasReadContacts = true,
                hasReadPhoneState = true,
                isDefaultSmsApp = true
            )
        )
        override val cellularStatus = MutableStateFlow(CellularStatus(CellularReadiness.READY))
        override val isLoading = MutableStateFlow(false)
        override val lastSyncError = MutableStateFlow<String?>(null)

        fun replaceMessages(next: List<SmsMessage>) {
            _messages.value = next
        }

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> =
            _messages.map { list ->
                val targetKey = ContactsDataSource.normalizePhoneKey(address)
                list.filter {
                    (threadId > 0L && it.threadId == threadId) ||
                        ContactsDataSource.normalizePhoneKey(it.address) == targetKey
                }.sortedBy { it.timestamp }
            }

        override fun findThreadIdForAddress(address: String): Long? = null
        override fun resolveContactForAddress(address: String): ContactInfo? = null
        override suspend fun refreshAll() {}
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun sendMms(address: String, body: String, attachments: List<MessageAttachment>, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {}
        override suspend fun deleteThread(threadId: Long): Boolean = true

        override suspend fun deleteMessages(messages: List<SmsMessage>): Int {
            val keys = messages.map { it.selectionKey }.toSet()
            val before = _messages.value.size
            _messages.value = _messages.value.filterNot { it.selectionKey in keys }
            return before - _messages.value.size
        }

        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol): Boolean {
            val match = _messages.value.firstOrNull {
                (localTag != null && it.localTag == localTag) || (messageId > 0L && it.id == messageId && it.protocol == protocol)
            } ?: return false
            return deleteMessages(listOf(match)) > 0
        }

        override suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long> = emptySet()
        override fun refreshPermissionSnapshot() {}
        override fun refreshCellularStatus() {}
        override fun clearSyncError() {}
    }
}
