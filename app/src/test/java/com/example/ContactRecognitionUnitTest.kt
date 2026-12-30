package com.example

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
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
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.SearchCriteria
import com.example.domain.model.SearchMatchField
import com.example.domain.model.SmsMessage
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.example.domain.model.SmartSearchResult
import com.example.domain.search.SmartSearchEngine
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatUiState
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.inbox.InboxScreen
import com.example.ui.screens.inbox.InboxViewModel
import com.example.ui.screens.newmessage.NewMessageViewModel
import com.example.ui.screens.search.SmartSearchScreen
import com.example.ui.screens.search.SmartSearchUiState
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class ContactRecognitionUnitTest {

    @get:org.junit.Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        runBlocking { UserPreferencesRepository(app).clearAllForTest() }
    }

    @After
    fun tearDown() {
        runBlocking { UserPreferencesRepository(app).clearAllForTest() }
        Dispatchers.resetMain()
    }

    @Test
    fun `normalizes all Tanzanian number formats to canonical 255 key without false collisions`() {
        val canonical = "255712345678"
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("+255712345678"))
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("255712345678"))
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("0712345678"))
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("712345678"))
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("+255 712 345 678"))
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("00255712345678"))
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("+2550712345678"))
        assertEquals(canonical, ContactsDataSource.normalizePhoneKey("0712-345-678"))

        // Other Tanzanian mobile and landline prefixes (06x, 02x)
        assertEquals("255655998877", ContactsDataSource.normalizePhoneKey("0655998877"))
        assertEquals("255655998877", ContactsDataSource.normalizePhoneKey("+255655998877"))
        assertEquals("255222110022", ContactsDataSource.normalizePhoneKey("0222110022"))
        assertEquals("255222110022", ContactsDataSource.normalizePhoneKey("+255222110022"))

        // Kenya (+254) must never collide with Tanzania (+255) for same local digits
        assertNotEquals(
            ContactsDataSource.normalizePhoneKey("+255712345678"),
            ContactsDataSource.normalizePhoneKey("+254712345678")
        )

        // Alphanumeric sender IDs must not collapse into bare numbers
        assertNotEquals(
            ContactsDataSource.normalizePhoneKey("TIGO4G"),
            ContactsDataSource.normalizePhoneKey("4")
        )
        assertEquals("m-pesa", ContactsDataSource.normalizePhoneKey("M-PESA"))

        assertTrue(ContactsDataSource.numbersMatch("+255712345678", "0712345678"))
        assertTrue(ContactsDataSource.numbersMatch("255712345678", "712345678"))
        assertFalse(ContactsDataSource.numbersMatch("+255712345678", "+254712345678"))
    }

    @Test
    fun `loadAllContacts respects permission, avoids unnamed hijack, and deduplicates duplicate formats`() = runBlocking {
        val provider = FakeContactsProvider(
            phoneRows = listOf(
                // Blank-name raw row that previously sorted before 'A' and hijacked the key
                FakePhoneRow(10L, null, "+255712345678", null, ContactsContract.CommonDataKinds.Phone.TYPE_OTHER, null),
                // Real named contact saved in local 0712 format
                FakePhoneRow(10L, "Amina Juma", "0712345678", null, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null),
                // Duplicate E.164 row for the same contact with a photo
                FakePhoneRow(10L, "Amina Juma", "+255712345678", "+255712345678", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, "content://contacts/photo/10"),
                // Separate saved contact in 255 format
                FakePhoneRow(20L, "Baraka Neema", "255755112233", "+255755112233", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null)
            )
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)

        val dataSource = ContactsDataSource(app)
        val shadowApp = Shadows.shadowOf(app)

        // Without READ_CONTACTS permission, loadAllContacts must safely return empty
        shadowApp.denyPermissions(Manifest.permission.READ_CONTACTS)
        assertFalse(dataSource.hasContactsPermission())
        assertTrue(dataSource.loadAllContacts().isEmpty())

        // Once granted, it must return exactly 2 deduplicated contacts with real names and photo
        shadowApp.grantPermissions(Manifest.permission.READ_CONTACTS)
        assertTrue(dataSource.hasContactsPermission())
        val contacts = dataSource.loadAllContacts()
        assertEquals(2, contacts.size)

        val amina = contacts.first { it.id == 10L }
        assertEquals("Amina Juma", amina.displayName)
        assertEquals("255712345678", amina.normalizedNumber)
        assertEquals("content://contacts/photo/10", amina.photoUri)

        val baraka = contacts.first { it.id == 20L }
        assertEquals("Baraka Neema", baraka.displayName)
        assertEquals("255755112233", baraka.normalizedNumber)
    }

    @Test
    fun `lookupContactByPhoneLookup resolves Tanzanian variants via candidate fallback`() = runBlocking {
        val provider = FakeContactsProvider(
            phoneLookupMap = mapOf(
                "0712345678" to FakeLookupRow(99L, "Juma Rashid", "+255712345678", null)
            )
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)

        val dataSource = ContactsDataSource(app)
        val resolvedFromBare = dataSource.lookupContactByPhoneLookup("712345678")
        assertNotNull(resolvedFromBare)
        assertEquals("Juma Rashid", resolvedFromBare?.displayName)
        assertEquals("255712345678", resolvedFromBare?.normalizedNumber)

        val resolvedFromCountryCode = dataSource.lookupContactByPhoneLookup("255712345678")
        assertNotNull(resolvedFromCountryCode)
        assertEquals("Juma Rashid", resolvedFromCountryCode?.displayName)
    }

    @Test
    fun `repository refreshes contacts and resolves names for all Tanzanian formats in conversations`() = runBlocking {
        val contactsProvider = FakeContactsProvider(
            phoneRows = listOf(
                FakePhoneRow(1L, "Neema Hassan", "0712345678", null, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null),
                FakePhoneRow(2L, "Kelvin Mwita", "+255754000111", "+255754000111", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null),
                FakePhoneRow(3L, "Zainab Omar", "784222333", null, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null),
                FakePhoneRow(4L, "David Kweka", "255655444555", null, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null)
            )
        )
        val smsProvider = FakeSmsProvider(
            smsRows = listOf(
                FakeSmsRow(1L, 101L, "+255712345678", "Habari!", 4_000L),
                FakeSmsRow(2L, 102L, "255754000111", "Tuko njiani", 3_000L),
                FakeSmsRow(3L, 103L, "0784222333", "Sawa", 2_000L),
                FakeSmsRow(4L, 104L, "655444555", "Poa", 1_000L)
            )
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, contactsProvider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority!!, smsProvider)
        ShadowContentResolver.registerProviderInternal("mms", EmptyCursorProvider())

        val shadowApp = Shadows.shadowOf(app)
        shadowApp.grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS
        )

        val repo = AndroidSmsRepository(app, ContactsDataSource(app))
        repo.refreshAll()

        val conversations = repo.conversations.value
        assertEquals(4, conversations.size)
        assertEquals("Neema Hassan", conversations.first { it.threadId == 101L }.displayTitle)
        assertEquals("Kelvin Mwita", conversations.first { it.threadId == 102L }.displayTitle)
        assertEquals("Zainab Omar", conversations.first { it.threadId == 103L }.displayTitle)
        assertEquals("David Kweka", conversations.first { it.threadId == 104L }.displayTitle)

        // Contact names also refresh dynamically when contacts list updates
        contactsProvider.phoneRows = contactsProvider.phoneRows + FakePhoneRow(
            5L, "Mama Amina", "0712345678", null, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null
        )
        // Updating existing contact name simulates contact edit
        contactsProvider.phoneRows = listOf(
            FakePhoneRow(1L, "Neema Updated", "0712345678", null, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null)
        )
        repo.refreshAll()
        assertEquals("Neema Updated", repo.resolveContactForAddress("+255712345678")?.displayName)
        assertEquals("Neema Updated", repo.conversations.value.first { it.threadId == 101L }.displayTitle)
    }

    @Test
    fun `inbox, chat, search, and recipient selection all display and match Tanzanian contacts`() = runBlocking {
        val savedContact = ContactInfo(
            id = 55L,
            displayName = "Asha Said",
            phoneNumber = "+255 712 345 678",
            normalizedNumber = "255712345678",
            phoneTypeLabel = "Mobile",
            photoUri = null
        )
        val unmessagedContact = ContactInfo(
            id = 56L,
            displayName = "Musa Ally",
            phoneNumber = "0755999888",
            normalizedNumber = "255755999888",
            phoneTypeLabel = "Mobile",
            photoUri = null
        )
        val threadAddressVariant = "0712345678"
        val messages = listOf(
            SmsMessage(
                id = 1L,
                threadId = 10L,
                address = threadAddressVariant,
                body = "Karibu Dar es Salaam",
                timestamp = 1_765_600_000_000L,
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        )
        val fakeRepo = FakeContactTestRepository(
            initialContacts = listOf(savedContact, unmessagedContact),
            initialMessages = messages
        )
        val prefsRepo = UserPreferencesRepository(app)

        // 1. InboxViewModel matches saved contact name & supports searching in any TZ format
        val inboxVm = InboxViewModel(fakeRepo, prefsRepo)
        val collectorJob = launch(testDispatcher) { inboxVm.uiState.collect {} }
        val initialInbox = kotlinx.coroutines.withTimeout(5_000L) {
            inboxVm.uiState.first { it.conversations.isNotEmpty() }
        }
        assertEquals("Asha Said", initialInbox.conversations.first().displayTitle)

        inboxVm.onSearchQueryChanged("+255712345678")
        val phoneMatchedInbox = kotlinx.coroutines.withTimeout(5_000L) {
            inboxVm.uiState.first { it.searchQuery == "+255712345678" }
        }
        assertEquals(1, phoneMatchedInbox.conversations.size)
        assertEquals("Asha Said", phoneMatchedInbox.conversations.first().displayTitle)

        inboxVm.onSearchQueryChanged("755999888")
        val contactMatchedInbox = kotlinx.coroutines.withTimeout(5_000L) {
            inboxVm.uiState.first { it.searchQuery == "755999888" }
        }
        assertTrue(contactMatchedInbox.conversations.isEmpty())
        assertEquals(1, contactMatchedInbox.matchingContacts.size)
        assertEquals("Musa Ally", contactMatchedInbox.matchingContacts.first().displayName)
        collectorJob.cancel()

        // 2. ChatViewModel resolves saved contact name regardless of thread address format
        val chatVm = ChatViewModel(
            initialThreadId = 10L,
            address = "712345678",
            initialDraft = null,
            smsRepository = fakeRepo,
            preferencesRepository = prefsRepo
        )
        val chatState = kotlinx.coroutines.withTimeout(5_000L) {
            chatVm.uiState.first { it.contactName != null }
        }
        assertEquals("Asha Said", chatState.contactName)
        assertEquals("Asha Said", chatState.displayTitle)

        // 3. SmartSearchEngine resolves saved contact name and matches all 4 TZ formats
        listOf("+255712345678", "255712345678", "0712345678", "712345678", "Asha").forEach { query ->
            val out = SmartSearchEngine.search(
                messages = messages,
                contacts = listOf(savedContact, unmessagedContact),
                criteria = SearchCriteria(query = query),
                nowMillis = 1_765_600_100_000L
            )
            assertEquals("Query '$query' should hit Asha's thread", 1, out.results.size)
            assertEquals("Asha Said", out.results.first().contactName)
            assertEquals("Asha Said", out.results.first().displayTitle)
        }
        val musaSearch = SmartSearchEngine.search(
            messages = messages,
            contacts = listOf(savedContact, unmessagedContact),
            criteria = SearchCriteria(query = "255755999888"),
            nowMillis = 1_765_600_100_000L
        )
        assertEquals(1, musaSearch.matchingContacts.size)
        assertEquals("Musa Ally", musaSearch.matchingContacts.first().displayName)

        // 4. NewMessageViewModel matches contacts in all TZ formats
        val newMsgVm = NewMessageViewModel(fakeRepo)
        val nmCollector = launch(testDispatcher) { newMsgVm.uiState.collect {} }
        listOf("+255712345678", "255712345678", "0712345678", "712345678", "Asha").forEach { q ->
            newMsgVm.onQueryChanged(q)
            val nmState = kotlinx.coroutines.withTimeout(5_000L) {
                newMsgVm.uiState.first { it.query == q && it.contacts.isNotEmpty() }
            }
            assertEquals(1, nmState.contacts.size)
            assertEquals("Asha Said", nmState.contacts.first().displayName)
        }
        nmCollector.cancel()
    }

    @Test
    fun `handles unicode directional marks, carrier PLMN suffix, phone-fallback names, and 3-digit TZ prefix queries`() = runBlocking {
        // Unicode LTR/RTL directional marks and /TYPE=PLMN suffix must still normalize to canonical 255 key
        assertEquals("255712345678", ContactsDataSource.normalizePhoneKey("\u200E+255 712 345 678\u202C"))
        assertEquals("255712345678", ContactsDataSource.normalizePhoneKey("+255712345678/TYPE=PLMN"))

        // Unnamed row whose DISPLAY_NAME_PRIMARY falls back to raw phone string must NOT override real name
        val provider = FakeContactsProvider(
            phoneRows = listOf(
                FakePhoneRow(10L, "+255712345678", "+255 712 345 678", "+255712345678", ContactsContract.CommonDataKinds.Phone.TYPE_OTHER, null),
                FakePhoneRow(11L, "Amina Juma", "0712345678", null, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, null)
            )
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)

        val contacts = ContactsDataSource(app).loadAllContacts()
        assertEquals(1, contacts.size)
        assertEquals("Amina Juma", contacts.first().displayName)

        // 3-digit local TZ prefix query ("071") must match contact saved in canonical 255 format
        assertTrue(ContactsDataSource.matchesContactQuery(contacts.first(), "071"))
    }

    @Test
    fun `PhoneLookup fallback updates repository contacts flow for chat and smart search`() = runBlocking {
        // Phone.CONTENT_URI is empty (simulating unindexed contact), but PhoneLookup finds the contact
        val contactsProvider = FakeContactsProvider(
            phoneRows = emptyList(),
            phoneLookupMap = mapOf(
                "+255712345678" to FakeLookupRow(77L, "Salma Bakari", "+255712345678", null)
            )
        )
        val smsProvider = FakeSmsProvider(
            smsRows = listOf(
                FakeSmsRow(1L, 501L, "0712345678", "Habari za asubuhi", 5_000L)
            )
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, contactsProvider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority!!, smsProvider)
        ShadowContentResolver.registerProviderInternal("mms", EmptyCursorProvider())

        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS
        )

        val repo = AndroidSmsRepository(app, ContactsDataSource(app))
        repo.refreshAll()

        // Both conversations AND repo.contacts StateFlow must now contain the PhoneLookup contact
        assertEquals("Salma Bakari", repo.conversations.value.first().displayTitle)
        assertTrue(repo.contacts.value.any { it.displayName == "Salma Bakari" && it.normalizedNumber == "255712345678" })

        val searchOut = SmartSearchEngine.search(
            messages = repo.allMessages.first(),
            contacts = repo.contacts.value,
            criteria = SearchCriteria(query = "Salma")
        )
        assertEquals(1, searchOut.results.size)
        assertEquals("Salma Bakari", searchOut.results.first().contactName)
    }

    @Test
    fun `inbox, chat, and smart search UI display saved contact names and Unknown Number for unsaved numbers`() {
        val savedContact = ContactInfo(
            id = 55L,
            displayName = "Asha Said",
            phoneNumber = "+255 712 345 678",
            normalizedNumber = "255712345678",
            phoneTypeLabel = "Mobile",
            photoUri = null
        )
        val messages = listOf(
            SmsMessage(
                id = 1L,
                threadId = 10L,
                address = "0712345678",
                body = "Saved contact message",
                timestamp = 1_765_600_010_000L,
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            ),
            SmsMessage(
                id = 2L,
                threadId = 20L,
                address = "+255755111222",
                body = "Unsaved number message",
                timestamp = 1_765_600_020_000L,
                type = MessageType.INBOX,
                protocol = MessageProtocol.SMS
            )
        )
        val fakeRepo = FakeContactTestRepository(
            initialContacts = listOf(savedContact),
            initialMessages = messages
        )
        val prefsRepo = UserPreferencesRepository(app)
        val inboxVm = InboxViewModel(fakeRepo, prefsRepo)

        composeTestRule.setContent {
            val inboxState by inboxVm.uiState.collectAsState()
            SwiftSmsTheme {
                InboxScreen(
                    uiState = inboxState,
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

        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("conversation_item_20").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("conversation_title_20", useUnmergedTree = true)
            .assertTextEquals("Unknown Number")
        composeTestRule.onNodeWithText("+255 755 111 222", useUnmergedTree = true)
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("conversations_list")
            .performScrollToNode(hasTestTag("conversation_item_10"))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("conversation_title_10", useUnmergedTree = true)
            .assertTextEquals("Asha Said")
    }

    @Test
    fun `chat screen UI displays saved contact name or Unknown Number`() {
        composeTestRule.setContent {
            SwiftSmsTheme {
                ChatScreen(
                    uiState = ChatUiState(
                        threadId = 20L,
                        address = "+255755111222",
                        formattedAddress = "+255 755 111 222",
                        contactName = null,
                        isDefaultSmsApp = true
                    ),
                    events = kotlinx.coroutines.flow.emptyFlow(),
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

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_header_title").assertTextEquals("Unknown Number")
        composeTestRule.onAllNodesWithText("+255 755 111 222")[0].assertIsDisplayed()
    }

    @Test
    fun `smart search UI displays saved contact name or Unknown Number`() {
        val searchResults = listOf(
            SmartSearchResult(
                uniqueKey = "SMS_1",
                messageId = 1L,
                localTag = null,
                threadId = 10L,
                address = "0712345678",
                formattedAddress = "+255 712 345 678",
                contactName = "Asha Said",
                contactPhotoUri = null,
                body = "Saved body",
                previewText = "Saved body",
                timestamp = 1_765_600_010_000L,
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
                threadId = 20L,
                address = "+255755111222",
                formattedAddress = "+255 755 111 222",
                contactName = null,
                contactPhotoUri = null,
                body = "Unsaved body",
                previewText = "Unsaved body",
                timestamp = 1_765_600_020_000L,
                protocol = MessageProtocol.SMS,
                isOutgoing = false,
                attachments = emptyList(),
                matchField = SearchMatchField.MESSAGE_TEXT,
                matchedAttachmentLabel = null,
                isUnread = false
            )
        )

        composeTestRule.setContent {
            SwiftSmsTheme {
                SmartSearchScreen(
                    uiState = SmartSearchUiState(
                        criteria = SearchCriteria(query = "body"),
                        results = searchResults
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

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Asha Said").assertIsDisplayed()
        composeTestRule.onNodeWithTag("search_result_SMS_2").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unknown Number").assertIsDisplayed()
    }

    @Test
    fun `resolves multi-row PhoneLookup, alt display name, stale NORMALIZED_NUMBER, dial suffixes, and international E164 lookup`() = runBlocking {
        // Dial extension/pause suffixes and parenthesized + must normalize cleanly without affecting sender IDs
        assertEquals("255712345678", ContactsDataSource.normalizePhoneKey("+255712345678;ext=101"))
        assertEquals("255712345678", ContactsDataSource.normalizePhoneKey("0712345678,123"))
        assertEquals("255712345678", ContactsDataSource.normalizePhoneKey("(+255) 712 345 678"))
        assertEquals("447700900123", ContactsDataSource.normalizePhoneKey("00447700900123"))
        assertTrue(ContactsDataSource.buildLookupCandidates("00447700900123").contains("+447700900123"))
        assertFalse(ContactsDataSource.numbersMatch("+255712345678", "+254712345678"))

        val provider = FakeContactsProvider(
            phoneRows = listOf(
                // DISPLAY_NAME_PRIMARY is raw phone string; real name is only in DISPLAY_NAME_ALTERNATIVE
                FakePhoneRow(
                    contactId = 31L,
                    displayName = "+255712345678",
                    number = "+255712345678",
                    normalizedNumber = "+255712345678",
                    type = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
                    photoUri = null,
                    altDisplayName = "Halima Mushi"
                ),
                // Stale/wrong NORMALIZED_NUMBER must NOT override explicit +255 NUMBER
                FakePhoneRow(
                    contactId = 32L,
                    displayName = "Omari Juma",
                    number = "+255754333444",
                    normalizedNumber = "+1255754333444",
                    type = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
                    photoUri = null
                )
            ),
            multiPhoneLookupMap = mapOf(
                // Row 0 is unnamed/raw number; Row 1 is real saved contact; Row 2 has photo
                "0788111222" to listOf(
                    FakeLookupRow(41L, "+255788111222", "+255788111222", null),
                    FakeLookupRow(42L, "Zuhura Ally", "+255788111222", null),
                    FakeLookupRow(42L, "Zuhura Ally", "+255788111222", "content://contacts/photo/42")
                ),
                // Non-TZ international contact saved in +E.164 matched from 00... dial format
                "+447700900123" to listOf(
                    FakeLookupRow(43L, "UK Office", "+447700900123", null)
                )
            )
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)

        val ds = ContactsDataSource(app)
        val loaded = ds.loadAllContacts()
        assertEquals("Halima Mushi", loaded.first { it.id == 31L }.displayName)
        assertEquals("255754333444", loaded.first { it.id == 32L }.normalizedNumber)

        val fromMultiRow = ds.lookupContactByPhoneLookup("+255788111222")
        assertNotNull(fromMultiRow)
        assertEquals("Zuhura Ally", fromMultiRow?.displayName)
        assertEquals("content://contacts/photo/42", fromMultiRow?.photoUri)

        val fromIntl = ds.lookupContactByPhoneLookup("00447700900123")
        assertNotNull(fromIntl)
        assertEquals("UK Office", fromIntl?.displayName)

        // Unsaved number must still return null
        assertEquals(null, ds.lookupContactByPhoneLookup("+255799000999"))
    }

    private class FakeContactTestRepository(
        initialContacts: List<ContactInfo>,
        initialMessages: List<SmsMessage>
    ) : SmsRepository {
        override val contacts = MutableStateFlow(initialContacts)
        private val _messages = MutableStateFlow(initialMessages)
        override val allMessages: Flow<List<SmsMessage>> = _messages
        override val conversations: StateFlow<List<Conversation>> = MutableStateFlow(
            initialMessages.map { msg ->
                val contact = resolveContactForAddress(msg.address)
                Conversation(
                    threadId = msg.threadId,
                    address = msg.address,
                    formattedAddress = ContactsDataSource.formatDisplayNumber(msg.address),
                    contactName = contact?.displayName,
                    contactPhotoUri = contact?.photoUri,
                    latestMessage = msg.body,
                    latestTimestamp = msg.timestamp,
                    isLastOutgoing = msg.type.isOutgoing,
                    unreadCount = 0,
                    messageCount = 1
                )
            }
        )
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

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> =
            combine(_messages, contacts) { list, _ ->
                val targetKey = ContactsDataSource.normalizePhoneKey(address)
                list.filter {
                    it.threadId == threadId || ContactsDataSource.normalizePhoneKey(it.address) == targetKey
                }
            }

        override fun findThreadIdForAddress(address: String): Long? {
            val target = ContactsDataSource.normalizePhoneKey(address)
            return conversations.value.firstOrNull {
                ContactsDataSource.normalizePhoneKey(it.address) == target
            }?.threadId
        }

        override fun resolveContactForAddress(address: String): ContactInfo? {
            val target = ContactsDataSource.normalizePhoneKey(address)
            return contacts.value.firstOrNull {
                ContactsDataSource.normalizePhoneKey(it.normalizedNumber.ifBlank { it.phoneNumber }) == target
            }
        }

        override suspend fun refreshAll() {}
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun sendMms(address: String, body: String, attachments: List<MessageAttachment>, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {}
        override suspend fun deleteThread(threadId: Long) = true
        override suspend fun deleteThreads(threadIds: Collection<Long>) = threadIds.toSet()
        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol) = true
        override suspend fun deleteMessages(messages: List<SmsMessage>) = messages.size
        override fun refreshPermissionSnapshot() {}
        override fun refreshCellularStatus() {}
        override fun clearSyncError() {}
    }

    private data class FakePhoneRow(
        val contactId: Long,
        val displayName: String?,
        val number: String,
        val normalizedNumber: String?,
        val type: Int,
        val photoUri: String?,
        val altDisplayName: String? = null
    )

    private data class FakeLookupRow(
        val contactId: Long,
        val displayName: String,
        val number: String,
        val photoUri: String?
    )

    private class FakeContactsProvider(
        var phoneRows: List<FakePhoneRow> = emptyList(),
        var phoneLookupMap: Map<String, FakeLookupRow> = emptyMap(),
        var multiPhoneLookupMap: Map<String, List<FakeLookupRow>> = emptyMap()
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
            if (uriStr.startsWith(ContactsContract.PhoneLookup.CONTENT_FILTER_URI.toString())) {
                val filterSegment = uri.lastPathSegment.orEmpty()
                val cursor = MatrixCursor(
                    arrayOf(
                        ContactsContract.PhoneLookup.CONTACT_ID,
                        ContactsContract.PhoneLookup._ID,
                        ContactsContract.PhoneLookup.DISPLAY_NAME,
                        ContactsContract.PhoneLookup.NUMBER,
                        ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI
                    )
                )
                multiPhoneLookupMap[filterSegment]?.forEach { hit ->
                    cursor.addRow(arrayOf<Any?>(hit.contactId, hit.contactId, hit.displayName, hit.number, hit.photoUri))
                }
                phoneLookupMap[filterSegment]?.let { hit ->
                    cursor.addRow(arrayOf<Any?>(hit.contactId, hit.contactId, hit.displayName, hit.number, hit.photoUri))
                }
                return cursor
            }

            val cursor = MatrixCursor(
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_ALTERNATIVE,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL,
                    ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI
                )
            )
            // Sort unnamed rows before named rows to reproduce Android SQLite ordering
            val sorted = phoneRows.sortedBy { it.displayName.orEmpty() }
            for (row in sorted) {
                cursor.addRow(
                    arrayOf<Any?>(
                        row.contactId,
                        row.displayName,
                        row.altDisplayName,
                        row.number,
                        row.normalizedNumber,
                        row.type,
                        null,
                        row.photoUri
                    )
                )
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private data class FakeSmsRow(
        val id: Long,
        val threadId: Long,
        val address: String,
        val body: String,
        val date: Long
    )

    private class FakeSmsProvider(private val smsRows: List<FakeSmsRow>) : ContentProvider() {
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
            for (row in smsRows) {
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

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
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
