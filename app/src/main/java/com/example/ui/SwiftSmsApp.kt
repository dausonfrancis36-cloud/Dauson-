package com.example.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.di.AppContainer
import com.example.domain.model.BackupParseResult
import com.example.domain.model.RestorePreview
import com.example.platform.backup.SmsBackupManager
import com.example.platform.sms.DefaultSmsHelper
import kotlinx.coroutines.launch
import com.example.ui.components.EmptyStateView
import com.example.ui.components.UpdateAvailableDialog
import com.example.ui.screens.archived.ArchivedConversationsScreen
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.inbox.InboxScreen
import com.example.ui.screens.inbox.InboxViewModel
import com.example.ui.screens.newmessage.NewMessageScreen
import com.example.ui.screens.newmessage.NewMessageViewModel
import com.example.ui.screens.offline.OfflineGroupChatScreen
import com.example.ui.screens.offline.OfflineGroupChatViewModel
import com.example.ui.screens.search.SmartSearchScreen
import com.example.ui.screens.search.SmartSearchViewModel
import com.example.ui.screens.settings.SettingsSheet
import com.example.ui.screens.settings.SettingsTab
import com.example.ui.theme.SwiftSmsTheme

data class DeepLinkTarget(
    val address: String,
    val threadId: Long = -1L,
    val draftBody: String? = null
)

private object Routes {
    const val INBOX = "inbox"
    const val ARCHIVED = "archived"
    const val SEARCH = "search"
    const val NEW_MESSAGE = "new_message"
    const val OFFLINE_GROUPS = "offline_groups"
    const val CHAT = "chat?threadId={threadId}&address={address}&draft={draft}&highlight={highlight}"

    fun chatRoute(
        threadId: Long,
        address: String,
        draft: String? = null,
        highlightKey: String? = null
    ): String {
        val encodedAddr = Uri.encode(address)
        val encodedDraft = Uri.encode(draft.orEmpty())
        val encodedHighlight = Uri.encode(highlightKey.orEmpty())
        return "chat?threadId=$threadId&address=$encodedAddr&draft=$encodedDraft&highlight=$encodedHighlight"
    }
}

private sealed interface TabletDetailPane {
    data object None : TabletDetailPane
    data object NewMessage : TabletDetailPane
    data object OfflineGroups : TabletDetailPane
    data class Chat(
        val threadId: Long,
        val address: String,
        val draft: String? = null,
        val highlightMessageKey: String? = null
    ) : TabletDetailPane
}

private enum class TabletListPane {
    INBOX,
    SEARCH,
    ARCHIVED
}

@Composable
fun SwiftSmsApp(
    appContainer: AppContainer,
    deepLinkTarget: DeepLinkTarget?,
    onDeepLinkConsumed: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val inboxViewModel: InboxViewModel = viewModel(
        factory = InboxViewModel.Factory(
            smsRepository = appContainer.smsRepository,
            preferencesRepository = appContainer.userPreferencesRepository
        )
    )
    val inboxState by inboxViewModel.uiState.collectAsStateWithLifecycle()

    val coroutineScope = rememberCoroutineScope()
    var showSettingsSheet by remember { mutableStateOf(false) }
    var settingsInitialTab by remember { mutableStateOf(SettingsTab.GENERAL) }
    var backupRestoreBusy by remember { mutableStateOf(false) }
    var backupRestoreMessage by remember { mutableStateOf<String?>(null) }
    var backupRestoreIsError by remember { mutableStateOf(false) }
    var pendingRestorePreview by remember { mutableStateOf<RestorePreview?>(null) }

    val updateStatus by appContainer.appUpdateManager.status.collectAsStateWithLifecycle()
    var showUpdateDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        appContainer.appUpdateManager.checkForUpdates(force = false)
    }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            backupRestoreBusy = true
            backupRestoreMessage = null
            backupRestoreIsError = false
            val result = SmsBackupManager.exportToUri(
                context = context,
                destinationUri = uri,
                prefsRepository = appContainer.userPreferencesRepository
            )
            backupRestoreBusy = false
            result.onSuccess { summary ->
                val skippedNote = if (summary.skippedOversizedParts > 0) {
                    " (${summary.skippedOversizedParts} large/unreadable attachment(s) skipped)"
                } else {
                    ""
                }
                backupRestoreIsError = false
                backupRestoreMessage =
                    "Backup saved: ${summary.smsCount} SMS, ${summary.mmsCount} MMS, ${summary.conversationMetaCount} chat setting(s).$skippedNote"
            }.onFailure { error ->
                backupRestoreIsError = true
                backupRestoreMessage = error.localizedMessage ?: "Backup failed."
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            backupRestoreBusy = true
            backupRestoreMessage = null
            backupRestoreIsError = false
            when (val parsed = SmsBackupManager.parseFromUri(context, uri)) {
                is BackupParseResult.Error -> {
                    backupRestoreBusy = false
                    backupRestoreIsError = true
                    backupRestoreMessage = parsed.message
                }
                is BackupParseResult.Success -> {
                    val preview = SmsBackupManager.buildRestorePreview(context, parsed.bundle)
                    backupRestoreBusy = false
                    pendingRestorePreview = preview
                }
            }
        }
    }

    val coreSmsPermissions = remember {
        buildList {
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    val multiPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        inboxViewModel.onPermissionsUpdated()
    }

    val singlePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        inboxViewModel.onPermissionsUpdated()
    }

    val defaultSmsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        inboxViewModel.onPermissionsUpdated()
    }

    val openAppSettings = {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        runCatching { context.startActivity(intent) }
        Unit
    }

    val requestNotifications = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            singlePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            inboxViewModel.onPermissionsUpdated()
        }
    }

    val requestDefaultSms = {
        DefaultSmsHelper.createRequestDefaultSmsIntent(context)?.let { intent ->
            runCatching { defaultSmsLauncher.launch(intent) }
        }
        Unit
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                inboxViewModel.onPermissionsUpdated()
                appContainer.appUpdateManager.onAppResumed()
                coroutineScope.launch {
                    appContainer.appUpdateManager.checkForUpdates(force = false)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SwiftSmsTheme(
        themeMode = inboxState.themeMode,
        chatAppearance = inboxState.chatAppearance
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            val isExpandedLayout = maxWidth >= 840.dp

            if (isExpandedLayout) {
                var detailPane by remember { mutableStateOf<TabletDetailPane>(TabletDetailPane.None) }
                var listPane by remember { mutableStateOf(TabletListPane.INBOX) }

                LaunchedEffect(deepLinkTarget) {
                    if (deepLinkTarget != null) {
                        val resolvedThread = if (deepLinkTarget.threadId > 0L) {
                            deepLinkTarget.threadId
                        } else {
                            inboxViewModel.resolveThreadIdForAddress(deepLinkTarget.address)
                        }
                        detailPane = TabletDetailPane.Chat(
                            threadId = resolvedThread,
                            address = deepLinkTarget.address,
                            draft = deepLinkTarget.draftBody
                        )
                        onDeepLinkConsumed()
                    }
                }

                if (detailPane !is TabletDetailPane.None || listPane != TabletListPane.INBOX) {
                    BackHandler {
                        if (detailPane !is TabletDetailPane.None) {
                            detailPane = TabletDetailPane.None
                        } else {
                            inboxViewModel.clearSelection()
                            listPane = TabletListPane.INBOX
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxSize()) {
                    when (listPane) {
                        TabletListPane.SEARCH -> {
                            val searchViewModel: SmartSearchViewModel = viewModel(
                                factory = SmartSearchViewModel.Factory(
                                    smsRepository = appContainer.smsRepository,
                                    preferencesRepository = appContainer.userPreferencesRepository
                                )
                            )
                            val searchState by searchViewModel.uiState.collectAsStateWithLifecycle()

                            SmartSearchScreen(
                                uiState = searchState,
                                showBackButton = true,
                                onBackClick = { listPane = TabletListPane.INBOX },
                                onQueryChanged = searchViewModel::onQueryChanged,
                                onProtocolFilterSelected = searchViewModel::onProtocolFilterSelected,
                                onAttachmentFilterSelected = searchViewModel::onAttachmentFilterSelected,
                                onDateFilterSelected = searchViewModel::onDateFilterSelected,
                                onCustomDateRangeSelected = searchViewModel::onCustomDateRangeSelected,
                                onSortOrderSelected = searchViewModel::onSortOrderSelected,
                                onRetry = searchViewModel::retrySearch,
                                onResetFilters = searchViewModel::resetFilters,
                                onClearAll = searchViewModel::clearAll,
                                onCommitHistory = searchViewModel::commitCurrentQueryToHistory,
                                onApplyRecentSearch = searchViewModel::applyRecentSearch,
                                onRemoveRecentSearch = searchViewModel::removeRecentSearch,
                                onClearSearchHistory = searchViewModel::clearSearchHistory,
                                onResultClick = { res ->
                                    val tid = if (res.threadId > 0L) {
                                        res.threadId
                                    } else {
                                        searchViewModel.resolveThreadIdForAddress(res.address)
                                    }
                                    detailPane = TabletDetailPane.Chat(
                                        threadId = tid,
                                        address = res.address,
                                        highlightMessageKey = res.highlightKey
                                    )
                                },
                                onContactClick = { contact ->
                                    val tid = searchViewModel.resolveThreadIdForAddress(contact.phoneNumber)
                                    detailPane = TabletDetailPane.Chat(
                                        threadId = tid,
                                        address = contact.phoneNumber
                                    )
                                },
                                modifier = Modifier
                                    .width(400.dp)
                                    .fillMaxHeight()
                            )
                        }

                        TabletListPane.ARCHIVED -> {
                            ArchivedConversationsScreen(
                                uiState = inboxState,
                                events = inboxViewModel.events,
                                showBackButton = true,
                                onBackClick = {
                                    inboxViewModel.clearSelection()
                                    listPane = TabletListPane.INBOX
                                },
                                onConversationClick = { conv ->
                                    detailPane = TabletDetailPane.Chat(
                                        threadId = conv.threadId,
                                        address = conv.address
                                    )
                                },
                                onToggleSelect = inboxViewModel::toggleSelection,
                                onSelectAllArchived = inboxViewModel::selectAllArchived,
                                onClearSelection = inboxViewModel::clearSelection,
                                onRestoreConversations = inboxViewModel::restoreConversations,
                                onMarkConversationsRead = inboxViewModel::markConversationsAsRead,
                                onMarkConversationsUnread = inboxViewModel::markConversationsAsUnread,
                                onMuteConversations = inboxViewModel::muteConversations,
                                onUnmuteConversations = inboxViewModel::unmuteConversations,
                                onDeleteConversations = { targets ->
                                    inboxViewModel.deleteConversations(targets) { deletedIds ->
                                        val activeTid = (detailPane as? TabletDetailPane.Chat)?.threadId
                                        if (activeTid != null && activeTid in deletedIds) {
                                            detailPane = TabletDetailPane.None
                                        }
                                    }
                                },
                                onRequestDefaultSms = requestDefaultSms,
                                modifier = Modifier
                                    .width(380.dp)
                                    .fillMaxHeight()
                            )
                        }

                        TabletListPane.INBOX -> {
                            InboxScreen(
                                uiState = inboxState,
                                events = inboxViewModel.events,
                                selectedThreadId = (detailPane as? TabletDetailPane.Chat)?.threadId,
                                onSearchQueryChanged = inboxViewModel::onSearchQueryChanged,
                                onFilterSelected = inboxViewModel::onFilterSelected,
                                onConversationClick = { conv ->
                                    detailPane = TabletDetailPane.Chat(
                                        threadId = conv.threadId,
                                        address = conv.address
                                    )
                                },
                                onContactClick = { contact ->
                                    val tid = inboxViewModel.resolveThreadIdForAddress(contact.phoneNumber)
                                    detailPane = TabletDetailPane.Chat(
                                        threadId = tid,
                                        address = contact.phoneNumber
                                    )
                                },
                                onNewMessageClick = {
                                    detailPane = TabletDetailPane.NewMessage
                                },
                                onToggleSelect = inboxViewModel::toggleSelection,
                                onSelectAllVisible = inboxViewModel::selectAllVisibleInbox,
                                onClearSelection = inboxViewModel::clearSelection,
                                onTogglePin = inboxViewModel::togglePin,
                                onBulkPin = inboxViewModel::pinConversations,
                                onArchiveConversations = inboxViewModel::archiveConversations,
                                onMarkConversationsRead = inboxViewModel::markConversationsAsRead,
                                onMarkConversationsUnread = inboxViewModel::markConversationsAsUnread,
                                onMuteConversations = inboxViewModel::muteConversations,
                                onUnmuteConversations = inboxViewModel::unmuteConversations,
                                onDeleteConversations = { targets ->
                                    inboxViewModel.deleteConversations(targets) { deletedIds ->
                                        val activeTid = (detailPane as? TabletDetailPane.Chat)?.threadId
                                        if (activeTid != null && activeTid in deletedIds) {
                                            detailPane = TabletDetailPane.None
                                        }
                                    }
                                },
                                onOpenArchived = {
                                    inboxViewModel.clearSelection()
                                    listPane = TabletListPane.ARCHIVED
                                },
                                onDismissSyncError = inboxViewModel::dismissSyncError,
                                onRequestPermissions = { multiPermissionLauncher.launch(coreSmsPermissions) },
                                onOpenAppSettings = openAppSettings,
                                onRequestDefaultSms = requestDefaultSms,
                                onDismissDefaultSmsBanner = inboxViewModel::dismissDefaultSmsBanner,
                                onRequestNotifications = requestNotifications,
                                onDismissNotificationBanner = inboxViewModel::dismissNotificationBanner,
                                onOpenSettingsSheet = {
                                    settingsInitialTab = SettingsTab.GENERAL
                                    showSettingsSheet = true
                                },
                                onOpenSmartSearch = {
                                    inboxViewModel.clearSelection()
                                    listPane = TabletListPane.SEARCH
                                },
                                onOpenOfflineGroups = {
                                    inboxViewModel.clearSelection()
                                    detailPane = TabletDetailPane.OfflineGroups
                                },
                                updateStatus = updateStatus,
                                onUpdateIndicatorClick = { showUpdateDialog = true },
                                modifier = Modifier
                                    .width(380.dp)
                                    .fillMaxHeight()
                            )
                        }
                    }

                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        when (val pane = detailPane) {
                            TabletDetailPane.None -> {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    EmptyStateView(
                                        title = "Select a conversation",
                                        subtitle = "Choose a thread on the left or start a new offline SMS message.",
                                        actionLabel = stringResource(R.string.new_message),
                                        onActionClick = { detailPane = TabletDetailPane.NewMessage }
                                    )
                                }
                            }

                            TabletDetailPane.NewMessage -> {
                                val newMessageViewModel: NewMessageViewModel = viewModel(
                                    factory = NewMessageViewModel.Factory(appContainer.smsRepository)
                                )
                                val newMessageState by newMessageViewModel.uiState.collectAsStateWithLifecycle()

                                NewMessageScreen(
                                    uiState = newMessageState,
                                    onQueryChanged = newMessageViewModel::onQueryChanged,
                                    onRecipientSelected = { address ->
                                        val tid = newMessageViewModel.findExistingThreadId(address)
                                        detailPane = TabletDetailPane.Chat(
                                            threadId = tid,
                                            address = address
                                        )
                                    },
                                    onRequestContactsPermission = {
                                        singlePermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                                    },
                                    onBackClick = { detailPane = TabletDetailPane.None }
                                )
                            }

                            TabletDetailPane.OfflineGroups -> {
                                BackHandler {
                                    detailPane = TabletDetailPane.None
                                }
                                val offlineVm: OfflineGroupChatViewModel = viewModel(
                                    key = "tablet_offline_groups",
                                    factory = OfflineGroupChatViewModel.Factory(
                                        store = appContainer.offlineGroupStore,
                                        wifiDirectManager = appContainer.wifiDirectGroupManager
                                    )
                                )
                                val offlineState by offlineVm.uiState.collectAsStateWithLifecycle()
                                OfflineGroupChatScreen(
                                    uiState = offlineState,
                                    events = offlineVm.events,
                                    showBackButton = false,
                                    onBackClick = { detailPane = TabletDetailPane.None },
                                    onRefreshCompatibility = offlineVm::refreshCompatibility,
                                    onSelectGroup = offlineVm::selectGroup,
                                    onCreateGroup = offlineVm::createGroup,
                                    onAddParticipant = offlineVm::addParticipantToSelectedGroup,
                                    onHostGroup = offlineVm::hostSelectedGroup,
                                    onDiscoverPeers = offlineVm::discoverNearbyPeers,
                                    onConnectPeer = offlineVm::connectToPeer,
                                    onDisconnect = offlineVm::disconnect,
                                    onInputChanged = offlineVm::onInputChanged,
                                    onSendMessage = offlineVm::sendMessage,
                                    onDeleteGroup = offlineVm::deleteSelectedGroup
                                )
                            }

                            is TabletDetailPane.Chat -> {
                                val chatViewModel: ChatViewModel = viewModel(
                                    key = "tablet_chat_${pane.threadId}_${pane.address}",
                                    factory = ChatViewModel.Factory(
                                        threadId = pane.threadId,
                                        address = pane.address,
                                        initialDraft = pane.draft,
                                        smsRepository = appContainer.smsRepository,
                                        preferencesRepository = appContainer.userPreferencesRepository,
                                        scheduledMessageStore = appContainer.scheduledMessageStore,
                                        scheduledSmsScheduler = appContainer.scheduledSmsScheduler
                                    )
                                )
                                val chatState by chatViewModel.uiState.collectAsStateWithLifecycle()

                                ChatScreen(
                                    uiState = chatState,
                                    events = chatViewModel.events,
                                    showBackButton = false,
                                    onBackClick = { detailPane = TabletDetailPane.None },
                                    onInputChanged = chatViewModel::onInputTextChanged,
                                    onSimSelected = chatViewModel::onSimSelected,
                                    onSendClick = chatViewModel::sendMessage,
                                    onRetryMessage = chatViewModel::retryMessage,
                                    onDeleteMessage = chatViewModel::deleteMessage,
                                    onDeleteConversation = {
                                        chatViewModel.deleteConversation {
                                            detailPane = TabletDetailPane.None
                                        }
                                    },
                                    onRequestDefaultSms = requestDefaultSms,
                                    onTogglePin = chatViewModel::togglePin,
                                    onToggleArchive = chatViewModel::toggleArchive,
                                    onMuteConversation = chatViewModel::muteConversation,
                                    onUnmuteConversation = chatViewModel::unmuteConversation,
                                    onMarkAsUnread = {
                                        chatViewModel.markAsUnread {
                                            detailPane = TabletDetailPane.None
                                        }
                                    },
                                    onOpenThemeSettings = {
                                        settingsInitialTab = SettingsTab.THEME_GALLERY
                                        showSettingsSheet = true
                                    },
                                    onAddAttachment = chatViewModel::addAttachment,
                                    onRemoveAttachment = chatViewModel::removeAttachment,
                                    onAttachmentEvent = chatViewModel::notifyEvent,
                                    onEnterMessageSelection = chatViewModel::enterMessageSelection,
                                    onToggleMessageSelection = chatViewModel::toggleMessageSelection,
                                    onSelectAllMessages = chatViewModel::selectAllMessages,
                                    onClearMessageSelection = chatViewModel::clearMessageSelection,
                                    onDeleteSelectedMessages = chatViewModel::deleteSelectedMessages,
                                    onToggleReaction = chatViewModel::toggleReaction,
                                    onRemoveReaction = chatViewModel::removeReaction,
                                    onStartReply = chatViewModel::startReplyToMessage,
                                    onCancelReply = chatViewModel::cancelReply,
                                    onScheduleMessage = chatViewModel::scheduleMessage,
                                    onCancelScheduledMessage = chatViewModel::cancelScheduledMessage,
                                    onRetryScheduledMessage = chatViewModel::retryScheduledMessage,
                                    highlightMessageKey = pane.highlightMessageKey
                                )
                            }
                        }
                    }
                }
            } else {
                val navController = rememberNavController()

                LaunchedEffect(deepLinkTarget) {
                    if (deepLinkTarget != null) {
                        val resolvedThread = if (deepLinkTarget.threadId > 0L) {
                            deepLinkTarget.threadId
                        } else {
                            inboxViewModel.resolveThreadIdForAddress(deepLinkTarget.address)
                        }
                        navController.navigate(
                            Routes.chatRoute(
                                threadId = resolvedThread,
                                address = deepLinkTarget.address,
                                draft = deepLinkTarget.draftBody
                            )
                        ) {
                            popUpTo(Routes.INBOX) { inclusive = false }
                            launchSingleTop = true
                        }
                        onDeepLinkConsumed()
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = Routes.INBOX,
                    enterTransition = {
                        slideIntoContainer(
                            AnimatedContentTransitionScope.SlideDirection.Start,
                            animationSpec = tween(240)
                        )
                    },
                    exitTransition = {
                        slideOutOfContainer(
                            AnimatedContentTransitionScope.SlideDirection.Start,
                            animationSpec = tween(240)
                        )
                    },
                    popEnterTransition = {
                        slideIntoContainer(
                            AnimatedContentTransitionScope.SlideDirection.End,
                            animationSpec = tween(240)
                        )
                    },
                    popExitTransition = {
                        slideOutOfContainer(
                            AnimatedContentTransitionScope.SlideDirection.End,
                            animationSpec = tween(240)
                        )
                    }
                ) {
                    composable(Routes.INBOX) {
                        InboxScreen(
                            uiState = inboxState,
                            events = inboxViewModel.events,
                            selectedThreadId = null,
                            onSearchQueryChanged = inboxViewModel::onSearchQueryChanged,
                            onFilterSelected = inboxViewModel::onFilterSelected,
                            onConversationClick = { conv ->
                                navController.navigate(
                                    Routes.chatRoute(conv.threadId, conv.address)
                                )
                            },
                            onContactClick = { contact ->
                                val tid = inboxViewModel.resolveThreadIdForAddress(contact.phoneNumber)
                                navController.navigate(
                                    Routes.chatRoute(tid, contact.phoneNumber)
                                )
                            },
                            onNewMessageClick = {
                                navController.navigate(Routes.NEW_MESSAGE)
                            },
                            onToggleSelect = inboxViewModel::toggleSelection,
                            onSelectAllVisible = inboxViewModel::selectAllVisibleInbox,
                            onClearSelection = inboxViewModel::clearSelection,
                            onTogglePin = inboxViewModel::togglePin,
                            onBulkPin = inboxViewModel::pinConversations,
                            onArchiveConversations = inboxViewModel::archiveConversations,
                            onMarkConversationsRead = inboxViewModel::markConversationsAsRead,
                            onMarkConversationsUnread = inboxViewModel::markConversationsAsUnread,
                            onMuteConversations = inboxViewModel::muteConversations,
                            onUnmuteConversations = inboxViewModel::unmuteConversations,
                            onDeleteConversations = { targets ->
                                inboxViewModel.deleteConversations(targets)
                            },
                            onOpenArchived = {
                                inboxViewModel.clearSelection()
                                navController.navigate(Routes.ARCHIVED)
                            },
                            onDismissSyncError = inboxViewModel::dismissSyncError,
                            onRequestPermissions = { multiPermissionLauncher.launch(coreSmsPermissions) },
                            onOpenAppSettings = openAppSettings,
                            onRequestDefaultSms = requestDefaultSms,
                            onDismissDefaultSmsBanner = inboxViewModel::dismissDefaultSmsBanner,
                            onRequestNotifications = requestNotifications,
                            onDismissNotificationBanner = inboxViewModel::dismissNotificationBanner,
                            onOpenSettingsSheet = {
                                settingsInitialTab = SettingsTab.GENERAL
                                showSettingsSheet = true
                            },
                            onOpenSmartSearch = {
                                inboxViewModel.clearSelection()
                                navController.navigate(Routes.SEARCH)
                            },
                            onOpenOfflineGroups = {
                                inboxViewModel.clearSelection()
                                navController.navigate(Routes.OFFLINE_GROUPS)
                            },
                            updateStatus = updateStatus,
                            onUpdateIndicatorClick = { showUpdateDialog = true }
                        )
                    }

                    composable(Routes.OFFLINE_GROUPS) {
                        val offlineVm: OfflineGroupChatViewModel = viewModel(
                            key = "phone_offline_groups",
                            factory = OfflineGroupChatViewModel.Factory(
                                store = appContainer.offlineGroupStore,
                                wifiDirectManager = appContainer.wifiDirectGroupManager
                            )
                        )
                        val offlineState by offlineVm.uiState.collectAsStateWithLifecycle()
                        OfflineGroupChatScreen(
                            uiState = offlineState,
                            events = offlineVm.events,
                            showBackButton = true,
                            onBackClick = { navController.popBackStack() },
                            onRefreshCompatibility = offlineVm::refreshCompatibility,
                            onSelectGroup = offlineVm::selectGroup,
                            onCreateGroup = offlineVm::createGroup,
                            onAddParticipant = offlineVm::addParticipantToSelectedGroup,
                            onHostGroup = offlineVm::hostSelectedGroup,
                            onDiscoverPeers = offlineVm::discoverNearbyPeers,
                            onConnectPeer = offlineVm::connectToPeer,
                            onDisconnect = offlineVm::disconnect,
                            onInputChanged = offlineVm::onInputChanged,
                            onSendMessage = offlineVm::sendMessage,
                            onDeleteGroup = offlineVm::deleteSelectedGroup
                        )
                    }

                    composable(Routes.ARCHIVED) {
                        ArchivedConversationsScreen(
                            uiState = inboxState,
                            events = inboxViewModel.events,
                            showBackButton = true,
                            onBackClick = {
                                inboxViewModel.clearSelection()
                                navController.popBackStack()
                            },
                            onConversationClick = { conv ->
                                navController.navigate(
                                    Routes.chatRoute(conv.threadId, conv.address)
                                )
                            },
                            onToggleSelect = inboxViewModel::toggleSelection,
                            onSelectAllArchived = inboxViewModel::selectAllArchived,
                            onClearSelection = inboxViewModel::clearSelection,
                            onRestoreConversations = inboxViewModel::restoreConversations,
                            onMarkConversationsRead = inboxViewModel::markConversationsAsRead,
                            onMarkConversationsUnread = inboxViewModel::markConversationsAsUnread,
                            onMuteConversations = inboxViewModel::muteConversations,
                            onUnmuteConversations = inboxViewModel::unmuteConversations,
                            onDeleteConversations = { targets ->
                                inboxViewModel.deleteConversations(targets)
                            },
                            onRequestDefaultSms = requestDefaultSms
                        )
                    }

                    composable(Routes.SEARCH) {
                        val searchViewModel: SmartSearchViewModel = viewModel(
                            factory = SmartSearchViewModel.Factory(
                                smsRepository = appContainer.smsRepository,
                                preferencesRepository = appContainer.userPreferencesRepository
                            )
                        )
                        val searchState by searchViewModel.uiState.collectAsStateWithLifecycle()

                        SmartSearchScreen(
                            uiState = searchState,
                            showBackButton = true,
                            onBackClick = { navController.popBackStack() },
                            onQueryChanged = searchViewModel::onQueryChanged,
                            onProtocolFilterSelected = searchViewModel::onProtocolFilterSelected,
                            onAttachmentFilterSelected = searchViewModel::onAttachmentFilterSelected,
                            onDateFilterSelected = searchViewModel::onDateFilterSelected,
                            onCustomDateRangeSelected = searchViewModel::onCustomDateRangeSelected,
                            onSortOrderSelected = searchViewModel::onSortOrderSelected,
                            onRetry = searchViewModel::retrySearch,
                            onResetFilters = searchViewModel::resetFilters,
                            onClearAll = searchViewModel::clearAll,
                            onCommitHistory = searchViewModel::commitCurrentQueryToHistory,
                            onApplyRecentSearch = searchViewModel::applyRecentSearch,
                            onRemoveRecentSearch = searchViewModel::removeRecentSearch,
                            onClearSearchHistory = searchViewModel::clearSearchHistory,
                            onResultClick = { res ->
                                val tid = if (res.threadId > 0L) {
                                    res.threadId
                                } else {
                                    searchViewModel.resolveThreadIdForAddress(res.address)
                                }
                                navController.navigate(
                                    Routes.chatRoute(
                                        threadId = tid,
                                        address = res.address,
                                        highlightKey = res.highlightKey
                                    )
                                )
                            },
                            onContactClick = { contact ->
                                val tid = searchViewModel.resolveThreadIdForAddress(contact.phoneNumber)
                                navController.navigate(
                                    Routes.chatRoute(tid, contact.phoneNumber)
                                )
                            }
                        )
                    }

                    composable(Routes.NEW_MESSAGE) {
                        val newMessageViewModel: NewMessageViewModel = viewModel(
                            factory = NewMessageViewModel.Factory(appContainer.smsRepository)
                        )
                        val newMessageState by newMessageViewModel.uiState.collectAsStateWithLifecycle()

                        NewMessageScreen(
                            uiState = newMessageState,
                            onQueryChanged = newMessageViewModel::onQueryChanged,
                            onRecipientSelected = { address ->
                                val tid = newMessageViewModel.findExistingThreadId(address)
                                navController.navigate(Routes.chatRoute(tid, address)) {
                                    popUpTo(Routes.INBOX)
                                }
                            },
                            onRequestContactsPermission = {
                                singlePermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                            },
                            onBackClick = { navController.popBackStack() }
                        )
                    }

                    composable(
                        route = Routes.CHAT,
                        arguments = listOf(
                            navArgument("threadId") {
                                type = NavType.LongType
                                defaultValue = -1L
                            },
                            navArgument("address") {
                                type = NavType.StringType
                                defaultValue = ""
                            },
                            navArgument("draft") {
                                type = NavType.StringType
                                defaultValue = ""
                            },
                            navArgument("highlight") {
                                type = NavType.StringType
                                defaultValue = ""
                            }
                        )
                    ) { backStackEntry ->
                        val threadId = backStackEntry.arguments?.getLong("threadId") ?: -1L
                        val rawAddress = backStackEntry.arguments?.getString("address").orEmpty()
                        val address = Uri.decode(rawAddress)
                        val rawDraft = backStackEntry.arguments?.getString("draft").orEmpty()
                        val draft = Uri.decode(rawDraft).takeIf { it.isNotEmpty() }
                        val rawHighlight = backStackEntry.arguments?.getString("highlight").orEmpty()
                        val highlightKey = Uri.decode(rawHighlight).takeIf { it.isNotEmpty() }

                        val chatViewModel: ChatViewModel = viewModel(
                            key = "phone_chat_${threadId}_${address}",
                            factory = ChatViewModel.Factory(
                                threadId = threadId,
                                address = address,
                                initialDraft = draft,
                                smsRepository = appContainer.smsRepository,
                                preferencesRepository = appContainer.userPreferencesRepository,
                                scheduledMessageStore = appContainer.scheduledMessageStore,
                                scheduledSmsScheduler = appContainer.scheduledSmsScheduler
                            )
                        )
                        val chatState by chatViewModel.uiState.collectAsStateWithLifecycle()

                        ChatScreen(
                            uiState = chatState,
                            events = chatViewModel.events,
                            showBackButton = true,
                            onBackClick = { navController.popBackStack() },
                            onInputChanged = chatViewModel::onInputTextChanged,
                            onSimSelected = chatViewModel::onSimSelected,
                            onSendClick = chatViewModel::sendMessage,
                            onRetryMessage = chatViewModel::retryMessage,
                            onDeleteMessage = chatViewModel::deleteMessage,
                            onDeleteConversation = {
                                chatViewModel.deleteConversation {
                                    navController.popBackStack()
                                }
                            },
                            onRequestDefaultSms = requestDefaultSms,
                            onTogglePin = chatViewModel::togglePin,
                            onToggleArchive = chatViewModel::toggleArchive,
                            onMuteConversation = chatViewModel::muteConversation,
                            onUnmuteConversation = chatViewModel::unmuteConversation,
                            onMarkAsUnread = {
                                chatViewModel.markAsUnread {
                                    navController.popBackStack()
                                }
                            },
                            onOpenThemeSettings = {
                                settingsInitialTab = SettingsTab.THEME_GALLERY
                                showSettingsSheet = true
                            },
                            onAddAttachment = chatViewModel::addAttachment,
                            onRemoveAttachment = chatViewModel::removeAttachment,
                            onAttachmentEvent = chatViewModel::notifyEvent,
                            onEnterMessageSelection = chatViewModel::enterMessageSelection,
                            onToggleMessageSelection = chatViewModel::toggleMessageSelection,
                            onSelectAllMessages = chatViewModel::selectAllMessages,
                            onClearMessageSelection = chatViewModel::clearMessageSelection,
                            onDeleteSelectedMessages = chatViewModel::deleteSelectedMessages,
                            onToggleReaction = chatViewModel::toggleReaction,
                            onRemoveReaction = chatViewModel::removeReaction,
                            onStartReply = chatViewModel::startReplyToMessage,
                            onCancelReply = chatViewModel::cancelReply,
                            onScheduleMessage = chatViewModel::scheduleMessage,
                            onCancelScheduledMessage = chatViewModel::cancelScheduledMessage,
                            onRetryScheduledMessage = chatViewModel::retryScheduledMessage,
                            highlightMessageKey = highlightKey
                        )
                    }
                }
            }

            if (showSettingsSheet) {
                SettingsSheet(
                    themeMode = inboxState.themeMode,
                    chatAppearance = inboxState.chatAppearance,
                    permissions = inboxState.permissions,
                    initialTab = settingsInitialTab,
                    onThemeModeSelected = inboxViewModel::setThemeMode,
                    onApplyChatAppearance = inboxViewModel::setChatAppearance,
                    onRequestDefaultSms = {
                        showSettingsSheet = false
                        requestDefaultSms()
                    },
                    onRequestSmsPermissions = {
                        showSettingsSheet = false
                        multiPermissionLauncher.launch(coreSmsPermissions)
                    },
                    onRequestNotificationPermission = {
                        showSettingsSheet = false
                        requestNotifications()
                    },
                    onRequestContactsPermission = {
                        showSettingsSheet = false
                        singlePermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    },
                    onRequestPhoneStatePermission = {
                        showSettingsSheet = false
                        singlePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                    },
                    onCreateBackup = {
                        backupRestoreMessage = null
                        backupRestoreIsError = false
                        createBackupLauncher.launch(SmsBackupManager.suggestedBackupFileName())
                    },
                    onPickRestoreBackup = {
                        backupRestoreMessage = null
                        backupRestoreIsError = false
                        openBackupLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                    backupRestoreBusy = backupRestoreBusy,
                    backupRestoreMessage = backupRestoreMessage,
                    backupRestoreIsError = backupRestoreIsError,
                    pendingRestorePreview = pendingRestorePreview,
                    onConfirmRestore = {
                        val preview = pendingRestorePreview ?: return@SettingsSheet
                        pendingRestorePreview = null
                        coroutineScope.launch {
                            backupRestoreBusy = true
                            backupRestoreMessage = null
                            backupRestoreIsError = false
                            val result = SmsBackupManager.restoreFromBundle(
                                context = context,
                                bundle = preview.bundle,
                                prefsRepository = appContainer.userPreferencesRepository
                            )
                            backupRestoreBusy = false
                            result.onSuccess { res ->
                                val skippedTotal = res.skippedDuplicateSms + res.skippedDuplicateMms
                                val warn = res.warningMessage?.let { " $it" }.orEmpty()
                                backupRestoreIsError = res.failedCount > 0 && res.restoredSms == 0 && res.restoredMms == 0
                                backupRestoreMessage =
                                    "Restore complete: ${res.restoredSms} SMS and ${res.restoredMms} MMS added, $skippedTotal duplicate(s) skipped, ${res.restoredConversationPrefs} chat setting(s) merged.$warn"
                            }.onFailure { error ->
                                backupRestoreIsError = true
                                backupRestoreMessage = error.localizedMessage ?: "Restore failed."
                            }
                        }
                    },
                    onDismissRestorePreview = { pendingRestorePreview = null },
                    updateStatus = updateStatus,
                    onCheckForUpdates = {
                        coroutineScope.launch {
                            val result = appContainer.appUpdateManager.checkForUpdates(force = true)
                            if (result is com.example.domain.model.UpdateCheckResult.Available) {
                                showSettingsSheet = false
                                showUpdateDialog = true
                            }
                        }
                    },
                    onOpenUpdateDialog = {
                        showSettingsSheet = false
                        showUpdateDialog = true
                    },
                    onDismiss = {
                        pendingRestorePreview = null
                        showSettingsSheet = false
                    }
                )
            }

            if (showUpdateDialog && updateStatus.activeRelease != null) {
                UpdateAvailableDialog(
                    installedVersionName = appContainer.appUpdateManager.installedVersionName,
                    updateStatus = updateStatus,
                    onDownloadClick = { release ->
                        coroutineScope.launch {
                            appContainer.appUpdateManager.downloadAndVerifyUpdate(release)
                        }
                    },
                    onCancelDownloadClick = {
                        appContainer.appUpdateManager.cancelDownload()
                    },
                    onInstallClick = {
                        val ready = updateStatus as? com.example.domain.model.UpdateStatus.ReadyToInstall
                            ?: return@UpdateAvailableDialog
                        appContainer.appUpdateManager.launchInstaller(ready.release, ready.verifiedInfo)
                    },
                    onGrantInstallPermissionClick = {
                        appContainer.appUpdateManager.createUnknownSourcesPermissionIntent()?.let { intent ->
                            runCatching { context.startActivity(intent) }
                        }
                    },
                    onDismiss = { showUpdateDialog = false }
                )
            }
        }
    }
}
