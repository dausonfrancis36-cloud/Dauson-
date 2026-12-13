package com.example

import com.example.data.sms.PhoneNumberValidator
import com.example.data.sms.PhoneValidationResult
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.Conversation
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageType
import com.example.platform.sms.SmsDeduplicator
import com.example.platform.sms.SmsDeliveryTracker
import com.example.ui.util.TimestampFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `timestamp formatter handles recent and same-day timestamps`() {
        val now = System.currentTimeMillis()
        assertEquals("Now", TimestampFormatter.formatConversationTime(now - 5_000L))
        assertTrue(TimestampFormatter.isSameCalendarDay(now, now - 1_000L))
        assertEquals("Today", TimestampFormatter.formatDayHeader(now))
    }

    @Test
    fun `conversation displayTitle prefers contactName when present`() {
        val named = Conversation(
            threadId = 1L,
            address = "+15551234567",
            formattedAddress = "(555) 123-4567",
            contactName = "Alex Mercer",
            contactPhotoUri = null,
            latestMessage = "On my way",
            latestTimestamp = System.currentTimeMillis(),
            isLastOutgoing = false,
            unreadCount = 1,
            messageCount = 2
        )
        assertEquals("Alex Mercer", named.displayTitle)

        val unnamed = named.copy(contactName = null)
        assertEquals("(555) 123-4567", unnamed.displayTitle)
    }

    @Test
    fun `phone validator accepts valid numbers and rejects invalid input`() {
        val valid = PhoneNumberValidator.validate("+1 (555) 234-5678")
        assertTrue(valid is PhoneValidationResult.Valid)
        assertEquals("+15552345678", (valid as PhoneValidationResult.Valid).sanitizedAddress)

        assertTrue(PhoneNumberValidator.validate("") is PhoneValidationResult.Invalid)
        assertTrue(PhoneNumberValidator.validate("abc") is PhoneValidationResult.Invalid)
        assertTrue(PhoneNumberValidator.validate("12") is PhoneValidationResult.Invalid)
        assertTrue(PhoneNumberValidator.validate("555+1234") is PhoneValidationResult.Invalid)
    }

    @Test
    fun `sms delivery tracker never marks failed send as sent`() {
        val tag = SmsDeliveryTracker.registerOutgoing(
            threadId = 42L,
            address = "+15550001111",
            body = "Test failure tracking"
        )
        SmsDeliveryTracker.markSent(tag, success = false, failureReason = "No cellular service")
        val tracked = SmsDeliveryTracker.pendingMessages.value.firstOrNull { it.localTag == tag }
        assertEquals(MessageType.FAILED, tracked?.type)
        assertEquals(DeliveryStatus.FAILED, tracked?.deliveryStatus)
        assertEquals("No cellular service", tracked?.failureReason)
        SmsDeliveryTracker.removeByTag(tag)
    }

    @Test
    fun `sms deduplicator detects duplicate broadcasts within window`() {
        val ts = System.currentTimeMillis()
        assertFalse(SmsDeduplicator.isDuplicate("+15558889999", "Hello Dauson SMS", ts))
        assertTrue(SmsDeduplicator.isDuplicate("5558889999", "Hello Dauson SMS", ts + 100L))
        assertFalse(SmsDeduplicator.isDuplicate("5558889999", "Different message", ts + 100L))
    }

    @Test
    fun `cellular status blocks sending when not ready`() {
        assertTrue(CellularStatus(CellularReadiness.READY).canAttemptSend)
        assertFalse(CellularStatus(CellularReadiness.AIRPLANE_MODE_ON).canAttemptSend)
        assertFalse(CellularStatus(CellularReadiness.NO_SIM_CARD).canAttemptSend)
        assertFalse(CellularStatus(CellularReadiness.NO_CELLULAR_SIGNAL).canAttemptSend)
    }

    @Test
    fun `sms delivery tracker prunes only matching address and cleans up by thread`() {
        val ts = System.currentTimeMillis()
        val tagAlice = SmsDeliveryTracker.registerOutgoing(10L, "+15551110001", "Ok", ts)
        val tagBob = SmsDeliveryTracker.registerOutgoing(20L, "+15552220002", "Ok", ts)

        SmsDeliveryTracker.markSent(tagAlice, success = true)
        SmsDeliveryTracker.pruneMatchedMessages(
            listOf(
                com.example.domain.model.SmsMessage(
                    id = 500L,
                    threadId = 10L,
                    address = "+15551110001",
                    body = "Ok",
                    timestamp = ts + 100L,
                    type = MessageType.SENT,
                    deliveryStatus = DeliveryStatus.SENT
                )
            )
        )

        val remaining = SmsDeliveryTracker.pendingMessages.value
        assertFalse(remaining.any { it.localTag == tagAlice })
        assertTrue(remaining.any { it.localTag == tagBob })

        SmsDeliveryTracker.removeByThread(20L)
        assertFalse(SmsDeliveryTracker.pendingMessages.value.any { it.localTag == tagBob })
    }
}
