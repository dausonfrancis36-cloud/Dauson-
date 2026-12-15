package com.example.domain.model

enum class MessageType(val rawType: Int) {
    INBOX(1),
    SENT(2),
    DRAFT(3),
    OUTBOX(4),
    FAILED(5),
    QUEUED(6);

    val isOutgoing: Boolean
        get() = this != INBOX

    companion object {
        fun fromRaw(raw: Int): MessageType = entries.firstOrNull { it.rawType == raw } ?: INBOX
    }
}

enum class MessageProtocol {
    SMS,
    MMS,
    RCS
}

enum class DeliveryStatus {
    NONE,
    SENDING,
    SENT,
    DELIVERED,
    FAILED,
    /**
     * Reserved strictly for authentic read receipts from a supported protocol (e.g., RCS).
     * Traditional SMS/MMS must never transition to READ.
     */
    READ
}

data class SmsMessage(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    val type: MessageType,
    val deliveryStatus: DeliveryStatus = DeliveryStatus.NONE,
    val isRead: Boolean = true,
    val localTag: String? = null,
    val failureReason: String? = null,
    val protocol: MessageProtocol = MessageProtocol.SMS,
    val attachments: List<MessageAttachment> = emptyList()
) {
    val selectionKey: String
        get() = localTag?.takeIf { it.isNotBlank() }?.let { "tag_$it" }
            ?: "${protocol.name}_$id"
}

data class Conversation(
    val threadId: Long,
    val address: String,
    val formattedAddress: String,
    val contactName: String?,
    val contactPhotoUri: String?,
    val latestMessage: String,
    val latestTimestamp: Long,
    val isLastOutgoing: Boolean,
    val unreadCount: Int,
    val messageCount: Int,
    val hasMediaAttachment: Boolean = false,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false,
    val mutedUntilMillis: Long? = null,
    val isMarkedUnread: Boolean = false
) {
    val displayTitle: String
        get() = contactName?.takeIf { it.isNotBlank() } ?: formattedAddress

    val hasUnread: Boolean
        get() = unreadCount > 0 || isMarkedUnread

    val conversationKey: String
        get() = ConversationKeyHelper.keyFor(address, threadId)
}

data class ContactInfo(
    val id: Long,
    val displayName: String,
    val phoneNumber: String,
    val normalizedNumber: String,
    val phoneTypeLabel: String,
    val photoUri: String?
)

data class SimCardInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val phoneNumber: String? = null
) {
    val label: String
        get() = buildString {
            append("SIM ${slotIndex + 1}")
            val name = carrierName.ifBlank { displayName }
            if (name.isNotBlank()) {
                append(" · ")
                append(name)
            }
        }
}

enum class CellularReadiness {
    READY,
    NO_TELEPHONY_HARDWARE,
    AIRPLANE_MODE_ON,
    NO_SIM_CARD,
    SIM_LOCKED,
    NO_CELLULAR_SIGNAL
}

data class CellularStatus(
    val readiness: CellularReadiness,
    val activeSims: List<SimCardInfo> = emptyList(),
    val statusMessage: String? = null
) {
    val canAttemptSend: Boolean
        get() = readiness == CellularReadiness.READY
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}
