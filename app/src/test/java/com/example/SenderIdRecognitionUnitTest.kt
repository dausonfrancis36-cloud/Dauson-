package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.sms.SenderCategory
import com.example.data.sms.SenderIdRecognizer
import com.example.domain.model.Conversation
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.QuotedReplyFormatter
import com.example.domain.model.SearchCriteria
import com.example.domain.model.SearchMatchField
import com.example.domain.model.SmartSearchResult
import com.example.domain.model.SmsMessage
import com.example.ui.components.ConversationListItem
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatUiState
import com.example.ui.screens.search.SmartSearchScreen
import com.example.ui.screens.search.SmartSearchUiState
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SenderIdRecognitionUnitTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `recognizes requested and major Tanzanian service sender IDs across common formats`() {
        val cases = listOf(
            "Halotel" to ("Halotel" to SenderCategory.MOBILE_NETWORK),
            "HALOTEL" to ("Halotel" to SenderCategory.MOBILE_NETWORK),
            "halotel-tz" to ("Halotel" to SenderCategory.MOBILE_NETWORK),
            "HALOTEL 4G" to ("Halotel" to SenderCategory.MOBILE_NETWORK),
            "HaloPesa" to ("HaloPesa" to SenderCategory.FINANCIAL_SERVICE),
            "HALO-PESA" to ("HaloPesa" to SenderCategory.FINANCIAL_SERVICE),
            "Halo Pesa" to ("HaloPesa" to SenderCategory.FINANCIAL_SERVICE),
            "HALO_PESA" to ("HaloPesa" to SenderCategory.FINANCIAL_SERVICE),
            "GePG" to ("GePG" to SenderCategory.GOVERNMENT),
            "GEPG-TZ" to ("GePG" to SenderCategory.GOVERNMENT),
            "GEPG/TYPE=ALPHANUM" to ("GePG" to SenderCategory.GOVERNMENT),
            "\u200EGePG\u202C" to ("GePG" to SenderCategory.GOVERNMENT),
            "HESLB" to ("HESLB" to SenderCategory.GOVERNMENT),
            "heslb info" to ("HESLB" to SenderCategory.GOVERNMENT),
            "Ezreb" to ("Ezreb" to SenderCategory.SERVICE),
            "EZREB" to ("Ezreb" to SenderCategory.SERVICE),
            "ezreb-tz" to ("Ezreb" to SenderCategory.SERVICE),
            "M-PESA" to ("M-Pesa" to SenderCategory.FINANCIAL_SERVICE),
            "MPESA" to ("M-Pesa" to SenderCategory.FINANCIAL_SERVICE),
            "Vodacom" to ("Vodacom" to SenderCategory.MOBILE_NETWORK),
            "Airtel Money" to ("Airtel Money" to SenderCategory.FINANCIAL_SERVICE),
            "TIGO4G" to ("Tigo" to SenderCategory.MOBILE_NETWORK),
            "Tigo Pesa" to ("Tigo Pesa" to SenderCategory.FINANCIAL_SERVICE),
            "Mixx by Yas" to ("Mixx by Yas" to SenderCategory.FINANCIAL_SERVICE),
            "TTCL" to ("TTCL" to SenderCategory.MOBILE_NETWORK),
            "T-Pesa" to ("T-Pesa" to SenderCategory.FINANCIAL_SERVICE),
            "CRDB" to ("CRDB Bank" to SenderCategory.FINANCIAL_SERVICE),
            "NMBBANK" to ("NMB Bank" to SenderCategory.FINANCIAL_SERVICE),
            "NBC BANK" to ("NBC Bank" to SenderCategory.FINANCIAL_SERVICE),
            "TRA-TZ" to ("TRA" to SenderCategory.GOVERNMENT),
            "NIDA" to ("NIDA" to SenderCategory.GOVERNMENT),
            "TANESCO" to ("TANESCO" to SenderCategory.UTILITY),
            "LUKU" to ("TANESCO LUKU" to SenderCategory.UTILITY),
            "sms:HALOPESA" to ("HaloPesa" to SenderCategory.FINANCIAL_SERVICE),
            "  HESLB.  " to ("HESLB" to SenderCategory.GOVERNMENT)
        )

        cases.forEach { (raw, expected) ->
            val match = SenderIdRecognizer.recognize(raw)
            assertEquals("Unexpected name for '$raw'", expected.first, match?.displayName)
            assertEquals("Unexpected category for '$raw'", expected.second, match?.category)
        }
    }

    @Test
    fun `never misclassifies personal phone numbers or unrecognized senders`() {
        val mustReject = listOf(
            "",
            "   ",
            "+255712345678",
            "0712345678",
            "255712345678",
            "712345678",
            "0655998877",
            "0222110022",
            "+254712345678",
            "+14155551234",
            "+255 755 111 222",
            "0712-345-678",
            "+255712345678;ext=101",
            "12345",
            "100",
            "HALOTELFAKE",
            "MY HALOTEL",
            "GEPG1234",
            "FAKE-HESLB",
            "EZREB99",
            "JOHN",
            "MAMA",
            "INFO",
            "SMS",
            "UNKNOWN",
            "This is a very long sentence that mentions Halotel and GePG"
        )

        mustReject.forEach { raw ->
            assertNull("Expected null for '$raw'", SenderIdRecognizer.recognize(raw))
        }
    }

    @Test
    fun `saved contacts always take priority over recognized sender IDs and quote labels resolve cleanly`() {
        // Saved contact wins even if address is a recognized sender ID
        assertEquals(
            "Halotel Work Line",
            SenderIdRecognizer.resolveDisplayTitle("HALOTEL", "Halotel Work Line")
        )
        // Raw-number fallback name does NOT hide recognized sender ID
        assertEquals(
            "GePG",
            SenderIdRecognizer.resolveDisplayTitle("GEPG", "")
        )
        // Ordinary unsaved phone number returns null so UI shows "Unknown Number"
        assertNull(SenderIdRecognizer.resolveDisplayTitle("+255755111222", null))
        // Saved contact on ordinary phone number stays intact
        assertEquals(
            "Asha Said",
            SenderIdRecognizer.resolveDisplayTitle("+255755111222", "Asha Said")
        )

        val incomingHaloPesa = SmsMessage(
            id = 5L,
            threadId = 50L,
            address = "HALO-PESA",
            body = "You received TZS 50,000",
            timestamp = 1_765_600_000_000L,
            type = MessageType.INBOX,
            protocol = MessageProtocol.SMS
        )
        assertEquals(
            "HaloPesa",
            QuotedReplyFormatter.senderLabelFor(incomingHaloPesa, contactName = null, formattedAddress = "HALO-PESA")
        )
    }

    @Test
    fun `inbox item displays recognized sender name and falls back to Unknown Number for unsaved phone`() {
        val gepgConv = Conversation(
            threadId = 101L,
            address = "GEPG-TZ",
            formattedAddress = "GEPG-TZ",
            contactName = null,
            contactPhotoUri = null,
            latestMessage = "Control number: 991234567890",
            latestTimestamp = 1_765_600_010_000L,
            isLastOutgoing = false,
            unreadCount = 1,
            messageCount = 1
        )
        val unknownConv = Conversation(
            threadId = 102L,
            address = "+255755999000",
            formattedAddress = "+255 755 999 000",
            contactName = null,
            contactPhotoUri = null,
            latestMessage = "Hello",
            latestTimestamp = 1_765_600_000_000L,
            isLastOutgoing = false,
            unreadCount = 0,
            messageCount = 1
        )

        composeRule.setContent {
            SwiftSmsTheme {
                androidx.compose.foundation.layout.Column {
                    ConversationListItem(
                        conversation = gepgConv,
                        isActiveThread = false,
                        isDefaultSmsApp = true,
                        onClick = {},
                        onMarkRead = {},
                        onDelete = {},
                        onCopyNumber = {}
                    )
                    ConversationListItem(
                        conversation = unknownConv,
                        isActiveThread = false,
                        isDefaultSmsApp = true,
                        onClick = {},
                        onMarkRead = {},
                        onDelete = {},
                        onCopyNumber = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("conversation_title_101", useUnmergedTree = true)
            .assertTextEquals("GePG")
        composeRule.onNodeWithTag("conversation_title_102", useUnmergedTree = true)
            .assertTextEquals("Unknown Number")
    }

    @Test
    fun `chat header and smart search display recognized sender names without masking Unknown Number`() {
        composeRule.setContent {
            SwiftSmsTheme {
                ChatScreen(
                    uiState = ChatUiState(
                        threadId = 200L,
                        address = "HESLB",
                        formattedAddress = "HESLB",
                        contactName = null,
                        isDefaultSmsApp = true
                    ),
                    events = emptyFlow(),
                    showBackButton = true,
                    onBackClick = {},
                    onInputChanged = {},
                    onSimSelected = {},
                    onSendClick = {},
                    onRetryMessage = {},
                    onDeleteMessage = {},
                    onDeleteConversation = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_header_title").assertTextEquals("HESLB")
    }

    @Test
    fun `smart search displays Ezreb and Halotel while unsaved personal phone stays Unknown Number`() {
        val results = listOf(
            SmartSearchResult(
                uniqueKey = "SMS_1",
                messageId = 1L,
                localTag = null,
                threadId = 1L,
                address = "EZREB",
                formattedAddress = "EZREB",
                contactName = null,
                contactPhotoUri = null,
                body = "Your verification code is 1234",
                previewText = "Your verification code is 1234",
                timestamp = 1_765_600_020_000L,
                protocol = MessageProtocol.SMS,
                isOutgoing = false,
                attachments = emptyList(),
                matchField = SearchMatchField.MESSAGE_TEXT,
                matchedAttachmentLabel = null,
                isUnread = false
            ),
            SmartSearchResult(
                uniqueKey = "SMS_2",
                messageId = 2L,
                localTag = null,
                threadId = 2L,
                address = "HALOTEL",
                formattedAddress = "HALOTEL",
                contactName = null,
                contactPhotoUri = null,
                body = "Bundle activated",
                previewText = "Bundle activated",
                timestamp = 1_765_600_015_000L,
                protocol = MessageProtocol.SMS,
                isOutgoing = false,
                attachments = emptyList(),
                matchField = SearchMatchField.MESSAGE_TEXT,
                matchedAttachmentLabel = null,
                isUnread = false
            ),
            SmartSearchResult(
                uniqueKey = "SMS_3",
                messageId = 3L,
                localTag = null,
                threadId = 3L,
                address = "+255755123456",
                formattedAddress = "+255 755 123 456",
                contactName = null,
                contactPhotoUri = null,
                body = "See you later",
                previewText = "See you later",
                timestamp = 1_765_600_010_000L,
                protocol = MessageProtocol.SMS,
                isOutgoing = false,
                attachments = emptyList(),
                matchField = SearchMatchField.MESSAGE_TEXT,
                matchedAttachmentLabel = null,
                isUnread = false
            )
        )

        composeRule.setContent {
            SwiftSmsTheme {
                SmartSearchScreen(
                    uiState = SmartSearchUiState(
                        criteria = SearchCriteria(query = "a"),
                        results = results
                    ),
                    onBackClick = {},
                    onQueryChanged = {},
                    onProtocolFilterSelected = {},
                    onAttachmentFilterSelected = {},
                    onDateFilterSelected = {},
                    onCustomDateRangeSelected = { _, _ -> },
                    onResetFilters = {},
                    onClearAll = {},
                    onCommitHistory = {},
                    onApplyRecentSearch = {},
                    onRemoveRecentSearch = {},
                    onClearSearchHistory = {},
                    onResultClick = {},
                    onContactClick = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Ezreb").assertIsDisplayed()
        composeRule.onNodeWithText("Halotel").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_search_results_list")
            .performScrollToNode(hasTestTag("search_result_SMS_3"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Unknown Number").assertIsDisplayed()
        // Keep context referenced cleanly for Robolectric sanity
        assertEquals("com.aistudio.swiftsms.vkmxqr", ApplicationProvider.getApplicationContext<android.app.Application>().packageName)
    }
}
