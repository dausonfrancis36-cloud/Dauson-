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
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SenderIdRecognizer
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
    val contactName = conversation.contactName
    val hasSavedContact = !contactName.isNullOrBlank() &&
        ContactsDataSource.isActualContactName(
            contactName,
            ContactsDataSource.normalizePhoneKey(conversation.address)
        )
    val resolvedSenderTitle = SenderIdRecognizer.resolveDisplayTitle(
        address = conversation.address,
        contactName = contactName
    )
    val titleText = resolvedSenderTitle
        ?: stringResource(R.string.unknown_number)
    val subtitleNumber = conversation.formattedAddress.ifBlank { conversation.address }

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
                        onToggleSelect()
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
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .clickable { onToggleSelect() }
                            .testTag("conversation_select_circle_${conversation.threadId}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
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
                                ),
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
                    Spacer(modifier = Modifier.width(4.dp))
                }

                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = { onToggleSelect() },
                            onLongClick = { onToggleSelect() }
                        )
                ) {
                    AvatarBadge(
                        displayName = resolvedSenderTitle.orEmpty(),
                        phoneNumber = subtitleNumber,
                        photoUri = if (hasSavedContact) conversation.contactPhotoUri else null,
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
                            text = titleText,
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

                    if (subtitleNumber.isNotBlank() && subtitleNumber != titleText) {
                        Text(
                            text = subtitleNumber,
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
    }
}
