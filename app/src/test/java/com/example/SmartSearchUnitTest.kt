package com.example

import com.example.domain.model.AttachmentKind
import com.example.domain.model.ContactInfo
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.SearchAttachmentFilter
import com.example.domain.model.SearchCriteria
import com.example.domain.model.SearchDateFilter
import com.example.domain.model.SearchMatchField
import com.example.domain.model.SearchProtocolFilter
import com.example.domain.model.SearchSortOrder
import com.example.domain.model.SmsMessage
import com.example.domain.search.SmartSearchEngine
import com.example.ui.screens.search.SmartSearchUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartSearchUnitTest {

    private val now = 1_765_600_000_000L // fixed reference timestamp
    private val oneDayMs = 24L * 60L * 60L * 1000L

    private val contacts = listOf(
        ContactInfo(
            id = 1L,
            displayName = "Alice Johnson",
            phoneNumber = "+1 (555) 234-5678",
            normalizedNumber = "15552345678",
            phoneTypeLabel = "Mobile",
            photoUri = null
        ),
        ContactInfo(
            id = 2L,
            displayName = "Marcus Vance",
            phoneNumber = "+1 555-888-9900",
            normalizedNumber = "15558889900",
            phoneTypeLabel = "Work",
            photoUri = null
        ),
        ContactInfo(
            id = 3L,
            displayName = "Clara Lin",
            phoneNumber = "+1 555-777-1212",
            normalizedNumber = "15557771212",
            phoneTypeLabel = "Mobile",
            photoUri = null
        )
    )

    private val sampleMessages = listOf(
        SmsMessage(
            id = 10L,
            threadId = 1L,
            address = "+15552345678",
            body = "Hey, are we still meeting for dinner tonight?",
            timestamp = now - 60_000L,
            type = MessageType.INBOX,
            deliveryStatus = DeliveryStatus.NONE,
            protocol = MessageProtocol.SMS
        ),
        SmsMessage(
            id = 11L,
            threadId = 1L,
            address = "+15552345678",
            body = "Sent you the sunset photo!",
            timestamp = now - 30_000L,
            type = MessageType.SENT,
            deliveryStatus = DeliveryStatus.SENT,
            protocol = MessageProtocol.MMS,
            attachments = listOf(
                MessageAttachment(
                    id = "att_photo",
                    kind = AttachmentKind.IMAGE,
                    uriString = "content://mms/part/1",
                    displayName = "sunset_beach.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = 320_000L
                )
            )
        ),
        SmsMessage(
            id = 12L,
            threadId = 2L,
            address = "+15558889900",
            body = "Voice memo about the quarterly report",
            timestamp = now - 3L * oneDayMs,
            type = MessageType.INBOX,
            deliveryStatus = DeliveryStatus.NONE,
            protocol = MessageProtocol.MMS,
            attachments = listOf(
                MessageAttachment(
                    id = "att_audio",
                    kind = AttachmentKind.AUDIO,
                    uriString = "content://mms/part/2",
                    displayName = "q4_notes.mp3",
                    mimeType = "audio/mpeg",
                    sizeBytes = 140_000L
                )
            )
        ),
        SmsMessage(
            id = 13L,
            threadId = 3L,
            address = "+15550003333",
            body = "Please review the attached invoice PDF later.",
            timestamp = now - 20L * oneDayMs,
            type = MessageType.INBOX,
            deliveryStatus = DeliveryStatus.NONE,
            protocol = MessageProtocol.MMS,
            attachments = listOf(
                MessageAttachment(
                    id = "att_doc",
                    kind = AttachmentKind.DOCUMENT,
                    uriString = "content://docs/invoice.pdf",
                    displayName = "invoice_2026.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 90_000L
                ),
                MessageAttachment(
                    id = "att_vid",
                    kind = AttachmentKind.VIDEO,
                    uriString = "content://mms/part/4",
                    displayName = "walkthrough.mp4",
                    mimeType = "video/mp4",
                    sizeBytes = 512_000L
                )
            )
        )
    )

    @Test
    fun `search by contact name deduplicates conversation hits and matches unmessaged contacts`() {
        val output = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(query = "Alice"),
            nowMillis = now
        )
        // Alice has 2 messages in thread 1, but contact-name query returns 1 deduplicated thread result
        assertEquals(1, output.results.size)
        assertEquals(1L, output.results.first().threadId)
        assertEquals("Alice Johnson", output.results.first().contactName)
        assertEquals(SearchMatchField.CONTACT_NAME, output.results.first().matchField)

        // Clara Lin has no messages yet, so she appears in matchingContacts
        val claraOut = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(query = "Clara"),
            nowMillis = now
        )
        assertTrue(claraOut.results.isEmpty())
        assertEquals(1, claraOut.matchingContacts.size)
        assertEquals("Clara Lin", claraOut.matchingContacts.first().displayName)
    }

    @Test
    fun `search by phone number supports formatted and unformatted digit queries`() {
        val output = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(query = "888-9900"),
            nowMillis = now
        )
        assertEquals(1, output.results.size)
        assertEquals("+15558889900", output.results.first().address)
        assertEquals(2L, output.results.first().threadId)
        assertEquals(SearchMatchField.PHONE_NUMBER, output.results.first().matchField)

        val unformatted = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(query = "0003333"),
            nowMillis = now
        )
        assertEquals(1, unformatted.results.size)
        assertEquals(3L, unformatted.results.first().threadId)
    }

    @Test
    fun `search by message text finds words and phrases and computes highlight ranges`() {
        val phraseOut = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(query = "dinner tonight"),
            nowMillis = now
        )
        assertEquals(1, phraseOut.results.size)
        assertEquals(10L, phraseOut.results.first().messageId)
        assertEquals(SearchMatchField.MESSAGE_TEXT, phraseOut.results.first().matchField)

        val ranges = SmartSearchEngine.findHighlightRanges(
            text = phraseOut.results.first().previewText,
            query = "dinner tonight"
        )
        assertEquals(1, ranges.size)
        assertEquals(
            "dinner tonight",
            phraseOut.results.first().previewText.substring(ranges.first().first, ranges.first().last + 1)
        )
    }

    @Test
    fun `filter by SMS vs MMS returns only the matching protocol`() {
        val smsOnly = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(protocolFilter = SearchProtocolFilter.SMS_ONLY),
            nowMillis = now
        )
        assertEquals(1, smsOnly.results.size)
        assertTrue(smsOnly.results.all { it.protocol == MessageProtocol.SMS })

        val mmsOnly = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(protocolFilter = SearchProtocolFilter.MMS_ONLY),
            nowMillis = now
        )
        assertEquals(3, mmsOnly.results.size)
        assertTrue(mmsOnly.results.all { it.protocol == MessageProtocol.MMS })
    }

    @Test
    fun `filter by attachments finds photos, videos, audio, and documents accurately`() {
        val withAnyAtt = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(attachmentFilter = SearchAttachmentFilter.WITH_ATTACHMENTS),
            nowMillis = now
        )
        assertEquals(3, withAnyAtt.results.size)

        val photos = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(attachmentFilter = SearchAttachmentFilter.PHOTO),
            nowMillis = now
        )
        assertEquals(1, photos.results.size)
        assertEquals(11L, photos.results.first().messageId)

        val videos = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(attachmentFilter = SearchAttachmentFilter.VIDEO),
            nowMillis = now
        )
        assertEquals(1, videos.results.size)
        assertEquals(13L, videos.results.first().messageId)

        val audio = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(attachmentFilter = SearchAttachmentFilter.AUDIO),
            nowMillis = now
        )
        assertEquals(1, audio.results.size)
        assertEquals(12L, audio.results.first().messageId)

        val docs = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(attachmentFilter = SearchAttachmentFilter.DOCUMENT),
            nowMillis = now
        )
        assertEquals(1, docs.results.size)
        assertEquals(13L, docs.results.first().messageId)

        // Searching directly by attachment filename also works
        val filenameSearch = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(query = "sunset_beach"),
            nowMillis = now
        )
        assertEquals(1, filenameSearch.results.size)
        assertEquals(SearchMatchField.ATTACHMENT, filenameSearch.results.first().matchField)
    }

    @Test
    fun `filter by date presets and custom date range filters messages accurately`() {
        val last7Days = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(dateFilter = SearchDateFilter.LAST_7_DAYS),
            nowMillis = now
        )
        assertEquals(3, last7Days.results.size)
        assertTrue(last7Days.results.none { it.messageId == 13L })

        val customOldRange = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(
                dateFilter = SearchDateFilter.CUSTOM_RANGE,
                customStartMillis = now - 25L * oneDayMs,
                customEndMillis = now - 15L * oneDayMs
            ),
            nowMillis = now
        )
        assertEquals(1, customOldRange.results.size)
        assertEquals(13L, customOldRange.results.first().messageId)
    }

    @Test
    fun `empty query with no filters and non-matching queries return empty results safely`() {
        val inactive = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(),
            nowMillis = now
        )
        assertTrue(inactive.results.isEmpty())
        assertTrue(inactive.matchingContacts.isEmpty())

        val noMatch = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(query = "nonexistent_zebra_keyword_999"),
            nowMillis = now
        )
        assertTrue(noMatch.results.isEmpty())
        assertTrue(noMatch.matchingContacts.isEmpty())
    }

    @Test
    fun `large message history searches remain fast, capped, and produce unique navigation keys`() {
        val largeHistory = (1..5_000).map { idx ->
            val isMms = idx % 10 == 0
            SmsMessage(
                id = idx.toLong(),
                threadId = (idx % 50 + 1).toLong(),
                address = "+1555000${(idx % 50).toString().padStart(4, '0')}",
                body = if (idx % 100 == 0) "Important flight confirmation #$idx" else "Routine offline message $idx",
                timestamp = now - (idx * 1_000L),
                type = if (idx % 2 == 0) MessageType.SENT else MessageType.INBOX,
                protocol = if (isMms) MessageProtocol.MMS else MessageProtocol.SMS
            )
        }

        val startMs = System.currentTimeMillis()
        val output = SmartSearchEngine.search(
            messages = largeHistory,
            contacts = contacts,
            criteria = SearchCriteria(
                query = "flight confirmation",
                protocolFilter = SearchProtocolFilter.MMS_ONLY
            ),
            nowMillis = now
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(50, output.results.size)
        assertTrue("Expected fast search under 1500ms, took ${elapsedMs}ms", elapsedMs < 1_500L)
        // Confirm zero duplicate result keys and valid navigation metadata for ChatScreen scroll/highlight
        val uniqueKeys = output.results.map { it.uniqueKey }.toSet()
        assertEquals(output.results.size, uniqueKeys.size)
        val first = output.results.first()
        assertTrue(first.threadId > 0L)
        assertEquals("${first.protocol.name}_${first.messageId}_", first.highlightKey)
    }

    @Test
    fun `sort by date supports newest first and oldest first even beyond result cap`() {
        val newest = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(
                protocolFilter = SearchProtocolFilter.MMS_ONLY,
                sortOrder = SearchSortOrder.NEWEST_FIRST
            ),
            nowMillis = now
        )
        assertEquals(listOf(11L, 12L, 13L), newest.results.map { it.messageId })

        val oldest = SmartSearchEngine.search(
            messages = sampleMessages,
            contacts = contacts,
            criteria = SearchCriteria(
                protocolFilter = SearchProtocolFilter.MMS_ONLY,
                sortOrder = SearchSortOrder.OLDEST_FIRST
            ),
            nowMillis = now
        )
        assertEquals(listOf(13L, 12L, 11L), oldest.results.map { it.messageId })

        // Verify OLDEST_FIRST does not drop older messages when >250 match
        val manyMessages = (1..320).map { idx ->
            SmsMessage(
                id = idx.toLong(),
                threadId = 1L,
                address = "+15552345678",
                body = "Archive item #$idx",
                timestamp = now - (idx * 60_000L),
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        }
        val cappedOldest = SmartSearchEngine.search(
            messages = manyMessages,
            contacts = contacts,
            criteria = SearchCriteria(
                query = "Archive item",
                sortOrder = SearchSortOrder.OLDEST_FIRST
            ),
            nowMillis = now
        )
        assertEquals(250, cappedOldest.results.size)
        assertEquals(320L, cappedOldest.results.first().messageId)
        assertTrue(cappedOldest.results.first().timestamp < cappedOldest.results.last().timestamp)
    }

    @Test
    fun `location filter matches attachment-less SMS containing maps link`() {
        val smsWithLocationLink = SmsMessage(
            id = 99L,
            threadId = 9L,
            address = "+255712345678",
            body = "Meet me here https://maps.google.com/?q=-6.7924,39.2083",
            timestamp = now - 5_000L,
            type = MessageType.INBOX,
            protocol = MessageProtocol.SMS
        )
        val output = SmartSearchEngine.search(
            messages = sampleMessages + smsWithLocationLink,
            contacts = contacts,
            criteria = SearchCriteria(attachmentFilter = SearchAttachmentFilter.LOCATION),
            nowMillis = now
        )
        assertEquals(1, output.results.size)
        assertEquals(99L, output.results.first().messageId)
        assertEquals(MessageProtocol.SMS, output.results.first().protocol)
    }

    @Test
    fun `reversed custom date range still includes full end day`() {
        val target = SmsMessage(
            id = 55L,
            threadId = 5L,
            address = "+15552345678",
            body = "Evening confirmation",
            timestamp = now - 10L * oneDayMs + (18L * 60L * 60L * 1000L),
            type = MessageType.INBOX,
            protocol = MessageProtocol.SMS
        )
        val output = SmartSearchEngine.search(
            messages = listOf(target),
            contacts = contacts,
            criteria = SearchCriteria(
                dateFilter = SearchDateFilter.CUSTOM_RANGE,
                // Deliberately reversed start/end bounds
                customStartMillis = now - 10L * oneDayMs,
                customEndMillis = now - 12L * oneDayMs
            ),
            nowMillis = now
        )
        assertEquals(1, output.results.size)
        assertEquals(55L, output.results.first().messageId)
    }

    @Test
    fun `complete sentence matching handles line breaks and centers snippet on token hits`() {
        val multilineBody =
            "Hello there, just wanted to share a quick update about our schedule this week before we forget. " +
                "Please confirm that we are\nmeeting   for dinner tonight at the waterfront restaurant."
        val msg = SmsMessage(
            id = 77L,
            threadId = 7L,
            address = "+15552345678",
            body = multilineBody,
            timestamp = now - 10_000L,
            type = MessageType.INBOX,
            protocol = MessageProtocol.SMS
        )
        val sentenceOut = SmartSearchEngine.search(
            messages = listOf(msg),
            contacts = contacts,
            criteria = SearchCriteria(query = "meeting for dinner tonight"),
            nowMillis = now
        )
        assertEquals(1, sentenceOut.results.size)
        assertEquals(SearchMatchField.MESSAGE_TEXT, sentenceOut.results.first().matchField)
        assertTrue(sentenceOut.results.first().previewText.contains("meeting for dinner tonight", ignoreCase = true))

        val tokenOut = SmartSearchEngine.search(
            messages = listOf(msg),
            contacts = contacts,
            criteria = SearchCriteria(query = "schedule waterfront"),
            nowMillis = now
        )
        assertEquals(1, tokenOut.results.size)
        assertTrue(tokenOut.results.first().previewText.contains("schedule", ignoreCase = true))
    }

    @Test
    fun `ui state distinguishes empty results from error and missing SMS permission`() {
        val normalEmpty = SmartSearchUiState(
            criteria = SearchCriteria(query = "zebra"),
            results = emptyList(),
            matchingContacts = emptyList(),
            errorMessage = null,
            hasReadSmsPermission = true
        )
        assertTrue(normalEmpty.showNoResults)
        assertFalse(normalEmpty.showErrorState)

        val errorState = SmartSearchUiState(
            criteria = SearchCriteria(query = "zebra"),
            results = emptyList(),
            matchingContacts = emptyList(),
            errorMessage = "Unable to read SMS database",
            hasReadSmsPermission = true
        )
        assertTrue(errorState.showErrorState)
        assertFalse(errorState.showNoResults)

        val missingPermission = SmartSearchUiState(
            criteria = SearchCriteria(query = "zebra"),
            results = emptyList(),
            matchingContacts = emptyList(),
            errorMessage = null,
            hasReadSmsPermission = false
        )
        assertFalse(missingPermission.showNoResults)
        assertFalse(missingPermission.showErrorState)
    }
}
