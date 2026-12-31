package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.ContactPage
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageReactionType
import com.example.domain.model.QuotedReplyFormatter
import com.example.domain.model.ReplyReference
import com.example.domain.model.SmsMessage
import com.example.ui.theme.LocalChatAppearance
import com.example.ui.theme.LocalSwiftSmsColors
import com.example.ui.util.TimestampFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val RcsReadBlue = Color(0xFF1D88FF)

/**
 * Resolves the authentic visual delivery status for a message.
 * Read status (2 blue checkmarks) is strictly reserved for supported RCS messages
 * and is never displayed on traditional SMS or MMS.
 */
fun resolveRenderStatus(
    deliveryStatus: DeliveryStatus,
    protocol: MessageProtocol
): DeliveryStatus {
    return if (deliveryStatus == DeliveryStatus.READ && protocol != MessageProtocol.RCS) {
        DeliveryStatus.DELIVERED
    } else {
        deliveryStatus
    }
}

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
    isSearchHighlighted: Boolean = false,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    reaction: MessageReactionType? = null,
    onReactionClick: () -> Unit = {},
    replyReference: ReplyReference? = null,
    onQuotedReplyClick: () -> Unit = {},
    onEnterSelection: () -> Unit = {},
    onToggleSelect: () -> Unit = {},
    onSwipeToReply: (() -> Unit)? = null,
    appearance: ChatAppearancePreferences = LocalChatAppearance.current
) {
    val context = LocalContext.current
    val isOutgoing = message.type.isOutgoing
    val swiftColors = LocalSwiftSmsColors.current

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

    val renderStatus = resolveRenderStatus(message.deliveryStatus, message.protocol)
    val isFailed = renderStatus == DeliveryStatus.FAILED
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

    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val swipeScope = rememberCoroutineScope()
    val swipeOffsetPx = remember(message.selectionKey) { Animatable(0f) }
    val swipeThresholdPx = with(density) { 64.dp.toPx() }
    val maxSwipePx = with(density) { 96.dp.toPx() }
    val currentSelectionMode by rememberUpdatedState(selectionMode)
    val currentOnSwipeToReply by rememberUpdatedState(onSwipeToReply)
    val swipeEnabled = !selectionMode && onSwipeToReply != null
    val swipeProgress = (swipeOffsetPx.value / swipeThresholdPx).coerceIn(0f, 1f)
    val thresholdReached = swipeProgress >= 1f
    val swipePreviewSnippet = remember(message.body, message.attachments, replyReference) {
        QuotedReplyFormatter.displayBody(message, replyReference)
            .replace('\n', ' ')
            .trim()
            .ifBlank { QuotedReplyFormatter.summarizeAttachments(message.attachments).orEmpty() }
            .ifBlank { "Message" }
            .let { if (it.length > 32) it.take(31).trimEnd() + "…" else it }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(message.selectionKey, swipeEnabled, swipeThresholdPx, maxSwipePx) {
                if (!swipeEnabled) return@pointerInput
                var crossedThreshold = false
                var currentDragPx = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        currentDragPx = swipeOffsetPx.value
                        crossedThreshold = currentDragPx >= swipeThresholdPx
                    },
                    onDragEnd = {
                        val shouldReply = !currentSelectionMode && currentDragPx >= swipeThresholdPx
                        currentDragPx = 0f
                        swipeScope.launch {
                            swipeOffsetPx.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                        if (shouldReply) {
                            currentOnSwipeToReply?.invoke()
                        }
                    },
                    onDragCancel = {
                        currentDragPx = 0f
                        swipeScope.launch {
                            swipeOffsetPx.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        val rawNext = currentDragPx + dragAmount
                        if (rawNext <= 0f && currentDragPx <= 0f) {
                            return@detectHorizontalDragGestures
                        }
                        change.consume()
                        val clamped = when {
                            rawNext <= 0f -> 0f
                            rawNext <= swipeThresholdPx -> rawNext
                            else -> (swipeThresholdPx + (rawNext - swipeThresholdPx) * 0.35f)
                                .coerceAtMost(maxSwipePx)
                        }
                        currentDragPx = clamped
                        swipeScope.launch { swipeOffsetPx.snapTo(clamped) }
                        val nowCrossed = clamped >= swipeThresholdPx
                        if (nowCrossed && !crossedThreshold) {
                            crossedThreshold = true
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        } else if (!nowCrossed) {
                            crossedThreshold = false
                        }
                    }
                )
            }
    ) {
        if (swipeOffsetPx.value > 2f) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp, top = topPadding, bottom = if (isLastInGroup) 4.dp else 0.dp)
                    .alpha((swipeProgress * 1.15f).coerceIn(0f, 1f))
                    .testTag("swipe_reply_indicator_${message.selectionKey}")
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (thresholdReached) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (thresholdReached) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .size(34.dp)
                        .scale(0.8f + 0.28f * swipeProgress)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Reply,
                            contentDescription = if (thresholdReached) "Release to reply" else "Swipe to reply",
                            tint = if (thresholdReached) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (isOutgoing && swipeProgress > 0.25f) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (thresholdReached) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            }
                        ),
                        modifier = Modifier.widthIn(max = 180.dp)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            Text(
                                text = if (thresholdReached) "Release to reply" else "Reply",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                            Text(
                                text = swipePreviewSnippet,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(swipeOffsetPx.value.roundToInt(), 0) }
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f)
                } else {
                    Color.Transparent
                }
            )
            .combinedClickable(
                enabled = selectionMode,
                onClick = onToggleSelect,
                onLongClick = onToggleSelect
            )
            .padding(
                top = topPadding,
                bottom = if (isLastInGroup) 4.dp else 0.dp,
                start = if (selectionMode) 4.dp else 0.dp,
                end = if (selectionMode) 4.dp else 0.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectionMode) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .clickable { onToggleSelect() }
                    .testTag("message_select_circle_${message.selectionKey}"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            }
                        )
                        .border(
                            width = 1.8.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Selected message",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(2.dp))
        }

        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
        ) {
            val highlightBorderColor by animateColorAsState(
                targetValue = when {
                    isSelected -> MaterialTheme.colorScheme.primary
                    isSearchHighlighted -> MaterialTheme.colorScheme.primary
                    else -> Color.Transparent
                },
                label = "search_bubble_highlight"
            )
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
                    .then(
                        if (isSelected || isSearchHighlighted) {
                            Modifier.border(
                                width = if (isSelected) 2.dp else 2.5.dp,
                                color = highlightBorderColor,
                                shape = bubbleShape
                            )
                        } else {
                            Modifier
                        }
                    )
                    .combinedClickable(
                        onClick = {
                            when {
                                selectionMode -> onToggleSelect()
                                isFailed -> onRetry()
                            }
                        },
                        onLongClick = {
                            if (selectionMode) {
                                onToggleSelect()
                            } else {
                                onEnterSelection()
                            }
                        }
                    )
                    .bubbleTailContentPadding(
                        bubbleStyle = appearance.bubbleStyle,
                        isOutgoing = isOutgoing
                    )
                    .testTag("message_bubble_${message.selectionKey}")
            ) {
                val displayBody = remember(message.body, replyReference) {
                    QuotedReplyFormatter.displayBody(message, replyReference)
                }
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    if (replyReference != null) {
                        QuotedReplyBubbleCard(
                            replyReference = replyReference,
                            textColor = textColor,
                            onClick = {
                                if (selectionMode) {
                                    onToggleSelect()
                                } else {
                                    onQuotedReplyClick()
                                }
                            },
                            onLongClick = {
                                if (selectionMode) {
                                    onToggleSelect()
                                } else {
                                    onEnterSelection()
                                }
                            },
                            modifier = Modifier.testTag("quoted_reply_card_${message.selectionKey}")
                        )
                        if (message.attachments.isNotEmpty() || displayBody.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    if (message.attachments.isNotEmpty()) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            message.attachments.forEach { attachment ->
                                BubbleAttachmentView(
                                    attachment = attachment,
                                    textColor = textColor,
                                    onClick = {
                                        if (selectionMode) {
                                            onToggleSelect()
                                        } else {
                                            openAttachmentExternally(context, attachment)
                                        }
                                    },
                                    onLongClick = {
                                        if (selectionMode) {
                                            onToggleSelect()
                                        } else {
                                            onEnterSelection()
                                        }
                                    }
                                )
                            }
                        }
                        if (displayBody.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    if (displayBody.isNotBlank()) {
                        Text(
                            text = displayBody,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = appearance.fontSize.bodySp.sp,
                                lineHeight = appearance.fontSize.lineHeightSp.sp
                            ),
                            color = textColor,
                            modifier = Modifier.padding(horizontal = 2.dp)
                        )
                    }
                }
            }

            if (reaction != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 2.dp,
                    shadowElevation = 1.dp,
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier
                        .padding(
                            top = 2.dp,
                            start = if (isOutgoing) 0.dp else 8.dp,
                            end = if (isOutgoing) 8.dp else 0.dp
                        )
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            if (selectionMode) onToggleSelect() else onReactionClick()
                        }
                        .semantics {
                            contentDescription = "${reaction.label} reaction saved on this device. Tap to change or remove."
                        }
                        .testTag("message_reaction_badge_${message.selectionKey}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = reaction.emoji,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            if (isLastInGroup || isFailed || renderStatus == DeliveryStatus.SENDING || message.protocol == MessageProtocol.MMS) {
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    val timeLabel = if (message.protocol == MessageProtocol.MMS) {
                        "${TimestampFormatter.formatMessageTime(message.timestamp)} · MMS"
                    } else {
                        TimestampFormatter.formatMessageTime(message.timestamp)
                    }
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isFailed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )

                    if (isOutgoing) {
                        Spacer(modifier = Modifier.width(4.dp))
                        when (renderStatus) {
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
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                            }

                            DeliveryStatus.READ -> {
                                Icon(
                                    imageVector = Icons.Rounded.DoneAll,
                                    contentDescription = "Read",
                                    tint = RcsReadBlue,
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuotedReplyBubbleCard(
    replyReference: ReplyReference,
    textColor: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = textColor.copy(alpha = 0.12f),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .semantics {
                contentDescription = "Replying to ${replyReference.quotedSender}: ${replyReference.displaySnippet}. Tap to view original message."
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(textColor.copy(alpha = 0.85f))
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = replyReference.quotedSender.ifBlank { "Message" },
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = replyReference.displaySnippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = textColor.copy(alpha = 0.82f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BubbleAttachmentView(
    attachment: MessageAttachment,
    textColor: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    if (attachment.kind == AttachmentKind.IMAGE && !attachment.uriString.isNullOrBlank()) {
        var previewBitmap by remember(attachment.uriString) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(attachment.uriString) {
            previewBitmap = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = attachment.uriString.toUri()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    var sample = 1
                    while ((bounds.outWidth / sample) > 720 || (bounds.outHeight / sample) > 720) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)?.asImageBitmap()
                    }
                }.getOrNull()
            }
        }

        val bmp = previewBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = attachment.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 240.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
            )
            return
        }
    }

    val icon = when (attachment.kind) {
        AttachmentKind.IMAGE -> Icons.Outlined.Image
        AttachmentKind.VIDEO -> Icons.Outlined.PlayCircleOutline
        AttachmentKind.AUDIO -> Icons.Outlined.AudioFile
        AttachmentKind.VCARD -> Icons.Outlined.ContactPage
        AttachmentKind.LOCATION -> Icons.Outlined.LocationOn
        else -> Icons.Outlined.Description
    }
    Surface(
        color = textColor.copy(alpha = 0.12f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier
                .background(Color.Transparent)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = attachment.kind.label,
                tint = textColor,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = attachment.kind.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = textColor.copy(alpha = 0.78f),
                    maxLines = 1
                )
            }
        }
    }
}

private fun openAttachmentExternally(context: Context, attachment: MessageAttachment) {
    val uriTarget = attachment.uriString ?: attachment.locationLink ?: return
    val uri = runCatching { uriTarget.toUri() }.getOrNull() ?: return
    val intent = Intent(Intent.ACTION_VIEW).apply {
        if (attachment.uriString != null) {
            setDataAndType(uri, attachment.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            data = uri
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
