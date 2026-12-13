package com.example

import com.example.data.sms.AttachmentResolver
import com.example.data.sms.PhoneNumberValidator
import com.example.data.sms.PhoneValidationResult
import com.example.domain.messaging.MessagingTransportRegistry
import com.example.domain.model.AttachmentKind
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.Conversation
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.MmsCompatibility
import com.example.platform.mms.MmsOutgoingPart
import com.example.platform.mms.MmsPduCodec
import com.example.platform.sms.SmsDeduplicator
import com.example.platform.sms.SmsDeliveryTracker
import com.example.ui.components.resolveRenderStatus
import com.example.ui.util.TimestampFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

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
    fun `sms delivery tracker tracks multipart sent and delivered outcomes accurately`() {
        val tag = SmsDeliveryTracker.registerOutgoing(
            threadId = 77L,
            address = "+15553334444",
            body = "Long multipart SMS body",
            expectedParts = 3
        )
        // Part 0 succeeds: message must remain SENDING until all 3 parts settle
        val p0 = SmsDeliveryTracker.recordPartSent(tag, partIndex = 0, totalParts = 3, success = true)
        assertFalse(p0.isFinalized)
        assertEquals(
            DeliveryStatus.SENDING,
            SmsDeliveryTracker.pendingMessages.value.first { it.localTag == tag }.deliveryStatus
        )

        // Part 1 & 2 succeed: transitions to SENT (1 check, NOT DELIVERED!)
        SmsDeliveryTracker.recordPartSent(tag, partIndex = 1, totalParts = 3, success = true)
        val p2 = SmsDeliveryTracker.recordPartSent(tag, partIndex = 2, totalParts = 3, success = true)
        assertTrue(p2.isFinalized)
        assertTrue(p2.allSucceeded)
        assertEquals(
            DeliveryStatus.SENT,
            SmsDeliveryTracker.pendingMessages.value.first { it.localTag == tag }.deliveryStatus
        )

        // Failed delivery report must NOT turn SENT into DELIVERED
        assertFalse(SmsDeliveryTracker.recordPartDelivered(tag, partIndex = 0, totalParts = 3, delivered = true))
        assertFalse(SmsDeliveryTracker.recordPartDelivered(tag, partIndex = 1, totalParts = 3, delivered = false))
        assertFalse(SmsDeliveryTracker.recordPartDelivered(tag, partIndex = 2, totalParts = 3, delivered = true))
        assertEquals(
            DeliveryStatus.SENT,
            SmsDeliveryTracker.pendingMessages.value.first { it.localTag == tag }.deliveryStatus
        )

        SmsDeliveryTracker.removeByTag(tag)
    }

    @Test
    fun `sms delivery tracker fails whole multipart message when one part fails and separates SMS vs MMS failure IDs`() {
        val tag = SmsDeliveryTracker.registerOutgoing(
            threadId = 88L,
            address = "+15554445555",
            body = "Multipart failure test",
            expectedParts = 2
        )
        SmsDeliveryTracker.recordPartSent(tag, partIndex = 0, totalParts = 2, success = true)
        val failOutcome = SmsDeliveryTracker.recordPartSent(
            tag = tag,
            partIndex = 1,
            totalParts = 2,
            success = false,
            failureReason = "Radio off"
        )
        assertTrue(failOutcome.isFinalized)
        assertFalse(failOutcome.allSucceeded)
        assertEquals("Radio off", failOutcome.failureReason)
        assertEquals(
            DeliveryStatus.FAILED,
            SmsDeliveryTracker.pendingMessages.value.first { it.localTag == tag }.deliveryStatus
        )
        SmsDeliveryTracker.removeByTag(tag)

        SmsDeliveryTracker.recordFailureReasonForId(101L, "SMS error", MessageProtocol.SMS)
        SmsDeliveryTracker.recordFailureReasonForId(101L, "MMS APN error", MessageProtocol.MMS)
        assertEquals("SMS error", SmsDeliveryTracker.getFailureReasonForId(101L, MessageProtocol.SMS))
        assertEquals("MMS APN error", SmsDeliveryTracker.getFailureReasonForId(101L, MessageProtocol.MMS))
    }

    @Test
    fun `sms deduplicator detects duplicate broadcasts within window`() {
        val ts = (System.currentTimeMillis() / 2_000L) * 2_000L + 500L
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

    @Test
    fun `attachment validator compresses big photos and blocks unsupported direct MMS documents`() {
        val smallPhoto = AttachmentResolver.validateAttachment(
            kind = AttachmentKind.IMAGE,
            uriString = "content://media/photo1",
            displayName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 250 * 1024L
        )
        assertEquals(MmsCompatibility.COMPATIBLE, smallPhoto.compatibility)

        val largePhoto = AttachmentResolver.validateAttachment(
            kind = AttachmentKind.IMAGE,
            uriString = "content://media/photo2",
            displayName = "big_photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 4 * 1024 * 1024L
        )
        assertEquals(MmsCompatibility.REQUIRES_COMPRESSION, largePhoto.compatibility)
        assertTrue(largePhoto.canSendOverMms)

        val largeVideo = AttachmentResolver.validateAttachment(
            kind = AttachmentKind.VIDEO,
            uriString = "content://media/video1",
            displayName = "clip.mp4",
            mimeType = "video/mp4",
            sizeBytes = 12 * 1024 * 1024L
        )
        assertEquals(MmsCompatibility.UNSUPPORTED_DIRECT_MMS, largeVideo.compatibility)
        assertFalse(largeVideo.canSendOverMms)

        val pdfDoc = AttachmentResolver.validateAttachment(
            kind = AttachmentKind.DOCUMENT,
            uriString = "content://docs/file.pdf",
            displayName = "contract.pdf",
            mimeType = "application/pdf",
            sizeBytes = 120 * 1024L
        )
        assertEquals(MmsCompatibility.UNSUPPORTED_DIRECT_MMS, pdfDoc.compatibility)
        assertFalse(pdfDoc.canSendOverMms)

        val vcard = AttachmentResolver.validateAttachment(
            kind = AttachmentKind.VCARD,
            uriString = "content://vcf/1",
            displayName = "Alex.vcf",
            mimeType = "text/x-vcard",
            sizeBytes = 512L,
            vCardPayload = "BEGIN:VCARD\nFN:Alex\nEND:VCARD"
        )
        assertEquals(MmsCompatibility.COMPATIBLE, vcard.compatibility)
        assertTrue(vcard.canSendOverMms)
    }

    @Test
    fun `mms pdu codec encodes send request and decodes notification and multipart retrieve PDUs`() {
        val sendPdu = MmsPduCodec.encodeSendRequest(
            transactionId = "tx_12345",
            recipientAddress = "+15551234567",
            parts = listOf(
                MmsOutgoingPart("text/plain", "text.txt", "Hello MMS!".toByteArray(), charsetMib = 106),
                MmsOutgoingPart("image/jpeg", "pic.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            )
        )
        assertTrue(sendPdu.isNotEmpty())
        assertEquals(0x8C, sendPdu[0].toInt() and 0xFF)
        assertEquals(MmsPduCodec.PDU_TYPE_SEND_REQ, sendPdu[1].toInt() and 0xFF)

        val decodedSend = MmsPduCodec.parseRetrieveConf(sendPdu)
        assertNotNull(decodedSend)
        assertEquals(MmsPduCodec.PDU_TYPE_SEND_REQ, decodedSend?.messageType)
        assertEquals("tx_12345", decodedSend?.transactionId)
        assertEquals(2, decodedSend?.parts?.size)
        assertEquals("Hello MMS!", decodedSend?.parts?.get(0)?.textContent)
        assertEquals("image/jpeg", decodedSend?.parts?.get(1)?.contentType)

        // Build minimal M-Notification.ind PDU and confirm parser extracts Content-Location & transactionId
        val notif = ByteArrayOutputStream().apply {
            write(0x8C); write(MmsPduCodec.PDU_TYPE_NOTIFICATION_IND)
            write(0x98); write("notif_99".toByteArray()); write(0x00)
            write(0x8D); write(0x92)
            write(0x83); write("http://mmsc.carrier.net/mms/99".toByteArray()); write(0x00)
        }.toByteArray()
        val parsedNotif = MmsPduCodec.parseNotificationInd(notif)
        assertNotNull(parsedNotif)
        assertEquals("notif_99", parsedNotif?.transactionId)
        assertEquals("http://mmsc.carrier.net/mms/99", parsedNotif?.contentLocation)
        assertNull(MmsPduCodec.parseNotificationInd(byteArrayOf()))
    }

    @Test
    fun `status icon resolution and rcs capability boundary never fake read receipts on sms or mms`() {
        assertEquals(DeliveryStatus.SENT, resolveRenderStatus(DeliveryStatus.SENT, MessageProtocol.SMS))
        assertEquals(DeliveryStatus.DELIVERED, resolveRenderStatus(DeliveryStatus.DELIVERED, MessageProtocol.SMS))
        assertEquals(DeliveryStatus.DELIVERED, resolveRenderStatus(DeliveryStatus.READ, MessageProtocol.SMS))
        assertEquals(DeliveryStatus.DELIVERED, resolveRenderStatus(DeliveryStatus.READ, MessageProtocol.MMS))
        assertEquals(DeliveryStatus.READ, resolveRenderStatus(DeliveryStatus.READ, MessageProtocol.RCS))

        val rcsCaps = MessagingTransportRegistry.rcsCapabilities()
        assertFalse(rcsCaps.isAvailable)
        assertFalse(rcsCaps.supportsAuthenticReadReceipts)
        assertTrue(MessagingTransportRegistry.smsCapabilities(true).supportsDeliveryReports)
        assertFalse(MessagingTransportRegistry.smsCapabilities(true).supportsAuthenticReadReceipts)
    }

    @Test
    fun `theme catalog resolves all six themes in both light and dark modes`() {
        val presets = com.example.domain.model.AppThemePreset.entries
        assertEquals(6, presets.size)
        assertEquals(
            com.example.domain.model.AppThemePreset.OCEAN_BLUE,
            com.example.domain.model.ChatAppearancePreferences().themePreset
        )

        presets.forEach { preset ->
            val light = com.example.ui.theme.ThemeCatalog.resolve(preset, isDark = false)
            val dark = com.example.ui.theme.ThemeCatalog.resolve(preset, isDark = true)

            assertTrue(light.colorScheme.background != dark.colorScheme.background)
            assertTrue(light.extendedColors.sentBubble != light.extendedColors.onSentBubble)
            assertTrue(dark.extendedColors.sentBubble != dark.extendedColors.onSentBubble)
            assertTrue(light.extendedColors.receivedBubble != light.extendedColors.onReceivedBubble)
            assertTrue(dark.extendedColors.receivedBubble != dark.extendedColors.onReceivedBubble)
        }
    }

    @Test
    fun `chat appearance clamps corner radius and falls back safely on unknown enum names`() {
        assertEquals(
            com.example.domain.model.AppThemePreset.OCEAN_BLUE,
            com.example.domain.model.AppThemePreset.fromName("UNKNOWN_THEME")
        )
        assertEquals(
            com.example.domain.model.BubbleStyle.GRADIENT,
            com.example.domain.model.BubbleStyle.fromName(null)
        )
        assertEquals(3, com.example.domain.model.BubbleStyle.entries.size)

        val tooSmall = com.example.domain.model.ChatAppearancePreferences(cornerRadiusDp = 2)
        assertEquals(10, tooSmall.safeCornerRadiusDp)

        val tooLarge = com.example.domain.model.ChatAppearancePreferences(cornerRadiusDp = 99)
        assertEquals(26, tooLarge.safeCornerRadiusDp)
    }

    @Test
    fun `custom outgoing and incoming bubble color options override theme defaults cleanly`() {
        val custom = com.example.domain.model.ChatAppearancePreferences(
            themePreset = com.example.domain.model.AppThemePreset.MIDNIGHT,
            bubbleStyle = com.example.domain.model.BubbleStyle.CLASSIC_TAIL,
            outgoingColor = com.example.domain.model.OutgoingColorOption.CORAL_SUNSET,
            incomingColor = com.example.domain.model.IncomingColorOption.MINT_TINT
        )
        val defaultSpec = com.example.ui.theme.ThemeCatalog.resolve(
            com.example.domain.model.AppThemePreset.MIDNIGHT,
            isDark = true
        )
        val customSpec = com.example.ui.theme.ThemeCatalog.resolve(
            com.example.domain.model.AppThemePreset.MIDNIGHT,
            isDark = true,
            appearance = custom
        )

        assertTrue(customSpec.extendedColors.sentBubble != defaultSpec.extendedColors.sentBubble)
        assertTrue(customSpec.extendedColors.receivedBubble != defaultSpec.extendedColors.receivedBubble)
        assertTrue(customSpec.extendedColors.onReceivedBubble != customSpec.extendedColors.receivedBubble)
    }
}
