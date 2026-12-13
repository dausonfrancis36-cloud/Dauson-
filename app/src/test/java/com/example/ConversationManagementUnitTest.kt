package com.example

import com.example.domain.conversation.ConversationStateManager
import com.example.domain.model.Conversation
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.MuteDurationOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationManagementUnitTest {

    private fun sampleConversation(
        threadId: Long,
        address: String,
        timestamp: Long,
        unreadCount: Int = 0,
        messageCount: Int = 5
    ): Conversation = Conversation(
        threadId = threadId,
        address = address,
        formattedAddress = address,
        contactName = "Contact $threadId",
        contactPhotoUri = null,
        latestMessage = "Message at $timestamp",
        latestTimestamp = timestamp,
        isLastOutgoing = false,
        unreadCount = unreadCount,
        messageCount = messageCount
    )

    @Test
    fun multiplePinnedConversationsStayAtTopSortedByTimestampWithinEachGroup() {
        val c1 = sampleConversation(1L, "+15550000001", timestamp = 1_000L)
        val c2 = sampleConversation(2L, "+15550000002", timestamp = 4_000L)
        val c3 = sampleConversation(3L, "+15550000003", timestamp = 2_000L)
        val c4 = sampleConversation(4L, "+15550000004", timestamp = 5_000L)

        val prefs = ConversationManagementPrefs(
            pinnedKeys = setOf(c1.conversationKey, c3.conversationKey)
        )

        val result = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(c1, c2, c3, c4),
            prefs = prefs
        )

        assertEquals(listOf(3L, 1L, 4L, 2L), result.activeInbox.map { it.threadId })
        assertTrue(result.activeInbox[0].isPinned)
        assertTrue(result.activeInbox[1].isPinned)
        assertFalse(result.activeInbox[2].isPinned)
        assertFalse(result.activeInbox[3].isPinned)

        // Unpinning restores original timestamp ordering
        val unpinnedResult = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(c1, c2, c3, c4),
            prefs = ConversationManagementPrefs(pinnedKeys = emptySet())
        )
        assertEquals(listOf(4L, 2L, 3L, 1L), unpinnedResult.activeInbox.map { it.threadId })
    }

    @Test
    fun archivingMovesConversationOutOfInboxWithoutModifyingMessageCountAndRestoringBringsItBack() {
        val c1 = sampleConversation(10L, "+15551110010", timestamp = 3_000L, messageCount = 42)
        val c2 = sampleConversation(20L, "+15551110020", timestamp = 5_000L, messageCount = 12)

        val archivedPrefs = ConversationManagementPrefs(
            archivedKeys = setOf(c1.conversationKey)
        )

        val partitioned = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(c1, c2),
            prefs = archivedPrefs
        )

        assertEquals(listOf(20L), partitioned.activeInbox.map { it.threadId })
        assertEquals(listOf(10L), partitioned.archived.map { it.threadId })
        assertEquals(42, partitioned.archived.first().messageCount)
        assertTrue(partitioned.archived.first().isArchived)

        // Restoring returns c1 to inbox sorted by timestamp
        val restored = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(c1, c2),
            prefs = ConversationManagementPrefs()
        )
        assertTrue(restored.archived.isEmpty())
        assertEquals(listOf(20L, 10L), restored.activeInbox.map { it.threadId })
    }

    @Test
    fun manualUnreadSetsHasUnreadAndUpdatesTotalCountWithoutMutatingSystemUnreadCount() {
        val c1 = sampleConversation(1L, "+15552220001", timestamp = 2_000L, unreadCount = 0)
        val c2 = sampleConversation(2L, "+15552220002", timestamp = 3_000L, unreadCount = 3)

        val prefs = ConversationManagementPrefs(
            manualUnreadKeys = setOf(c1.conversationKey)
        )

        val partitioned = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(c1, c2),
            prefs = prefs
        )

        val conv1 = partitioned.activeInbox.first { it.threadId == 1L }
        assertEquals(0, conv1.unreadCount)
        assertTrue(conv1.isMarkedUnread)
        assertTrue(conv1.hasUnread)
        assertEquals(4, partitioned.totalUnreadCount)

        // Archived threads do not inflate main inbox unread badge count
        val archivedPrefs = ConversationManagementPrefs(
            archivedKeys = setOf(c1.conversationKey),
            manualUnreadKeys = setOf(c1.conversationKey)
        )
        val partitionedArchived = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(c1, c2),
            prefs = archivedPrefs
        )
        assertEquals(3, partitionedArchived.totalUnreadCount)
    }

    @Test
    fun muteDurationsAndExpirySuppressOnlyTargetConversationAndClearAfterExpiry() {
        val now = 1_700_000_000_000L
        val target = sampleConversation(1L, "+15553330001", timestamp = now)
        val other = sampleConversation(2L, "+15553330002", timestamp = now - 1_000L)

        val oneHourUntil = ConversationStateManager.computeMuteUntilTimestamp(MuteDurationOption.ONE_HOUR, now)
        val eightHoursUntil = ConversationStateManager.computeMuteUntilTimestamp(MuteDurationOption.EIGHT_HOURS, now)
        val dayUntil = ConversationStateManager.computeMuteUntilTimestamp(MuteDurationOption.TWENTY_FOUR_HOURS, now)
        val weekUntil = ConversationStateManager.computeMuteUntilTimestamp(MuteDurationOption.ONE_WEEK, now)
        val foreverUntil = ConversationStateManager.computeMuteUntilTimestamp(MuteDurationOption.UNTIL_UNMUTED, now)

        assertEquals(now + 3_600_000L, oneHourUntil)
        assertEquals(now + 8 * 3_600_000L, eightHoursUntil)
        assertEquals(now + 24 * 3_600_000L, dayUntil)
        assertEquals(now + 7 * 24 * 3_600_000L, weekUntil)
        assertEquals(ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS, foreverUntil)

        val prefs = ConversationManagementPrefs(
            mutedUntilByKey = mapOf(target.conversationKey to oneHourUntil)
        )

        // Active before expiry
        assertTrue(ConversationStateManager.isMutedAt(prefs, target.conversationKey, now + 1000L))
        assertFalse(ConversationStateManager.isMutedAt(prefs, other.conversationKey, now + 1000L))

        val activePartition = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(target, other),
            prefs = prefs,
            nowMillis = now + 60_000L
        )
        assertTrue(activePartition.activeInbox.first { it.threadId == 1L }.isMuted)
        assertFalse(activePartition.activeInbox.first { it.threadId == 2L }.isMuted)

        // Expired at boundary and afterwards
        assertFalse(ConversationStateManager.isMutedAt(prefs, target.conversationKey, oneHourUntil))
        assertFalse(ConversationStateManager.isMutedAt(prefs, target.conversationKey, oneHourUntil + 1L))
        val expiredPartition = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(target, other),
            prefs = prefs,
            nowMillis = oneHourUntil + 1L
        )
        assertFalse(expiredPartition.activeInbox.first { it.threadId == 1L }.isMuted)
        assertNull(expiredPartition.activeInbox.first { it.threadId == 1L }.mutedUntilMillis)
    }

    @Test
    fun canonicalKeyMatchesFormattedVariantsAndDeduplicatesDuplicateThreads() {
        val k1 = ConversationKeyHelper.keyFor("+1 (555) 777-8899", threadId = 5L)
        val k2 = ConversationKeyHelper.keyFor("5557778899", threadId = 99L)
        assertEquals(k1, k2)

        val first = sampleConversation(5L, "+1 (555) 777-8899", timestamp = 9_000L)
        val duplicate = sampleConversation(99L, "5557778899", timestamp = 8_000L)
        val result = ConversationStateManager.applyAndPartition(
            baseConversations = listOf(first, duplicate),
            prefs = ConversationManagementPrefs(pinnedKeys = setOf(k2))
        )

        assertEquals(1, result.activeInbox.size)
        assertEquals(5L, result.activeInbox.first().threadId)
        assertTrue(result.activeInbox.first().isPinned)
    }
}
