package com.example.domain.conversation

import com.example.domain.model.Conversation
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.MuteDurationOption

data class PartitionedConversations(
    val activeInbox: List<Conversation>,
    val archived: List<Conversation>,
    val totalUnreadCount: Int
)

object ConversationStateManager {

    fun isMutedAt(
        prefs: ConversationManagementPrefs,
        conversationKey: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val until = prefs.mutedUntilByKey[conversationKey] ?: return false
        return until == ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS || until > nowMillis
    }

    fun computeMuteUntilTimestamp(
        option: MuteDurationOption,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val dur = option.durationMillis
            ?: return ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS
        return nowMillis + dur
    }

    fun applyAndPartition(
        baseConversations: List<Conversation>,
        prefs: ConversationManagementPrefs,
        nowMillis: Long = System.currentTimeMillis()
    ): PartitionedConversations {
        val seenKeys = HashSet<String>(baseConversations.size * 2)
        val enriched = mutableListOf<Conversation>()

        for (conv in baseConversations) {
            val key = ConversationKeyHelper.keyFor(conv.address, conv.threadId)
            // Guard against duplicate conversation entries for the same canonical target
            if (!seenKeys.add(key)) continue

            val isPinned = key in prefs.pinnedKeys
            val isArchived = key in prefs.archivedKeys
            val muteExpiry = prefs.mutedUntilByKey[key]
            val isMuted = muteExpiry != null &&
                (muteExpiry == ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS || muteExpiry > nowMillis)
            val isManualUnread = key in prefs.manualUnreadKeys
            val readUntil = prefs.localReadUntilByKey[key] ?: 0L
            val effectiveUnreadCount = if (conv.unreadCount > 0 && readUntil >= conv.latestTimestamp) {
                0
            } else {
                conv.unreadCount
            }

            enriched.add(
                conv.copy(
                    unreadCount = effectiveUnreadCount,
                    isPinned = isPinned,
                    isArchived = isArchived,
                    isMuted = isMuted,
                    mutedUntilMillis = if (isMuted) muteExpiry else null,
                    isMarkedUnread = isManualUnread
                )
            )
        }

        val activeInbox = enriched
            .filterNot { it.isArchived }
            .sortedWith(
                compareByDescending<Conversation> { it.isPinned }
                    .thenByDescending { it.latestTimestamp }
            )

        val archived = enriched
            .filter { it.isArchived }
            .sortedByDescending { it.latestTimestamp }

        val totalUnread = activeInbox.sumOf { conv ->
            when {
                conv.unreadCount > 0 -> conv.unreadCount
                conv.isMarkedUnread -> 1
                else -> 0
            }
        }

        return PartitionedConversations(
            activeInbox = activeInbox,
            archived = archived,
            totalUnreadCount = totalUnread
        )
    }
}
