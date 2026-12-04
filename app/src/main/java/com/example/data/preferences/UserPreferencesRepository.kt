package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.swiftSmsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "swift_sms_prefs"
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DEFAULT_SMS_BANNER_DISMISSED = booleanPreferencesKey("default_sms_banner_dismissed")
        fun draftKey(addressKey: String) = stringPreferencesKey("draft_$addressKey")
    }

    val themeMode: Flow<ThemeMode> = context.swiftSmsDataStore.data.map { prefs ->
        val raw = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name
        runCatching { ThemeMode.valueOf(raw) }.getOrDefault(ThemeMode.SYSTEM)
    }

    val isDefaultSmsBannerDismissed: Flow<Boolean> = context.swiftSmsDataStore.data.map { prefs ->
        prefs[Keys.DEFAULT_SMS_BANNER_DISMISSED] ?: false
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.swiftSmsDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun setDefaultSmsBannerDismissed(dismissed: Boolean) {
        context.swiftSmsDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_SMS_BANNER_DISMISSED] = dismissed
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

    private fun sanitizeKey(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == '_' }.ifEmpty { "unknown" }
}
