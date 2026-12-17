package com.example.data.sms

import android.Manifest
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.SmsMessage
import com.example.platform.mms.MmsController
import com.example.platform.sms.DefaultSmsHelper
import com.example.platform.sms.SimAndNetworkHelper
import com.example.platform.sms.SmsDeliveryTracker
import com.example.platform.sms.SmsStatusReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    private val sendMutex = Mutex()

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _allMessages = MutableStateFlow<List<SmsMessage>>(emptyList())
    override val allMessages: Flow<List<SmsMessage>> = combine(
        _allMessages,
        SmsDeliveryTracker.pendingMessages
    ) { persisted, pending ->
        pending + persisted
    }

    private val _contacts = MutableStateFlow<List<ContactInfo>>(emptyList())
    override val contacts: StateFlow<List<ContactInfo>> = _contacts.asStateFlow()

    private val _permissions = MutableStateFlow(readPermissionSnapshot())
    override val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _cellularStatus = MutableStateFlow(
        CellularStatus(readiness = CellularReadiness.READY)
    )
    override val cellularStatus: StateFlow<CellularStatus> = _cellularStatus.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _lastSyncError = MutableStateFlow<String?>(null)
    override val lastSyncError: StateFlow<String?> = _lastSyncError.asStateFlow()

    private val contactByNormalizedKey = HashMap<String, ContactInfo>()
    private var smsObserverRegistered = false
    private var contactsObserverRegistered = false

    private var lastDispatchSignature: String? = null
    private var lastDispatchTimestamp: Long = 0L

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
        SmsDeliveryTracker.initialize(context)
        registerObserversIfPermitted()
        refreshCellularStatus()
        scope.launch {
            SmsSyncBus.events.collect { delayMs ->
                if (delayMs > 0L) delay(delayMs)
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

    override fun refreshCellularStatus() {
        _cellularStatus.value = SimAndNetworkHelper.inspectCellularStatus(context)
    }

    override fun clearSyncError() {
        _lastSyncError.value = null
    }

    private fun readPermissionSnapshot(): PermissionSnapshot {
        fun granted(perm: String) = ContextCompat.checkSelfPermission(
            context,
            perm
        ) == PackageManager.PERMISSION_GRANTED

        val hasPostNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            granted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }

        return PermissionSnapshot(
            hasReadSms = granted(Manifest.permission.READ_SMS),
            hasSendSms = granted(Manifest.permission.SEND_SMS),
            hasReceiveSms = granted(Manifest.permission.RECEIVE_SMS),
            hasReadContacts = granted(Manifest.permission.READ_CONTACTS),
            hasReadPhoneState = granted(Manifest.permission.READ_PHONE_STATE),
            isDefaultSmsApp = DefaultSmsHelper.isDefaultSmsApp(context),
            hasPostNotifications = hasPostNotifications
        )
    }

    private fun registerObserversIfPermitted() {
        val snapshot = readPermissionSnapshot()
        if (snapshot.hasReadSms && !smsObserverRegistered) {
            runCatching {
                context.contentResolver.registerContentObserver(
                    Telephony.MmsSms.CONTENT_URI,
                    true,
                    smsObserver
                )
                context.contentResolver.registerContentObserver(
                    Telephony.Sms.CONTENT_URI,
                    true,
                    smsObserver
                )
                context.contentResolver.registerContentObserver(
                    Telephony.Mms.CONTENT_URI,
                    true,
                    smsObserver
                )
                smsObserverRegistered = true
            }
        }
        if (snapshot.hasReadContacts && !contactsObserverRegistered) {
            runCatching {
                context.contentResolver.registerContentObserver(
                    ContactsContract.Contacts.CONTENT_URI,
                    true,
                    contactsObserver
                )
                context.contentResolver.registerContentObserver(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    true,
                    contactsObserver
                )
                contactsObserverRegistered = true
            }
        }
    }

    override suspend fun refreshAll() {
        refreshPermissionSnapshot()
        refreshCellularStatus()
        val snapshot = _permissions.value
        if (!snapshot.hasReadSms) {
            _conversations.value = emptyList()
            _allMessages.value = emptyList()
            if (snapshot.hasReadContacts) {
                loadContactsOnly()
            } else {
                _contacts.value = emptyList()
                synchronized(contactByNormalizedKey) {
                    contactByNormalizedKey.clear()
                }
            }
            return
        }

        refreshMutex.withLock {
            _isLoading.value = true
            try {
                val lockedSnapshot = _permissions.value
                val baseContacts = loadContactsIntoLookupMap(publishToFlow = false)
                val smsList = queryAllSmsMessages()
                val mmsList = withContext(Dispatchers.IO) { MmsController.queryAllMmsMessages(context) }
                val combined = (smsList + mmsList).sortedByDescending { it.timestamp }
                val mergedContacts = if (lockedSnapshot.hasReadContacts) {
                    resolveMissingContactsViaLookup(combined, baseContacts)
                } else {
                    baseContacts
                }
                _contacts.value = mergedContacts
                SmsDeliveryTracker.pruneMatchedMessages(combined)
                _allMessages.value = combined
                rebuildConversationsFromCache()
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun resolveMissingContactsViaLookup(
        messages: List<SmsMessage>,
        baseContacts: List<ContactInfo>
    ): List<ContactInfo> = withContext(Dispatchers.IO) {
        val checkedKeys = HashSet<String>()
        val newlyResolved = mutableListOf<ContactInfo>()
        for (msg in messages) {
            val rawAddress = msg.address.trim()
            if (rawAddress.isBlank()) continue
            val key = ContactsDataSource.normalizePhoneKey(rawAddress)
            if (key.isBlank() || !checkedKeys.add(key)) continue
            val existing = synchronized(contactByNormalizedKey) {
                contactByNormalizedKey[key]
            }
            val alreadyHasNamedContact = existing != null &&
                ContactsDataSource.isActualContactName(existing.displayName, key)
            if (alreadyHasNamedContact) continue
            val lookedUp = contactsDataSource.lookupContactByPhoneLookup(rawAddress) ?: continue
            synchronized(contactByNormalizedKey) {
                contactByNormalizedKey[key] = lookedUp
                if (lookedUp.normalizedNumber.isNotBlank()) {
                    contactByNormalizedKey[lookedUp.normalizedNumber] = lookedUp
                }
            }
            newlyResolved.add(lookedUp)
        }
        if (newlyResolved.isEmpty()) {
            baseContacts
        } else {
            val replacedKeys = newlyResolved.map { it.normalizedNumber }.toSet()
            (baseContacts.filterNot { it.normalizedNumber in replacedKeys } + newlyResolved)
                .distinctBy { "${it.id}_${it.normalizedNumber}" }
                .sortedBy { it.displayName.lowercase(java.util.Locale.ROOT) }
        }
    }

    private suspend fun loadContactsOnly() {
        loadContactsIntoLookupMap(publishToFlow = true)
    }

    private suspend fun loadContactsIntoLookupMap(publishToFlow: Boolean): List<ContactInfo> {
        val loadedContacts = contactsDataSource.loadAllContacts()
        synchronized(contactByNormalizedKey) {
            contactByNormalizedKey.clear()
            for (contact in loadedContacts) {
                val keys = buildList {
                    if (contact.normalizedNumber.isNotBlank()) add(contact.normalizedNumber)
                    val fallbackKey = ContactsDataSource.normalizePhoneKey(contact.phoneNumber)
                    if (fallbackKey.isNotBlank()) add(fallbackKey)
                }.distinct()
                for (key in keys) {
                    val existing = contactByNormalizedKey[key]
                    val contactHasName = ContactsDataSource.isActualContactName(contact.displayName, key)
                    val existingHasName = existing != null &&
                        ContactsDataSource.isActualContactName(existing.displayName, key)
                    val shouldReplace = when {
                        existing == null -> true
                        !existingHasName && contactHasName -> true
                        existingHasName == contactHasName && existing.photoUri == null && contact.photoUri != null -> true
                        else -> false
                    }
                    if (shouldReplace) {
                        contactByNormalizedKey[key] = contact
                    }
                }
            }
        }
        if (publishToFlow) {
            _contacts.value = loadedContacts
        }
        return loadedContacts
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
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val addressIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)
                val statusIdx = cursor.getColumnIndex(Telephony.Sms.STATUS)

                while (cursor.moveToNext()) {
                    val address = cursor.safeString(addressIdx)?.trim().orEmpty()
                    if (address.isBlank()) continue
                    val id = cursor.safeLong(idIdx, -1L)
                    if (id < 0L) continue

                    val type = MessageType.fromRaw(cursor.safeInt(typeIdx, Telephony.Sms.MESSAGE_TYPE_INBOX))
                    val rawStatus = cursor.safeInt(statusIdx, Telephony.Sms.STATUS_NONE)
                    val deliveryStatus = mapDeliveryStatus(type, rawStatus)
                    val failureReason = if (deliveryStatus == DeliveryStatus.FAILED) {
                        SmsDeliveryTracker.getFailureReasonForId(id, MessageProtocol.SMS) ?: "Failed to send"
                    } else {
                        null
                    }

                    messages.add(
                        SmsMessage(
                            id = id,
                            threadId = cursor.safeLong(threadIdx, -1L),
                            address = address,
                            body = cursor.safeString(bodyIdx).orEmpty(),
                            timestamp = cursor.safeLong(dateIdx, System.currentTimeMillis()),
                            type = type,
                            deliveryStatus = deliveryStatus,
                            isRead = cursor.safeInt(readIdx, 1) == 1,
                            failureReason = failureReason,
                            protocol = MessageProtocol.SMS
                        )
                    )
                }
            }
            _lastSyncError.value = null
        } catch (se: SecurityException) {
            _lastSyncError.value = "SMS permission required to read device messages."
            return@withContext emptyList()
        } catch (e: Exception) {
            _lastSyncError.value = "Unable to read SMS database: ${e.localizedMessage ?: "Unknown error"}"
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
            val canonicalAddrKey = ContactsDataSource.normalizePhoneKey(acc.address)
            val resolvedContactName = contact?.displayName?.takeIf {
                ContactsDataSource.isActualContactName(it, canonicalAddrKey)
            }
            val preview = acc.latest.body.ifBlank {
                if (acc.latest.attachments.isNotEmpty()) {
                    MmsController.summarizeAttachmentTypes(acc.latest.attachments.map { it.kind })
                } else {
                    ""
                }
            }
            Conversation(
                threadId = acc.threadId,
                address = acc.address,
                formattedAddress = ContactsDataSource.formatDisplayNumber(acc.address),
                contactName = resolvedContactName,
                contactPhotoUri = if (resolvedContactName != null) contact.photoUri else null,
                latestMessage = preview,
                latestTimestamp = acc.latest.timestamp,
                isLastOutgoing = acc.latest.type.isOutgoing,
                unreadCount = acc.unreadCount,
                messageCount = acc.messageCount,
                hasMediaAttachment = acc.latest.attachments.isNotEmpty()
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
        return synchronized(contactByNormalizedKey) {
            contactByNormalizedKey[key]
        }
    }

    override suspend fun sendSms(
        address: String,
        body: String,
        existingThreadId: Long,
        subscriptionId: Int?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val validation = PhoneNumberValidator.validate(address)
        if (validation is PhoneValidationResult.Invalid) {
            return@withContext Result.failure(IllegalArgumentException(validation.reason))
        }
        val cleanAddress = (validation as PhoneValidationResult.Valid).sanitizedAddress

        val cleanBody = body.trim()
        if (cleanBody.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Message text cannot be empty."))
        }

        refreshPermissionSnapshot()
        if (!_permissions.value.hasSendSms) {
            return@withContext Result.failure(SecurityException("SEND_SMS permission is required to send messages."))
        }

        val cellular = SimAndNetworkHelper.inspectCellularStatus(context)
        _cellularStatus.value = cellular
        if (!cellular.canAttemptSend) {
            return@withContext Result.failure(
                IllegalStateException(cellular.statusMessage ?: "Cellular network unavailable for SMS.")
            )
        }

        return@withContext sendMutex.withLock {
            val now = System.currentTimeMillis()
            val signature = "SMS|${ContactsDataSource.normalizePhoneKey(cleanAddress)}|${cleanBody.hashCode()}"
            if (signature == lastDispatchSignature && (now - lastDispatchTimestamp) < 1_500L) {
                return@withLock Result.failure(IllegalStateException("Duplicate message prevented."))
            }
            lastDispatchSignature = signature
            lastDispatchTimestamp = now

            val resolvedThreadId = when {
                existingThreadId > 0L -> existingThreadId
                else -> findThreadIdForAddress(cleanAddress)
                    ?: runCatching { Telephony.Threads.getOrCreateThreadId(context, cleanAddress) }
                        .getOrDefault(-1L)
            }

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

            val smsManager = SimAndNetworkHelper.resolveSmsManager(context, subscriptionId)
                ?: return@withLock Result.failure(IllegalStateException("SMS service is unavailable on this device."))

            val parts = runCatching { smsManager.divideMessage(cleanBody) }.getOrNull()
            if (parts.isNullOrEmpty()) {
                return@withLock Result.failure(IllegalStateException("Unable to encode SMS message."))
            }

            val localTag = SmsDeliveryTracker.registerOutgoing(
                threadId = resolvedThreadId,
                address = cleanAddress,
                body = cleanBody,
                timestamp = now,
                protocol = MessageProtocol.SMS,
                expectedParts = parts.size
            )

            try {
                val requestBase = localTag.hashCode()
                val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE
                } else {
                    0
                }

                if (parts.size > 1) {
                    val sentIntents = ArrayList<PendingIntent>(parts.size)
                    val deliveryIntents = ArrayList<PendingIntent>(parts.size)
                    for (i in parts.indices) {
                        val sentPartPending = PendingIntent.getBroadcast(
                            context,
                            requestBase + (i * 2),
                            Intent(context, SmsStatusReceiver::class.java).apply {
                                action = SmsStatusReceiver.ACTION_SMS_SENT
                                putExtra(SmsStatusReceiver.EXTRA_LOCAL_TAG, localTag)
                                putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, insertedUri?.toString())
                                putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, i)
                                putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, parts.size)
                            },
                            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
                        )
                        val deliveredPartPending = PendingIntent.getBroadcast(
                            context,
                            requestBase + (i * 2) + 1,
                            Intent(context, SmsStatusReceiver::class.java).apply {
                                action = SmsStatusReceiver.ACTION_SMS_DELIVERED
                                putExtra(SmsStatusReceiver.EXTRA_LOCAL_TAG, localTag)
                                putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, insertedUri?.toString())
                                putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, i)
                                putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, parts.size)
                            },
                            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
                        )
                        sentIntents.add(sentPartPending)
                        deliveryIntents.add(deliveredPartPending)
                    }
                    smsManager.sendMultipartTextMessage(
                        cleanAddress,
                        null,
                        parts,
                        sentIntents,
                        deliveryIntents
                    )
                } else {
                    val sentIntent = PendingIntent.getBroadcast(
                        context,
                        requestBase,
                        Intent(context, SmsStatusReceiver::class.java).apply {
                            action = SmsStatusReceiver.ACTION_SMS_SENT
                            putExtra(SmsStatusReceiver.EXTRA_LOCAL_TAG, localTag)
                            putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, insertedUri?.toString())
                            putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, 0)
                            putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, 1)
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
                            putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, 0)
                            putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, 1)
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
                    )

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
                val reason = e.localizedMessage ?: "Unable to send SMS"
                SmsDeliveryTracker.markSent(localTag, success = false, failureReason = reason)
                if (insertedUri != null && isDefault) {
                    val values = ContentValues().apply {
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED)
                        put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED)
                    }
                    val updated = runCatching {
                        context.contentResolver.update(insertedUri, values, null, null)
                    }.getOrDefault(0)
                    if (updated > 0) {
                        runCatching { ContentUris.parseId(insertedUri) }
                            .getOrNull()
                            ?.let { id ->
                                SmsDeliveryTracker.recordFailureReasonForId(id, reason, MessageProtocol.SMS)
                            }
                        SmsDeliveryTracker.removeByTag(localTag)
                    }
                    refreshAll()
                }
                Result.failure(e)
            }
        }
    }

    override suspend fun sendMms(
        address: String,
        body: String,
        attachments: List<MessageAttachment>,
        existingThreadId: Long,
        subscriptionId: Int?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val validation = PhoneNumberValidator.validate(address)
        if (validation is PhoneValidationResult.Invalid) {
            return@withContext Result.failure(IllegalArgumentException(validation.reason))
        }
        val cleanAddress = (validation as PhoneValidationResult.Valid).sanitizedAddress
        val cleanBody = body.trim()

        refreshPermissionSnapshot()
        if (!_permissions.value.hasSendSms) {
            return@withContext Result.failure(SecurityException("SEND_SMS permission is required to send MMS."))
        }

        val cellular = SimAndNetworkHelper.inspectCellularStatus(context)
        _cellularStatus.value = cellular
        if (!cellular.canAttemptSend) {
            return@withContext Result.failure(
                IllegalStateException(cellular.statusMessage ?: "Cellular network unavailable for MMS.")
            )
        }

        return@withContext sendMutex.withLock {
            val now = System.currentTimeMillis()
            val attHash = attachments.joinToString(",") { "${it.kind.name}:${it.displayName}:${it.sizeBytes}" }
            val signature = "MMS|${ContactsDataSource.normalizePhoneKey(cleanAddress)}|${cleanBody.hashCode()}|$attHash"
            if (signature == lastDispatchSignature && (now - lastDispatchTimestamp) < 1_500L) {
                return@withLock Result.failure(IllegalStateException("Duplicate MMS prevented."))
            }
            lastDispatchSignature = signature
            lastDispatchTimestamp = now

            val resolvedThreadId = when {
                existingThreadId > 0L -> existingThreadId
                else -> findThreadIdForAddress(cleanAddress)
                    ?: runCatching { Telephony.Threads.getOrCreateThreadId(context, cleanAddress) }
                        .getOrDefault(-1L)
            }

            MmsController.sendMms(
                context = context,
                address = cleanAddress,
                body = cleanBody,
                attachments = attachments,
                threadId = resolvedThreadId,
                subscriptionId = subscriptionId
            ).also {
                refreshAll()
            }
        }
    }

    override suspend fun retryFailedSms(
        failedMessage: SmsMessage,
        subscriptionId: Int?
    ): Result<Unit> {
        deleteMessage(failedMessage.id, failedMessage.localTag, failedMessage.protocol)
        return if (failedMessage.protocol == MessageProtocol.MMS && failedMessage.attachments.isNotEmpty()) {
            sendMms(
                address = failedMessage.address,
                body = failedMessage.body,
                attachments = failedMessage.attachments,
                existingThreadId = failedMessage.threadId,
                subscriptionId = subscriptionId
            )
        } else {
            sendSms(
                address = failedMessage.address,
                body = failedMessage.body,
                existingThreadId = failedMessage.threadId,
                subscriptionId = subscriptionId
            )
        }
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
                context.contentResolver.update(
                    Telephony.Mms.Inbox.CONTENT_URI,
                    values,
                    "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.READ} = 0",
                    arrayOf(threadId.toString())
                )
                refreshAll()
            }
        }
    }

    override suspend fun deleteThread(threadId: Long): Boolean =
        deleteThreads(listOf(threadId)).contains(threadId)

    override suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long> = withContext(Dispatchers.IO) {
        val distinctIds = threadIds.filter { it > 0L }.distinct()
        if (distinctIds.isEmpty()) return@withContext emptySet()
        distinctIds.forEach { SmsDeliveryTracker.removeByThread(it) }
        if (!DefaultSmsHelper.isDefaultSmsApp(context)) return@withContext emptySet()

        val deletedIds = mutableSetOf<Long>()
        for (threadId in distinctIds) {
            val convRows = runCatching {
                val uri: Uri = ContentUris.withAppendedId(Telephony.Sms.Conversations.CONTENT_URI, threadId)
                context.contentResolver.delete(uri, null, null)
            }.getOrDefault(0)
            val mmsRows = runCatching {
                context.contentResolver.delete(
                    Telephony.Mms.CONTENT_URI,
                    "${Telephony.Mms.THREAD_ID} = ?",
                    arrayOf(threadId.toString())
                )
            }.getOrDefault(0)
            val fallbackSmsRows = if (convRows == 0 && mmsRows == 0) {
                runCatching {
                    context.contentResolver.delete(
                        Telephony.Sms.CONTENT_URI,
                        "${Telephony.Sms.THREAD_ID} = ?",
                        arrayOf(threadId.toString())
                    )
                }.getOrDefault(0)
            } else {
                0
            }
            if (convRows + mmsRows + fallbackSmsRows > 0) {
                deletedIds.add(threadId)
            }
        }
        if (deletedIds.isNotEmpty()) {
            refreshAll()
        }
        deletedIds
    }

    override suspend fun deleteMessage(
        messageId: Long,
        localTag: String?,
        protocol: MessageProtocol
    ): Boolean = withContext(Dispatchers.IO) {
        if (localTag != null) {
            SmsDeliveryTracker.removeByTag(localTag)
        }
        if (messageId <= 0L) return@withContext localTag != null
        if (!DefaultSmsHelper.isDefaultSmsApp(context)) return@withContext false

        val deleted = runCatching {
            val baseUri = if (protocol == MessageProtocol.MMS) {
                "content://mms".toUri()
            } else {
                Telephony.Sms.CONTENT_URI
            }
            val uri = ContentUris.withAppendedId(baseUri, messageId)
            context.contentResolver.delete(uri, null, null)
        }.getOrDefault(0)
        if (deleted > 0) {
            refreshAll()
        }
        deleted > 0
    }

    override suspend fun deleteMessages(messages: List<SmsMessage>): Int = withContext(Dispatchers.IO) {
        if (messages.isEmpty()) return@withContext 0
        val distinctMessages = messages.distinctBy { it.selectionKey }
        val isDefault = DefaultSmsHelper.isDefaultSmsApp(context)

        var deletedCount = 0
        var deletedPersisted = false
        for (msg in distinctMessages) {
            var removedLocalOnly = false
            if (!msg.localTag.isNullOrBlank()) {
                val hadPending = SmsDeliveryTracker.pendingMessages.value.any { it.localTag == msg.localTag }
                SmsDeliveryTracker.removeByTag(msg.localTag)
                if (hadPending && msg.id <= 0L) {
                    removedLocalOnly = true
                }
            }
            if (msg.id > 0L && isDefault) {
                val rows = runCatching {
                    val baseUri = if (msg.protocol == MessageProtocol.MMS) {
                        "content://mms".toUri()
                    } else {
                        Telephony.Sms.CONTENT_URI
                    }
                    val uri = ContentUris.withAppendedId(baseUri, msg.id)
                    context.contentResolver.delete(uri, null, null)
                }.getOrDefault(0)
                if (rows > 0) {
                    deletedCount += 1
                    deletedPersisted = true
                }
            } else if (removedLocalOnly) {
                deletedCount += 1
            }
        }
        if (deletedPersisted) {
            refreshAll()
        }
        deletedCount
    }

    private fun Cursor.safeString(index: Int): String? =
        if (index >= 0 && !isNull(index)) getString(index) else null

    private fun Cursor.safeLong(index: Int, fallback: Long): Long =
        if (index >= 0 && !isNull(index)) getLong(index) else fallback

    private fun Cursor.safeInt(index: Int, fallback: Int): Int =
        if (index >= 0 && !isNull(index)) getInt(index) else fallback
}
