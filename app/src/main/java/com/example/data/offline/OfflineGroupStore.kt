package com.example.data.offline

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.OfflineGroup
import com.example.domain.model.OfflineGroupMessage
import com.example.domain.model.OfflineGroupRole
import com.example.domain.model.OfflineParticipant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.offlineGroupsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "offline_groups_prefs"
)

class OfflineGroupStore(private val context: Context) {

    private object Keys {
        val LOCAL_DEVICE_ID = stringPreferencesKey("local_device_id")
        val LOCAL_DISPLAY_NAME = stringPreferencesKey("local_display_name")
        val GROUPS_JSON = stringPreferencesKey("offline_groups_json")
        val MESSAGES_JSON = stringPreferencesKey("offline_group_messages_json")
    }

    val localDisplayName: Flow<String> = context.offlineGroupsDataStore.data.map { prefs ->
        prefs[Keys.LOCAL_DISPLAY_NAME]?.takeIf { it.isNotBlank() } ?: defaultDeviceName()
    }

    val groups: Flow<List<OfflineGroup>> = context.offlineGroupsDataStore.data.map { prefs ->
        decodeGroups(prefs[Keys.GROUPS_JSON]).sortedByDescending { it.createdAtMillis }
    }

    val allMessages: Flow<List<OfflineGroupMessage>> = context.offlineGroupsDataStore.data.map { prefs ->
        decodeMessages(prefs[Keys.MESSAGES_JSON]).sortedBy { it.timestampMillis }
    }

    suspend fun getOrCreateLocalDeviceId(): String {
        var resolved = ""
        context.offlineGroupsDataStore.edit { prefs ->
            val existing = prefs[Keys.LOCAL_DEVICE_ID]
            if (!existing.isNullOrBlank()) {
                resolved = existing
            } else {
                resolved = UUID.randomUUID().toString()
                prefs[Keys.LOCAL_DEVICE_ID] = resolved
            }
        }
        return resolved
    }

    suspend fun setLocalDisplayName(name: String) {
        val clean = name.trim().take(32).ifEmpty { defaultDeviceName() }
        context.offlineGroupsDataStore.edit { prefs ->
            prefs[Keys.LOCAL_DISPLAY_NAME] = clean
        }
    }

    suspend fun createGroup(
        name: String,
        role: OfflineGroupRole,
        selfName: String,
        selfId: String
    ): OfflineGroup {
        val cleanName = name.trim().take(48).ifEmpty { "Nearby Group" }
        val group = OfflineGroup(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            participants = listOf(
                OfflineParticipant(
                    id = selfId,
                    displayName = selfName.trim().ifEmpty { defaultDeviceName() },
                    isSelf = true,
                    isConnected = true
                )
            ),
            createdAtMillis = System.currentTimeMillis(),
            role = role
        )
        upsertGroup(group)
        return group
    }

    suspend fun upsertGroup(group: OfflineGroup) {
        context.offlineGroupsDataStore.edit { prefs ->
            val current = decodeGroups(prefs[Keys.GROUPS_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == group.id }
            if (idx >= 0) current[idx] = group else current.add(group)
            if (current.isEmpty()) prefs.remove(Keys.GROUPS_JSON)
            else prefs[Keys.GROUPS_JSON] = encodeGroups(current)
        }
    }

    suspend fun addParticipant(groupId: String, participant: OfflineParticipant) {
        context.offlineGroupsDataStore.edit { prefs ->
            val current = decodeGroups(prefs[Keys.GROUPS_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == groupId }
            if (idx < 0) return@edit
            val group = current[idx]
            val existingIdx = group.participants.indexOfFirst { it.id == participant.id }
            val updatedParticipants = if (existingIdx >= 0) {
                group.participants.toMutableList().apply { set(existingIdx, participant) }
            } else {
                group.participants + participant
            }
            current[idx] = group.copy(participants = updatedParticipants)
            prefs[Keys.GROUPS_JSON] = encodeGroups(current)
        }
    }

    suspend fun markParticipantConnected(groupId: String, participantId: String, connected: Boolean) {
        context.offlineGroupsDataStore.edit { prefs ->
            val current = decodeGroups(prefs[Keys.GROUPS_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == groupId }
            if (idx < 0) return@edit
            val group = current[idx]
            val updated = group.participants.map { p ->
                if (p.id == participantId) p.copy(isConnected = connected) else p
            }
            current[idx] = group.copy(participants = updated)
            prefs[Keys.GROUPS_JSON] = encodeGroups(current)
        }
    }

    suspend fun appendMessage(message: OfflineGroupMessage) {
        context.offlineGroupsDataStore.edit { prefs ->
            val current = decodeMessages(prefs[Keys.MESSAGES_JSON]).toMutableList()
            if (current.any { it.id == message.id }) return@edit
            current.add(message)
            val trimmed = if (current.size > MAX_STORED_MESSAGES) {
                current.takeLast(MAX_STORED_MESSAGES)
            } else {
                current
            }
            prefs[Keys.MESSAGES_JSON] = encodeMessages(trimmed)
        }
    }

    suspend fun deleteGroup(groupId: String) {
        context.offlineGroupsDataStore.edit { prefs ->
            val remainingGroups = decodeGroups(prefs[Keys.GROUPS_JSON]).filterNot { it.id == groupId }
            if (remainingGroups.isEmpty()) prefs.remove(Keys.GROUPS_JSON)
            else prefs[Keys.GROUPS_JSON] = encodeGroups(remainingGroups)

            val remainingMsgs = decodeMessages(prefs[Keys.MESSAGES_JSON]).filterNot { it.groupId == groupId }
            if (remainingMsgs.isEmpty()) prefs.remove(Keys.MESSAGES_JSON)
            else prefs[Keys.MESSAGES_JSON] = encodeMessages(remainingMsgs)
        }
    }

    suspend fun getGroup(groupId: String): OfflineGroup? =
        groups.first().firstOrNull { it.id == groupId }

    internal suspend fun clearAllForTest() {
        context.offlineGroupsDataStore.edit { it.clear() }
    }

    private fun decodeGroups(raw: String?): List<OfflineGroup> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    if (id.isEmpty() || name.isEmpty()) continue
                    val participantsArr = obj.optJSONArray("participants")
                    val participants = buildList {
                        if (participantsArr != null) {
                            for (j in 0 until participantsArr.length()) {
                                val pObj = participantsArr.optJSONObject(j) ?: continue
                                val pid = pObj.optString("id").trim()
                                val pname = pObj.optString("displayName").trim()
                                if (pid.isEmpty() || pname.isEmpty()) continue
                                add(
                                    OfflineParticipant(
                                        id = pid,
                                        displayName = pname,
                                        deviceAddress = pObj.optString("deviceAddress")
                                            .takeIf { it.isNotBlank() && !pObj.isNull("deviceAddress") },
                                        isSelf = pObj.optBoolean("isSelf", false),
                                        isConnected = pObj.optBoolean("isConnected", false)
                                    )
                                )
                            }
                        }
                    }
                    add(
                        OfflineGroup(
                            id = id,
                            name = name,
                            participants = participants,
                            createdAtMillis = obj.optLong("createdAtMillis", 0L),
                            role = OfflineGroupRole.fromName(obj.optString("role"))
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeGroups(groups: List<OfflineGroup>): String {
        val arr = JSONArray()
        groups.forEach { group ->
            val pArr = JSONArray()
            group.participants.forEach { p ->
                pArr.put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("displayName", p.displayName)
                        if (!p.deviceAddress.isNullOrBlank()) put("deviceAddress", p.deviceAddress)
                        put("isSelf", p.isSelf)
                        put("isConnected", p.isConnected)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", group.id)
                    put("name", group.name)
                    put("participants", pArr)
                    put("createdAtMillis", group.createdAtMillis)
                    put("role", group.role.name)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeMessages(raw: String?): List<OfflineGroupMessage> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val groupId = obj.optString("groupId").trim()
                    val body = obj.optString("body")
                    if (id.isEmpty() || groupId.isEmpty() || body.isBlank()) continue
                    add(
                        OfflineGroupMessage(
                            id = id,
                            groupId = groupId,
                            senderId = obj.optString("senderId"),
                            senderName = obj.optString("senderName").ifBlank { "Member" },
                            body = body,
                            timestampMillis = obj.optLong("timestampMillis", 0L),
                            isIncoming = obj.optBoolean("isIncoming", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeMessages(messages: List<OfflineGroupMessage>): String {
        val arr = JSONArray()
        messages.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("groupId", m.groupId)
                    put("senderId", m.senderId)
                    put("senderName", m.senderName)
                    put("body", m.body)
                    put("timestampMillis", m.timestampMillis)
                    put("isIncoming", m.isIncoming)
                }
            )
        }
        return arr.toString()
    }

    companion object {
        private const val MAX_STORED_MESSAGES = 1_000
        fun defaultDeviceName(): String = android.os.Build.MODEL?.takeIf { it.isNotBlank() } ?: "This device"
    }
}
