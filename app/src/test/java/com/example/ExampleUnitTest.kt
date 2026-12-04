package com.example

import com.example.domain.model.Conversation
import com.example.domain.model.MessageType
import com.example.ui.util.TimestampFormatter
import org.junit.Assert.assertEquals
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
    fun `message type maps outgoing vs incoming accurately`() {
        assertEquals(false, MessageType.INBOX.isOutgoing)
        assertEquals(true, MessageType.SENT.isOutgoing)
        assertEquals(true, MessageType.OUTBOX.isOutgoing)
        assertEquals(true, MessageType.FAILED.isOutgoing)
    }
}
