package com.example.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.SmsMessage
import com.example.ui.theme.LocalChatAppearance
import com.example.ui.theme.LocalSwiftSmsColors
import com.example.ui.util.TimestampFormatter

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    message: SmsMessage,
    isFirstInGroup: Boolean,
    isLastInGroup: Boolean,
    canDelete: Boolean,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    appearance: ChatAppearancePreferences = LocalChatAppearance.current
) {
    val isOutgoing = message.type.isOutgoing
    val swiftColors = LocalSwiftSmsColors.current
    var showMenu by remember { mutableStateOf(false) }

    val bubbleShape = remember(
        appearance.bubbleStyle,
        isOutgoing,
        isFirstInGroup,
        isLastInGroup,
        appearance.safeCornerRadiusDp
    ) {
        bubbleShapeFor(
            style = appearance.bubbleStyle,
            isOutgoing = isOutgoing,
            isFirstInGroup = isFirstInGroup,
            isLastInGroup = isLastInGroup,
            cornerRadiusDp = appearance.safeCornerRadiusDp
        )
    }

    val isFailed = message.deliveryStatus == DeliveryStatus.FAILED
    val textColor = when {
        isFailed -> MaterialTheme.colorScheme.onErrorContainer
        isOutgoing -> swiftColors.onSentBubble
        else -> swiftColors.onReceivedBubble
    }

    val topPadding = if (isFirstInGroup) {
        appearance.messageSpacing.groupTopDp.dp
    } else {
        appearance.messageSpacing.siblingTopDp.dp
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = topPadding,
                bottom = if (isLastInGroup) 4.dp else 0.dp
            ),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start
    ) {
        Column(
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
        ) {
            Box {
                Box(
                    modifier = Modifier
                        .widthIn(max = 312.dp)
                        .bubbleContainerStyle(
                            shape = bubbleShape,
                            isOutgoing = isOutgoing,
                            isFailed = isFailed,
                            bubbleStyle = appearance.bubbleStyle,
                            sentStart = swiftColors.sentBubble,
                            sentEnd = swiftColors.sentBubbleGradientEnd,
                            receivedColor = swiftColors.receivedBubble,
                            receivedBorderColor = swiftColors.receivedBubbleBorder,
                            failedColor = MaterialTheme.colorScheme.errorContainer
                        )
                        .combinedClickable(
                            onClick = { if (isFailed) onRetry() },
                            onLongClick = { showMenu = true }
                        )
                        .bubbleTailContentPadding(
                            bubbleStyle = appearance.bubbleStyle,
                            isOutgoing = isOutgoing
                        )
                        .testTag("message_bubble_${message.id}")
                ) {
                    Text(
                        text = message.body,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = appearance.fontSize.bodySp.sp,
                            lineHeight = appearance.fontSize.lineHeightSp.sp
                        ),
                        color = textColor,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Copy text") },
                        leadingIcon = {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                        },
                        onClick = {
                            showMenu = false
                            onCopy()
                        }
                    )
                    if (isFailed) {
                        DropdownMenuItem(
                            text = { Text("Retry sending") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Refresh, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                onRetry()
                            }
                        )
                    }
                    if (canDelete || message.localTag != null) {
                        DropdownMenuItem(
                            text = { Text("Delete message") },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            },
                            onClick = {
                                showMenu = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            if (isLastInGroup || isFailed || message.deliveryStatus == DeliveryStatus.SENDING) {
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = TimestampFormatter.formatMessageTime(message.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isFailed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )

                    if (isOutgoing) {
                        Spacer(modifier = Modifier.width(4.dp))
                        when (message.deliveryStatus) {
                            DeliveryStatus.SENDING -> {
                                Icon(
                                    imageVector = Icons.Rounded.Schedule,
                                    contentDescription = "Sending",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "Sending",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            DeliveryStatus.SENT -> {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Sent",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                            }

                            DeliveryStatus.DELIVERED -> {
                                Icon(
                                    imageVector = Icons.Rounded.DoneAll,
                                    contentDescription = "Delivered",
                                    tint = swiftColors.deliveredCheck,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            DeliveryStatus.FAILED -> {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Failed to send",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                val reason = message.failureReason ?: "Not sent"
                                Text(
                                    text = "$reason · Tap to retry",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            DeliveryStatus.NONE -> Unit
                        }
                    }
                }
            }
        }
    }
}
