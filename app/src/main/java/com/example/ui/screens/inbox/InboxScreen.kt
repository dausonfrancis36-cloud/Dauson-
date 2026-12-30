package com.example.ui.screens.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.CellularReadiness
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.MuteDurationOption
import com.example.domain.model.UpdateStatus
import com.example.ui.components.AvatarBadge
import com.example.ui.components.CellularWarningBanner
import com.example.ui.components.ConversationListItem
import com.example.ui.components.DefaultSmsBanner
import com.example.ui.components.DeleteConversationDialog
import com.example.ui.components.EmptyStateView
import com.example.ui.components.MuteConversationDialog
import com.example.ui.components.NotificationPermissionBanner
import com.example.ui.components.PermissionGateView
import com.example.ui.components.UpdateAvailableIndicator
import com.example.ui.util.ClipboardHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

@Composable
fun InboxScreen(
    uiState: InboxUiState,
    events: Flow<String> = emptyFlow(),
    selectedThreadId: Long?,
    onSearchQueryChanged: (String) -> Unit,
    onFilterSelected: (InboxFilter) -> Unit,
    onConversationClick: (Conversation) -> Unit,
    onContactClick: (ContactInfo) -> Unit,
    onNewMessageClick: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAllVisible: () -> Unit,
    onClearSelection: () -> Unit,
    onTogglePin: (Conversation) -> Unit,
    onBulkPin: (Set<String>, Boolean) -> Unit,
    onArchiveConversations: (Set<String>) -> Unit,
    onMarkConversationsRead: (List<Conversation>) -> Unit,
    onMarkConversationsUnread: (Set<String>) -> Unit,
    onMuteConversations: (Set<String>, MuteDurationOption) -> Unit,
    onUnmuteConversations: (Set<String>) -> Unit,
    onDeleteConversations: (List<Conversation>) -> Unit,
    onOpenArchived: () -> Unit,
    onDismissSyncError: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRequestDefaultSms: () -> Unit,
    onDismissDefaultSmsBanner: () -> Unit,
    onRequestNotifications: () -> Unit = {},
    onDismissNotificationBanner: () -> Unit = {},
    onOpenSettingsSheet: () -> Unit,
    onOpenSmartSearch: () -> Unit = {},
    onOpenOfflineGroups: () -> Unit = {},
    updateStatus: UpdateStatus = UpdateStatus.Idle,
    onUpdateIndicatorClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val selectedInboxConversations = remember(uiState.conversations, uiState.selectedKeys) {
        uiState.conversations.filter { it.conversationKey in uiState.selectedKeys }
    }
    val inSelectionMode = selectedInboxConversations.isNotEmpty()

    var pendingDeleteTargets by remember { mutableStateOf<List<Conversation>?>(null) }
    var pendingMuteTargetKeys by remember { mutableStateOf<Pair<String, Set<String>>?>(null) }
    var showBulkMenu by remember { mutableStateOf(false) }

    BackHandler(enabled = inSelectionMode) {
        onClearSelection()
    }

    LaunchedEffect(events) {
        events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    pendingDeleteTargets?.let { targets ->
        val title = if (targets.size == 1) targets.first().displayTitle else "${targets.size} conversations"
        DeleteConversationDialog(
            conversationTitle = title,
            selectedCount = targets.size,
            isDefaultSmsApp = uiState.permissions.isDefaultSmsApp,
            onConfirm = {
                pendingDeleteTargets = null
                onDeleteConversations(targets)
            },
            onRequestDefaultSms = onRequestDefaultSms,
            onDismiss = { pendingDeleteTargets = null }
        )
    }

    pendingMuteTargetKeys?.let { (label, keys) ->
        MuteConversationDialog(
            title = label,
            onSelectDuration = { option ->
                pendingMuteTargetKeys = null
                onMuteConversations(keys, option)
            },
            onDismiss = { pendingMuteTargetKeys = null }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        },
        floatingActionButton = {
            if (uiState.permissions.hasCoreSmsPermissions && !inSelectionMode) {
                ExtendedFloatingActionButton(
                    onClick = onNewMessageClick,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .navigationBarsPadding()
                        .testTag("new_message_fab"),
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.new_message)
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(R.string.new_message),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
        ) {
            if (inSelectionMode) {
                val allPinned = selectedInboxConversations.all { it.isPinned }
                val allMuted = selectedInboxConversations.all { it.isMuted }
                val anyUnread = selectedInboxConversations.any { it.hasUnread }
                val keys = selectedInboxConversations.map { it.conversationKey }.toSet()

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onClearSelection,
                            modifier = Modifier.testTag("inbox_selection_close")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel selection"
                            )
                        }
                        Text(
                            text = "${selectedInboxConversations.size} selected",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("inbox_selected_count"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(
                            onClick = { onBulkPin(keys, !allPinned) },
                            modifier = Modifier.testTag("inbox_bulk_pin")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PushPin,
                                contentDescription = if (allPinned) "Unpin" else "Pin to top",
                                tint = if (allPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = { onArchiveConversations(keys) },
                            modifier = Modifier.testTag("inbox_bulk_archive")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Archive,
                                contentDescription = "Archive selected"
                            )
                        }
                        IconButton(
                            onClick = {
                                if (allMuted) {
                                    onUnmuteConversations(keys)
                                } else {
                                    pendingMuteTargetKeys = "${selectedInboxConversations.size} conversations" to keys
                                }
                            },
                            modifier = Modifier.testTag("inbox_bulk_mute")
                        ) {
                            Icon(
                                imageVector = if (allMuted) {
                                    Icons.Outlined.NotificationsActive
                                } else {
                                    Icons.Outlined.NotificationsOff
                                },
                                contentDescription = if (allMuted) "Unmute" else "Mute"
                            )
                        }
                        IconButton(
                            onClick = { pendingDeleteTargets = selectedInboxConversations },
                            modifier = Modifier.testTag("inbox_bulk_delete")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Delete selected",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { showBulkMenu = true },
                                modifier = Modifier.testTag("inbox_bulk_more")
                            ) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "More bulk actions")
                            }
                            DropdownMenu(
                                expanded = showBulkMenu,
                                onDismissRequest = { showBulkMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Select all") },
                                    leadingIcon = { Icon(Icons.Outlined.SelectAll, null) },
                                    modifier = Modifier.testTag("inbox_select_all"),
                                    onClick = {
                                        showBulkMenu = false
                                        onSelectAllVisible()
                                    }
                                )
                                if (anyUnread) {
                                    DropdownMenuItem(
                                        text = { Text("Mark as read") },
                                        leadingIcon = { Icon(Icons.Outlined.MarkChatRead, null) },
                                        onClick = {
                                            showBulkMenu = false
                                            onMarkConversationsRead(selectedInboxConversations)
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Mark as unread") },
                                    leadingIcon = { Icon(Icons.Outlined.MarkChatUnread, null) },
                                    onClick = {
                                        showBulkMenu = false
                                        onMarkConversationsUnread(keys)
                                    }
                                )
                                if (selectedInboxConversations.size == 1) {
                                    val single = selectedInboxConversations.first()
                                    DropdownMenuItem(
                                        text = { Text("Copy number") },
                                        leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                                        onClick = {
                                            showBulkMenu = false
                                            ClipboardHelper.copyText(
                                                context = context,
                                                label = "Phone number",
                                                text = single.formattedAddress
                                            )
                                            onClearSelection()
                                            scope.launch {
                                                snackbarHostState.showSnackbar("Copied ${single.formattedAddress}")
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Top Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.dauson_sms_logo),
                            contentDescription = stringResource(R.string.dauson_logo_cd),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .testTag("inbox_brand_logo")
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (uiState.permissions.hasCoreSmsPermissions) {
                                val subtitle = when {
                                    uiState.totalUnreadCount > 0 -> "${uiState.totalUnreadCount} unread · Offline SMS"
                                    else -> "Offline SMS ready"
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (uiState.totalUnreadCount > 0) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            if (updateStatus.showsAvailableIndicator) {
                                UpdateAvailableIndicator(
                                    updateStatus = updateStatus,
                                    onClick = onUpdateIndicatorClick
                                )
                            }
                        }
                    }

                    if (uiState.permissions.hasCoreSmsPermissions) {
                        IconButton(
                            onClick = onOpenArchived,
                            modifier = Modifier.testTag("inbox_archived_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Archive,
                                contentDescription = "Archived conversations",
                                tint = if (uiState.archivedCount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    IconButton(
                        onClick = onOpenOfflineGroups,
                        modifier = Modifier.testTag("inbox_offline_groups_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiTethering,
                            contentDescription = "Offline group chat",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = onOpenSettingsSheet,
                        modifier = Modifier.testTag("settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.settings_title),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!uiState.permissions.hasCoreSmsPermissions) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    PermissionGateView(
                        isDefaultSmsApp = uiState.permissions.isDefaultSmsApp,
                        onRequestPermissions = onRequestPermissions,
                        onRequestDefaultSms = onRequestDefaultSms,
                        onOpenSettings = onOpenAppSettings
                    )
                }
                return@Scaffold
            }

            // Smart Search Launch Bar
            InboxSearchBar(
                query = uiState.searchQuery,
                onQueryChange = onSearchQueryChanged,
                onOpenSmartSearch = onOpenSmartSearch,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )

            // Filter Chips Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = uiState.filter == InboxFilter.ALL,
                    onClick = { onFilterSelected(InboxFilter.ALL) },
                    label = { Text(stringResource(R.string.filter_all)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.testTag("filter_all_chip")
                )

                FilterChip(
                    selected = uiState.filter == InboxFilter.UNREAD,
                    onClick = { onFilterSelected(InboxFilter.UNREAD) },
                    label = {
                        val label = if (uiState.totalUnreadCount > 0) {
                            "${stringResource(R.string.filter_unread)} (${uiState.totalUnreadCount})"
                        } else {
                            stringResource(R.string.filter_unread)
                        }
                        Text(label)
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.testTag("filter_unread_chip")
                )
            }

            AnimatedVisibility(
                visible = uiState.isLoading && uiState.conversations.isEmpty(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            val syncError = uiState.syncError
            if (!syncError.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = syncError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissSyncError) {
                            Text("Dismiss")
                        }
                    }
                }
            }

            val hasContent = uiState.conversations.isNotEmpty() || uiState.matchingContacts.isNotEmpty()

            if (!hasContent && !uiState.isLoading) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 96.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (uiState.cellularStatus.readiness != CellularReadiness.READY) {
                        item(key = "cellular_warning") {
                            CellularWarningBanner(cellularStatus = uiState.cellularStatus)
                        }
                    }
                    if (uiState.showDefaultSmsBanner) {
                        item(key = "default_sms_banner") {
                            DefaultSmsBanner(
                                onSetDefaultClick = onRequestDefaultSms,
                                onDismissClick = onDismissDefaultSmsBanner
                            )
                        }
                    }
                    if (uiState.showNotificationBanner) {
                        item(key = "notification_permission_banner") {
                            NotificationPermissionBanner(
                                onAllowClick = onRequestNotifications,
                                onDismissClick = onDismissNotificationBanner
                            )
                        }
                    }
                    if (uiState.archivedCount > 0) {
                        item(key = "archived_entry_row") {
                            ArchivedEntryRow(
                                archivedCount = uiState.archivedCount,
                                onClick = onOpenArchived
                            )
                        }
                    }
                    item(key = "empty_state") {
                        val isSearching = uiState.searchQuery.isNotBlank() || uiState.filter == InboxFilter.UNREAD
                        EmptyStateView(
                            title = if (isSearching) {
                                stringResource(R.string.empty_search_title)
                            } else {
                                stringResource(R.string.empty_inbox_title)
                            },
                            subtitle = if (isSearching) {
                                stringResource(R.string.empty_search_subtitle)
                            } else {
                                stringResource(R.string.empty_inbox_subtitle)
                            },
                            actionLabel = if (isSearching) {
                                "Show all messages"
                            } else {
                                stringResource(R.string.new_message)
                            },
                            onActionClick = {
                                if (isSearching) {
                                    onSearchQueryChanged("")
                                    onFilterSelected(InboxFilter.ALL)
                                } else {
                                    onNewMessageClick()
                                }
                            }
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("conversations_list"),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 6.dp,
                        bottom = 100.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (uiState.cellularStatus.readiness != CellularReadiness.READY) {
                        item(key = "cellular_warning") {
                            CellularWarningBanner(
                                cellularStatus = uiState.cellularStatus,
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (uiState.showDefaultSmsBanner) {
                        item(key = "default_sms_banner") {
                            DefaultSmsBanner(
                                onSetDefaultClick = onRequestDefaultSms,
                                onDismissClick = onDismissDefaultSmsBanner,
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (uiState.showNotificationBanner) {
                        item(key = "notification_permission_banner") {
                            NotificationPermissionBanner(
                                onAllowClick = onRequestNotifications,
                                onDismissClick = onDismissNotificationBanner,
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (uiState.archivedCount > 0) {
                        item(key = "archived_entry_row") {
                            ArchivedEntryRow(
                                archivedCount = uiState.archivedCount,
                                onClick = onOpenArchived
                            )
                        }
                    }

                    items(
                        items = uiState.conversations,
                        key = { "conv_${it.threadId}_${it.address}" }
                    ) { conversation ->
                        val isMultiSelected = conversation.conversationKey in uiState.selectedKeys
                        ConversationListItem(
                            conversation = conversation,
                            isActiveThread = selectedThreadId != null && selectedThreadId == conversation.threadId,
                            selectionMode = inSelectionMode,
                            isMultiSelected = isMultiSelected,
                            isArchiveScreen = false,
                            isDefaultSmsApp = uiState.permissions.isDefaultSmsApp,
                            onClick = { onConversationClick(conversation) },
                            onToggleSelect = { onToggleSelect(conversation.conversationKey) },
                            onTogglePin = { onTogglePin(conversation) },
                            onToggleArchive = {
                                onArchiveConversations(setOf(conversation.conversationKey))
                            },
                            onMarkRead = { onMarkConversationsRead(listOf(conversation)) },
                            onMarkUnread = {
                                onMarkConversationsUnread(setOf(conversation.conversationKey))
                            },
                            onMute = {
                                pendingMuteTargetKeys = conversation.displayTitle to setOf(conversation.conversationKey)
                            },
                            onUnmute = {
                                onUnmuteConversations(setOf(conversation.conversationKey))
                            },
                            onDelete = { pendingDeleteTargets = listOf(conversation) },
                            onCopyNumber = {
                                ClipboardHelper.copyText(
                                    context = context,
                                    label = "Phone number",
                                    text = conversation.formattedAddress
                                )
                                scope.launch {
                                    snackbarHostState.showSnackbar("Copied ${conversation.formattedAddress}")
                                }
                            }
                        )
                    }

                    if (uiState.matchingContacts.isNotEmpty()) {
                        item(key = "contacts_header") {
                            Text(
                                text = "Contacts",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 6.dp, top = 12.dp, bottom = 4.dp)
                            )
                        }

                        items(
                            items = uiState.matchingContacts,
                            key = { "contact_${it.id}_${it.normalizedNumber}" }
                        ) { contact ->
                            ContactQuickResultRow(
                                contact = contact,
                                onClick = { onContactClick(contact) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchivedEntryRow(
    archivedCount: Int,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("inbox_archived_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Archive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "Archived",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = CircleShape
            ) {
                Text(
                    text = archivedCount.toString(),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun InboxSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenSmartSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(28.dp),
        tonalElevation = 1.dp,
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(28.dp))
            .clickable(onClick = onOpenSmartSearch)
            .testTag("inbox_search_input")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = if (query.isBlank()) {
                    stringResource(R.string.search_hint)
                } else {
                    query
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (query.isBlank()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("clear_search_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.clear_search_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = onOpenSmartSearch,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("open_smart_search_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Open Smart Search and filters",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun ContactQuickResultRow(
    contact: ContactInfo,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("search_contact_${contact.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarBadge(
                displayName = contact.displayName,
                phoneNumber = contact.phoneNumber,
                photoUri = contact.photoUri,
                size = 44.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = contact.displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${contact.phoneNumber} · ${contact.phoneTypeLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
