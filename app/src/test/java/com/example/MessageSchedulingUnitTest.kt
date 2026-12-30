package com.example

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.schedule.ScheduledMessageStore
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.ScheduleValidationResult
import com.example.domain.model.ScheduledMessage
import com.example.domain.model.ScheduledMessageStatus
import com.example.domain.model.ScheduledMessageValidator
import com.example.domain.model.SmsMessage
import com.example.platform.schedule.ScheduledSmsScheduler
import com.example.ui.screens.chat.ScheduleMessageDialog
import com.example.ui.screens.chat.ScheduledMessagesBanner
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MessageSchedulingUnitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
    }

    @Test
    fun `validator rejects blank text invalid number and past timestamp`() {
        val now = 1_765_900_000_000L
        assertTrue(ScheduledMessageValidator.validate("abc", "Hi", now + 120_000L, now) is ScheduleValidationResult.Invalid)
        assertTrue(ScheduledMessageValidator.validate("+255712345678", "   ", now + 120_000L, now) is ScheduleValidationResult.Invalid)
        assertTrue(ScheduledMessageValidator.validate("+255712345678", "Hello", now + 5_000L, now) is ScheduleValidationResult.Invalid)
        assertTrue(ScheduledMessageValidator.validate("+255712345678", "Hello", now + 120_000L, now) is ScheduleValidationResult.Valid)
    }

    @Test
    fun `dispatch sends exactly once even when invoked concurrently`() = runBlocking {
        val store = ScheduledMessageStore(app)
        store.clearAllForTest()
        val fakeRepo = FakeScheduleSmsRepository()
        val scheduler = ScheduledSmsScheduler(app, store, fakeRepo)

        val futureAt = System.currentTimeMillis() + 300_000L
        val msg = ScheduledMessage(
            id = "sched_dup_guard",
            conversationKey = "255712345678",
            threadId = 42L,
            address = "+255712345678",
            body = "Reminder: meeting at 10 AM",
            scheduledAtMillis = futureAt
        )
        val result = scheduler.scheduleNew(msg)
        assertTrue(result.scheduled)

        // Simulate duplicate alarm broadcast racing with manual Send Now
        awaitAll(
            async { scheduler.dispatch(msg.id) },
            async { scheduler.dispatch(msg.id) },
            async { scheduler.dispatch(msg.id) }
        )

        assertEquals(1, fakeRepo.sentBodies.size)
        assertEquals("Reminder: meeting at 10 AM", fakeRepo.sentBodies.first())

        val stored = store.getById(msg.id)
        assertNotNull(stored)
        assertEquals(ScheduledMessageStatus.SENT, stored!!.status)
    }

    @Test
    fun `system reboot recovery marks interrupted SENDING and overdue items as FAILED and keeps future items scheduled`() = runBlocking {
        val store = ScheduledMessageStore(app)
        store.clearAllForTest()
        val fakeRepo = FakeScheduleSmsRepository()
        val scheduler = ScheduledSmsScheduler(app, store, fakeRepo)
        val now = 1_765_900_000_000L

        val interrupted = ScheduledMessage(
            id = "sched_interrupted",
            conversationKey = "255711111111",
            threadId = 1L,
            address = "+255711111111",
            body = "Mid-flight",
            scheduledAtMillis = now - 60_000L,
            status = ScheduledMessageStatus.SENDING,
            attemptToken = "tok_1"
        )
        val overdue = ScheduledMessage(
            id = "sched_overdue",
            conversationKey = "255722222222",
            threadId = 2L,
            address = "+255722222222",
            body = "Missed while off",
            scheduledAtMillis = now - 15 * 60_000L,
            status = ScheduledMessageStatus.SCHEDULED
        )
        val future = ScheduledMessage(
            id = "sched_future",
            conversationKey = "255733333333",
            threadId = 3L,
            address = "+255733333333",
            body = "Tomorrow hello",
            scheduledAtMillis = now + 3_600_000L,
            status = ScheduledMessageStatus.SCHEDULED
        )
        store.upsert(interrupted)
        store.upsert(overdue)
        store.upsert(future)

        scheduler.rescheduleAllOnSystemEvent(nowMillis = now)

        assertTrue(fakeRepo.sentBodies.isEmpty())
        assertEquals(ScheduledMessageStatus.FAILED, store.getById(interrupted.id)?.status)
        assertEquals(ScheduledMessageStatus.FAILED, store.getById(overdue.id)?.status)
        assertEquals(ScheduledMessageStatus.SCHEDULED, store.getById(future.id)?.status)

        // Cancel deletes entry cleanly
        scheduler.cancelAndDelete(future.id)
        assertNull(store.getById(future.id))
    }

    @Test
    fun `missing SMS permission marks scheduled dispatch FAILED safely`() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.SEND_SMS)
        val store = ScheduledMessageStore(app)
        store.clearAllForTest()
        val fakeRepo = FakeScheduleSmsRepository()
        val scheduler = ScheduledSmsScheduler(app, store, fakeRepo)

        val msg = ScheduledMessage(
            id = "sched_no_perm",
            conversationKey = "255712345678",
            threadId = 4L,
            address = "+255712345678",
            body = "Cannot send without perm",
            scheduledAtMillis = System.currentTimeMillis() + 60_000L
        )
        store.upsert(msg)
        val dispatchResult = scheduler.dispatch(msg.id)
        assertTrue(dispatchResult.isFailure)
        assertEquals(ScheduledMessageStatus.FAILED, store.getById(msg.id)?.status)
        assertTrue(fakeRepo.sentBodies.isEmpty())
    }

    @Test
    fun `schedule dialog and banner display clearly and support cancel and retry`() {
        var confirmedAt: Long? = null
        var cancelledId: String? = null
        var retriedId: String? = null

        val items = listOf(
            ScheduledMessage(
                id = "ui_1",
                conversationKey = "255712345678",
                threadId = 9L,
                address = "+255712345678",
                body = "Happy birthday!",
                scheduledAtMillis = System.currentTimeMillis() + 3_600_000L,
                status = ScheduledMessageStatus.SCHEDULED,
                isExactAlarm = false
            ),
            ScheduledMessage(
                id = "ui_2",
                conversationKey = "255712345678",
                threadId = 9L,
                address = "+255712345678",
                body = "Retry test",
                scheduledAtMillis = System.currentTimeMillis() - 60_000L,
                status = ScheduledMessageStatus.FAILED,
                lastError = "No signal"
            )
        )

        composeTestRule.setContent {
            SwiftSmsTheme {
                ScheduledMessagesBanner(
                    scheduledMessages = items,
                    onCancelScheduled = { cancelledId = it },
                    onRetryScheduled = { retriedId = it }
                )
                ScheduleMessageDialog(
                    messageBody = "See you at 5pm",
                    canScheduleExactAlarms = false,
                    onConfirmSchedule = { confirmedAt = it },
                    onDismiss = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("scheduled_messages_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scheduled_item_ui_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scheduled_item_ui_2").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scheduled_retry_ui_2").performClick()
        assertEquals("ui_2", retriedId)
        composeTestRule.onNodeWithTag("scheduled_cancel_ui_1").performClick()
        assertEquals("ui_1", cancelledId)

        composeTestRule.onNodeWithTag("schedule_message_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("schedule_preset_15m").performClick()
        composeTestRule.onNodeWithTag("schedule_confirm_button").performClick()
        assertNotNull(confirmedAt)
        assertTrue(confirmedAt!! > System.currentTimeMillis())
    }

    private class FakeScheduleSmsRepository : SmsRepository {
        val sentBodies = mutableListOf<String>()
        override val conversations: StateFlow<List<Conversation>> = MutableStateFlow(emptyList())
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
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?): Result<Unit> {
            sentBodies.add(body)
            return Result.success(Unit)
        }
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
