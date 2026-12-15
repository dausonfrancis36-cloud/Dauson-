package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.Conversation
import com.example.ui.theme.LocalSwiftSmsColors
import com.example.ui.util.TimestampFormatter

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversationListItem(
    conversation: Conversation,
    isActiveThread: Boolean = false,
    selectionMode: Boolean = false,
    isMultiSelected: Boolean = false,
    isArchiveScreen: Boolean = false,
    isDefaultSmsApp: Boolean,
    onClick: () -> Unit,
    onToggleSelect: () -> Unit = {},
    onTogglePin: () -> Unit = {},
    onToggleArchive: () -> Unit = {},
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit = {},
    onMute: () -> Unit = {},
    onUnmute: () -> Unit = {},
    onDelete: () -> Unit,
    onCopyNumber: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasUnread = conversation.hasUnread
    val swiftColors = LocalSwiftSmsColors.current
    var showMenu by remember { mutableStateOf(false) }

    val containerColor = when {
        isMultiSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        isActiveThread -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        hasUnread -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
        conversation.isPinned -> MaterialTheme.colorScheme.surfaceContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    val borderStroke = when {
        isMultiSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        hasUnread -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
        conversation.isPinned && !isArchiveScreen ->
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
        else -> null
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            color = containerColor,
            shape = RoundedCornerShape(20.dp),
            border = borderStroke,
            tonalElevation = if (hasUnread || isActiveThread || isMultiSelected) 1.dp else 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .combinedClickable(
                    onClick = {
                        if (selectionMode) {
                            onToggleSelect()
                        } else {
                            onClick()
                        }
                    },
                    onLongClick = {
                        if (selectionMode) {
                            onToggleSelect()
                        } else {
                            showMenu = true
                        }
                    }
                )
                .testTag("conversation_item_${conversation.threadId}")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectionMode) {
                    Box(
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(
                                if (isMultiSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                            )
                            .border(
                                width = 1.8.dp,
                                color = if (isMultiSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = CircleShape
                            )
                            .clickable { onToggleSelect() }
                            .testTag("conversation_select_circle_${conversation.threadId}"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isMultiSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .clickable { onToggleSelect() }
                ) {
                    AvatarBadge(
                        displayName = conversation.displayTitle,
                        phoneNumber = conversation.formattedAddress,
                        photoUri = conversation.contactPhotoUri,
                        size = 52.dp
                    )
                    if (hasUnread && !isMultiSelected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(2.dp)
                                .clip(CircleShape)
                                .background(swiftColors.unreadAccent)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = conversation.displayTitle,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("conversation_title_${conversation.threadId}")
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (conversation.isPinned && !isArchiveScreen) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = "Pinned",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            if (conversation.isMuted) {
                                Icon(
                                    imageVector = Icons.Outlined.NotificationsOff,
                                    contentDescription = "Muted",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = TimestampFormatter.formatConversationTime(conversation.latestTimestamp),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.Normal
                                ),
                                color = if (hasUnread) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.testTag("conversation_time_${conversation.threadId}")
                            )
                        }
                    }

                    if (!conversation.contactName.isNullOrBlank() &&
                        conversation.contactName != conversation.formattedAddress
                    ) {
                        Text(
                            text = conversation.formattedAddress,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(3.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val previewText = if (conversation.isLastOutgoing) {
                            "You: ${conversation.latestMessage}"
                        } else {
                            conversation.latestMessage
                        }

                        Text(
                            text = previewText.ifBlank { "(No text)" },
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = if (hasUnread) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("conversation_preview_${conversation.threadId}")
                        )

                        if (hasUnread) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = CircleShape,
                                modifier = Modifier.testTag("conversation_unread_badge_${conversation.threadId}")
                            ) {
                                Text(
                                    text = when {
                                        conversation.unreadCount > 99 -> "99+"
                                        conversation.unreadCount > 0 -> conversation.unreadCount.toString()
                                        else -> "New"
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false }
        ) {
            if (!isArchiveScreen) {
                DropdownMenuItem(
                    text = { Text(if (conversation.isPinned) "Unpin" else "Pin to top") },
                    leadingIcon = {
                        Icon(Icons.Outlined.PushPin, contentDescription = null)
                    },
                    onClick = {
                        showMenu = false
                        onTogglePin()
                    }
                )
            }
            DropdownMenuItem(
                text = { Text(if (isArchiveScreen || conversation.isArchived) "Restore to inbox" else "Archive") },
                leadingIcon = {
                    Icon(
                        if (isArchiveScreen || conversation.isArchived) {
                            Icons.Outlined.Unarchive
                        } else {
                            Icons.Outlined.Archive
                        },
                        contentDescription = null
                    )
                },
                onClick = {
                    showMenu = false
                    onToggleArchive()
                }
            )
            if (hasUnread) {
                DropdownMenuItem(
                    text = { Text("Mark as read") },
                    leadingIcon = {
                        Icon(Icons.Outlined.MarkChatRead, contentDescription = null)
                    },
                    modifier = Modifier.testTag("conversation_menu_mark_read_${conversation.threadId}"),
                    onClick = {
                        showMenu = false
                        onMarkRead()
                    }
                )
            } else {
                DropdownMenuItem(
                    text = { Text("Mark as unread") },
                    leadingIcon = {
                        Icon(Icons.Outlined.MarkChatUnread, contentDescription = null)
                    },
                    modifier = Modifier.testTag("conversation_menu_mark_unread_${conversation.threadId}"),
                    onClick = {
                        showMenu = false
                        onMarkUnread()
                    }
                )
            }
            DropdownMenuItem(
                text = { Text(if (conversation.isMuted) "Unmute notifications" else "Mute notifications") },
                leadingIcon = {
                    Icon(
                        if (conversation.isMuted) {
                            Icons.Outlined.NotificationsActive
                        } else {
                            Icons.Outlined.NotificationsOff
                        },
                        contentDescription = null
                    )
                },
                onClick = {
                    showMenu = false
                    if (conversation.isMuted) onUnmute() else onMute()
                }
            )
            DropdownMenuItem(
                text = { Text("Select multiple") },
                leadingIcon = {
                    Icon(Icons.Outlined.CheckBox, contentDescription = null)
                },
                onClick = {
                    showMenu = false
                    onToggleSelect()
                }
            )
            DropdownMenuItem(
                text = { Text("Copy number") },
                leadingIcon = {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                },
                onClick = {
                    showMenu = false
                    onCopyNumber()
                }
            )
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
                    showMenu = false
                    onDelete()
                }
            )
        }
    }
}
