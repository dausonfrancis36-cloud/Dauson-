package com.example.ui.screens.archived

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.Conversation
import com.example.domain.model.MuteDurationOption
import com.example.ui.components.ConversationListItem
import com.example.ui.components.DeleteConversationDialog
import com.example.ui.components.EmptyStateView
import com.example.ui.components.MuteConversationDialog
import com.example.ui.screens.inbox.InboxUiState
import com.example.ui.util.ClipboardHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Composable
fun ArchivedConversationsScreen(
    uiState: InboxUiState,
    events: Flow<String>,
    showBackButton: Boolean,
    onBackClick: () -> Unit,
    onConversationClick: (Conversation) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAllArchived: () -> Unit,
    onClearSelection: () -> Unit,
    onRestoreConversations: (Set<String>) -> Unit,
    onMarkConversationsRead: (List<Conversation>) -> Unit,
    onMarkConversationsUnread: (Set<String>) -> Unit,
    onMuteConversations: (Set<String>, MuteDurationOption) -> Unit,
    onUnmuteConversations: (Set<String>) -> Unit,
    onDeleteConversations: (List<Conversation>) -> Unit,
    onRequestDefaultSms: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val selectedArchived = remember(uiState.archivedConversations, uiState.selectedKeys) {
        uiState.archivedConversations.filter { it.conversationKey in uiState.selectedKeys }
    }
    val inSelectionMode = selectedArchived.isNotEmpty()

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
        topBar = {
            Surface(
                color = if (inSelectionMode) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    if (inSelectionMode) {
                        val allMuted = selectedArchived.all { it.isMuted }
                        val anyUnread = selectedArchived.any { it.hasUnread }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = onClearSelection,
                                modifier = Modifier.testTag("archived_selection_close")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel selection"
                                )
                            }
                            Text(
                                text = "${selectedArchived.size} selected",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("archived_selected_count"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = {
                                    onRestoreConversations(selectedArchived.map { it.conversationKey }.toSet())
                                },
                                modifier = Modifier.testTag("archived_bulk_restore")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Unarchive,
                                    contentDescription = "Restore to inbox"
                                )
                            }
                            IconButton(
                                onClick = {
                                    val keys = selectedArchived.map { it.conversationKey }.toSet()
                                    if (allMuted) {
                                        onUnmuteConversations(keys)
                                    } else {
                                        pendingMuteTargetKeys = "${selectedArchived.size} conversations" to keys
                                    }
                                },
                                modifier = Modifier.testTag("archived_bulk_mute")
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
                                onClick = { pendingDeleteTargets = selectedArchived },
                                modifier = Modifier.testTag("archived_bulk_delete")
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
                                    modifier = Modifier.testTag("archived_bulk_more")
                                ) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "More actions")
                                }
                                DropdownMenu(
                                    expanded = showBulkMenu,
                                    onDismissRequest = { showBulkMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Select all") },
                                        leadingIcon = { Icon(Icons.Outlined.SelectAll, null) },
                                        modifier = Modifier.testTag("archived_select_all"),
                                        onClick = {
                                            showBulkMenu = false
                                            onSelectAllArchived()
                                        }
                                    )
                                    if (anyUnread) {
                                        DropdownMenuItem(
                                            text = { Text("Mark as read") },
                                            leadingIcon = { Icon(Icons.Outlined.MarkChatRead, null) },
                                            onClick = {
                                                showBulkMenu = false
                                                onMarkConversationsRead(selectedArchived)
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Mark as unread") },
                                        leadingIcon = { Icon(Icons.Outlined.MarkChatUnread, null) },
                                        onClick = {
                                            showBulkMenu = false
                                            onMarkConversationsUnread(selectedArchived.map { it.conversationKey }.toSet())
                                        }
                                    )
                                    if (selectedArchived.size == 1) {
                                        val single = selectedArchived.first()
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
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (showBackButton) {
                                IconButton(
                                    onClick = onBackClick,
                                    modifier = Modifier.testTag("archived_back_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = stringResource(R.string.back_cd)
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.width(12.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Archived",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${uiState.archivedConversations.size} conversations · Messages preserved on device",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
            }
        }
    ) { innerPadding ->
        if (uiState.archivedConversations.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding(),
                contentAlignment = Alignment.Center
            ) {
                EmptyStateView(
                    title = "No archived conversations",
                    subtitle = "Archived threads are hidden from your main inbox without deleting any SMS, MMS, or attachments. New incoming replies automatically return threads to your inbox.",
                    actionLabel = if (showBackButton) "Back to Inbox" else null,
                    onActionClick = if (showBackButton) onBackClick else null
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("archived_conversations_list"),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = 10.dp,
                    bottom = 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "archived_info_banner") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Unarchive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Long-press a conversation to restore it, or wait for a new reply to automatically bring it back to Inbox.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                items(
                    items = uiState.archivedConversations,
                    key = { "arch_${it.threadId}_${it.address}" }
                ) { conversation ->
                    val isMultiSelected = conversation.conversationKey in uiState.selectedKeys
                    ConversationListItem(
                        conversation = conversation,
                        selectionMode = inSelectionMode,
                        isMultiSelected = isMultiSelected,
                        isArchiveScreen = true,
                        isDefaultSmsApp = uiState.permissions.isDefaultSmsApp,
                        onClick = { onConversationClick(conversation) },
                        onToggleSelect = { onToggleSelect(conversation.conversationKey) },
                        onToggleArchive = {
                            onRestoreConversations(setOf(conversation.conversationKey))
                        },
                        onMarkRead = { onMarkConversationsRead(listOf(conversation)) },
                        onMarkUnread = { onMarkConversationsUnread(setOf(conversation.conversationKey)) },
                        onMute = {
                            pendingMuteTargetKeys = conversation.displayTitle to setOf(conversation.conversationKey)
                        },
                        onUnmute = { onUnmuteConversations(setOf(conversation.conversationKey)) },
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
            }
        }
    }
}
