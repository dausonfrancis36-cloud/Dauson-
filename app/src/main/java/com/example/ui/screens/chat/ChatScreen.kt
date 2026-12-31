package com.example.ui.screens.chat

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.telephony.SmsMessage as AndroidSmsMessage
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.ScheduleSend
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.sms.AttachmentResolver
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SenderIdRecognizer
import com.example.domain.model.AttachmentKind
import com.example.domain.model.CellularReadiness
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageReactionType
import com.example.domain.model.MuteDurationOption
import com.example.domain.model.QuotedReplyFormatter
import com.example.domain.model.ReplyReference
import com.example.domain.model.SimCardInfo
import com.example.domain.model.SmsMessage
import com.example.ui.components.AttachmentPreviewStrip
import com.example.ui.components.AvatarBadge
import com.example.ui.components.CellularWarningBanner
import com.example.ui.components.ChatAttachmentMenuSheet
import com.example.ui.components.DeleteConversationDialog
import com.example.ui.components.DeleteMessagesDialog
import com.example.ui.components.LocationShareDialog
import com.example.ui.components.MessageBubble
import com.example.ui.components.MuteConversationDialog
import com.example.ui.components.chatRoomBackground
import com.example.ui.components.shareAttachmentViaChooser
import com.example.ui.theme.LocalChatAppearance
import com.example.ui.theme.LocalSwiftSmsColors
import com.example.ui.util.ClipboardHelper
import com.example.ui.util.TimestampFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun ChatScreen(
    uiState: ChatUiState,
    events: Flow<String>,
    showBackButton: Boolean,
    onBackClick: () -> Unit,
    onInputChanged: (String) -> Unit,
    onSimSelected: (Int) -> Unit,
    onSendClick: () -> Unit,
    onRetryMessage: (SmsMessage) -> Unit,
    onDeleteMessage: (SmsMessage) -> Unit,
    onDeleteConversation: () -> Unit,
    onRequestDefaultSms: () -> Unit = {},
    onTogglePin: () -> Unit = {},
    onToggleArchive: () -> Unit = {},
    onMuteConversation: (MuteDurationOption) -> Unit = {},
    onUnmuteConversation: () -> Unit = {},
    onMarkAsUnread: () -> Unit = {},
    onOpenThemeSettings: () -> Unit = {},
    onAddAttachment: (MessageAttachment) -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onAttachmentEvent: (String) -> Unit = {},
    onEnterMessageSelection: (SmsMessage) -> Unit = {},
    onToggleMessageSelection: (SmsMessage) -> Unit = {},
    onSelectAllMessages: () -> Unit = {},
    onClearMessageSelection: () -> Unit = {},
    onDeleteSelectedMessages: () -> Unit = {},
    onToggleReaction: (SmsMessage, MessageReactionType) -> Unit = { _, _ -> },
    onRemoveReaction: (SmsMessage) -> Unit = {},
    onStartReply: (SmsMessage) -> Unit = {},
    onCancelReply: () -> Unit = {},
    onScheduleMessage: (Long) -> Unit = {},
    onCancelScheduledMessage: (String) -> Unit = {},
    onRetryScheduledMessage: (String) -> Unit = {},
    highlightMessageKey: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var activeHighlightKey by remember(highlightMessageKey) { mutableStateOf<String?>(null) }
    var consumedHighlightKey by remember(highlightMessageKey) { mutableStateOf(false) }
    val appearance = LocalChatAppearance.current
    val swiftColors = LocalSwiftSmsColors.current
    var showMoreMenu by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showDeleteMessagesConfirm by remember { mutableStateOf(false) }
    var showMuteDialog by remember { mutableStateOf(false) }
    var showAttachmentMenu by remember { mutableStateOf(false) }
    var showLocationDialog by remember { mutableStateOf(false) }
    var showScheduleDialog by remember { mutableStateOf(false) }
    var detectedLocationText by remember { mutableStateOf<String?>(null) }
    var detectedLatLng by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var isLoadingLocation by remember { mutableStateOf(false) }
    var locationError by remember { mutableStateOf<String?>(null) }

    val selectedMessages = remember(uiState.messages, uiState.selectedMessageKeys) {
        uiState.messages.filter { it.selectionKey in uiState.selectedMessageKeys }
    }
    val inMessageSelectionMode = selectedMessages.isNotEmpty()

    BackHandler(enabled = inMessageSelectionMode) {
        onClearMessageSelection()
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val attachment = withContext(Dispatchers.IO) {
                    AttachmentResolver.inspectPickedMedia(context, uri, AttachmentKind.IMAGE)
                }
                onAddAttachment(attachment)
            }
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val attachment = withContext(Dispatchers.IO) {
                    AttachmentResolver.inspectPickedMedia(context, uri, AttachmentKind.VIDEO)
                }
                onAddAttachment(attachment)
            }
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch {
                val attachment = withContext(Dispatchers.IO) {
                    AttachmentResolver.inspectPickedMedia(context, uri, AttachmentKind.AUDIO)
                }
                onAddAttachment(attachment)
            }
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val attachment = withContext(Dispatchers.IO) {
                    AttachmentResolver.inspectPickedMedia(context, uri, AttachmentKind.DOCUMENT)
                }
                onAddAttachment(attachment)
            }
        }
    }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickContact()
    ) { contactUri ->
        if (contactUri != null) {
            scope.launch {
                val vcard = withContext(Dispatchers.IO) {
                    AttachmentResolver.buildContactVCardAttachment(context, contactUri)
                }
                if (vcard != null) {
                    onAddAttachment(vcard)
                } else {
                    onAttachmentEvent("Unable to read selected contact details.")
                }
            }
        }
    }

    fun fetchApproximateLocation() {
        isLoadingLocation = true
        locationError = null
        scope.launch {
            val loc = withContext(Dispatchers.IO) { readApproximateLocation(context) }
            isLoadingLocation = false
            if (loc != null) {
                detectedLatLng = loc.latitude to loc.longitude
                detectedLocationText = String.format(
                    Locale.US,
                    "%.6f, %.6f",
                    loc.latitude,
                    loc.longitude
                )
            } else {
                locationError = "Unable to acquire location fix. Enter a place or address manually below."
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            fetchApproximateLocation()
        } else {
            locationError = "Location permission denied. You can still type an address or coordinates below."
        }
    }

    if (showAttachmentMenu) {
        ChatAttachmentMenuSheet(
            onPickPhoto = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPickVideo = {
                videoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            },
            onPickAudio = {
                audioPickerLauncher.launch(arrayOf("audio/*"))
            },
            onPickDocument = {
                documentPickerLauncher.launch(
                    arrayOf(
                        "application/pdf",
                        "application/msword",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "text/plain"
                    )
                )
            },
            onPickContact = {
                contactPickerLauncher.launch(null)
            },
            onPickLocation = {
                locationError = null
                showLocationDialog = true
            },
            onDismiss = { showAttachmentMenu = false }
        )
    }

    if (showLocationDialog) {
        LocationShareDialog(
            currentLocationText = detectedLocationText,
            isLoadingLocation = isLoadingLocation,
            locationError = locationError,
            onRequestCurrentLocation = {
                val hasCoarse = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                if (hasCoarse) {
                    fetchApproximateLocation()
                } else {
                    locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                }
            },
            onConfirmLocation = { placeText ->
                val coords = detectedLatLng
                val coordMatch = coords != null && placeText == String.format(
                    Locale.US,
                    "%.6f, %.6f",
                    coords.first,
                    coords.second
                )
                val attachment = if (coordMatch && coords != null) {
                    AttachmentResolver.buildStaticLocationAttachment(coords.first, coords.second)
                } else {
                    AttachmentResolver.buildManualLocationAttachment(placeText)
                }
                onAddAttachment(attachment)
                showLocationDialog = false
            },
            onDismiss = { showLocationDialog = false }
        )
    }

    if (showDeleteConfirm) {
        DeleteConversationDialog(
            conversationTitle = uiState.displayTitle,
            selectedCount = 1,
            isDefaultSmsApp = uiState.isDefaultSmsApp,
            onConfirm = {
                showDeleteConfirm = false
                onDeleteConversation()
            },
            onRequestDefaultSms = onRequestDefaultSms,
            onDismiss = { showDeleteConfirm = false }
        )
    }

    if (showDeleteMessagesConfirm && selectedMessages.isNotEmpty()) {
        val localOnly = selectedMessages.all { it.id <= 0L && !it.localTag.isNullOrBlank() }
        DeleteMessagesDialog(
            selectedCount = selectedMessages.size,
            isDefaultSmsApp = uiState.isDefaultSmsApp,
            hasLocalOnlyOnly = localOnly,
            onConfirm = {
                showDeleteMessagesConfirm = false
                onDeleteSelectedMessages()
            },
            onRequestDefaultSms = onRequestDefaultSms,
            onDismiss = { showDeleteMessagesConfirm = false }
        )
    }

    if (showMuteDialog) {
        MuteConversationDialog(
            title = uiState.displayTitle,
            onSelectDuration = { option ->
                showMuteDialog = false
                onMuteConversation(option)
            },
            onDismiss = { showMuteDialog = false }
        )
    }

    if (showScheduleDialog) {
        ScheduleMessageDialog(
            messageBody = uiState.inputText,
            canScheduleExactAlarms = uiState.canScheduleExactAlarms,
            onConfirmSchedule = { scheduledAt ->
                showScheduleDialog = false
                onScheduleMessage(scheduledAt)
            },
            onDismiss = { showScheduleDialog = false }
        )
    }

    LaunchedEffect(events) {
        events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(highlightMessageKey, uiState.messages) {
        if (!highlightMessageKey.isNullOrBlank() && !consumedHighlightKey && uiState.messages.isNotEmpty()) {
            val targetIdx = uiState.messages.indexOfFirst { msg ->
                val fullKey = "${msg.protocol.name}_${msg.id}_${msg.localTag.orEmpty()}"
                val baseKey = "${msg.protocol.name}_${msg.id}_"
                fullKey == highlightMessageKey ||
                    (highlightMessageKey.startsWith(baseKey) && msg.id > 0L)
            }
            if (targetIdx >= 0) {
                consumedHighlightKey = true
                val matched = uiState.messages[targetIdx]
                activeHighlightKey = "${matched.protocol.name}_${matched.id}_${matched.localTag.orEmpty()}"
                listState.animateScrollToItem(targetIdx)
                kotlinx.coroutines.delay(3_000L)
                activeHighlightKey = null
            }
        }
    }

    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty() &&
            activeHighlightKey == null &&
            (highlightMessageKey.isNullOrBlank() || consumedHighlightKey)
        ) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            Surface(
                color = if (inMessageSelectionMode) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                tonalElevation = if (inMessageSelectionMode) 2.dp else 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    if (inMessageSelectionMode) {
                        val copyableText = selectedMessages
                            .mapNotNull { msg ->
                                QuotedReplyFormatter.displayBody(
                                    msg,
                                    uiState.replyReferencesByMessageKey[msg.selectionKey]
                                ).trim().takeIf { b -> b.isNotEmpty() }
                            }
                            .joinToString("\n\n")
                        val singleSelectedForBar = selectedMessages.singleOrNull()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = onClearMessageSelection,
                                modifier = Modifier.testTag("chat_selection_close")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel selection"
                                )
                            }
                            Text(
                                text = "${selectedMessages.size} selected",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("chat_selected_count"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (singleSelectedForBar != null) {
                                IconButton(
                                    onClick = { onStartReply(singleSelectedForBar) },
                                    modifier = Modifier.testTag("chat_selection_reply")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Reply,
                                        contentDescription = "Reply to message"
                                    )
                                }
                            }
                            IconButton(
                                onClick = onSelectAllMessages,
                                modifier = Modifier.testTag("chat_selection_select_all")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SelectAll,
                                    contentDescription = "Select all messages"
                                )
                            }
                            if (copyableText.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        ClipboardHelper.copyText(
                                            context = context,
                                            label = "SMS messages",
                                            text = copyableText
                                        )
                                        onClearMessageSelection()
                                        scope.launch {
                                            val label = if (selectedMessages.size == 1) {
                                                "Message copied"
                                            } else {
                                                "Copied ${selectedMessages.size} messages"
                                            }
                                            snackbarHostState.showSnackbar(label)
                                        }
                                    },
                                    modifier = Modifier.testTag("chat_selection_copy")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = "Copy selected"
                                    )
                                }
                            }
                            IconButton(
                                onClick = { showDeleteMessagesConfirm = true },
                                modifier = Modifier.testTag("chat_selection_delete")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete selected messages",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        val singleSelectedMessage = selectedMessages.singleOrNull()
                        AnimatedVisibility(visible = singleSelectedMessage != null) {
                            if (singleSelectedMessage != null) {
                                ReactionPickerBar(
                                    activeReaction = uiState.reactionsByMessageKey[singleSelectedMessage.selectionKey],
                                    onSelectReaction = { reaction ->
                                        onToggleReaction(singleSelectedMessage, reaction)
                                    },
                                    onRemoveReaction = {
                                        onRemoveReaction(singleSelectedMessage)
                                    }
                                )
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
                                modifier = Modifier.testTag("chat_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(R.string.back_cd)
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(12.dp))
                        }

                        val headerContactName = uiState.contactName
                        val hasSavedContact = !headerContactName.isNullOrBlank() &&
                            ContactsDataSource.isActualContactName(
                                headerContactName,
                                ContactsDataSource.normalizePhoneKey(uiState.address)
                            )
                        val resolvedHeaderSender = SenderIdRecognizer.resolveDisplayTitle(
                            address = uiState.address,
                            contactName = headerContactName
                        )
                        val headerTitle = resolvedHeaderSender
                            ?: stringResource(R.string.unknown_number)
                        val numberSubtitle = uiState.formattedAddress.ifBlank { uiState.address }

                        AvatarBadge(
                            displayName = resolvedHeaderSender.orEmpty(),
                            phoneNumber = numberSubtitle,
                            photoUri = if (hasSavedContact) uiState.contactPhotoUri else null,
                            size = 42.dp
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = headerTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .testTag("chat_header_title")
                                )
                                if (uiState.isMuted) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Outlined.NotificationsOff,
                                        contentDescription = "Muted",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (numberSubtitle.isNotBlank() && numberSubtitle != headerTitle) {
                                Text(
                                    text = if (uiState.isMuted) {
                                        "$numberSubtitle · Muted"
                                    } else {
                                        numberSubtitle
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Text(
                                    text = if (uiState.isMuted) {
                                        "SMS · Notifications muted"
                                    } else {
                                        "SMS · Offline carrier"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                val dialIntent = Intent(
                                    Intent.ACTION_DIAL,
                                    "tel:${uiState.address}".toUri()
                                )
                                runCatching { context.startActivity(dialIntent) }
                            },
                            modifier = Modifier.testTag("chat_call_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Call,
                                contentDescription = stringResource(R.string.call_cd),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier.testTag("chat_more_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = stringResource(R.string.more_options_cd),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (uiState.isPinned) "Unpin conversation" else "Pin conversation") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.PushPin, contentDescription = null)
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        onTogglePin()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (uiState.isArchived) "Restore to inbox" else "Archive conversation") },
                                    leadingIcon = {
                                        Icon(
                                            if (uiState.isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        onToggleArchive()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (uiState.isMuted) "Unmute notifications" else "Mute notifications") },
                                    leadingIcon = {
                                        Icon(
                                            if (uiState.isMuted) {
                                                Icons.Outlined.NotificationsActive
                                            } else {
                                                Icons.Outlined.NotificationsOff
                                            },
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        if (uiState.isMuted) {
                                            onUnmuteConversation()
                                        } else {
                                            showMuteDialog = true
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Mark as unread") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.MarkChatUnread, contentDescription = null)
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        onMarkAsUnread()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Theme & bubbles") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Palette, contentDescription = null)
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        onOpenThemeSettings()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Copy phone number") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        ClipboardHelper.copyText(
                                            context = context,
                                            label = "Phone number",
                                            text = uiState.formattedAddress
                                        )
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Copied ${uiState.formattedAddress}")
                                        }
                                    }
                                )
                                if (uiState.messages.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("Select messages") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.SelectAll, contentDescription = null)
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            onEnterMessageSelection(uiState.messages.last())
                                        }
                                    )
                                }
                                if (uiState.threadId > 0L) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "Delete conversation",
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            showDeleteConfirm = true
                                        }
                                    )
                                }
                            }
                        }
                    }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    if (uiState.cellularStatus.readiness != CellularReadiness.READY) {
                        CellularWarningBanner(
                            cellularStatus = uiState.cellularStatus,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        },
        bottomBar = {
            if (!inMessageSelectionMode) {
                val hasAttachments = uiState.pendingAttachments.isNotEmpty()
                val hasUnsupported = uiState.pendingAttachments.any { !it.canSendOverMms }
                val replyPreview = uiState.replyTarget?.let { target ->
                    QuotedReplyFormatter.buildReplyReference(
                        target = target,
                        targetExistingReply = uiState.replyReferencesByMessageKey[target.selectionKey],
                        contactName = uiState.contactName,
                        formattedAddress = uiState.formattedAddress
                    )
                }
                ChatComposerBar(
                    inputText = uiState.inputText,
                    pendingAttachments = uiState.pendingAttachments,
                    replyPreview = replyPreview,
                    scheduledMessages = uiState.scheduledMessages,
                    isSending = uiState.isSending,
                    canSend = uiState.hasSendPermission &&
                        !hasUnsupported &&
                        (uiState.inputText.isNotBlank() || hasAttachments) &&
                        uiState.cellularStatus.canAttemptSend,
                    canSchedule = uiState.hasSendPermission &&
                        uiState.inputText.isNotBlank() &&
                        !hasAttachments,
                    availableSims = uiState.availableSims,
                    selectedSimId = uiState.selectedSimId,
                    validationError = uiState.validationError,
                    onCancelReply = onCancelReply,
                    onAttachClick = { showAttachmentMenu = true },
                    onRemoveAttachment = onRemoveAttachment,
                    onShareExternal = { att -> shareAttachmentViaChooser(context, att) },
                    onInputChanged = onInputChanged,
                    onSimSelected = onSimSelected,
                    onSendClick = onSendClick,
                    onScheduleClick = { showScheduleDialog = true },
                    onCancelScheduled = onCancelScheduledMessage,
                    onRetryScheduled = onRetryScheduledMessage
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .chatRoomBackground(
                    style = appearance.backgroundStyle,
                    baseColor = MaterialTheme.colorScheme.background,
                    glowStart = swiftColors.chatGlowStart,
                    glowEnd = swiftColors.chatGlowEnd,
                    dotColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
        ) {
            if (uiState.messages.isEmpty()) {
                val emptyContactName = uiState.contactName
                val hasSavedContact = !emptyContactName.isNullOrBlank() &&
                    ContactsDataSource.isActualContactName(
                        emptyContactName,
                        ContactsDataSource.normalizePhoneKey(uiState.address)
                    )
                val resolvedEmptySender = SenderIdRecognizer.resolveDisplayTitle(
                    address = uiState.address,
                    contactName = emptyContactName
                )
                val emptyTitle = resolvedEmptySender
                    ?: stringResource(R.string.unknown_number)
                val numberSubtitle = uiState.formattedAddress.ifBlank { uiState.address }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    AvatarBadge(
                        displayName = resolvedEmptySender.orEmpty(),
                        phoneNumber = numberSubtitle,
                        photoUri = if (hasSavedContact) uiState.contactPhotoUri else null,
                        size = 72.dp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = emptyTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    if (numberSubtitle.isNotBlank() && numberSubtitle != emptyTitle) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = numberSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Send an SMS message to start the conversation",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("chat_messages_list"),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = 12.dp
                    )
                ) {
                    itemsIndexed(
                        items = uiState.messages,
                        key = { index, msg ->
                            if (msg.id > 0L || !msg.localTag.isNullOrBlank()) {
                                "${msg.protocol.name}_${msg.id}_${msg.localTag.orEmpty()}"
                            } else {
                                "idx_${index}_${msg.timestamp}"
                            }
                        }
                    ) { index, message ->
                        val prev = uiState.messages.getOrNull(index - 1)
                        val next = uiState.messages.getOrNull(index + 1)

                        val showDateHeader = prev == null ||
                            !TimestampFormatter.isSameCalendarDay(prev.timestamp, message.timestamp)

                        val isFirstInGroup = prev == null ||
                            showDateHeader ||
                            prev.type.isOutgoing != message.type.isOutgoing ||
                            (message.timestamp - prev.timestamp) > 5 * 60_000L

                        val nextStartsNewDay = next == null ||
                            !TimestampFormatter.isSameCalendarDay(message.timestamp, next.timestamp)

                        val isLastInGroup = next == null ||
                            nextStartsNewDay ||
                            next.type.isOutgoing != message.type.isOutgoing ||
                            (next.timestamp - message.timestamp) > 5 * 60_000L

                        if (showDateHeader) {
                            DaySeparatorPill(
                                label = TimestampFormatter.formatDayHeader(message.timestamp)
                            )
                        }

                        val msgKey = "${message.protocol.name}_${message.id}_${message.localTag.orEmpty()}"
                        val reaction = uiState.reactionsByMessageKey[message.selectionKey]
                        val replyReference = uiState.replyReferencesByMessageKey[message.selectionKey]
                        MessageBubble(
                            message = message,
                            isFirstInGroup = isFirstInGroup,
                            isLastInGroup = isLastInGroup,
                            canDelete = uiState.isDefaultSmsApp,
                            isSearchHighlighted = activeHighlightKey == msgKey,
                            selectionMode = inMessageSelectionMode,
                            isSelected = message.selectionKey in uiState.selectedMessageKeys,
                            reaction = reaction,
                            onReactionClick = { onEnterMessageSelection(message) },
                            replyReference = replyReference,
                            onQuotedReplyClick = {
                                val ref = replyReference
                                if (ref != null) {
                                    val targetIdx = uiState.messages.indexOfFirst {
                                        it.selectionKey == ref.replyToKey
                                    }
                                    if (targetIdx >= 0) {
                                        val target = uiState.messages[targetIdx]
                                        val targetKey = "${target.protocol.name}_${target.id}_${target.localTag.orEmpty()}"
                                        scope.launch {
                                            activeHighlightKey = targetKey
                                            listState.animateScrollToItem(targetIdx)
                                            kotlinx.coroutines.delay(2_500L)
                                            if (activeHighlightKey == targetKey) {
                                                activeHighlightKey = null
                                            }
                                        }
                                    } else {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Original message is no longer in this conversation")
                                        }
                                    }
                                }
                            },
                            onEnterSelection = { onEnterMessageSelection(message) },
                            onToggleSelect = { onToggleMessageSelection(message) },
                            onSwipeToReply = if (!inMessageSelectionMode) {
                                { onStartReply(message) }
                            } else {
                                null
                            },
                            onCopy = {
                                ClipboardHelper.copyText(
                                    context = context,
                                    label = "SMS message",
                                    text = QuotedReplyFormatter.displayBody(message, replyReference)
                                )
                                scope.launch {
                                    snackbarHostState.showSnackbar("Message copied")
                                }
                            },
                            onDelete = { onDeleteMessage(message) },
                            onRetry = { onRetryMessage(message) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReactionPickerBar(
    activeReaction: MessageReactionType?,
    onSelectReaction: (MessageReactionType) -> Unit,
    onRemoveReaction: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .padding(bottom = 10.dp)
            .testTag("reaction_picker_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MessageReactionType.entries.forEach { reaction ->
                    val isActive = activeReaction == reaction
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .padding(horizontal = 2.dp)
                            .clip(CircleShape)
                            .background(
                                if (isActive) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                }
                            )
                            .clickable { onSelectReaction(reaction) }
                            .semantics {
                                contentDescription = if (isActive) {
                                    "Remove ${reaction.label} reaction"
                                } else {
                                    "React with ${reaction.label}"
                                }
                            }
                            .testTag("reaction_emoji_${reaction.name.lowercase()}")
                    ) {
                        Text(
                            text = reaction.emoji,
                            fontSize = 21.sp
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Device reaction · Standard SMS/MMS does not send reactions",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("reaction_local_notice")
                )
                if (activeReaction != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onRemoveReaction)
                            .testTag("reaction_remove_button")
                    ) {
                        Text(
                            text = "Remove",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DaySeparatorPill(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
private fun ChatComposerBar(
    inputText: String,
    pendingAttachments: List<MessageAttachment>,
    replyPreview: ReplyReference?,
    scheduledMessages: List<com.example.domain.model.ScheduledMessage>,
    isSending: Boolean,
    canSend: Boolean,
    canSchedule: Boolean,
    availableSims: List<SimCardInfo>,
    selectedSimId: Int?,
    validationError: String?,
    onCancelReply: () -> Unit,
    onAttachClick: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onShareExternal: (MessageAttachment) -> Unit,
    onInputChanged: (String) -> Unit,
    onSimSelected: (Int) -> Unit,
    onSendClick: () -> Unit,
    onScheduleClick: () -> Unit,
    onCancelScheduled: (String) -> Unit,
    onRetryScheduled: (String) -> Unit
) {
    val smsStats = remember(inputText) {
        if (inputText.length > 90) {
            val parts = runCatching { AndroidSmsMessage.calculateLength(inputText, false) }.getOrNull()
            if (parts != null && parts.size >= 3) {
                val msgCount = parts[0]
                val remaining = parts[2]
                if (msgCount > 1) "$remaining · $msgCount SMS" else "$remaining"
            } else {
                null
            }
        } else {
            null
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            if (scheduledMessages.isNotEmpty()) {
                ScheduledMessagesBanner(
                    scheduledMessages = scheduledMessages,
                    onCancelScheduled = onCancelScheduled,
                    onRetryScheduled = onRetryScheduled
                )
            }

            if (replyPreview != null) {
                QuotedReplyComposerBanner(
                    replyPreview = replyPreview,
                    onCancel = onCancelReply
                )
            }

            AttachmentPreviewStrip(
                attachments = pendingAttachments,
                onRemove = onRemoveAttachment,
                onShareExternal = onShareExternal
            )

            if (availableSims.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    availableSims.forEach { sim ->
                        FilterChip(
                            selected = selectedSimId == sim.subscriptionId,
                            onClick = { onSimSelected(sim.subscriptionId) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.SimCard,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = sim.label,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier.testTag("sim_chip_${sim.slotIndex}")
                        )
                    }
                }
            }

            if (!validationError.isNullOrBlank()) {
                Text(
                    text = validationError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                FilledTonalIconButton(
                    onClick = onAttachClick,
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("attach_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Attach media, document, contact, or location",
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(26.dp),
                    border = BorderStroke(
                        1.dp,
                        if (inputText.isNotEmpty() || pendingAttachments.isNotEmpty()) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                        }
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 13.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = if (pendingAttachments.any {
                                        it.canSendOverMms &&
                                            it.kind != AttachmentKind.LOCATION
                                    }
                                ) {
                                    "Add caption (MMS)"
                                } else {
                                    stringResource(R.string.type_message_hint)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = onInputChanged,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            maxLines = 5,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("message_input_field")
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (canSchedule) {
                    IconButton(
                        onClick = onScheduleClick,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("schedule_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ScheduleSend,
                            contentDescription = "Schedule SMS",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }

                val sendEnabled = canSend && !isSending
                val sendScale by animateFloatAsState(
                    targetValue = if (sendEnabled) 1f else 0.94f,
                    label = "send_btn_scale"
                )
                val sendContainerColor by animateColorAsState(
                    targetValue = if (sendEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    label = "send_btn_color"
                )

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (smsStats != null) {
                        Text(
                            text = smsStats,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                    FilledIconButton(
                        onClick = onSendClick,
                        enabled = sendEnabled,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = sendContainerColor,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = sendContainerColor,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .scale(sendScale)
                            .testTag("send_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = stringResource(R.string.send_cd),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuotedReplyComposerBanner(
    replyPreview: ReplyReference,
    onCancel: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("reply_preview_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Replying to ${replyPreview.quotedSender}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = replyPreview.displaySnippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_reply_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cancel reply",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@SuppressLint("MissingPermission")
private suspend fun readApproximateLocation(context: Context): Location? {
    val hasCoarse = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasCoarse) return null

    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }

    for (provider in providers) {
        val last = runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        if (last != null) return last
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && providers.isNotEmpty()) {
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            runCatching {
                manager.getCurrentLocation(
                    providers.first(),
                    signal,
                    context.mainExecutor
                ) { location ->
                    if (cont.isActive) cont.resume(location, onCancellation = null)
                }
            }.onFailure {
                if (cont.isActive) cont.resume(null, onCancellation = null)
            }
        }
    }
    return null
}
