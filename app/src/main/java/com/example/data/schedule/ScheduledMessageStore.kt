package com.example.data.schedule

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.ScheduledMessage
import com.example.domain.model.ScheduledMessageStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.scheduledSmsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "scheduled_sms_prefs"
)

class ScheduledMessageStore(private val context: Context) {

    private object Keys {
        val SCHEDULED_MESSAGES_JSON = stringPreferencesKey("scheduled_messages_json")
    }

    val scheduledMessages: Flow<List<ScheduledMessage>> =
        context.scheduledSmsDataStore.data.map { prefs ->
            decodeList(prefs[Keys.SCHEDULED_MESSAGES_JSON])
                .sortedBy { it.scheduledAtMillis }
        }

    suspend fun getAll(): List<ScheduledMessage> = scheduledMessages.first()

    suspend fun getById(id: String): ScheduledMessage? =
        getAll().firstOrNull { it.id == id }

    suspend fun upsert(message: ScheduledMessage) {
        context.scheduledSmsDataStore.edit { prefs ->
            val current = decodeList(prefs[Keys.SCHEDULED_MESSAGES_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == message.id }
            if (idx >= 0) {
                current[idx] = message
            } else {
                current.add(message)
            }
            writeList(prefs, current)
        }
    }

    suspend fun delete(id: String) {
        context.scheduledSmsDataStore.edit { prefs ->
            val current = decodeList(prefs[Keys.SCHEDULED_MESSAGES_JSON])
            val updated = current.filterNot { it.id == id }
            if (updated.size != current.size) {
                writeList(prefs, updated)
            }
        }
    }

    suspend fun updateAlarmMode(id: String, isExactAlarm: Boolean, error: String? = null) {
        context.scheduledSmsDataStore.edit { prefs ->
            val current = decodeList(prefs[Keys.SCHEDULED_MESSAGES_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == id }
            if (idx >= 0) {
                current[idx] = current[idx].copy(isExactAlarm = isExactAlarm, lastError = error)
                writeList(prefs, current)
            }
        }
    }

    /**
     * Atomically transitions a SCHEDULED (or explicitly retried FAILED) message into SENDING.
     * Returns the claimed message with a fresh attemptToken if this caller won the race,
     * or null if another receiver/worker already claimed or completed it (prevents duplicates).
     */
    suspend fun claimForSending(
        id: String,
        allowRetryFromFailed: Boolean = false
    ): ScheduledMessage? {
        var claimed: ScheduledMessage? = null
        context.scheduledSmsDataStore.edit { prefs ->
            val current = decodeList(prefs[Keys.SCHEDULED_MESSAGES_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == id }
            if (idx < 0) return@edit
            val existing = current[idx]
            val canClaim = existing.status == ScheduledMessageStatus.SCHEDULED ||
                (allowRetryFromFailed && existing.status == ScheduledMessageStatus.FAILED)
            if (!canClaim) return@edit

            val updated = existing.copy(
                status = ScheduledMessageStatus.SENDING,
                attemptToken = UUID.randomUUID().toString(),
                lastError = null
            )
            current[idx] = updated
            writeList(prefs, current)
            claimed = updated
        }
        return claimed
    }

    suspend fun markResult(
        id: String,
        attemptToken: String,
        status: ScheduledMessageStatus,
        error: String? = null,
        sentAtMillis: Long? = null
    ) {
        context.scheduledSmsDataStore.edit { prefs ->
            val current = decodeList(prefs[Keys.SCHEDULED_MESSAGES_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == id }
            if (idx < 0) return@edit
            val existing = current[idx]
            if (existing.attemptToken != null && existing.attemptToken != attemptToken) return@edit
            current[idx] = existing.copy(
                status = status,
                lastError = error,
                sentAtMillis = sentAtMillis ?: existing.sentAtMillis
            )
            writeList(prefs, current)
        }
    }

    /**
     * On boot or restart, any entry left in SENDING was interrupted mid-dispatch.
     * Mark it FAILED instead of blindly re-sending to guarantee zero duplicate SMS sends.
     */
    suspend fun recoverInterruptedSending(): Int {
        var recovered = 0
        context.scheduledSmsDataStore.edit { prefs ->
            val current = decodeList(prefs[Keys.SCHEDULED_MESSAGES_JSON]).toMutableList()
            val updated = current.map { msg ->
                if (msg.status == ScheduledMessageStatus.SENDING) {
                    recovered++
                    msg.copy(
                        status = ScheduledMessageStatus.FAILED,
                        lastError = "Interrupted before confirmation. Review your thread before retrying to avoid duplicate SMS."
                    )
                } else {
                    msg
                }
            }
            if (recovered > 0) {
                writeList(prefs, updated)
            }
        }
        return recovered
    }

    internal suspend fun clearAllForTest() {
        context.scheduledSmsDataStore.edit { it.clear() }
    }

    private fun writeList(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        items: List<ScheduledMessage>
    ) {
        if (items.isEmpty()) {
            prefs.remove(Keys.SCHEDULED_MESSAGES_JSON)
        } else {
            prefs[Keys.SCHEDULED_MESSAGES_JSON] = encodeList(items)
        }
    }

    internal fun decodeList(raw: String?): List<ScheduledMessage> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val address = obj.optString("address").trim()
                    val body = obj.optString("body")
                    val scheduledAt = obj.optLong("scheduledAtMillis", 0L)
                    if (id.isEmpty() || address.isEmpty() || scheduledAt <= 0L) continue
                    add(
                        ScheduledMessage(
                            id = id,
                            conversationKey = obj.optString("conversationKey"),
                            threadId = obj.optLong("threadId", -1L),
                            address = address,
                            body = body,
                            scheduledAtMillis = scheduledAt,
                            subscriptionId = if (obj.has("subscriptionId") && !obj.isNull("subscriptionId")) {
                                obj.optInt("subscriptionId")
                            } else {
                                null
                            },
                            status = ScheduledMessageStatus.fromName(obj.optString("status")),
                            createdAtMillis = obj.optLong("createdAtMillis", 0L),
                            lastError = obj.optString("lastError").takeIf { it.isNotBlank() && !obj.isNull("lastError") },
                            isExactAlarm = obj.optBoolean("isExactAlarm", true),
                            sentAtMillis = if (obj.has("sentAtMillis") && !obj.isNull("sentAtMillis")) {
                                obj.optLong("sentAtMillis")
                            } else {
                                null
                            },
                            attemptToken = obj.optString("attemptToken").takeIf { it.isNotBlank() && !obj.isNull("attemptToken") }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    internal fun encodeList(items: List<ScheduledMessage>): String {
        val array = JSONArray()
        items.forEach { msg ->
            val obj = JSONObject().apply {
                put("id", msg.id)
                put("conversationKey", msg.conversationKey)
                put("threadId", msg.threadId)
                put("address", msg.address)
                put("body", msg.body)
                put("scheduledAtMillis", msg.scheduledAtMillis)
                if (msg.subscriptionId != null) put("subscriptionId", msg.subscriptionId)
                put("status", msg.status.name)
                put("createdAtMillis", msg.createdAtMillis)
                if (!msg.lastError.isNullOrBlank()) put("lastError", msg.lastError)
                put("isExactAlarm", msg.isExactAlarm)
                if (msg.sentAtMillis != null) put("sentAtMillis", msg.sentAtMillis)
                if (!msg.attemptToken.isNullOrBlank()) put("attemptToken", msg.attemptToken)
            }
            array.put(obj)
        }
        return array.toString()
    }
}
