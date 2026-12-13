package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppThemePreset
import com.example.domain.model.BubbleStyle
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ChatBackgroundStyle
import com.example.domain.model.ChatFontSizeOption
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
        val RECENT_SEARCHES_JSON = stringPreferencesKey("recent_searches_json")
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

    val recentSearches: Flow<List<String>> = context.swiftSmsDataStore.data.map { prefs ->
        decodeHistoryList(prefs[Keys.RECENT_SEARCHES_JSON])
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
