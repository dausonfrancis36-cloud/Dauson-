package com.example

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.AttachmentKind
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.MmsCompatibility
import com.example.domain.model.QuotedReplyFormatter
import com.example.domain.model.SmsMessage
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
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
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class ReplyToMessageUnitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()
    private val activeViewModels = mutableListOf<ChatViewModel>()
    private val activeJobs = mutableListOf<Job>()

    private fun track(viewModel: ChatViewModel): ChatViewModel {
        activeViewModels += viewModel
        return viewModel
    }

    private fun track(job: Job): Job {
        activeJobs += job
        return job
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        val jobsToCancel = buildList {
            addAll(activeJobs)
            activeViewModels.forEach { vm ->
                vm.viewModelScope.coroutineContext[Job]?.let(::add)
            }
        }
        activeJobs.clear()
        activeViewModels.clear()

        try {
            if (jobsToCancel.isNotEmpty()) {
                runBlocking {
                    withTimeoutOrNull(3_000L) {
                        jobsToCancel.forEach { it.cancelAndJoin() }
                    }
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `selecting message and tapping reply opens preview banner, supports cancel, sends quoted SMS cleanly, and scrolls to original message`() {
        val baseTime = 1_765_800_000_000L
        val messages = (1..18).map { index ->
            SmsMessage(
                id = index.toLong(),
                threadId = 33L,
                address = "+255712345678",
                body = "Original topic #$index",
                timestamp = baseTime + index * 60_000L,
                type = if (index % 2 == 0) MessageType.SENT else MessageType.INBOX,
                protocol = MessageProtocol.SMS,
                deliveryStatus = if (index % 2 == 0) DeliveryStatus.SENT else DeliveryStatus.NONE
            )
        }
        val contact = ContactInfo(
            id = 1L,
            displayName = "Amina Hassan",
            phoneNumber = "+255712345678",
            normalizedNumber = "255712345678",
            phoneTypeLabel = "Mobile",
            photoUri = null
        )
        val fakeRepo = FakeReplySmsRepository(
            initialMessages = messages,
            contact = contact
        )
        val prefsRepo = UserPreferencesRepository(app)
        val chatVm = track(
            ChatViewModel(
                initialThreadId = 33L,
                address = "+255712345678",
                initialDraft = null,
                smsRepository = fakeRepo,
                preferencesRepository = prefsRepo
            )
        )

        composeTestRule.setContent {
            val state by chatVm.uiState.collectAsState()
            SwiftSmsTheme {
                ChatScreen(
                    uiState = state,
                    events = chatVm.events,
                    showBackButton = true,
                    onBackClick = {},
                    onInputChanged = chatVm::onInputTextChanged,
                    onSimSelected = chatVm::onSimSelected,
                    onSendClick = chatVm::sendMessage,
                    onRetryMessage = {},
                    onDeleteMessage = chatVm::deleteMessage,
                    onDeleteConversation = {},
                    onEnterMessageSelection = chatVm::enterMessageSelection,
                    onToggleMessageSelection = chatVm::toggleMessageSelection,
                    onSelectAllMessages = chatVm::selectAllMessages,
                    onClearMessageSelection = chatVm::clearMessageSelection,
                    onDeleteSelectedMessages = chatVm::deleteSelectedMessages,
                    onToggleReaction = chatVm::toggleReaction,
                    onRemoveReaction = chatVm::removeReaction,
                    onStartReply = chatVm::startReplyToMessage,
                    onCancelReply = chatVm::cancelReply
                )
            }
        }

        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("message_bubble_SMS_18").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        // Scroll up to early incoming message #1 ("Original topic #1"), long press & tap Reply
        composeTestRule.onNodeWithTag("chat_messages_list")
            .performScrollToNode(hasTestTag("message_bubble_SMS_1"))
        composeTestRule.onNodeWithTag("message_bubble_SMS_1").performTouchInput { longClick() }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("chat_selection_reply").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // Reply preview banner appears with contact name & message snippet, selection cleared
        composeTestRule.onNodeWithTag("reply_preview_banner").assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Replying to Amina Hassan") and hasAnyAncestor(hasTestTag("reply_preview_banner"))
        ).assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Original topic #1") and hasAnyAncestor(hasTestTag("reply_preview_banner"))
        ).assertIsDisplayed()

        // Cancel button hides the banner cleanly
        composeTestRule.onNodeWithTag("cancel_reply_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("reply_preview_banner").assertCountEquals(0)

        // Start reply to #1 again, type reply message and send
        composeTestRule.onNodeWithTag("message_bubble_SMS_1").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_selection_reply").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reply_preview_banner").assertIsDisplayed()

        composeTestRule.onNodeWithTag("message_input_field").performTextInput("Confirmed for Friday!")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("send_message_button").performClick()

        composeTestRule.waitUntil(5_000L) {
            chatVm.uiState.value.messages.size == 19 &&
                chatVm.uiState.value.replyReferencesByMessageKey.containsKey("SMS_19")
        }
        composeTestRule.waitForIdle()

        // Reply banner clears after sending
        composeTestRule.onAllNodesWithTag("reply_preview_banner").assertCountEquals(0)

        // Verify wire fallback SMS text stayed readable for ordinary SMS recipients
        val sentWireBody = fakeRepo.dispatchedSmsBodies.last()
        assertTrue(sentWireBody.contains("Replying to Amina Hassan"))
        assertTrue(sentWireBody.contains("Original topic #1"))
        assertTrue(sentWireBody.endsWith("Confirmed for Friday!"))

        // Verify Dauson SMS displays the clean reply body inside the bubble + quoted reply card
        composeTestRule.onNodeWithTag("chat_messages_list")
            .performScrollToNode(hasTestTag("quoted_reply_card_SMS_19"))
        composeTestRule.onNodeWithTag("quoted_reply_card_SMS_19").assertIsDisplayed()
        composeTestRule.onNodeWithText("Confirmed for Friday!").assertIsDisplayed()

        // Tapping quoted reply card jumps/scrolls back to original message #1 and makes it visible
        composeTestRule.onNodeWithTag("quoted_reply_card_SMS_19").performClick()
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("message_bubble_SMS_1").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("message_bubble_SMS_1").assertIsDisplayed()
    }

    @Test
    fun `reply supports MMS media targets, persists across restart, migrates pending IDs, and cleans up on delete`() = runBlocking {
        val baseTime = 1_765_800_000_000L
        val mmsPhoto = SmsMessage(
            id = 40L,
            threadId = 71L,
            address = "+255755222333",
            body = "",
            timestamp = baseTime,
            type = MessageType.INBOX,
            protocol = MessageProtocol.MMS,
            attachments = listOf(
                MessageAttachment(
                    id = "att_1",
                    kind = AttachmentKind.IMAGE,
                    displayName = "receipt.jpg",
                    mimeType = "image/jpeg",
                    compatibility = MmsCompatibility.COMPATIBLE
                )
            )
        )
        val repo = FakeReplySmsRepository(
            initialMessages = listOf(mmsPhoto),
            contact = null,
            emitAsPendingFirst = true
        )
        val prefs1 = UserPreferencesRepository(app)
        val vm1 = track(
            ChatViewModel(
                initialThreadId = 71L,
                address = "+255755222333",
                initialDraft = null,
                smsRepository = repo,
                preferencesRepository = prefs1
            )
        )
        val job1 = track(launch(testDispatcher) { vm1.uiState.collect {} })

        withTimeout(5_000L) { vm1.uiState.first { it.messages.size == 1 } }
        vm1.startReplyToMessage(mmsPhoto)
        val replyTargetState = withTimeout(5_000L) {
            vm1.uiState.first { it.replyTarget?.selectionKey == mmsPhoto.selectionKey }
        }
        assertEquals(mmsPhoto.selectionKey, replyTargetState.replyTarget?.selectionKey)

        // Reply with an MMS attachment & text caption
        val replyImage = MessageAttachment(
            id = "att_reply",
            kind = AttachmentKind.IMAGE,
            displayName = "signed.jpg",
            mimeType = "image/jpeg",
            compatibility = MmsCompatibility.COMPATIBLE
        )
        vm1.addAttachment(replyImage)
        vm1.onInputTextChanged("Signed copy attached")
        vm1.sendMessage()

        // Pending outgoing MMS initially has temp tag_... key and reply reference
        val pendingState = withTimeout(5_000L) {
            vm1.uiState.first { state ->
                state.messages.size == 2 && state.replyReferencesByMessageKey.isNotEmpty()
            }
        }
        val pendingReplyMsg = pendingState.messages.last()
        assertTrue(pendingReplyMsg.selectionKey.startsWith("tag_"))
        val pendingRef = pendingState.replyReferencesByMessageKey[pendingReplyMsg.selectionKey]
        assertNotNull(pendingRef)
        assertEquals("MMS_40", pendingRef!!.replyToKey)
        assertEquals("Photo · receipt.jpg", pendingRef.attachmentSummary)
        assertEquals("Signed copy attached", QuotedReplyFormatter.displayBody(pendingReplyMsg, pendingRef))

        // Simulate Telephony persisting the pending MMS with real id = 80L
        repo.promoteLastPendingToPersisted(newId = 80L)
        val migratedState = withTimeout(5_000L) {
            vm1.uiState.first { state ->
                state.replyReferencesByMessageKey.containsKey("MMS_80")
            }
        }
        assertNull(migratedState.replyReferencesByMessageKey[pendingReplyMsg.selectionKey])
        job1.cancel()

        // Recreate repository preferences & ViewModel to verify reply persists across restart
        val prefs2 = UserPreferencesRepository(app)
        val vm2 = track(
            ChatViewModel(
                initialThreadId = 71L,
                address = "+255755222333",
                initialDraft = null,
                smsRepository = repo,
                preferencesRepository = prefs2
            )
        )
        val job2 = track(launch(testDispatcher) { vm2.uiState.collect {} })

        val reopened = withTimeout(5_000L) {
            vm2.uiState.first { it.replyReferencesByMessageKey.containsKey("MMS_80") }
        }
        val persistedRef = reopened.replyReferencesByMessageKey["MMS_80"]!!
        assertEquals("MMS_40", persistedRef.replyToKey)
        assertEquals("Photo · receipt.jpg", persistedRef.displaySnippet)

        // Deleting the reply message cleans up its stored reply metadata
        val replyMsg = reopened.messages.first { it.id == 80L }
        vm2.deleteMessage(replyMsg)
        val afterDelete = withTimeout(5_000L) {
            vm2.uiState.first { it.messages.size == 1 && !it.replyReferencesByMessageKey.containsKey("MMS_80") }
        }
        assertTrue(afterDelete.replyReferencesByMessageKey.isEmpty())
        job2.cancel()
    }

    @Test
    fun `reply upgrades target link when reply persists before pending target and preserves active target across persistence`() = runBlocking {
        val now = System.currentTimeMillis()
        val pendingTarget = SmsMessage(
            id = -500L,
            threadId = 72L,
            address = "+255755333444",
            body = "Meet at noon?",
            timestamp = now,
            type = MessageType.OUTBOX,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.SENDING,
            localTag = "target_pending_1"
        )
        val repo = FakeReplySmsRepository(
            initialMessages = listOf(pendingTarget),
            contact = null,
            emitAsPendingFirst = false
        )
        val prefs = UserPreferencesRepository(app)
        val vm = track(
            ChatViewModel(
                initialThreadId = 72L,
                address = "+255755333444",
                initialDraft = null,
                smsRepository = repo,
                preferencesRepository = prefs
            )
        )
        val job = track(launch(testDispatcher) { vm.uiState.collect {} })

        withTimeout(5_000L) { vm.uiState.first { it.messages.size == 1 } }
        vm.startReplyToMessage(pendingTarget)
        withTimeout(5_000L) { vm.uiState.first { it.replyTarget?.selectionKey == "tag_target_pending_1" } }

        // Reply is sent and immediately persisted (SMS_1) while pendingTarget is still tag_target_pending_1
        vm.onInputTextChanged("Yes, see you there")
        vm.sendMessage()

        val replyPersistedFirst = withTimeout(5_000L) {
            vm.uiState.first { it.messages.size == 2 && it.replyReferencesByMessageKey.containsKey("SMS_1") }
        }
        assertEquals("tag_target_pending_1", replyPersistedFirst.replyReferencesByMessageKey["SMS_1"]?.replyToKey)

        // Now target persists as SMS_99 — replyToKey MUST still upgrade from tag_target_pending_1 to SMS_99
        repo.promoteLastPendingToPersisted(newId = 99L)
        val upgraded = withTimeout(5_000L) {
            vm.uiState.first { it.replyReferencesByMessageKey["SMS_1"]?.replyToKey == "SMS_99" }
        }
        assertEquals("SMS_99", upgraded.replyReferencesByMessageKey["SMS_1"]?.replyToKey)

        // Verify replyTarget also stays attached if a pending message persists before the user taps Send
        val secondPendingTarget = SmsMessage(
            id = -600L,
            threadId = 72L,
            address = "+255755333444",
            body = "Bringing notes",
            timestamp = now + 2_000L,
            type = MessageType.OUTBOX,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.SENDING,
            localTag = "target_pending_2"
        )
        repo.replaceMessages(upgraded.messages + secondPendingTarget)
        withTimeout(5_000L) { vm.uiState.first { it.messages.any { m -> m.selectionKey == "tag_target_pending_2" } } }
        vm.startReplyToMessage(secondPendingTarget)
        withTimeout(5_000L) { vm.uiState.first { it.replyTarget?.selectionKey == "tag_target_pending_2" } }

        repo.promoteLastPendingToPersisted(newId = 100L)
        val keptTarget = withTimeout(5_000L) {
            vm.uiState.first { it.replyTarget?.selectionKey == "SMS_100" }
        }
        assertEquals("SMS_100", keptTarget.replyTarget?.selectionKey)
        job.cancel()
    }

    @Test
    fun `swipe left to right activates reply for incoming and outgoing messages and respects threshold and selection mode`() {
        val baseTime = 1_765_850_000_000L
        val incoming = SmsMessage(
            id = 10L,
            threadId = 88L,
            address = "+255712345678",
            body = "Can we meet tomorrow?",
            timestamp = baseTime,
            type = MessageType.INBOX,
            protocol = MessageProtocol.SMS
        )
        val outgoing = SmsMessage(
            id = 11L,
            threadId = 88L,
            address = "+255712345678",
            body = "Sure, morning works!",
            timestamp = baseTime + 60_000L,
            type = MessageType.SENT,
            protocol = MessageProtocol.SMS,
            deliveryStatus = DeliveryStatus.SENT
        )
        val contact = ContactInfo(
            id = 1L,
            displayName = "Amina Hassan",
            phoneNumber = "+255712345678",
            normalizedNumber = "255712345678",
            phoneTypeLabel = "Mobile",
            photoUri = null
        )
        val fakeRepo = FakeReplySmsRepository(
            initialMessages = listOf(incoming, outgoing),
            contact = contact
        )
        val prefsRepo = UserPreferencesRepository(app)
        val chatVm = track(
            ChatViewModel(
                initialThreadId = 88L,
                address = "+255712345678",
                initialDraft = null,
                smsRepository = fakeRepo,
                preferencesRepository = prefsRepo
            )
        )

        composeTestRule.setContent {
            val state by chatVm.uiState.collectAsState()
            SwiftSmsTheme {
                ChatScreen(
                    uiState = state,
                    events = chatVm.events,
                    showBackButton = true,
                    onBackClick = {},
                    onInputChanged = chatVm::onInputTextChanged,
                    onSimSelected = chatVm::onSimSelected,
                    onSendClick = chatVm::sendMessage,
                    onRetryMessage = {},
                    onDeleteMessage = chatVm::deleteMessage,
                    onDeleteConversation = {},
                    onEnterMessageSelection = chatVm::enterMessageSelection,
                    onToggleMessageSelection = chatVm::toggleMessageSelection,
                    onSelectAllMessages = chatVm::selectAllMessages,
                    onClearMessageSelection = chatVm::clearMessageSelection,
                    onDeleteSelectedMessages = chatVm::deleteSelectedMessages,
                    onToggleReaction = chatVm::toggleReaction,
                    onRemoveReaction = chatVm::removeReaction,
                    onStartReply = chatVm::startReplyToMessage,
                    onCancelReply = chatVm::cancelReply
                )
            }
        }

        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("message_bubble_SMS_10").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        // 1. Short swipe below threshold must NOT trigger reply
        composeTestRule.onNodeWithTag("message_bubble_SMS_10").performTouchInput {
            swipeRight(startX = left + 20f, endX = left + 45f)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("reply_preview_banner").assertCountEquals(0)

        // 2. Right-to-left swipe must NOT trigger reply
        composeTestRule.onNodeWithTag("message_bubble_SMS_10").performTouchInput {
            swipeLeft()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("reply_preview_banner").assertCountEquals(0)

        // 3. Full left-to-right swipe on INCOMING message opens reply preview banner
        composeTestRule.onNodeWithTag("message_bubble_SMS_10").performTouchInput {
            swipeRight(startX = left + 10f, endX = left + 240f)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reply_preview_banner").assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Replying to Amina Hassan") and hasAnyAncestor(hasTestTag("reply_preview_banner"))
        ).assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Can we meet tomorrow?") and hasAnyAncestor(hasTestTag("reply_preview_banner"))
        ).assertIsDisplayed()

        // Cancel preview
        composeTestRule.onNodeWithTag("cancel_reply_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("reply_preview_banner").assertCountEquals(0)

        // 4. Full left-to-right swipe on OUTGOING message opens reply preview banner for "You"
        composeTestRule.onNodeWithTag("message_bubble_SMS_11").performTouchInput {
            swipeRight(startX = left + 10f, endX = left + 240f)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reply_preview_banner").assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Replying to You") and hasAnyAncestor(hasTestTag("reply_preview_banner"))
        ).assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Sure, morning works!") and hasAnyAncestor(hasTestTag("reply_preview_banner"))
        ).assertIsDisplayed()

        // Cancel preview, enter selection mode via long-press, confirm swipe is disabled in selection mode
        composeTestRule.onNodeWithTag("cancel_reply_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("message_bubble_SMS_10").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reaction_picker_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("message_bubble_SMS_11").performTouchInput {
            swipeRight(startX = left + 10f, endX = left + 240f)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("reply_preview_banner").assertCountEquals(0)
        // Long-press reply action remains available
        composeTestRule.onNodeWithTag("chat_selection_reply").assertIsDisplayed()
        composeTestRule.mainClock.advanceTimeBy(1_000L)
        composeTestRule.waitForIdle()
    }

    private class FakeReplySmsRepository(
        initialMessages: List<SmsMessage>,
        private val contact: ContactInfo?,
        private val emitAsPendingFirst: Boolean = false
    ) : SmsRepository {
        override val contacts = MutableStateFlow(listOfNotNull(contact))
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

        val dispatchedSmsBodies = mutableListOf<String>()
        private var nextId = (initialMessages.maxOfOrNull { it.id } ?: 0L).coerceAtLeast(0L) + 1L

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> =
            _messages.map { list ->
                val targetKey = ContactsDataSource.normalizePhoneKey(address)
                list.filter {
                    (threadId > 0L && it.threadId == threadId) ||
                        ContactsDataSource.normalizePhoneKey(it.address) == targetKey
                }.sortedBy { it.timestamp }
            }

        override fun findThreadIdForAddress(address: String): Long? = _messages.value.firstOrNull()?.threadId
        override fun resolveContactForAddress(address: String): ContactInfo? = contact
        override suspend fun refreshAll() {}

        override suspend fun sendSms(
            address: String,
            body: String,
            existingThreadId: Long,
            subscriptionId: Int?
        ): Result<Unit> {
            dispatchedSmsBodies += body
            val now = System.currentTimeMillis()
            val msg = if (emitAsPendingFirst) {
                SmsMessage(
                    id = -now,
                    threadId = existingThreadId,
                    address = address,
                    body = body,
                    timestamp = now,
                    type = MessageType.OUTBOX,
                    deliveryStatus = DeliveryStatus.SENDING,
                    localTag = "pending_${nextId++}",
                    protocol = MessageProtocol.SMS
                )
            } else {
                SmsMessage(
                    id = nextId++,
                    threadId = existingThreadId,
                    address = address,
                    body = body,
                    timestamp = now,
                    type = MessageType.SENT,
                    deliveryStatus = DeliveryStatus.SENT,
                    protocol = MessageProtocol.SMS
                )
            }
            _messages.value = _messages.value + msg
            return Result.success(Unit)
        }

        override suspend fun sendMms(
            address: String,
            body: String,
            attachments: List<MessageAttachment>,
            existingThreadId: Long,
            subscriptionId: Int?
        ): Result<Unit> {
            dispatchedSmsBodies += body
            val now = System.currentTimeMillis()
            val msg = if (emitAsPendingFirst) {
                SmsMessage(
                    id = -now,
                    threadId = existingThreadId,
                    address = address,
                    body = body,
                    timestamp = now,
                    type = MessageType.OUTBOX,
                    deliveryStatus = DeliveryStatus.SENDING,
                    localTag = "pending_${nextId++}",
                    protocol = MessageProtocol.MMS,
                    attachments = attachments
                )
            } else {
                SmsMessage(
                    id = nextId++,
                    threadId = existingThreadId,
                    address = address,
                    body = body,
                    timestamp = now,
                    type = MessageType.SENT,
                    deliveryStatus = DeliveryStatus.SENT,
                    protocol = MessageProtocol.MMS,
                    attachments = attachments
                )
            }
            _messages.value = _messages.value + msg
            return Result.success(Unit)
        }

        fun replaceMessages(next: List<SmsMessage>) {
            _messages.value = next
        }

        fun promoteLastPendingToPersisted(newId: Long) {
            _messages.value = _messages.value.map { msg ->
                if (msg.id <= 0L && !msg.localTag.isNullOrBlank()) {
                    msg.copy(
                        id = newId,
                        localTag = null,
                        type = MessageType.SENT,
                        deliveryStatus = DeliveryStatus.SENT
                    )
                } else {
                    msg
                }
            }
        }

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
