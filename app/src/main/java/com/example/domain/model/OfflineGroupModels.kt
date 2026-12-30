package com.example.domain.model

import java.util.UUID

enum class OfflineGroupRole {
    HOST,
    MEMBER;

    companion object {
        fun fromName(raw: String?): OfflineGroupRole {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MEMBER
        }
    }
}

enum class OfflineConnectionState {
    IDLE,
    HOSTING,
    DISCOVERING,
    CONNECTING,
    CONNECTED,
    DISCONNECTED,
    ERROR;

    val displayLabel: String
        get() = when (this) {
            IDLE -> "Not connected"
            HOSTING -> "Hosting nearby group (Wi-Fi Direct)"
            DISCOVERING -> "Searching for nearby devices…"
            CONNECTING -> "Connecting to nearby peer…"
            CONNECTED -> "Connected · Offline Wi-Fi Direct"
            DISCONNECTED -> "Disconnected"
            ERROR -> "Connection error"
        }
}

data class OfflinePeerDevice(
    val deviceAddress: String,
    val deviceName: String,
    val isConnected: Boolean = false
)

data class OfflineParticipant(
    val id: String,
    val displayName: String,
    val deviceAddress: String? = null,
    val isSelf: Boolean = false,
    val isConnected: Boolean = false
)

data class OfflineGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val participants: List<OfflineParticipant> = emptyList(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val role: OfflineGroupRole = OfflineGroupRole.HOST
)

data class OfflineGroupMessage(
    val id: String = UUID.randomUUID().toString(),
    val groupId: String,
    val senderId: String,
    val senderName: String,
    val body: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val isIncoming: Boolean = false
)

data class OfflineCompatibilityStatus(
    val hasWifiDirectHardware: Boolean,
    val isWifiEnabled: Boolean,
    val hasNearbyPermission: Boolean,
    val requiredPermission: String?,
    val permissionRationale: String
) {
    val canUseWifiDirect: Boolean
        get() = hasWifiDirectHardware && isWifiEnabled && hasNearbyPermission

    val blockingMessage: String?
        get() = when {
            !hasWifiDirectHardware ->
                "This device does not support Wi-Fi Direct for offline peer-to-peer group chat."
            !hasNearbyPermission -> permissionRationale
            !isWifiEnabled ->
                "Turn on Wi-Fi to discover and connect to nearby group members (no internet required)."
            else -> null
        }
}

object OfflineGroupConstants {
    const val SOCKET_PORT = 48912
    const val MAX_FRAME_BYTES = 16 * 1024
    const val TRANSPORT_DISCLAIMER =
        "Uses nearby Wi-Fi Direct only · Not SMS/MMS · No internet or cellular data required"
}
