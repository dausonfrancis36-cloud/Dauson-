package com.example.domain.model

import java.util.Locale

enum class AttachmentKind(val label: String) {
    IMAGE("Photo"),
    VIDEO("Video"),
    AUDIO("Audio"),
    DOCUMENT("Document"),
    VCARD("Contact Card"),
    LOCATION("Location")
}

enum class MmsCompatibility {
    COMPATIBLE,
    REQUIRES_COMPRESSION,
    UNSUPPORTED_DIRECT_MMS
}

data class MessageAttachment(
    val id: String,
    val kind: AttachmentKind,
    val uriString: String? = null,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val vCardPayload: String? = null,
    val locationCoordinates: String? = null,
    val locationLink: String? = null,
    val compatibility: MmsCompatibility = MmsCompatibility.COMPATIBLE,
    val compatibilityNote: String? = null
) {
    val canSendOverMms: Boolean
        get() = compatibility != MmsCompatibility.UNSUPPORTED_DIRECT_MMS

    val formattedSize: String
        get() = formatByteSize(sizeBytes)
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
