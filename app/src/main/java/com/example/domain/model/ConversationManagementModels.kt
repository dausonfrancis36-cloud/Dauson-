package com.example.domain.model

import com.example.data.sms.ContactsDataSource

enum class MuteDurationOption(
    val label: String,
    val durationMillis: Long?
) {
    ONE_HOUR("1 hour", 60L * 60L * 1000L),
    EIGHT_HOURS("8 hours", 8L * 60L * 60L * 1000L),
    TWENTY_FOUR_HOURS("24 hours", 24L * 60L * 60L * 1000L),
    ONE_WEEK("1 week", 7L * 24L * 60L * 60L * 1000L),
    UNTIL_UNMUTED("Until I unmute", null)
}

data class ConversationManagementPrefs(
    val pinnedKeys: Set<String> = emptySet(),
    val archivedKeys: Set<String> = emptySet(),
    val manualUnreadKeys: Set<String> = emptySet(),
    val mutedUntilByKey: Map<String, Long> = emptyMap(),
    val localReadUntilByKey: Map<String, Long> = emptyMap()
) {
    companion object {
        const val MUTE_INDEFINITELY_MILLIS = Long.MAX_VALUE
    }
}

object ConversationKeyHelper {
    fun keyFor(address: String, threadId: Long = -1L): String {
        val normalized = ContactsDataSource.normalizePhoneKey(address)
        return if (normalized.isNotBlank()) {
            "addr_$normalized"
        } else {
            "thread_$threadId"
        }
    }
}
