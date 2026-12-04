package com.example.platform.sms

import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageType
import com.example.domain.model.SmsMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

object SmsDeliveryTracker {

    private val _pendingMessages = MutableStateFlow<List<SmsMessage>>(emptyList())
    val pendingMessages = _pendingMessages.asStateFlow()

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

    fun markSent(tag: String, success: Boolean) {
        _pendingMessages.update { list ->
            list.map { msg ->
                if (msg.localTag == tag) {
                    if (success) {
                        msg.copy(
                            type = MessageType.SENT,
                            deliveryStatus = DeliveryStatus.SENT
                        )
                    } else {
                        msg.copy(
                            type = MessageType.FAILED,
                            deliveryStatus = DeliveryStatus.FAILED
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

    fun removeByTag(tag: String) {
        _pendingMessages.update { list -> list.filterNot { it.localTag == tag } }
    }

    fun pruneMatchedMessages(persistedMessages: List<SmsMessage>) {
        if (_pendingMessages.value.isEmpty()) return
        _pendingMessages.update { pending ->
            pending.filterNot { local ->
                local.deliveryStatus != DeliveryStatus.FAILED &&
                    persistedMessages.any { persisted ->
                        persisted.type.isOutgoing &&
                            persisted.body == local.body &&
                            kotlin.math.abs(persisted.timestamp - local.timestamp) < 60_000L
                    }
            }
        }
    }
}
