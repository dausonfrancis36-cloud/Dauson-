package com.example.data.sms

import android.Manifest
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageType
import com.example.domain.model.SmsMessage
import com.example.platform.sms.DefaultSmsHelper
import com.example.platform.sms.SmsDeliveryTracker
import com.example.platform.sms.SmsStatusReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AndroidSmsRepository(
    private val context: Context,
    private val contactsDataSource: ContactsDataSource
) : SmsRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _allMessages = MutableStateFlow<List<SmsMessage>>(emptyList())

    private val _contacts = MutableStateFlow<List<ContactInfo>>(emptyList())
    override val contacts: StateFlow<List<ContactInfo>> = _contacts.asStateFlow()

    private val _permissions = MutableStateFlow(readPermissionSnapshot())
    override val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val contactByNormalizedKey = HashMap<String, ContactInfo>()
    private var observersRegistered = false

    private val smsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scope.launch { refreshAll() }
        }
    }

    private val contactsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scope.launch { refreshAll() }
        }
    }

    init {
        registerObserversIfPermitted()
        scope.launch {
            SmsSyncBus.events.collect {
                refreshAll()
            }
        }
        scope.launch {
            SmsDeliveryTracker.pendingMessages.collect {
                rebuildConversationsFromCache()
            }
        }
        scope.launch {
            refreshAll()
        }
    }

    override fun refreshPermissionSnapshot() {
        _permissions.value = readPermissionSnapshot()
        registerObserversIfPermitted()
    }

    private fun readPermissionSnapshot(): PermissionSnapshot {
        fun granted(perm: String) = ContextCompat.checkSelfPermission(
            context,
            perm
        ) == PackageManager.PERMISSION_GRANTED

        return PermissionSnapshot(
            hasReadSms = granted(Manifest.permission.READ_SMS),
            hasSendSms = granted(Manifest.permission.SEND_SMS),
            hasReceiveSms = granted(Manifest.permission.RECEIVE_SMS),
            hasReadContacts = granted(Manifest.permission.READ_CONTACTS),
            isDefaultSmsApp = DefaultSmsHelper.isDefaultSmsApp(context)
        )
    }

    private fun registerObserversIfPermitted() {
        if (observersRegistered) return
        val snapshot = readPermissionSnapshot()
        if (!snapshot.hasReadSms) return
        try {
            context.contentResolver.registerContentObserver(
                Telephony.Sms.CONTENT_URI,
                true,
                smsObserver
            )
            if (snapshot.hasReadContacts) {
                context.contentResolver.registerContentObserver(
                    ContactsContract.Contacts.CONTENT_URI,
                    true,
                    contactsObserver
                )
            }
            observersRegistered = true
        } catch (_: SecurityException) {
            // Permission revoked mid-flight
        }
    }

    override suspend fun refreshAll() {
        refreshPermissionSnapshot()
        val snapshot = _permissions.value
        if (!snapshot.hasReadSms) {
            _conversations.value = emptyList()
            _allMessages.value = emptyList()
            if (snapshot.hasReadContacts) {
                loadContactsOnly()
            } else {
                _contacts.value = emptyList()
            }
            return
        }

        refreshMutex.withLock {
            _isLoading.value = true
            try {
                loadContactsOnly()
                val loadedMessages = queryAllSmsMessages()
                SmsDeliveryTracker.pruneMatchedMessages(loadedMessages)
                _allMessages.value = loadedMessages
                rebuildConversationsFromCache()
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun loadContactsOnly() {
        val loadedContacts = contactsDataSource.loadAllContacts()
        _contacts.value = loadedContacts
        contactByNormalizedKey.clear()
        for (contact in loadedContacts) {
            if (contact.normalizedNumber.isNotBlank() && !contactByNormalizedKey.containsKey(contact.normalizedNumber)) {
                contactByNormalizedKey[contact.normalizedNumber] = contact
            }
        }
    }

    private suspend fun queryAllSmsMessages(): List<SmsMessage> = withContext(Dispatchers.IO) {
        val messages = mutableListOf<SmsMessage>()
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
            Telephony.Sms.STATUS
        )

        try {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val threadIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
                val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.READ)
                val statusIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.STATUS)

                while (cursor.moveToNext()) {
                    val address = cursor.getString(addressIdx)?.trim().orEmpty()
                    if (address.isBlank()) continue
                    val type = MessageType.fromRaw(cursor.getInt(typeIdx))
                    val rawStatus = cursor.getInt(statusIdx)
                    val deliveryStatus = mapDeliveryStatus(type, rawStatus)

                    messages.add(
                        SmsMessage(
                            id = cursor.getLong(idIdx),
                            threadId = cursor.getLong(threadIdx),
                            address = address,
                            body = cursor.getString(bodyIdx).orEmpty(),
                            timestamp = cursor.getLong(dateIdx),
                            type = type,
                            deliveryStatus = deliveryStatus,
                            isRead = cursor.getInt(readIdx) == 1
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            return@withContext emptyList()
        } catch (_: Exception) {
            return@withContext emptyList()
        }

        messages
    }

    private fun mapDeliveryStatus(type: MessageType, rawStatus: Int): DeliveryStatus {
        return when (type) {
            MessageType.INBOX, MessageType.DRAFT -> DeliveryStatus.NONE
            MessageType.OUTBOX, MessageType.QUEUED -> DeliveryStatus.SENDING
            MessageType.FAILED -> DeliveryStatus.FAILED
            MessageType.SENT -> when (rawStatus) {
                Telephony.Sms.STATUS_COMPLETE -> DeliveryStatus.DELIVERED
                Telephony.Sms.STATUS_FAILED -> DeliveryStatus.FAILED
                else -> DeliveryStatus.SENT
            }
        }
    }

    private fun rebuildConversationsFromCache() {
        val persisted = _allMessages.value
        val pending = SmsDeliveryTracker.pendingMessages.value
        val combined = (pending + persisted)
            .filter { it.type != MessageType.DRAFT }
            .sortedByDescending { it.timestamp }

        data class ThreadAccumulator(
            val threadId: Long,
            val address: String,
            val latest: SmsMessage,
            var unreadCount: Int,
            var messageCount: Int
        )

        val grouped = linkedMapOf<String, ThreadAccumulator>()
        for (msg in combined) {
            val key = if (msg.threadId > 0L) {
                "thread_${msg.threadId}"
            } else {
                "addr_${ContactsDataSource.normalizePhoneKey(msg.address)}"
            }
            val existing = grouped[key]
            if (existing == null) {
                grouped[key] = ThreadAccumulator(
                    threadId = msg.threadId,
                    address = msg.address,
                    latest = msg,
                    unreadCount = if (!msg.isRead && msg.type == MessageType.INBOX) 1 else 0,
                    messageCount = 1
                )
            } else {
                existing.messageCount += 1
                if (!msg.isRead && msg.type == MessageType.INBOX) {
                    existing.unreadCount += 1
                }
            }
        }

        val result = grouped.values.map { acc ->
            val contact = resolveContactForAddress(acc.address)
            Conversation(
                threadId = acc.threadId,
                address = acc.address,
                formattedAddress = ContactsDataSource.formatDisplayNumber(acc.address),
                contactName = contact?.displayName,
                contactPhotoUri = contact?.photoUri,
                latestMessage = acc.latest.body,
                latestTimestamp = acc.latest.timestamp,
                isLastOutgoing = acc.latest.type.isOutgoing,
                unreadCount = acc.unreadCount,
                messageCount = acc.messageCount
            )
        }.sortedByDescending { it.latestTimestamp }

        _conversations.value = result
    }

    override fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> {
        val targetNormalized = ContactsDataSource.normalizePhoneKey(address)
        return combine(_allMessages, SmsDeliveryTracker.pendingMessages) { persisted, pending ->
            val all = persisted + pending
            all.filter { msg ->
                (threadId > 0L && msg.threadId == threadId) ||
                    (targetNormalized.isNotBlank() &&
                        ContactsDataSource.normalizePhoneKey(msg.address) == targetNormalized)
            }
                .sortedBy { it.timestamp }
        }
    }

    override fun findThreadIdForAddress(address: String): Long? {
        val key = ContactsDataSource.normalizePhoneKey(address)
        return _conversations.value.firstOrNull {
            ContactsDataSource.normalizePhoneKey(it.address) == key
        }?.threadId
    }

    override fun resolveContactForAddress(address: String): ContactInfo? {
        val key = ContactsDataSource.normalizePhoneKey(address)
        return contactByNormalizedKey[key]
    }

    override suspend fun sendSms(
        address: String,
        body: String,
        existingThreadId: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanAddress = address.trim()
        val cleanBody = body.trim()
        if (cleanAddress.isBlank() || cleanBody.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Recipient and message body are required."))
        }
        if (!_permissions.value.hasSendSms) {
            return@withContext Result.failure(SecurityException("SEND_SMS permission is not granted."))
        }

        val resolvedThreadId = when {
            existingThreadId > 0L -> existingThreadId
            else -> findThreadIdForAddress(cleanAddress)
                ?: runCatching { Telephony.Threads.getOrCreateThreadId(context, cleanAddress) }
                    .getOrDefault(-1L)
        }

        val now = System.currentTimeMillis()
        val isDefault = DefaultSmsHelper.isDefaultSmsApp(context)
        var insertedUri: Uri? = null

        if (isDefault) {
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, cleanAddress)
                put(Telephony.Sms.BODY, cleanBody)
                put(Telephony.Sms.DATE, now)
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
                put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING)
                if (resolvedThreadId > 0L) {
                    put(Telephony.Sms.THREAD_ID, resolvedThreadId)
                }
            }
            insertedUri = runCatching {
                context.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
            }.getOrNull()
        }

        val localTag = SmsDeliveryTracker.registerOutgoing(
            threadId = resolvedThreadId,
            address = cleanAddress,
            body = cleanBody,
            timestamp = now
        )

        return@withContext try {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: return@withContext Result.failure(IllegalStateException("SmsManager unavailable on this device."))

            val requestBase = localTag.hashCode()
            val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }

            val sentIntent = PendingIntent.getBroadcast(
                context,
                requestBase,
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_SENT
                    putExtra(SmsStatusReceiver.EXTRA_LOCAL_TAG, localTag)
                    putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, insertedUri?.toString())
                },
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
            )

            val deliveredIntent = PendingIntent.getBroadcast(
                context,
                requestBase + 1,
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_DELIVERED
                    putExtra(SmsStatusReceiver.EXTRA_LOCAL_TAG, localTag)
                    putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, insertedUri?.toString())
                },
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
            )

            val parts = smsManager.divideMessage(cleanBody)
            if (parts.size > 1) {
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                val deliveryIntents = ArrayList<PendingIntent>(parts.size)
                for (i in parts.indices) {
                    if (i == parts.lastIndex) {
                        sentIntents.add(sentIntent)
                        deliveryIntents.add(deliveredIntent)
                    } else {
                        val partPending = PendingIntent.getBroadcast(
                            context,
                            requestBase + 10 + i,
                            Intent(context, SmsStatusReceiver::class.java),
                            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
                        )
                        sentIntents.add(partPending)
                        deliveryIntents.add(partPending)
                    }
                }
                smsManager.sendMultipartTextMessage(
                    cleanAddress,
                    null,
                    parts,
                    sentIntents,
                    deliveryIntents
                )
            } else {
                smsManager.sendTextMessage(
                    cleanAddress,
                    null,
                    cleanBody,
                    sentIntent,
                    deliveredIntent
                )
            }

            if (isDefault) {
                refreshAll()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            SmsDeliveryTracker.markSent(localTag, success = false)
            if (insertedUri != null && isDefault) {
                val values = ContentValues().apply {
                    put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED)
                    put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED)
                }
                runCatching { context.contentResolver.update(insertedUri, values, null, null) }
            }
            Result.failure(e)
        }
    }

    override suspend fun retryFailedSms(failedMessage: SmsMessage): Result<Unit> {
        deleteMessage(failedMessage.id, failedMessage.localTag)
        return sendSms(
            address = failedMessage.address,
            body = failedMessage.body,
            existingThreadId = failedMessage.threadId
        )
    }

    override suspend fun markThreadAsRead(threadId: Long) {
        if (threadId <= 0L || !DefaultSmsHelper.isDefaultSmsApp(context)) return
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            }
            runCatching {
                context.contentResolver.update(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    values,
                    "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0",
                    arrayOf(threadId.toString())
                )
                refreshAll()
            }
        }
    }

    override suspend fun deleteThread(threadId: Long): Boolean = withContext(Dispatchers.IO) {
        if (threadId <= 0L || !DefaultSmsHelper.isDefaultSmsApp(context)) return@withContext false
        val deleted = runCatching {
            val uri: Uri = ContentUris.withAppendedId(Telephony.Sms.Conversations.CONTENT_URI, threadId)
            val rows = context.contentResolver.delete(uri, null, null)
            if (rows == 0) {
                context.contentResolver.delete(
                    Telephony.Sms.CONTENT_URI,
                    "${Telephony.Sms.THREAD_ID} = ?",
                    arrayOf(threadId.toString())
                )
            } else {
                rows
            }
        }.getOrDefault(0)
        refreshAll()
        deleted > 0
    }

    override suspend fun deleteMessage(messageId: Long, localTag: String?): Boolean =
        withContext(Dispatchers.IO) {
            if (localTag != null) {
                SmsDeliveryTracker.removeByTag(localTag)
            }
            if (messageId <= 0L) return@withContext localTag != null
            if (!DefaultSmsHelper.isDefaultSmsApp(context)) return@withContext false

            val deleted = runCatching {
                val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, messageId)
                context.contentResolver.delete(uri, null, null)
            }.getOrDefault(0)
            refreshAll()
            deleted > 0
        }
}
