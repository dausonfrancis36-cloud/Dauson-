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
import com.example.domain.model.BubbleStyle
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ChatBackgroundStyle
import com.example.domain.model.ChatFontSizeOption
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.IncomingColorOption
import com.example.domain.model.MessageSpacingOption
import com.example.domain.model.OutgoingColorOption
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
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
        fun draftKey(addressKey: String) = stringPreferencesKey("draft_$addressKey")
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

    private fun sanitizeKey(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == '_' }.ifEmpty { "unknown" }

    private companion object {
        const val MAX_SEARCH_HISTORY = 10
    }
}
