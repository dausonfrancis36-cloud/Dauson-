package com.example.domain.model

import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SenderIdRecognizer

enum class MessageReactionType(
    val emoji: String,
    val label: String
) {
    LOVE("❤️", "Love"),
    LAUGH("😂", "Laugh"),
    LIKE("👍", "Like"),
    SAD("😢", "Sad"),
    SURPRISED("😮", "Surprised"),
    FIRE("🔥", "Fire");

    companion object {
        fun fromName(raw: String?): MessageReactionType? {
            if (raw.isNullOrBlank()) return null
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        }
    }
}

data class ReplyReference(
    val replyToKey: String,
    val replyToThreadId: Long,
    val quotedSender: String,
    val quotedBody: String,
    val attachmentSummary: String? = null,
    val wirePrefix: String = ""
) {
    val displaySnippet: String
        get() = quotedBody.ifBlank { attachmentSummary.orEmpty() }.ifBlank { "Message" }
}

object QuotedReplyFormatter {
    private const val MAX_SNIPPET_CHARS = 56

    fun senderLabelFor(
        message: SmsMessage,
        contactName: String?,
        formattedAddress: String
    ): String {
        return if (message.type.isOutgoing) {
            "You"
        } else {
            SenderIdRecognizer.resolveDisplayTitle(message.address, contactName)
                ?: formattedAddress.ifBlank { message.address }
        }
    }

    fun cleanOriginalBody(
        message: SmsMessage,
        existingReplyRef: ReplyReference?
    ): String {
        val raw = message.body.trim()
        if (raw.isBlank()) return ""
        val prefix = existingReplyRef?.wirePrefix ?: return raw
        if (prefix.isBlank()) return raw
        val trimmedPrefix = prefix.trimEnd()
        return when {
            raw == trimmedPrefix -> ""
            raw.startsWith(prefix) -> raw.removePrefix(prefix).trim()
            else -> raw
        }
    }

    fun displayBody(
        message: SmsMessage,
        replyRef: ReplyReference?
    ): String {
        val raw = message.body
        val prefix = replyRef?.wirePrefix
        if (prefix.isNullOrBlank()) return raw
        val trimmedPrefix = prefix.trimEnd()
        return when {
            raw.trim() == trimmedPrefix -> ""
            raw.startsWith(prefix) -> raw.removePrefix(prefix).trimStart('\n', ' ')
            else -> raw
        }
    }

    fun summarizeAttachments(attachments: List<MessageAttachment>): String? {
        if (attachments.isEmpty()) return null
        val first = attachments.first()
        val label = first.kind.label
        return if (attachments.size > 1) {
            "$label (+${attachments.size - 1})"
        } else {
            "$label · ${first.displayName}".take(MAX_SNIPPET_CHARS)
        }
    }

    fun buildWirePrefix(
        quotedSender: String,
        quotedBody: String,
        attachmentSummary: String?
    ): String {
        val singleLine = quotedBody.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val quoteText = when {
            singleLine.isNotEmpty() -> {
                val clipped = if (singleLine.length > MAX_SNIPPET_CHARS) {
                    singleLine.take(MAX_SNIPPET_CHARS - 1).trimEnd() + "…"
                } else {
                    singleLine
                }
                "\"$clipped\""
            }
            !attachmentSummary.isNullOrBlank() -> "[$attachmentSummary]"
            else -> "[Message]"
        }
        return "Replying to $quotedSender: $quoteText\n"
    }

    fun buildReplyReference(
        target: SmsMessage,
        targetExistingReply: ReplyReference?,
        contactName: String?,
        formattedAddress: String
    ): ReplyReference {
        val sender = senderLabelFor(target, contactName, formattedAddress)
        val cleanBody = cleanOriginalBody(target, targetExistingReply)
        val attachmentSummary = summarizeAttachments(target.attachments)
        val wirePrefix = buildWirePrefix(sender, cleanBody, attachmentSummary)
        return ReplyReference(
            replyToKey = target.selectionKey,
            replyToThreadId = target.threadId,
            quotedSender = sender,
            quotedBody = cleanBody,
            attachmentSummary = attachmentSummary,
            wirePrefix = wirePrefix
        )
    }
}

data class PendingMessageFingerprint(
    val normalizedAddress: String,
    val body: String,
    val timestamp: Long,
    val protocol: MessageProtocol
) {
    fun matchesMessage(message: SmsMessage, requirePersisted: Boolean): Boolean {
        if (requirePersisted && message.id <= 0L) return false
        if (message.protocol != protocol) return false
        val msgNormalized = ContactsDataSource.normalizePhoneKey(message.address)
            .ifBlank { message.address.trim() }
        if (normalizedAddress.isNotBlank() && msgNormalized != normalizedAddress) return false
        val cleanTarget = body.trim()
        val cleanCandidate = message.body.trim()
        if (cleanTarget.isNotEmpty() && cleanCandidate != cleanTarget) return false
        val delta = kotlin.math.abs(message.timestamp - timestamp)
        return delta <= MATCH_WINDOW_MILLIS
    }

    fun matchesPersisted(message: SmsMessage): Boolean = matchesMessage(message, requirePersisted = true)

    companion object {
        private const val MATCH_WINDOW_MILLIS = 120_000L

        fun fromMessage(message: SmsMessage): PendingMessageFingerprint {
            return PendingMessageFingerprint(
                normalizedAddress = ContactsDataSource.normalizePhoneKey(message.address)
                    .ifBlank { message.address.trim() },
                body = message.body.trim(),
                timestamp = message.timestamp,
                protocol = message.protocol
            )
        }
    }
}
