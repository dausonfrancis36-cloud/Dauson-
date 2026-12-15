package com.example.platform.sms

import android.content.Context
import android.content.SharedPreferences
import com.example.data.sms.ContactsDataSource
import com.example.domain.model.AttachmentKind
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.MmsCompatibility
import com.example.domain.model.SmsMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class MultipartDispatchProgress(
    val totalParts: Int,
    val sentSuccessIndices: MutableSet<Int> = mutableSetOf(),
    val sentFailureIndices: MutableSet<Int> = mutableSetOf(),
    var firstFailureReason: String? = null,
    val deliveredSuccessIndices: MutableSet<Int> = mutableSetOf(),
    val deliveredFailureIndices: MutableSet<Int> = mutableSetOf()
)

data class MultipartSentOutcome(
    val isFinalized: Boolean,
    val allSucceeded: Boolean,
    val failureReason: String?
)

object SmsDeliveryTracker {

    private const val PREFS_NAME = "dauson_delivery_tracker"
    private const val KEY_PENDING_JSON = "pending_messages_json"
    private const val KEY_FAILURES_JSON = "failure_reasons_json"
    private const val KEY_MULTIPART_JSON = "multipart_progress_json"

    private val _pendingMessages = MutableStateFlow<List<SmsMessage>>(emptyList())
    val pendingMessages = _pendingMessages.asStateFlow()

    private val failureReasonsByKey = ConcurrentHashMap<String, String>()
    private val multipartProgressByTag = ConcurrentHashMap<String, MultipartDispatchProgress>()

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            restoreFromPreferences(sp)
            initialized = true
        }
    }

    fun registerOutgoing(
        threadId: Long,
        address: String,
        body: String,
        timestamp: Long = System.currentTimeMillis(),
        protocol: MessageProtocol = MessageProtocol.SMS,
        attachments: List<MessageAttachment> = emptyList(),
        expectedParts: Int = 1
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
            localTag = tag,
            protocol = protocol,
            attachments = attachments
        )
        if (expectedParts > 1) {
            multipartProgressByTag[tag] = MultipartDispatchProgress(totalParts = expectedParts)
        }
        _pendingMessages.update { current -> current + msg }
        persistState()
        return tag
    }

    fun recordPartSent(
        tag: String,
        partIndex: Int,
        totalParts: Int,
        success: Boolean,
        failureReason: String? = null
    ): MultipartSentOutcome {
        if (totalParts <= 1) {
            markSent(tag, success, failureReason)
            return MultipartSentOutcome(
                isFinalized = true,
                allSucceeded = success,
                failureReason = if (success) null else (failureReason ?: "Failed to send message")
            )
        }

        val progress = multipartProgressByTag.getOrPut(tag) {
            MultipartDispatchProgress(totalParts = totalParts)
        }
        val outcome = synchronized(progress) {
            if (success) {
                progress.sentSuccessIndices.add(partIndex)
            } else {
                progress.sentFailureIndices.add(partIndex)
                if (progress.firstFailureReason == null) {
                    progress.firstFailureReason = failureReason ?: "Carrier failed to send message part"
                }
            }
            val respondedCount = progress.sentSuccessIndices.size + progress.sentFailureIndices.size
            when {
                progress.sentFailureIndices.isNotEmpty() -> {
                    MultipartSentOutcome(
                        isFinalized = true,
                        allSucceeded = false,
                        failureReason = progress.firstFailureReason
                    )
                }
                respondedCount >= progress.totalParts -> {
                    MultipartSentOutcome(
                        isFinalized = true,
                        allSucceeded = true,
                        failureReason = null
                    )
                }
                else -> {
                    MultipartSentOutcome(
                        isFinalized = false,
                        allSucceeded = false,
                        failureReason = null
                    )
                }
            }
        }

        if (outcome.isFinalized) {
            markSent(tag, outcome.allSucceeded, outcome.failureReason)
        } else {
            persistState()
        }
        return outcome
    }

    fun recordPartDelivered(
        tag: String,
        partIndex: Int,
        totalParts: Int,
        delivered: Boolean
    ): Boolean {
        if (totalParts <= 1) {
            markDelivered(tag, delivered)
            return delivered
        }

        val progress = multipartProgressByTag.getOrPut(tag) {
            MultipartDispatchProgress(totalParts = totalParts)
        }
        val allDelivered = synchronized(progress) {
            if (delivered) {
                progress.deliveredSuccessIndices.add(partIndex)
            } else {
                progress.deliveredFailureIndices.add(partIndex)
            }
            progress.deliveredFailureIndices.isEmpty() &&
                progress.deliveredSuccessIndices.size >= progress.totalParts
        }
        if (allDelivered) {
            markDelivered(tag, delivered = true)
        } else {
            persistState()
        }
        return allDelivered
    }

    fun markSent(tag: String, success: Boolean, failureReason: String? = null) {
        _pendingMessages.update { list ->
            list.map { msg ->
                if (msg.localTag == tag) {
                    if (success) {
                        msg.copy(
                            type = MessageType.SENT,
                            // Preserve DELIVERED if delivery receipt somehow arrived before sent state settled
                            deliveryStatus = if (msg.deliveryStatus == DeliveryStatus.DELIVERED) {
                                DeliveryStatus.DELIVERED
                            } else {
                                DeliveryStatus.SENT
                            },
                            failureReason = null
                        )
                    } else {
                        msg.copy(
                            type = MessageType.FAILED,
                            deliveryStatus = DeliveryStatus.FAILED,
                            failureReason = failureReason ?: "Failed to send message"
                        )
                    }
                } else {
                    msg
                }
            }
        }
        persistState()
    }

    fun markDelivered(tag: String, delivered: Boolean) {
        if (!delivered) {
            // Do NOT auto-mark SENT as DELIVERED when carrier delivery confirmation failed or timed out
            persistState()
            return
        }
        _pendingMessages.update { list ->
            list.map { msg ->
                if (msg.localTag == tag &&
                    msg.protocol == MessageProtocol.SMS &&
                    msg.deliveryStatus != DeliveryStatus.FAILED
                ) {
                    msg.copy(
                        type = MessageType.SENT,
                        deliveryStatus = DeliveryStatus.DELIVERED,
                        failureReason = null
                    )
                } else {
                    msg
                }
            }
        }
        persistState()
    }

    fun recordFailureReasonForId(
        messageId: Long,
        reason: String,
        protocol: MessageProtocol = MessageProtocol.SMS
    ) {
        failureReasonsByKey[keyFor(messageId, protocol)] = reason
        persistState()
    }

    fun getFailureReasonForId(
        messageId: Long,
        protocol: MessageProtocol = MessageProtocol.SMS
    ): String? {
        return failureReasonsByKey[keyFor(messageId, protocol)]
            ?: if (protocol == MessageProtocol.SMS) failureReasonsByKey[messageId.toString()] else null
    }

    fun removeByTag(tag: String) {
        multipartProgressByTag.remove(tag)
        _pendingMessages.update { list -> list.filterNot { it.localTag == tag } }
        persistState()
    }

    fun removeByThread(threadId: Long) {
        if (threadId <= 0L) return
        val removedTags = _pendingMessages.value
            .filter { it.threadId == threadId }
            .mapNotNull { it.localTag }
        removedTags.forEach { multipartProgressByTag.remove(it) }
        _pendingMessages.update { list -> list.filterNot { it.threadId == threadId } }
        persistState()
    }

    fun removeByAddress(address: String) {
        val targetKey = ContactsDataSource.normalizePhoneKey(address)
        if (targetKey.isBlank()) return
        val removedTags = _pendingMessages.value
            .filter { ContactsDataSource.normalizePhoneKey(it.address) == targetKey }
            .mapNotNull { it.localTag }
        if (removedTags.isEmpty() &&
            _pendingMessages.value.none { ContactsDataSource.normalizePhoneKey(it.address) == targetKey }
        ) {
            return
        }
        removedTags.forEach { multipartProgressByTag.remove(it) }
        _pendingMessages.update { list ->
            list.filterNot { ContactsDataSource.normalizePhoneKey(it.address) == targetKey }
        }
        persistState()
    }

    fun pruneMatchedMessages(persistedMessages: List<SmsMessage>) {
        if (_pendingMessages.value.isEmpty()) return
        var prunedAny = false
        _pendingMessages.update { pending ->
            pending.filterNot { local ->
                val localKey = ContactsDataSource.normalizePhoneKey(local.address)
                val shouldPrune = local.deliveryStatus != DeliveryStatus.FAILED &&
                    persistedMessages.any { persisted ->
                        persisted.type.isOutgoing &&
                            persisted.protocol == local.protocol &&
                            (persisted.body == local.body ||
                                (local.protocol == MessageProtocol.MMS && persisted.attachments.isNotEmpty())) &&
                            ContactsDataSource.normalizePhoneKey(persisted.address) == localKey &&
                            kotlin.math.abs(persisted.timestamp - local.timestamp) < 60_000L
                    }
                if (shouldPrune) {
                    local.localTag?.let { multipartProgressByTag.remove(it) }
                    prunedAny = true
                }
                shouldPrune
            }
        }
        if (prunedAny) {
            persistState()
        }
    }

    private fun keyFor(messageId: Long, protocol: MessageProtocol): String =
        "${protocol.name}_$messageId"

    private fun persistState() {
        val sp = prefs ?: return
        runCatching {
            val msgArray = JSONArray()
            for (msg in _pendingMessages.value) {
                val obj = JSONObject().apply {
                    put("id", msg.id)
                    put("threadId", msg.threadId)
                    put("address", msg.address)
                    put("body", msg.body)
                    put("timestamp", msg.timestamp)
                    put("type", msg.type.rawType)
                    put("status", msg.deliveryStatus.name)
                    put("isRead", msg.isRead)
                    put("localTag", msg.localTag)
                    put("failureReason", msg.failureReason)
                    put("protocol", msg.protocol.name)
                    val attArray = JSONArray()
                    for (att in msg.attachments) {
                        attArray.put(
                            JSONObject().apply {
                                put("id", att.id)
                                put("kind", att.kind.name)
                                put("uriString", att.uriString)
                                put("displayName", att.displayName)
                                put("mimeType", att.mimeType)
                                put("sizeBytes", att.sizeBytes)
                            }
                        )
                    }
                    put("attachments", attArray)
                }
                msgArray.put(obj)
            }

            val failureObj = JSONObject()
            failureReasonsByKey.forEach { (k, v) -> failureObj.put(k, v) }

            val multipartObj = JSONObject()
            multipartProgressByTag.forEach { (tag, p) ->
                synchronized(p) {
                    multipartObj.put(
                        tag,
                        JSONObject().apply {
                            put("total", p.totalParts)
                            put("sentOk", JSONArray(p.sentSuccessIndices.toList()))
                            put("sentFail", JSONArray(p.sentFailureIndices.toList()))
                            put("failReason", p.firstFailureReason)
                            put("delivOk", JSONArray(p.deliveredSuccessIndices.toList()))
                            put("delivFail", JSONArray(p.deliveredFailureIndices.toList()))
                        }
                    )
                }
            }

            sp.edit()
                .putString(KEY_PENDING_JSON, msgArray.toString())
                .putString(KEY_FAILURES_JSON, failureObj.toString())
                .putString(KEY_MULTIPART_JSON, multipartObj.toString())
                .apply()
        }
    }

    private fun restoreFromPreferences(sp: SharedPreferences) {
        runCatching {
            val rawPending = sp.getString(KEY_PENDING_JSON, null)
            if (!rawPending.isNullOrBlank()) {
                val arr = JSONArray(rawPending)
                val restored = mutableListOf<SmsMessage>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val protocolName = obj.optString("protocol", MessageProtocol.SMS.name)
                    val protocol = runCatching { MessageProtocol.valueOf(protocolName) }
                        .getOrDefault(MessageProtocol.SMS)
                    val statusName = obj.optString("status", DeliveryStatus.SENDING.name)
                    val rawStatus = runCatching { DeliveryStatus.valueOf(statusName) }
                        .getOrDefault(DeliveryStatus.SENDING)
                    // Never restore READ status on SMS/MMS
                    val safeStatus = if (rawStatus == DeliveryStatus.READ && protocol != MessageProtocol.RCS) {
                        DeliveryStatus.DELIVERED
                    } else {
                        rawStatus
                    }

                    val attList = mutableListOf<MessageAttachment>()
                    val attArr = obj.optJSONArray("attachments")
                    if (attArr != null) {
                        for (j in 0 until attArr.length()) {
                            val attObj = attArr.optJSONObject(j) ?: continue
                            val kind = runCatching {
                                AttachmentKind.valueOf(attObj.optString("kind", AttachmentKind.DOCUMENT.name))
                            }.getOrDefault(AttachmentKind.DOCUMENT)
                            attList.add(
                                MessageAttachment(
                                    id = attObj.optString("id", UUID.randomUUID().toString()),
                                    kind = kind,
                                    uriString = attObj.optString("uriString").takeIf { it.isNotBlank() },
                                    displayName = attObj.optString("displayName", "Attachment"),
                                    mimeType = attObj.optString("mimeType", "application/octet-stream"),
                                    sizeBytes = attObj.optLong("sizeBytes", 0L),
                                    compatibility = MmsCompatibility.COMPATIBLE
                                )
                            )
                        }
                    }

                    restored.add(
                        SmsMessage(
                            id = obj.optLong("id", -System.nanoTime()),
                            threadId = obj.optLong("threadId", -1L),
                            address = obj.optString("address"),
                            body = obj.optString("body"),
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            type = MessageType.fromRaw(obj.optInt("type", MessageType.OUTBOX.rawType)),
                            deliveryStatus = safeStatus,
                            isRead = obj.optBoolean("isRead", true),
                            localTag = obj.optString("localTag").takeIf { it.isNotBlank() },
                            failureReason = obj.optString("failureReason").takeIf { it.isNotBlank() },
                            protocol = protocol,
                            attachments = attList
                        )
                    )
                }
                _pendingMessages.value = restored
            }

            val rawFailures = sp.getString(KEY_FAILURES_JSON, null)
            if (!rawFailures.isNullOrBlank()) {
                val obj = JSONObject(rawFailures)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = obj.optString(key)
                    if (value.isNotBlank()) {
                        failureReasonsByKey[key] = value
                    }
                }
            }

            val rawMulti = sp.getString(KEY_MULTIPART_JSON, null)
            if (!rawMulti.isNullOrBlank()) {
                val obj = JSONObject(rawMulti)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val tag = keys.next()
                    val m = obj.optJSONObject(tag) ?: continue
                    val progress = MultipartDispatchProgress(
                        totalParts = m.optInt("total", 1),
                        firstFailureReason = m.optString("failReason").takeIf { it.isNotBlank() }
                    )
                    m.optJSONArray("sentOk")?.let { a ->
                        for (k in 0 until a.length()) progress.sentSuccessIndices.add(a.optInt(k))
                    }
                    m.optJSONArray("sentFail")?.let { a ->
                        for (k in 0 until a.length()) progress.sentFailureIndices.add(a.optInt(k))
                    }
                    m.optJSONArray("delivOk")?.let { a ->
                        for (k in 0 until a.length()) progress.deliveredSuccessIndices.add(a.optInt(k))
                    }
                    m.optJSONArray("delivFail")?.let { a ->
                        for (k in 0 until a.length()) progress.deliveredFailureIndices.add(a.optInt(k))
                    }
                    multipartProgressByTag[tag] = progress
                }
            }
        }
    }
}
