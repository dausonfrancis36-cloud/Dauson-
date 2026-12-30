package com.example

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.os.Build
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.AndroidSmsRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.SmsMessage
import com.example.domain.model.ThemeMode
import com.example.ui.screens.inbox.InboxScreen
import com.example.ui.screens.inbox.InboxViewModel
import com.example.ui.screens.settings.SettingsSheet
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class StartupPromptUnitTest {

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
    fun `cold start uiState uses synchronous repository permissions with no 2-second PermissionGate flash`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        prefs.setDefaultSmsBannerDismissed(false)
        prefs.setNotificationBannerDismissed(false)

        val repo = FakeStartupSmsRepository(
            initialPermissions = PermissionSnapshot(
                hasReadSms = true,
                hasSendSms = true,
                hasReceiveSms = true,
                hasReadContacts = true,
                hasReadPhoneState = true,
                isDefaultSmsApp = true,
                hasPostNotifications = true
            )
        )

        val viewModel = InboxViewModel(repo, prefs)

        // Immediately on frame 0 before DataStore emits anything, permissions are already accurate
        val initial = viewModel.uiState.value
        assertTrue(initial.permissions.hasCoreSmsPermissions)
        assertTrue(initial.permissions.isDefaultSmsApp)
        assertTrue(initial.permissions.hasPostNotifications)
        assertFalse(initial.showDefaultSmsBanner)
        assertFalse(initial.showNotificationBanner)

        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                val state by viewModel.uiState.collectAsState()
                InboxScreen(
                    uiState = state,
                    events = viewModel.events,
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
                    onDismissDefaultSmsBanner = viewModel::dismissDefaultSmsBanner,
                    onRequestNotifications = {},
                    onDismissNotificationBanner = viewModel::dismissNotificationBanner,
                    onOpenSettingsSheet = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("grant_permissions_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("onboarding_default_sms_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("open_app_settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("set_default_sms_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("notification_permission_banner").assertDoesNotExist()
    }

    @Test
    fun `reused repository with stale denied permissions refreshes before frame 0 and skips PermissionGateView`() {
        val staleDenied = PermissionSnapshot(
            hasReadSms = false,
            hasSendSms = false,
            hasReceiveSms = false,
            hasReadContacts = false,
            hasReadPhoneState = false,
            isDefaultSmsApp = false,
            hasPostNotifications = false
        )
        val liveGranted = PermissionSnapshot(
            hasReadSms = true,
            hasSendSms = true,
            hasReceiveSms = true,
            hasReadContacts = true,
            hasReadPhoneState = true,
            isDefaultSmsApp = true,
            hasPostNotifications = true
        )
        val repo = FakeStartupSmsRepository(initialPermissions = staleDenied).apply {
            nextPermissions = liveGranted
        }

        val viewModel = InboxViewModel(repo, UserPreferencesRepository(app))

        assertTrue(viewModel.uiState.value.permissions.hasCoreSmsPermissions)
        assertTrue(viewModel.uiState.value.permissions.isDefaultSmsApp)

        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                val state by viewModel.uiState.collectAsState()
                InboxScreen(
                    uiState = state,
                    events = viewModel.events,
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
                    onDismissDefaultSmsBanner = viewModel::dismissDefaultSmsBanner,
                    onRequestNotifications = {},
                    onDismissNotificationBanner = viewModel::dismissNotificationBanner,
                    onOpenSettingsSheet = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("grant_permissions_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("open_app_settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("onboarding_default_sms_button").assertDoesNotExist()
    }

    @Test
    fun `default SMS banner appears only when genuinely not default, stays stable, and clears immediately on role grant`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        prefs.setDefaultSmsBannerDismissed(false)
        prefs.setNotificationBannerDismissed(true)

        val repo = FakeStartupSmsRepository(
            initialPermissions = PermissionSnapshot(
                hasReadSms = true,
                hasSendSms = true,
                hasReceiveSms = true,
                hasReadContacts = true,
                hasReadPhoneState = false,
                isDefaultSmsApp = false,
                hasPostNotifications = true
            )
        )

        val viewModel = InboxViewModel(repo, prefs)

        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                val state by viewModel.uiState.collectAsState()
                InboxScreen(
                    uiState = state,
                    events = viewModel.events,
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
                    onRequestDefaultSms = {
                        repo.nextPermissions = repo.nextPermissions.copy(isDefaultSmsApp = true)
                        viewModel.onPermissionsUpdated()
                    },
                    onDismissDefaultSmsBanner = viewModel::dismissDefaultSmsBanner,
                    onRequestNotifications = {},
                    onDismissNotificationBanner = viewModel::dismissNotificationBanner,
                    onOpenSettingsSheet = {}
                )
            }
        }

        // Wait until DataStore settles and confirms banner is shown
        withTimeout(3_000) {
            viewModel.uiState.first { it.showDefaultSmsBanner }
        }
        composeTestRule.waitForIdle()

        // Gate view ("Open app settings") is NOT shown, only stable Default SMS banner
        composeTestRule.onNodeWithTag("open_app_settings_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("set_default_sms_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dismiss_default_sms_banner").assertIsDisplayed()

        // Confirm it stays stable (doesn't auto-vanish after waiting)
        delay(250)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("set_default_sms_button").assertIsDisplayed()

        // Simulate user completing Set Default action
        composeTestRule.onNodeWithTag("set_default_sms_button").performClick()
        withTimeout(3_000) {
            viewModel.uiState.first { it.permissions.isDefaultSmsApp && !it.showDefaultSmsBanner }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("set_default_sms_button").assertDoesNotExist()
    }

    @Test
    fun `notification banner shows only when POST_NOTIFICATIONS missing, stays stable, and persists dismissal`() = runBlocking {
        val prefs = UserPreferencesRepository(app)
        prefs.setDefaultSmsBannerDismissed(true)
        prefs.setNotificationBannerDismissed(false)

        val repo = FakeStartupSmsRepository(
            initialPermissions = PermissionSnapshot(
                hasReadSms = true,
                hasSendSms = true,
                hasReceiveSms = true,
                hasReadContacts = true,
                hasReadPhoneState = false,
                isDefaultSmsApp = true,
                hasPostNotifications = false
            )
        )

        val viewModel = InboxViewModel(repo, prefs)

        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                val state by viewModel.uiState.collectAsState()
                InboxScreen(
                    uiState = state,
                    events = viewModel.events,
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
                    onDismissDefaultSmsBanner = viewModel::dismissDefaultSmsBanner,
                    onRequestNotifications = {
                        repo.nextPermissions = repo.nextPermissions.copy(hasPostNotifications = true)
                        viewModel.onPermissionsUpdated()
                    },
                    onDismissNotificationBanner = viewModel::dismissNotificationBanner,
                    onOpenSettingsSheet = {}
                )
            }
        }

        withTimeout(3_000) {
            viewModel.uiState.first { it.showNotificationBanner }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("notification_permission_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("allow_notifications_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dismiss_notification_banner").assertIsDisplayed()

        // User dismisses -> persists across ViewModel recreation
        composeTestRule.onNodeWithTag("dismiss_notification_banner").performClick()
        withTimeout(3_000) {
            viewModel.uiState.first { !it.showNotificationBanner }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("notification_permission_banner").assertDoesNotExist()

        val recreated = InboxViewModel(repo, prefs)
        val settled = withTimeout(3_000) {
            recreated.uiState.first { !it.permissions.hasPostNotifications }
        }
        assertFalse(settled.showNotificationBanner)
    }

    @Test
    fun `PermissionGateView appears only when core SMS permissions are missing and hides Set default when already default`() {
        val repo = FakeStartupSmsRepository(
            initialPermissions = PermissionSnapshot(
                hasReadSms = false,
                hasSendSms = false,
                hasReceiveSms = false,
                hasReadContacts = false,
                hasReadPhoneState = false,
                isDefaultSmsApp = true,
                hasPostNotifications = false
            )
        )
        val viewModel = InboxViewModel(repo, UserPreferencesRepository(app))

        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                val state by viewModel.uiState.collectAsState()
                InboxScreen(
                    uiState = state,
                    events = viewModel.events,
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

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("grant_permissions_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_app_settings_button").performScrollTo().assertIsDisplayed()
        // Already default SMS app -> must NOT show "Set default" unnecessarily
        composeTestRule.onNodeWithTag("onboarding_default_sms_button").assertDoesNotExist()
    }

    @Test
    fun `AndroidSmsRepository accurately reads POST_NOTIFICATIONS and RoleManager default SMS status`() {
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = app.getSystemService(RoleManager::class.java)
            Shadows.shadowOf(roleManager).addHeldRole(RoleManager.ROLE_SMS)
        }

        val repo = AndroidSmsRepository(app, ContactsDataSource(app))
        val grantedSnapshot = repo.permissions.value
        assertTrue(grantedSnapshot.hasCoreSmsPermissions)
        assertTrue(grantedSnapshot.isDefaultSmsApp)
        assertTrue(grantedSnapshot.hasPostNotifications)

        // Revoke notification permission and confirm immediate refresh
        shadowApp.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        repo.refreshPermissionSnapshot()
        val deniedNotifSnapshot = repo.permissions.value
        assertTrue(deniedNotifSnapshot.hasCoreSmsPermissions)
        assertTrue(deniedNotifSnapshot.isDefaultSmsApp)
        assertFalse(deniedNotifSnapshot.hasPostNotifications)
    }

    @Test
    fun `SettingsSheet shows Allow action for Message Notifications only when missing`() {
        var requestedNotif = false
        composeTestRule.setContent {
            SwiftSmsTheme(themeMode = ThemeMode.LIGHT, chatAppearance = ChatAppearancePreferences()) {
                SettingsSheet(
                    themeMode = ThemeMode.LIGHT,
                    chatAppearance = ChatAppearancePreferences(),
                    permissions = PermissionSnapshot(
                        hasReadSms = true,
                        hasSendSms = true,
                        hasReceiveSms = true,
                        hasReadContacts = true,
                        hasReadPhoneState = true,
                        isDefaultSmsApp = true,
                        hasPostNotifications = false
                    ),
                    onThemeModeSelected = {},
                    onApplyChatAppearance = {},
                    onRequestDefaultSms = {},
                    onRequestSmsPermissions = {},
                    onRequestNotificationPermission = { requestedNotif = true },
                    onRequestContactsPermission = {},
                    onRequestPhoneStatePermission = {},
                    onDismiss = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_grant_notifications").performScrollTo().performClick()
        assertTrue(requestedNotif)
    }

    private class FakeStartupSmsRepository(
        initialPermissions: PermissionSnapshot
    ) : SmsRepository {
        var nextPermissions: PermissionSnapshot = initialPermissions
        private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
        override val conversations: StateFlow<List<Conversation>> = _conversations
        override val allMessages: Flow<List<SmsMessage>> = flowOf(emptyList())
        override val contacts: StateFlow<List<ContactInfo>> = MutableStateFlow(emptyList())
        private val _permissions = MutableStateFlow(initialPermissions)
        override val permissions: StateFlow<PermissionSnapshot> = _permissions
        override val cellularStatus: StateFlow<CellularStatus> = MutableStateFlow(CellularStatus(CellularReadiness.READY))
        override val isLoading: StateFlow<Boolean> = MutableStateFlow(false)
        override val lastSyncError: StateFlow<String?> = MutableStateFlow(null)

        override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> = flowOf(emptyList())
        override fun findThreadIdForAddress(address: String): Long? = null
        override fun resolveContactForAddress(address: String): ContactInfo? = null
        override suspend fun refreshAll() {
            _permissions.value = nextPermissions
        }
        override suspend fun sendSms(address: String, body: String, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun sendMms(address: String, body: String, attachments: List<MessageAttachment>, existingThreadId: Long, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int?) = Result.success(Unit)
        override suspend fun markThreadAsRead(threadId: Long) {}
        override suspend fun deleteThread(threadId: Long): Boolean = true
        override suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long> = threadIds.toSet()
        override suspend fun deleteMessage(messageId: Long, localTag: String?, protocol: MessageProtocol): Boolean = true
        override suspend fun deleteMessages(messages: List<SmsMessage>): Int = messages.size
        override fun refreshPermissionSnapshot() {
            _permissions.value = nextPermissions
        }
        override fun refreshCellularStatus() {}
        override fun clearSyncError() {}
    }
}
