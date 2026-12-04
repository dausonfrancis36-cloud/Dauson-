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

enum class DeliveryStatus {
    NONE,
    SENDING,
    SENT,
    DELIVERED,
    FAILED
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
    val localTag: String? = null
)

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
    val messageCount: Int
) {
    val displayTitle: String
        get() = contactName?.takeIf { it.isNotBlank() } ?: formattedAddress
}

data class ContactInfo(
    val id: Long,
    val displayName: String,
    val phoneNumber: String,
    val normalizedNumber: String,
    val phoneTypeLabel: String,
    val photoUri: String?
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}
