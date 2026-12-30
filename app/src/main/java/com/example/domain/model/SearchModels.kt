package com.example.domain.model

enum class SearchProtocolFilter(val label: String) {
    ALL("All"),
    SMS_ONLY("SMS"),
    MMS_ONLY("MMS")
}

enum class SearchAttachmentFilter(val label: String) {
    ANY_MESSAGE("Any"),
    WITH_ATTACHMENTS("Has attachment"),
    PHOTO("Photos"),
    VIDEO("Videos"),
    AUDIO("Audio"),
    DOCUMENT("Documents"),
    VCARD("Contacts"),
    LOCATION("Location")
}

enum class SearchDateFilter(val label: String) {
    ANY_TIME("Any time"),
    TODAY("Today"),
    LAST_7_DAYS("Last 7 days"),
    LAST_30_DAYS("Last 30 days"),
    CUSTOM_RANGE("Date range")
}

enum class SearchSortOrder(val label: String) {
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first")
}

data class SearchCriteria(
    val query: String = "",
    val protocolFilter: SearchProtocolFilter = SearchProtocolFilter.ALL,
    val attachmentFilter: SearchAttachmentFilter = SearchAttachmentFilter.ANY_MESSAGE,
    val dateFilter: SearchDateFilter = SearchDateFilter.ANY_TIME,
    val customStartMillis: Long? = null,
    val customEndMillis: Long? = null,
    val sortOrder: SearchSortOrder = SearchSortOrder.NEWEST_FIRST
) {
    val trimmedQuery: String
        get() = query.trim()

    val hasActiveFilters: Boolean
        get() = protocolFilter != SearchProtocolFilter.ALL ||
            attachmentFilter != SearchAttachmentFilter.ANY_MESSAGE ||
            dateFilter != SearchDateFilter.ANY_TIME

    val isActive: Boolean
        get() = trimmedQuery.isNotEmpty() || hasActiveFilters
}

enum class SearchMatchField {
    CONTACT_NAME,
    PHONE_NUMBER,
    MESSAGE_TEXT,
    ATTACHMENT,
    FILTER_ONLY
}

data class SmartSearchResult(
    val uniqueKey: String,
    val messageId: Long,
    val localTag: String?,
    val threadId: Long,
    val address: String,
    val formattedAddress: String,
    val contactName: String?,
    val contactPhotoUri: String?,
    val body: String,
    val previewText: String,
    val timestamp: Long,
    val protocol: MessageProtocol,
    val isOutgoing: Boolean,
    val attachments: List<MessageAttachment>,
    val matchField: SearchMatchField,
    val matchedAttachmentLabel: String? = null,
    val isUnread: Boolean = false
) {
    val displayTitle: String
        get() = contactName?.takeIf { it.isNotBlank() } ?: formattedAddress.ifBlank { address }

    val highlightKey: String
        get() = "${protocol.name}_${messageId}_${localTag.orEmpty()}"
}

data class SmartSearchOutput(
    val results: List<SmartSearchResult> = emptyList(),
    val matchingContacts: List<ContactInfo> = emptyList()
)
