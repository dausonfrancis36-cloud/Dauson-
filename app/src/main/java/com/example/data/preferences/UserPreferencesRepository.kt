package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.conversation.ConversationStateManager
import com.example.domain.model.AppThemePreset
import com.example.domain.model.BackupConversationMeta
import com.example.domain.model.BubbleStyle
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ChatBackgroundStyle
import com.example.domain.model.ChatFontSizeOption
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.IncomingColorOption
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageReactionType
import com.example.domain.model.MessageSpacingOption
import com.example.domain.model.OutgoingColorOption
import com.example.domain.model.PendingMessageFingerprint
import com.example.domain.model.ReplyReference
import com.example.domain.model.SmsMessage
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.swiftSmsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "swift_sms_prefs"
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val THEME_PRESET = stringPreferencesKey("theme_preset")
        val BUBBLE_STYLE = stringPreferencesKey("bubble_style")
        val OUTGOING_COLOR = stringPreferencesKey("outgoing_bubble_color")
        val INCOMING_COLOR = stringPreferencesKey("incoming_bubble_color")
        val BUBBLE_CORNER_RADIUS = intPreferencesKey("bubble_corner_radius_dp")
        val CHAT_BACKGROUND_STYLE = stringPreferencesKey("chat_background_style")
        val MESSAGE_SPACING = stringPreferencesKey("message_spacing")
        val CHAT_FONT_SIZE = stringPreferencesKey("chat_font_size")
        val DEFAULT_SMS_BANNER_DISMISSED = booleanPreferencesKey("default_sms_banner_dismissed")
        val NOTIFICATION_BANNER_DISMISSED = booleanPreferencesKey("notification_banner_dismissed")
        val RECENT_SEARCHES_JSON = stringPreferencesKey("recent_searches_json")
        val CONVERSATION_MANAGEMENT_JSON = stringPreferencesKey("conversation_management_json")
        val MESSAGE_REACTIONS_JSON = stringPreferencesKey("message_reactions_json")
        val PENDING_MESSAGE_REACTIONS_JSON = stringPreferencesKey("pending_message_reactions_json")
        val MESSAGE_REPLIES_JSON = stringPreferencesKey("message_replies_json")
        val PENDING_MESSAGE_REPLIES_JSON = stringPreferencesKey("pending_message_replies_json")
        fun draftKey(addressKey: String) = stringPreferencesKey("draft_$addressKey")
    }

    internal suspend fun clearAllForTest() {
        context.swiftSmsDataStore.edit { it.clear() }
    }

    val themeMode: Flow<ThemeMode> = context.swiftSmsDataStore.data.map { prefs ->
        val raw = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name
        runCatching { ThemeMode.valueOf(raw) }.getOrDefault(ThemeMode.SYSTEM)
    }

    val chatAppearance: Flow<ChatAppearancePreferences> = context.swiftSmsDataStore.data.map { prefs ->
        ChatAppearancePreferences(
            themePreset = AppThemePreset.fromName(prefs[Keys.THEME_PRESET]),
            bubbleStyle = BubbleStyle.fromName(prefs[Keys.BUBBLE_STYLE]),
            outgoingColor = OutgoingColorOption.fromName(prefs[Keys.OUTGOING_COLOR]),
            incomingColor = IncomingColorOption.fromName(prefs[Keys.INCOMING_COLOR]),
            cornerRadiusDp = (prefs[Keys.BUBBLE_CORNER_RADIUS]
                ?: ChatAppearancePreferences.DEFAULT_CORNER_RADIUS_DP)
                .coerceIn(
                    ChatAppearancePreferences.MIN_CORNER_RADIUS_DP,
                    ChatAppearancePreferences.MAX_CORNER_RADIUS_DP
                ),
            backgroundStyle = ChatBackgroundStyle.fromName(prefs[Keys.CHAT_BACKGROUND_STYLE]),
            messageSpacing = MessageSpacingOption.fromName(prefs[Keys.MESSAGE_SPACING]),
            fontSize = ChatFontSizeOption.fromName(prefs[Keys.CHAT_FONT_SIZE])
        )
    }

    val isDefaultSmsBannerDismissed: Flow<Boolean> = context.swiftSmsDataStore.data.map { prefs ->
        prefs[Keys.DEFAULT_SMS_BANNER_DISMISSED] ?: false
    }

    val isNotificationBannerDismissed: Flow<Boolean> = context.swiftSmsDataStore.data.map { prefs ->
        prefs[Keys.NOTIFICATION_BANNER_DISMISSED] ?: false
    }

    val recentSearches: Flow<List<String>> = context.swiftSmsDataStore.data.map { prefs ->
        decodeHistoryList(prefs[Keys.RECENT_SEARCHES_JSON])
    }

    val conversationManagement: Flow<ConversationManagementPrefs> = context.swiftSmsDataStore.data.map { prefs ->
        decodeConversationManagement(prefs[Keys.CONVERSATION_MANAGEMENT_JSON])
    }

    val messageReactions: Flow<Map<String, MessageReactionType>> = context.swiftSmsDataStore.data.map { prefs ->
        decodeReactionsMap(prefs[Keys.MESSAGE_REACTIONS_JSON])
    }

    val replyReferences: Flow<Map<String, ReplyReference>> = context.swiftSmsDataStore.data.map { prefs ->
        decodeRepliesMap(prefs[Keys.MESSAGE_REPLIES_JSON])
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.swiftSmsDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun setChatAppearance(appearance: ChatAppearancePreferences) {
        context.swiftSmsDataStore.edit { prefs ->
            prefs[Keys.THEME_PRESET] = appearance.themePreset.name
            prefs[Keys.BUBBLE_STYLE] = appearance.bubbleStyle.name
            prefs[Keys.OUTGOING_COLOR] = appearance.outgoingColor.name
            prefs[Keys.INCOMING_COLOR] = appearance.incomingColor.name
            prefs[Keys.BUBBLE_CORNER_RADIUS] = appearance.safeCornerRadiusDp
            prefs[Keys.CHAT_BACKGROUND_STYLE] = appearance.backgroundStyle.name
            prefs[Keys.MESSAGE_SPACING] = appearance.messageSpacing.name
            prefs[Keys.CHAT_FONT_SIZE] = appearance.fontSize.name
        }
    }

    suspend fun setDefaultSmsBannerDismissed(dismissed: Boolean) {
        context.swiftSmsDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_SMS_BANNER_DISMISSED] = dismissed
        }
    }

    suspend fun setNotificationBannerDismissed(dismissed: Boolean) {
        context.swiftSmsDataStore.edit { prefs ->
            prefs[Keys.NOTIFICATION_BANNER_DISMISSED] = dismissed
        }
    }

    suspend fun addSearchHistory(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        context.swiftSmsDataStore.edit { prefs ->
            val current = decodeHistoryList(prefs[Keys.RECENT_SEARCHES_JSON])
            val updated = (listOf(clean) + current.filterNot { it.equals(clean, ignoreCase = true) })
                .take(MAX_SEARCH_HISTORY)
            prefs[Keys.RECENT_SEARCHES_JSON] = encodeHistoryList(updated)
        }
    }

    suspend fun removeSearchHistoryItem(query: String) {
        context.swiftSmsDataStore.edit { prefs ->
            val current = decodeHistoryList(prefs[Keys.RECENT_SEARCHES_JSON])
            val updated = current.filterNot { it.equals(query.trim(), ignoreCase = true) }
            if (updated.isEmpty()) {
                prefs.remove(Keys.RECENT_SEARCHES_JSON)
            } else {
                prefs[Keys.RECENT_SEARCHES_JSON] = encodeHistoryList(updated)
            }
        }
    }

    suspend fun clearSearchHistory() {
        context.swiftSmsDataStore.edit { prefs ->
            prefs.remove(Keys.RECENT_SEARCHES_JSON)
        }
    }

    suspend fun setPinned(keys: Collection<String>, pinned: Boolean) {
        if (keys.isEmpty()) return
        editConversationManagement { current ->
            val updatedPins = if (pinned) {
                current.pinnedKeys + keys
            } else {
                current.pinnedKeys - keys.toSet()
            }
            // Pinning an archived conversation restores it cleanly to active inbox
            val updatedArchives = if (pinned) {
                current.archivedKeys - keys.toSet()
            } else {
                current.archivedKeys
            }
            current.copy(pinnedKeys = updatedPins, archivedKeys = updatedArchives)
        }
    }

    suspend fun setArchived(keys: Collection<String>, archived: Boolean) {
        if (keys.isEmpty()) return
        val keySet = keys.toSet()
        editConversationManagement { current ->
            val updatedArchives = if (archived) {
                current.archivedKeys + keySet
            } else {
                current.archivedKeys - keySet
            }
            // Archiving removes pin so archived threads don't jump back as pinned until explicitly re-pinned
            val updatedPins = if (archived) {
                current.pinnedKeys - keySet
            } else {
                current.pinnedKeys
            }
            current.copy(pinnedKeys = updatedPins, archivedKeys = updatedArchives)
        }
    }

    suspend fun setManualUnread(keys: Collection<String>, unread: Boolean) {
        if (keys.isEmpty()) return
        val keySet = keys.toSet()
        if (!unread) {
            val current = conversationManagement.first()
            if (current.manualUnreadKeys.none { it in keySet }) return
        }
        editConversationManagement { current ->
            val updated = if (unread) {
                current.manualUnreadKeys + keySet
            } else {
                current.manualUnreadKeys - keySet
            }
            current.copy(manualUnreadKeys = updated)
        }
    }

    suspend fun markConversationsReadLocally(readUntilByKey: Map<String, Long>) {
        if (readUntilByKey.isEmpty()) return
        val keySet = readUntilByKey.keys
        editConversationManagement { current ->
            val updatedReadUntil = current.localReadUntilByKey.toMutableMap()
            readUntilByKey.forEach { (key, timestamp) ->
                if (key.isNotBlank() && timestamp > 0L) {
                    val prev = updatedReadUntil[key] ?: 0L
                    updatedReadUntil[key] = maxOf(prev, timestamp)
                }
            }
            current.copy(
                manualUnreadKeys = current.manualUnreadKeys - keySet,
                localReadUntilByKey = updatedReadUntil
            )
        }
    }

    suspend fun muteConversations(keys: Collection<String>, mutedUntilMillis: Long) {
        if (keys.isEmpty()) return
        editConversationManagement { current ->
            val updatedMutes = current.mutedUntilByKey.toMutableMap()
            keys.forEach { key -> updatedMutes[key] = mutedUntilMillis }
            current.copy(mutedUntilByKey = updatedMutes)
        }
    }

    suspend fun unmuteConversations(keys: Collection<String>) {
        if (keys.isEmpty()) return
        editConversationManagement { current ->
            val updatedMutes = current.mutedUntilByKey.toMutableMap()
            keys.forEach { key -> updatedMutes.remove(key) }
            current.copy(mutedUntilByKey = updatedMutes)
        }
    }

    suspend fun cleanupConversationPrefs(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val keySet = keys.toSet()
        editConversationManagement { current ->
            current.copy(
                pinnedKeys = current.pinnedKeys - keySet,
                archivedKeys = current.archivedKeys - keySet,
                manualUnreadKeys = current.manualUnreadKeys - keySet,
                mutedUntilByKey = current.mutedUntilByKey - keySet,
                localReadUntilByKey = current.localReadUntilByKey - keySet
            )
        }
    }

    /**
     * Merges restored conversation metadata without removing any existing user preferences.
     */
    suspend fun mergeRestoredConversationMeta(metaList: List<BackupConversationMeta>): Int {
        if (metaList.isEmpty()) return 0
        val now = System.currentTimeMillis()
        var mergedCount = 0
        editConversationManagement { current ->
            val pins = current.pinnedKeys.toMutableSet()
            val archives = current.archivedKeys.toMutableSet()
            val unread = current.manualUnreadKeys.toMutableSet()
            val mutes = current.mutedUntilByKey.toMutableMap()

            for (meta in metaList) {
                val key = meta.conversationKey.trim()
                if (key.isBlank()) continue
                var touched = false
                if (meta.isPinned && key !in archives && pins.add(key)) touched = true
                if (meta.isArchived && key !in pins && archives.add(key)) touched = true
                if (meta.isMarkedUnread && unread.add(key)) touched = true
                val muteUntil = meta.mutedUntilMillis
                if (muteUntil != null &&
                    (muteUntil == ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS || muteUntil > now)
                ) {
                    val existingMute = mutes[key]
                    if (existingMute == null ||
                        (existingMute != ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS &&
                            (muteUntil == ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS || muteUntil > existingMute))
                    ) {
                        mutes[key] = muteUntil
                        touched = true
                    }
                }
                if (touched) mergedCount++
            }
            current.copy(
                pinnedKeys = pins,
                archivedKeys = archives,
                manualUnreadKeys = unread,
                mutedUntilByKey = mutes
            )
        }
        return mergedCount
    }

    /**
     * Handles incoming SMS/MMS arrival policy:
     * 1. Automatically unarchives the thread so incoming replies are never missed.
     * 2. Clears redundant manual-unread marker and local read watermark so the new message shows unread.
     * 3. Prunes any expired mute timestamps and returns whether notifications should be muted.
     */
    suspend fun onIncomingMessageForConversation(address: String, threadId: Long): Boolean {
        val key = ConversationKeyHelper.keyFor(address, threadId)
        val now = System.currentTimeMillis()
        var isMutedNow = false
        editConversationManagement { current ->
            val activeMutes = current.mutedUntilByKey.filterValues { until ->
                until == ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS || until > now
            }
            val updated = current.copy(
                archivedKeys = current.archivedKeys - key,
                manualUnreadKeys = current.manualUnreadKeys - key,
                mutedUntilByKey = activeMutes,
                localReadUntilByKey = current.localReadUntilByKey - key
            )
            isMutedNow = ConversationStateManager.isMutedAt(updated, key, now)
            updated
        }
        return isMutedNow
    }

    private suspend fun editConversationManagement(
        transform: (ConversationManagementPrefs) -> ConversationManagementPrefs
    ) {
        val now = System.currentTimeMillis()
        context.swiftSmsDataStore.edit { prefs ->
            val current = decodeConversationManagement(prefs[Keys.CONVERSATION_MANAGEMENT_JSON])
            val transformed = transform(current)
            val prunedMutes = transformed.mutedUntilByKey.filterValues { until ->
                until == ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS || until > now
            }
            val cleaned = transformed.copy(mutedUntilByKey = prunedMutes)
            if (cleaned.pinnedKeys.isEmpty() &&
                cleaned.archivedKeys.isEmpty() &&
                cleaned.manualUnreadKeys.isEmpty() &&
                cleaned.mutedUntilByKey.isEmpty() &&
                cleaned.localReadUntilByKey.isEmpty()
            ) {
                prefs.remove(Keys.CONVERSATION_MANAGEMENT_JSON)
            } else {
                prefs[Keys.CONVERSATION_MANAGEMENT_JSON] = encodeConversationManagement(cleaned)
            }
        }
    }

    fun observeDraft(addressKey: String): Flow<String> = context.swiftSmsDataStore.data.map { prefs ->
        prefs[Keys.draftKey(sanitizeKey(addressKey))] ?: ""
    }

    suspend fun saveDraft(addressKey: String, text: String) {
        val key = Keys.draftKey(sanitizeKey(addressKey))
        context.swiftSmsDataStore.edit { prefs ->
            if (text.isBlank()) {
                prefs.remove(key)
            } else {
                prefs[key] = text
            }
        }
    }

    suspend fun toggleMessageReaction(
        messageKey: String,
        reaction: MessageReactionType,
        pendingFingerprint: PendingMessageFingerprint? = null
    ) {
        if (messageKey.isBlank()) return
        context.swiftSmsDataStore.edit { prefs ->
            val current = decodeReactionsMap(prefs[Keys.MESSAGE_REACTIONS_JSON]).toMutableMap()
            val pending = decodePendingReactionsList(prefs[Keys.PENDING_MESSAGE_REACTIONS_JSON]).toMutableList()
            val existing = current[messageKey]
            if (existing == reaction) {
                current.remove(messageKey)
                pending.removeAll { it.tempKey == messageKey }
            } else {
                current[messageKey] = reaction
                pending.removeAll { it.tempKey == messageKey }
                if (pendingFingerprint != null && messageKey.startsWith("tag_")) {
                    pending.add(
                        PendingReactionEntry(
                            tempKey = messageKey,
                            reaction = reaction,
                            fingerprint = pendingFingerprint
                        )
                    )
                }
            }
            writeReactionsState(prefs, current, pending)
        }
    }

    suspend fun removeMessageReaction(messageKey: String) {
        if (messageKey.isBlank()) return
        context.swiftSmsDataStore.edit { prefs ->
            val current = decodeReactionsMap(prefs[Keys.MESSAGE_REACTIONS_JSON]).toMutableMap()
            val pending = decodePendingReactionsList(prefs[Keys.PENDING_MESSAGE_REACTIONS_JSON]).toMutableList()
            val removedReaction = current.remove(messageKey) != null
            val removedPending = pending.removeAll { it.tempKey == messageKey }
            if (removedReaction || removedPending) {
                writeReactionsState(prefs, current, pending)
            }
        }
    }

    suspend fun removeAnnotationsForKeys(messageKeys: Collection<String>) {
        if (messageKeys.isEmpty()) return
        val keySet = messageKeys.toSet()
        context.swiftSmsDataStore.edit { prefs ->
            val currentReactions = decodeReactionsMap(prefs[Keys.MESSAGE_REACTIONS_JSON]).toMutableMap()
            val pendingReactions = decodePendingReactionsList(prefs[Keys.PENDING_MESSAGE_REACTIONS_JSON]).toMutableList()
            var reactionsChanged = false
            keySet.forEach { key ->
                if (currentReactions.remove(key) != null) reactionsChanged = true
            }
            if (pendingReactions.removeAll { it.tempKey in keySet }) reactionsChanged = true
            if (reactionsChanged) {
                writeReactionsState(prefs, currentReactions, pendingReactions)
            }

            val currentReplies = decodeRepliesMap(prefs[Keys.MESSAGE_REPLIES_JSON]).toMutableMap()
            val pendingReplies = decodePendingRepliesList(prefs[Keys.PENDING_MESSAGE_REPLIES_JSON]).toMutableList()
            var repliesChanged = false
            keySet.forEach { key ->
                if (currentReplies.remove(key) != null) repliesChanged = true
            }
            if (pendingReplies.removeAll { it.tempKey in keySet }) repliesChanged = true
            if (repliesChanged) {
                writeRepliesState(prefs, currentReplies, pendingReplies)
            }
        }
    }

    suspend fun savePendingReplyReference(
        fingerprint: PendingMessageFingerprint,
        replyReference: ReplyReference,
        targetFingerprint: PendingMessageFingerprint? = null
    ) {
        context.swiftSmsDataStore.edit { prefs ->
            val pendingReplies = decodePendingRepliesList(prefs[Keys.PENDING_MESSAGE_REPLIES_JSON]).toMutableList()
            pendingReplies.removeAll {
                it.fingerprint == fingerprint && it.replyReference.replyToKey == replyReference.replyToKey
            }
            pendingReplies.add(
                PendingReplyEntry(
                    tempKey = null,
                    replyReference = replyReference,
                    fingerprint = fingerprint,
                    targetFingerprint = targetFingerprint
                )
            )
            val currentReplies = decodeRepliesMap(prefs[Keys.MESSAGE_REPLIES_JSON])
            writeRepliesState(prefs, currentReplies, pendingReplies)
        }
    }

    suspend fun discardPendingReplyReference(fingerprint: PendingMessageFingerprint) {
        context.swiftSmsDataStore.edit { prefs ->
            val pendingReplies = decodePendingRepliesList(prefs[Keys.PENDING_MESSAGE_REPLIES_JSON]).toMutableList()
            if (pendingReplies.removeAll { it.fingerprint == fingerprint }) {
                val currentReplies = decodeRepliesMap(prefs[Keys.MESSAGE_REPLIES_JSON])
                writeRepliesState(prefs, currentReplies, pendingReplies)
            }
        }
    }

    suspend fun resolvePendingReactionsForMessages(messages: List<SmsMessage>) {
        resolvePendingAnnotationsForMessages(messages)
    }

    suspend fun resolvePendingAnnotationsForMessages(messages: List<SmsMessage>) {
        if (messages.isEmpty()) return
        val currentSnapshot = context.swiftSmsDataStore.data.first()
        if (currentSnapshot[Keys.PENDING_MESSAGE_REACTIONS_JSON].isNullOrBlank() &&
            currentSnapshot[Keys.PENDING_MESSAGE_REPLIES_JSON].isNullOrBlank()
        ) {
            return
        }
        val persisted = messages.filter { it.id > 0L }
        val outgoingCandidates = messages.filter { it.type.isOutgoing }
        context.swiftSmsDataStore.edit { prefs ->
            if (persisted.isNotEmpty()) {
                val pending = decodePendingReactionsList(prefs[Keys.PENDING_MESSAGE_REACTIONS_JSON]).toMutableList()
                if (pending.isNotEmpty()) {
                    val reactions = decodeReactionsMap(prefs[Keys.MESSAGE_REACTIONS_JSON]).toMutableMap()
                    var changed = false
                    val iterator = pending.iterator()
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        val matched = persisted.firstOrNull {
                            it.selectionKey !in reactions && entry.fingerprint.matchesPersisted(it)
                        } ?: continue
                        val stableKey = matched.selectionKey
                        val reactionToMove = reactions.remove(entry.tempKey) ?: entry.reaction
                        reactions.putIfAbsent(stableKey, reactionToMove)
                        iterator.remove()
                        changed = true
                    }
                    if (changed) {
                        writeReactionsState(prefs, reactions, pending)
                    }
                }
            }

            val pendingReplies = decodePendingRepliesList(prefs[Keys.PENDING_MESSAGE_REPLIES_JSON])
            if (pendingReplies.isNotEmpty()) {
                val replies = decodeRepliesMap(prefs[Keys.MESSAGE_REPLIES_JSON]).toMutableMap()
                val remainingPending = mutableListOf<PendingReplyEntry>()
                var changed = false
                for (entry in pendingReplies) {
                    // Resolve original target key if it transitioned from tag_... to persisted ID
                    val upgradedTargetKey = entry.targetFingerprint?.let { tfp ->
                        persisted.firstOrNull { tfp.matchesPersisted(it) }?.selectionKey
                    }
                    val effectiveReplyRef = if (upgradedTargetKey != null &&
                        upgradedTargetKey != entry.replyReference.replyToKey
                    ) {
                        entry.replyReference.copy(replyToKey = upgradedTargetKey)
                    } else {
                        entry.replyReference
                    }
                    val hasUnresolvedTarget = entry.targetFingerprint != null && upgradedTargetKey == null

                    val existingTempKey = entry.tempKey
                    val isAlreadyPersisted = existingTempKey != null && !existingTempKey.startsWith("tag_")
                    if (isAlreadyPersisted) {
                        if (existingTempKey !in replies) {
                            changed = true
                            continue
                        }
                        if (effectiveReplyRef != entry.replyReference) {
                            replies[existingTempKey] = effectiveReplyRef
                            changed = true
                        }
                        if (hasUnresolvedTarget) {
                            remainingPending.add(entry.copy(replyReference = effectiveReplyRef))
                        } else {
                            changed = true
                        }
                        continue
                    }

                    val persistedMatch = persisted.firstOrNull {
                        it.selectionKey !in replies &&
                            it.type.isOutgoing &&
                            entry.fingerprint.matchesMessage(it, requirePersisted = true)
                    }
                    if (persistedMatch != null) {
                        val stableKey = persistedMatch.selectionKey
                        existingTempKey?.let { replies.remove(it) }
                        replies[stableKey] = effectiveReplyRef
                        if (hasUnresolvedTarget) {
                            remainingPending.add(
                                entry.copy(
                                    tempKey = stableKey,
                                    replyReference = effectiveReplyRef
                                )
                            )
                        }
                        changed = true
                    } else if (existingTempKey == null) {
                        val pendingMatch = outgoingCandidates.firstOrNull {
                            it.id <= 0L &&
                                !it.localTag.isNullOrBlank() &&
                                it.selectionKey !in replies &&
                                entry.fingerprint.matchesMessage(it, requirePersisted = false)
                        }
                        if (pendingMatch != null) {
                            val tempKey = pendingMatch.selectionKey
                            replies[tempKey] = effectiveReplyRef
                            remainingPending.add(
                                entry.copy(
                                    tempKey = tempKey,
                                    replyReference = effectiveReplyRef
                                )
                            )
                            changed = true
                        } else {
                            remainingPending.add(
                                if (effectiveReplyRef != entry.replyReference) {
                                    changed = true
                                    entry.copy(replyReference = effectiveReplyRef)
                                } else {
                                    entry
                                }
                            )
                        }
                    } else if (effectiveReplyRef != entry.replyReference) {
                        replies[existingTempKey] = effectiveReplyRef
                        remainingPending.add(entry.copy(replyReference = effectiveReplyRef))
                        changed = true
                    } else {
                        remainingPending.add(entry)
                    }
                }
                if (changed) {
                    writeRepliesState(prefs, replies, remainingPending)
                }
            }
        }
    }

    private fun writeRepliesState(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        replies: Map<String, ReplyReference>,
        pending: List<PendingReplyEntry>
    ) {
        if (replies.isEmpty()) {
            prefs.remove(Keys.MESSAGE_REPLIES_JSON)
        } else {
            prefs[Keys.MESSAGE_REPLIES_JSON] = encodeRepliesMap(replies)
        }
        if (pending.isEmpty()) {
            prefs.remove(Keys.PENDING_MESSAGE_REPLIES_JSON)
        } else {
            prefs[Keys.PENDING_MESSAGE_REPLIES_JSON] = encodePendingRepliesList(pending)
        }
    }

    private fun writeReactionsState(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        reactions: Map<String, MessageReactionType>,
        pending: List<PendingReactionEntry>
    ) {
        if (reactions.isEmpty()) {
            prefs.remove(Keys.MESSAGE_REACTIONS_JSON)
        } else {
            prefs[Keys.MESSAGE_REACTIONS_JSON] = encodeReactionsMap(reactions)
        }
        if (pending.isEmpty()) {
            prefs.remove(Keys.PENDING_MESSAGE_REACTIONS_JSON)
        } else {
            prefs[Keys.PENDING_MESSAGE_REACTIONS_JSON] = encodePendingReactionsList(pending)
        }
    }

    private fun decodeConversationManagement(raw: String?): ConversationManagementPrefs {
        if (raw.isNullOrBlank()) return ConversationManagementPrefs()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            val pinned = decodeStringSet(obj.optJSONArray("pinned"))
            val archived = decodeStringSet(obj.optJSONArray("archived"))
            val manualUnread = decodeStringSet(obj.optJSONArray("manual_unread"))
            val mutesObj = obj.optJSONObject("muted_until")
            val mutedUntil = decodeLongMap(mutesObj)
            val readUntilObj = obj.optJSONObject("local_read_until")
            val localReadUntil = decodeLongMap(readUntilObj)
            ConversationManagementPrefs(
                pinnedKeys = pinned,
                archivedKeys = archived,
                manualUnreadKeys = manualUnread,
                mutedUntilByKey = mutedUntil,
                localReadUntilByKey = localReadUntil
            )
        }.getOrDefault(ConversationManagementPrefs())
    }

    private fun decodeLongMap(obj: org.json.JSONObject?): Map<String, Long> {
        if (obj == null) return emptyMap()
        return buildMap {
            val keysIter = obj.keys()
            while (keysIter.hasNext()) {
                val k = keysIter.next()
                val v = obj.optLong(k, 0L)
                if (k.isNotBlank() && v > 0L) {
                    put(k, v)
                }
            }
        }
    }

    private fun encodeConversationManagement(prefs: ConversationManagementPrefs): String {
        val obj = org.json.JSONObject()
        obj.put("pinned", org.json.JSONArray(prefs.pinnedKeys.toList()))
        obj.put("archived", org.json.JSONArray(prefs.archivedKeys.toList()))
        obj.put("manual_unread", org.json.JSONArray(prefs.manualUnreadKeys.toList()))
        val mutesObj = org.json.JSONObject()
        prefs.mutedUntilByKey.forEach { (key, until) ->
            mutesObj.put(key, until)
        }
        obj.put("muted_until", mutesObj)
        val readUntilObj = org.json.JSONObject()
        prefs.localReadUntilByKey.forEach { (key, ts) ->
            readUntilObj.put(key, ts)
        }
        obj.put("local_read_until", readUntilObj)
        return obj.toString()
    }

    private fun decodeStringSet(array: org.json.JSONArray?): Set<String> {
        if (array == null) return emptySet()
        return buildSet {
            for (i in 0 until array.length()) {
                array.optString(i).trim().takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
    }

    private fun decodeHistoryList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeHistoryList(list: List<String>): String {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(it) }
        return arr.toString()
    }

    private fun decodeReactionsMap(raw: String?): Map<String, MessageReactionType> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val reaction = MessageReactionType.fromName(obj.optString(key))
                    if (key.isNotBlank() && reaction != null) {
                        put(key, reaction)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeReactionsMap(map: Map<String, MessageReactionType>): String {
        val obj = org.json.JSONObject()
        map.forEach { (key, reaction) ->
            obj.put(key, reaction.name)
        }
        return obj.toString()
    }

    private fun decodePendingReactionsList(raw: String?): List<PendingReactionEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val tempKey = obj.optString("tempKey").trim()
                    val reaction = MessageReactionType.fromName(obj.optString("reaction")) ?: continue
                    val addr = obj.optString("addr").trim()
                    val body = obj.optString("body")
                    val ts = obj.optLong("ts", 0L)
                    val protocol = runCatching {
                        MessageProtocol.valueOf(obj.optString("protocol"))
                    }.getOrDefault(MessageProtocol.SMS)
                    if (tempKey.isNotBlank() && ts > 0L) {
                        add(
                            PendingReactionEntry(
                                tempKey = tempKey,
                                reaction = reaction,
                                fingerprint = PendingMessageFingerprint(
                                    normalizedAddress = addr,
                                    body = body,
                                    timestamp = ts,
                                    protocol = protocol
                                )
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodePendingReactionsList(list: List<PendingReactionEntry>): String {
        val arr = org.json.JSONArray()
        list.forEach { entry ->
            val obj = org.json.JSONObject().apply {
                put("tempKey", entry.tempKey)
                put("reaction", entry.reaction.name)
                put("addr", entry.fingerprint.normalizedAddress)
                put("body", entry.fingerprint.body)
                put("ts", entry.fingerprint.timestamp)
                put("protocol", entry.fingerprint.protocol.name)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeRepliesMap(raw: String?): Map<String, ReplyReference> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = obj.optJSONObject(key) ?: continue
                    val ref = decodeReplyReference(item) ?: continue
                    if (key.isNotBlank()) {
                        put(key, ref)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeRepliesMap(map: Map<String, ReplyReference>): String {
        val obj = org.json.JSONObject()
        map.forEach { (key, ref) ->
            obj.put(key, encodeReplyReference(ref))
        }
        return obj.toString()
    }

    private fun decodePendingRepliesList(raw: String?): List<PendingReplyEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val tempKey = obj.optString("tempKey").trim().takeIf { it.isNotEmpty() }
                    val refObj = obj.optJSONObject("ref") ?: continue
                    val ref = decodeReplyReference(refObj) ?: continue
                    val fpObj = obj.optJSONObject("fp") ?: continue
                    val fp = decodeFingerprint(fpObj) ?: continue
                    val targetFp = obj.optJSONObject("targetFp")?.let { decodeFingerprint(it) }
                    add(
                        PendingReplyEntry(
                            tempKey = tempKey,
                            replyReference = ref,
                            fingerprint = fp,
                            targetFingerprint = targetFp
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodePendingRepliesList(list: List<PendingReplyEntry>): String {
        val arr = org.json.JSONArray()
        list.forEach { entry ->
            val obj = org.json.JSONObject().apply {
                if (!entry.tempKey.isNullOrBlank()) put("tempKey", entry.tempKey)
                put("ref", encodeReplyReference(entry.replyReference))
                put("fp", encodeFingerprint(entry.fingerprint))
                entry.targetFingerprint?.let { put("targetFp", encodeFingerprint(it)) }
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeReplyReference(obj: org.json.JSONObject): ReplyReference? {
        val replyToKey = obj.optString("replyToKey").trim()
        if (replyToKey.isBlank()) return null
        return ReplyReference(
            replyToKey = replyToKey,
            replyToThreadId = obj.optLong("replyToThreadId", -1L),
            quotedSender = obj.optString("quotedSender").trim(),
            quotedBody = obj.optString("quotedBody"),
            attachmentSummary = obj.optString("attachmentSummary").trim().takeIf { it.isNotEmpty() },
            wirePrefix = obj.optString("wirePrefix")
        )
    }

    private fun encodeReplyReference(ref: ReplyReference): org.json.JSONObject =
        org.json.JSONObject().apply {
            put("replyToKey", ref.replyToKey)
            put("replyToThreadId", ref.replyToThreadId)
            put("quotedSender", ref.quotedSender)
            put("quotedBody", ref.quotedBody)
            if (!ref.attachmentSummary.isNullOrBlank()) put("attachmentSummary", ref.attachmentSummary)
            if (ref.wirePrefix.isNotEmpty()) put("wirePrefix", ref.wirePrefix)
        }

    private fun decodeFingerprint(obj: org.json.JSONObject): PendingMessageFingerprint? {
        val addr = obj.optString("addr").trim()
        val body = obj.optString("body")
        val ts = obj.optLong("ts", 0L)
        if (ts <= 0L) return null
        val protocol = runCatching {
            MessageProtocol.valueOf(obj.optString("protocol"))
        }.getOrDefault(MessageProtocol.SMS)
        return PendingMessageFingerprint(
            normalizedAddress = addr,
            body = body,
            timestamp = ts,
            protocol = protocol
        )
    }

    private fun encodeFingerprint(fp: PendingMessageFingerprint): org.json.JSONObject =
        org.json.JSONObject().apply {
            put("addr", fp.normalizedAddress)
            put("body", fp.body)
            put("ts", fp.timestamp)
            put("protocol", fp.protocol.name)
        }

    private fun sanitizeKey(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == '_' }.ifEmpty { "unknown" }

    private data class PendingReactionEntry(
        val tempKey: String,
        val reaction: MessageReactionType,
        val fingerprint: PendingMessageFingerprint
    )

    private data class PendingReplyEntry(
        val tempKey: String?,
        val replyReference: ReplyReference,
        val fingerprint: PendingMessageFingerprint,
        val targetFingerprint: PendingMessageFingerprint?
    )

    private companion object {
        const val MAX_SEARCH_HISTORY = 10
    }
}
