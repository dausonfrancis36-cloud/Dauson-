package com.example.platform.sms

import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageType
import com.example.domain.model.SmsMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object SmsDeliveryTracker {

    private val _pendingMessages = MutableStateFlow<List<SmsMessage>>(emptyList())
    val pendingMessages = _pendingMessages.asStateFlow()

    private val failureReasonsByUri = ConcurrentHashMap<String, String>()

    fun registerOutgoing(
        threadId: Long,
        address: String,
        body: String,
        timestamp: Long = System.currentTimeMillis()
    ): String {
        val tag = UUID.randomUUID().toString()
        val msg = SmsMessage(
            id = -System.nanoTime(),
            threadId = threadId,
            address = address,
            body = body,
            timestamp = timestamp,
            type = MessageType.OUTBOX,
            deliveryStatus = DeliveryStatus.SENDING,
            isRead = true,
            localTag = tag
        )
        _pendingMessages.update { current -> current + msg }
        return tag
    }

    fun markSent(tag: String, success: Boolean, failureReason: String? = null) {
        _pendingMessages.update { list ->
            list.map { msg ->
                if (msg.localTag == tag) {
                    if (success) {
                        msg.copy(
                            type = MessageType.SENT,
                            deliveryStatus = DeliveryStatus.SENT,
                            failureReason = null
                        )
                    } else {
                        msg.copy(
                            type = MessageType.FAILED,
                            deliveryStatus = DeliveryStatus.FAILED,
                            failureReason = failureReason ?: "Failed to send SMS"
                        )
                    }
                } else {
                    msg
                }
            }
        }
    }

    fun markDelivered(tag: String, delivered: Boolean) {
        _pendingMessages.update { list ->
            list.map { msg ->
                if (msg.localTag == tag) {
                    msg.copy(
                        type = MessageType.SENT,
                        deliveryStatus = if (delivered) DeliveryStatus.DELIVERED else msg.deliveryStatus
                    )
                } else {
                    msg
                }
            }
        }
    }

    fun recordFailureReasonForId(messageId: Long, reason: String) {
        failureReasonsByUri[messageId.toString()] = reason
    }

    fun getFailureReasonForId(messageId: Long): String? = failureReasonsByUri[messageId.toString()]

    fun removeByTag(tag: String) {
        _pendingMessages.update { list -> list.filterNot { it.localTag == tag } }
    }

    fun removeByThread(threadId: Long) {
        if (threadId <= 0L) return
        _pendingMessages.update { list -> list.filterNot { it.threadId == threadId } }
    }

    fun pruneMatchedMessages(persistedMessages: List<SmsMessage>) {
        if (_pendingMessages.value.isEmpty()) return
        _pendingMessages.update { pending ->
            pending.filterNot { local ->
                val localKey = com.example.data.sms.ContactsDataSource.normalizePhoneKey(local.address)
                local.deliveryStatus != DeliveryStatus.FAILED &&
                    persistedMessages.any { persisted ->
                        persisted.type.isOutgoing &&
                            persisted.body == local.body &&
                            com.example.data.sms.ContactsDataSource.normalizePhoneKey(persisted.address) == localKey &&
                            kotlin.math.abs(persisted.timestamp - local.timestamp) < 60_000L
                    }
            }
        }
    }
}
