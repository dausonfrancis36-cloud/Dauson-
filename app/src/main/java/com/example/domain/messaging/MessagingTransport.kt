package com.example.domain.messaging

import com.example.domain.model.MessageProtocol

/**
 * Modular transport capability abstraction so future RCS integration can plug in cleanly
 * without modifying or rewriting SMS/MMS components.
 *
 * Android SDK Investigation Note (API 36):
 * Standard AOSP / Google Play apps do NOT have access to a public RCS messaging send/receive API.
 * `android.telephony.ims.RcsUceAdapter` requires carrier-privileged / system permissions
 * (`ACCESS_RCS_USER_CAPABILITY_EXCHANGE`, `MODIFY_PHONE_STATE`) not granted to third-party SMS apps.
 * Therefore, Dauson SMS reports RCS as unavailable and never simulates read receipts or typing.
 */
data class TransportCapabilities(
    val protocol: MessageProtocol,
    val isAvailable: Boolean,
    val supportsAttachments: Boolean,
    val supportsDeliveryReports: Boolean,
    val supportsAuthenticReadReceipts: Boolean,
    val statusNote: String
)

object MessagingTransportRegistry {

    fun smsCapabilities(hasSendSmsPermission: Boolean): TransportCapabilities = TransportCapabilities(
        protocol = MessageProtocol.SMS,
        isAvailable = hasSendSmsPermission,
        supportsAttachments = false,
        supportsDeliveryReports = true,
        supportsAuthenticReadReceipts = false,
        statusNote = "Carrier offline SMS with SENT and DELIVERED reports."
    )

    fun mmsCapabilities(hasSendSmsPermission: Boolean): TransportCapabilities = TransportCapabilities(
        protocol = MessageProtocol.MMS,
        isAvailable = hasSendSmsPermission,
        supportsAttachments = true,
        supportsDeliveryReports = false,
        supportsAuthenticReadReceipts = false,
        statusNote = "Carrier MMS for photos, supported videos, audio, and vCards."
    )

    fun rcsCapabilities(): TransportCapabilities = TransportCapabilities(
        protocol = MessageProtocol.RCS,
        isAvailable = false,
        supportsAttachments = false,
        supportsDeliveryReports = false,
        supportsAuthenticReadReceipts = false,
        statusNote = "Public third-party Android RCS messaging APIs are not available; requires carrier/system-privileged IMS integration."
    )
}
