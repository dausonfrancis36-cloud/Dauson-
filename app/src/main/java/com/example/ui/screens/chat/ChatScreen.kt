package com.example.ui.screens.chat

import android.content.Intent
import android.telephony.SmsMessage as AndroidSmsMessage
import androidx.core.net.toUri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.CellularReadiness
import com.example.domain.model.SimCardInfo
import com.example.domain.model.SmsMessage
import com.example.ui.components.AvatarBadge
import com.example.ui.components.CellularWarningBanner
import com.example.ui.components.DeleteConversationDialog
import com.example.ui.components.MessageBubble
import com.example.ui.components.chatRoomBackground
import com.example.ui.theme.LocalChatAppearance
import com.example.ui.theme.LocalSwiftSmsColors
import com.example.ui.util.ClipboardHelper
import com.example.ui.util.TimestampFormatter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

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
    onOpenThemeSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val appearance = LocalChatAppearance.current
    val swiftColors = LocalSwiftSmsColors.current
    var showMoreMenu by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (showDeleteConfirm) {
        DeleteConversationDialog(
            conversationTitle = uiState.displayTitle,
            onConfirm = {
                showDeleteConfirm = false
                onDeleteConversation()
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }

    LaunchedEffect(events) {
        events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) {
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
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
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

                        AvatarBadge(
                            displayName = uiState.displayTitle,
                            phoneNumber = uiState.formattedAddress,
                            photoUri = uiState.contactPhotoUri,
                            size = 42.dp
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = uiState.displayTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!uiState.contactName.isNullOrBlank() &&
                                uiState.contactName != uiState.formattedAddress
                            ) {
                                Text(
                                    text = uiState.formattedAddress,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Text(
                                    text = "SMS · Offline carrier",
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
                                if (uiState.isDefaultSmsApp && uiState.threadId > 0L) {
                                    DropdownMenuItem(
                                        text = { Text("Delete conversation") },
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
            ChatComposerBar(
                inputText = uiState.inputText,
                isSending = uiState.isSending,
                canSend = uiState.hasSendPermission &&
                    uiState.inputText.isNotBlank() &&
                    uiState.cellularStatus.canAttemptSend,
                availableSims = uiState.availableSims,
                selectedSimId = uiState.selectedSimId,
                validationError = uiState.validationError,
                onInputChanged = onInputChanged,
                onSimSelected = onSimSelected,
                onSendClick = onSendClick
            )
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
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    AvatarBadge(
                        displayName = uiState.displayTitle,
                        phoneNumber = uiState.formattedAddress,
                        photoUri = uiState.contactPhotoUri,
                        size = 72.dp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = uiState.displayTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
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
                        key = { index, msg -> "${msg.id}_${msg.localTag ?: index}" }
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

                        MessageBubble(
                            message = message,
                            isFirstInGroup = isFirstInGroup,
                            isLastInGroup = isLastInGroup,
                            canDelete = uiState.isDefaultSmsApp,
                            onCopy = {
                                ClipboardHelper.copyText(
                                    context = context,
                                    label = "SMS message",
                                    text = message.body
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
    isSending: Boolean,
    canSend: Boolean,
    availableSims: List<SimCardInfo>,
    selectedSimId: Int?,
    validationError: String?,
    onInputChanged: (String) -> Unit,
    onSimSelected: (Int) -> Unit,
    onSendClick: () -> Unit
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
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(26.dp),
                    border = BorderStroke(
                        1.dp,
                        if (inputText.isNotEmpty()) {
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
                                text = stringResource(R.string.type_message_hint),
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
