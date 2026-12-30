package com.example.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.schedule.ScheduledMessageStore
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PhoneNumberValidator
import com.example.data.sms.PhoneValidationResult
import com.example.data.sms.SmsRepository
import com.example.domain.model.AttachmentKind
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageReactionType
import com.example.domain.model.MessageType
import com.example.domain.model.MmsCompatibility
import com.example.domain.model.MuteDurationOption
import com.example.domain.model.PendingMessageFingerprint
import com.example.domain.model.QuotedReplyFormatter
import com.example.domain.model.ReplyReference
import com.example.domain.model.ScheduleValidationResult
import com.example.domain.model.ScheduledMessage
import com.example.domain.model.ScheduledMessageStatus
import com.example.domain.model.ScheduledMessageValidator
import com.example.domain.model.SimCardInfo
import com.example.domain.model.SmsMessage
import com.example.domain.conversation.ConversationStateManager
import com.example.platform.schedule.ScheduledSmsScheduler
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

data class ChatUiState(
    val threadId: Long = -1L,
    val address: String = "",
    val formattedAddress: String = "",
    val contactName: String? = null,
    val contactPhotoUri: String? = null,
    val messages: List<SmsMessage> = emptyList(),
    val inputText: String = "",
    val pendingAttachments: List<MessageAttachment> = emptyList(),
    val isSending: Boolean = false,
    val isDefaultSmsApp: Boolean = false,
    val hasSendPermission: Boolean = false,
    val cellularStatus: CellularStatus = CellularStatus(CellularReadiness.READY),
    val selectedSimId: Int? = null,
    val validationError: String? = null,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false,
    val mutedUntilMillis: Long? = null,
    val selectedMessageKeys: Set<String> = emptySet(),
    val reactionsByMessageKey: Map<String, MessageReactionType> = emptyMap(),
    val replyTarget: SmsMessage? = null,
    val replyReferencesByMessageKey: Map<String, ReplyReference> = emptyMap(),
    val scheduledMessages: List<ScheduledMessage> = emptyList(),
    val canScheduleExactAlarms: Boolean = true
) {
    val displayTitle: String
        get() = contactName?.takeIf { it.isNotBlank() } ?: formattedAddress.ifBlank { address }

    val availableSims: List<SimCardInfo>
        get() = cellularStatus.activeSims

    val conversationKey: String
        get() = ConversationKeyHelper.keyFor(address, threadId)

    val isSelectionMode: Boolean
        get() = selectedMessageKeys.isNotEmpty()
}

class ChatViewModel(
    private val initialThreadId: Long,
    private val address: String,
    initialDraft: String?,
    private val smsRepository: SmsRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val scheduledMessageStore: ScheduledMessageStore? = null,
    private val scheduledSmsScheduler: ScheduledSmsScheduler? = null
) : ViewModel() {

    private val _inputText = MutableStateFlow(initialDraft.orEmpty())
    private val _pendingAttachments = MutableStateFlow<List<MessageAttachment>>(emptyList())
    private val _isSending = MutableStateFlow(false)
    private val _selectedSimId = MutableStateFlow<Int?>(null)
    private val _validationError = MutableStateFlow<String?>(null)
    private val _selectedMessageKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _replyTarget = MutableStateFlow<SmsMessage?>(null)
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    private val draftKey = ContactsDataSource.normalizePhoneKey(address).ifBlank { address }
    private val conversationKey = ConversationKeyHelper.keyFor(address, initialThreadId)
    @Volatile
    private var isMarkingUnreadAndExiting = false
    @Volatile
    private var lastMarkedLocalReadTimestamp = 0L

    init {
        viewModelScope.launch {
            smsRepository.refreshCellularStatus()
            // Clear any manual "mark as unread" badge when the user opens the chat
            preferencesRepository.setManualUnread(listOf(conversationKey), unread = false)
            if (initialDraft.isNullOrBlank()) {
                val savedDraft = preferencesRepository.observeDraft(draftKey).first()
                if (savedDraft.isNotEmpty() && _inputText.value.isEmpty()) {
                    _inputText.value = savedDraft
                }
            }
            if (initialThreadId > 0L) {
                smsRepository.markThreadAsRead(initialThreadId)
            }
        }
        viewModelScope.launch {
            smsRepository.observeMessages(initialThreadId, address).collect { list ->
                if (isMarkingUnreadAndExiting) return@collect
                val resolvedThreadId = list.lastOrNull { it.threadId > 0L }?.threadId ?: initialThreadId
                val resolvedKey = ConversationKeyHelper.keyFor(address, resolvedThreadId)
                val unreadIncoming = list.filter { !it.isRead && it.type == MessageType.INBOX }
                val latestMessageTs = list.maxOfOrNull { it.timestamp } ?: 0L
                val maxUnreadTs = unreadIncoming.maxOfOrNull { it.timestamp } ?: 0L

                if (unreadIncoming.isNotEmpty() && maxUnreadTs > lastMarkedLocalReadTimestamp) {
                    val watermark = maxOf(latestMessageTs, maxUnreadTs)
                    lastMarkedLocalReadTimestamp = watermark
                    preferencesRepository.markConversationsReadLocally(
                        buildMap {
                            put(conversationKey, watermark)
                            put(resolvedKey, watermark)
                        }
                    )
                    val unreadThreadId = unreadIncoming.lastOrNull { it.threadId > 0L }?.threadId
                    if (unreadThreadId != null) {
                        smsRepository.markThreadAsRead(unreadThreadId)
                    }
                }
                preferencesRepository.resolvePendingAnnotationsForMessages(list)
            }
        }
    }

    val uiState: StateFlow<ChatUiState> = combine(
        smsRepository.observeMessages(initialThreadId, address),
        smsRepository.contacts,
        smsRepository.permissions,
        smsRepository.cellularStatus,
        _inputText,
        _pendingAttachments,
        _isSending,
        _selectedSimId,
        _validationError,
        preferencesRepository.conversationManagement,
        _selectedMessageKeys,
        preferencesRepository.messageReactions,
        _replyTarget,
        preferencesRepository.replyReferences,
        scheduledMessageStore?.scheduledMessages ?: flowOf<List<ScheduledMessage>>(emptyList())
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val messages = values[0] as List<SmsMessage>
        val perms = values[2] as com.example.data.sms.PermissionSnapshot
        val cellular = values[3] as CellularStatus
        val text = values[4] as String
        @Suppress("UNCHECKED_CAST")
        val attachments = values[5] as List<MessageAttachment>
        val sending = values[6] as Boolean
        val selectedSim = values[7] as Int?
        val validationError = values[8] as String?
        val mgmtPrefs = values[9] as ConversationManagementPrefs
        @Suppress("UNCHECKED_CAST")
        val rawSelectedMsgKeys = values[10] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val reactionsMap = values[11] as Map<String, MessageReactionType>
        val rawReplyTarget = values[12] as SmsMessage?
        @Suppress("UNCHECKED_CAST")
        val repliesMap = values[13] as Map<String, ReplyReference>
        @Suppress("UNCHECKED_CAST")
        val allScheduled = values[14] as List<ScheduledMessage>

        val validMessageKeys = messages.map { it.selectionKey }.toSet()
        val sanitizedSelectedMsgKeys = rawSelectedMsgKeys.intersect(validMessageKeys)
        val sanitizedReplyTarget = rawReplyTarget?.let { target ->
            messages.firstOrNull { it.selectionKey == target.selectionKey }
                ?: if (target.id <= 0L) {
                    val targetFingerprint = PendingMessageFingerprint.fromMessage(target)
                    messages.firstOrNull { targetFingerprint.matchesPersisted(it) }
                } else {
                    null
                }
        }

        val contact = smsRepository.resolveContactForAddress(address)
        val canonicalAddrKey = ContactsDataSource.normalizePhoneKey(address)
        val resolvedContactName = contact?.displayName?.takeIf {
            ContactsDataSource.isActualContactName(it, canonicalAddrKey)
        }
        val resolvedThreadId = messages.lastOrNull { it.threadId > 0L }?.threadId ?: initialThreadId
        val resolvedKey = ConversationKeyHelper.keyFor(address, resolvedThreadId)
        val threadScheduled = allScheduled.filter { item ->
            item.status != ScheduledMessageStatus.SENT &&
                (item.conversationKey == resolvedKey ||
                    ContactsDataSource.normalizePhoneKey(item.address) == canonicalAddrKey)
        }
        val activeSims = cellular.activeSims
        val effectiveSimId = when {
            activeSims.isEmpty() -> null
            selectedSim != null && activeSims.any { it.subscriptionId == selectedSim } -> selectedSim
            else -> activeSims.first().subscriptionId
        }
        val now = System.currentTimeMillis()
        val muteExpiry = mgmtPrefs.mutedUntilByKey[resolvedKey]
        val isMuted = ConversationStateManager.isMutedAt(mgmtPrefs, resolvedKey, now)

        ChatUiState(
            threadId = resolvedThreadId,
            address = address,
            formattedAddress = ContactsDataSource.formatDisplayNumber(address),
            contactName = resolvedContactName,
            contactPhotoUri = if (resolvedContactName != null) contact.photoUri else null,
            messages = messages,
            inputText = text,
            pendingAttachments = attachments,
            isSending = sending,
            isDefaultSmsApp = perms.isDefaultSmsApp,
            hasSendPermission = perms.hasSendSms,
            cellularStatus = cellular,
            selectedSimId = effectiveSimId,
            validationError = validationError,
            isPinned = resolvedKey in mgmtPrefs.pinnedKeys,
            isArchived = resolvedKey in mgmtPrefs.archivedKeys,
            isMuted = isMuted,
            mutedUntilMillis = if (isMuted) muteExpiry else null,
            selectedMessageKeys = sanitizedSelectedMsgKeys,
            reactionsByMessageKey = reactionsMap.filterKeys { it in validMessageKeys },
            replyTarget = sanitizedReplyTarget,
            replyReferencesByMessageKey = repliesMap.filterKeys { it in validMessageKeys },
            scheduledMessages = threadScheduled,
            canScheduleExactAlarms = scheduledSmsScheduler?.canScheduleExactAlarms() ?: true
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ChatUiState(
            threadId = initialThreadId,
            address = address,
            formattedAddress = ContactsDataSource.formatDisplayNumber(address),
            inputText = initialDraft.orEmpty()
        )
    )

    fun onInputTextChanged(text: String) {
        _inputText.value = text
        if (_validationError.value != null) {
            _validationError.value = null
        }
        viewModelScope.launch {
            preferencesRepository.saveDraft(draftKey, text)
        }
    }

    fun onSimSelected(subscriptionId: Int) {
        _selectedSimId.value = subscriptionId
    }

    fun addAttachment(attachment: MessageAttachment) {
        _validationError.value = null
        _pendingAttachments.value = (_pendingAttachments.value + attachment).take(5)
        if (attachment.compatibility == MmsCompatibility.UNSUPPORTED_DIRECT_MMS) {
            _validationError.value = attachment.compatibilityNote
        }
    }

    fun removeAttachment(attachmentId: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.id == attachmentId }
        if (_pendingAttachments.value.none { it.compatibility == MmsCompatibility.UNSUPPORTED_DIRECT_MMS }) {
            _validationError.value = null
        }
    }

    fun notifyEvent(message: String) {
        _events.tryEmit(message)
    }

    fun sendMessage() {
        if (_isSending.value) return
        val attachments = _pendingAttachments.value
        val unsupported = attachments.firstOrNull { it.compatibility == MmsCompatibility.UNSUPPORTED_DIRECT_MMS }
        if (unsupported != null) {
            _validationError.value = unsupported.compatibilityNote
                ?: "Remove unsupported attachment or use Share via Another App."
            return
        }

        val rawBody = _inputText.value
        val textToSend = rawBody.trim()
        if (textToSend.isEmpty() && attachments.isEmpty()) {
            _validationError.value = "Enter a message or add an attachment before sending."
            return
        }

        val phoneCheck = PhoneNumberValidator.validate(address)
        if (phoneCheck is PhoneValidationResult.Invalid) {
            _events.tryEmit(phoneCheck.reason)
            return
        }

        val currentState = uiState.value
        if (!currentState.hasSendPermission) {
            _events.tryEmit("SEND_SMS permission is required to send messages.")
            return
        }

        smsRepository.refreshCellularStatus()
        val cellular = smsRepository.cellularStatus.value
        if (!cellular.canAttemptSend) {
            _events.tryEmit(cellular.statusMessage ?: "Cellular network unavailable.")
            return
        }

        val activeReplyTarget = currentState.replyTarget

        viewModelScope.launch {
            _isSending.value = true
            _validationError.value = null
            _inputText.value = ""
            _pendingAttachments.value = emptyList()
            _replyTarget.value = null
            preferencesRepository.saveDraft(draftKey, "")

            val hasMmsMedia = attachments.any {
                it.kind == AttachmentKind.IMAGE ||
                    it.kind == AttachmentKind.VIDEO ||
                    it.kind == AttachmentKind.AUDIO ||
                    it.kind == AttachmentKind.VCARD
            }

            val baseBody = if (!hasMmsMedia && attachments.any { it.kind == AttachmentKind.LOCATION }) {
                buildString {
                    if (textToSend.isNotBlank()) appendLine(textToSend)
                    attachments.filter { it.kind == AttachmentKind.LOCATION }.forEach { loc ->
                        append("📍 ").append(loc.displayName)
                        loc.locationLink?.let { append("\n").append(it) }
                    }
                }.trim()
            } else {
                textToSend
            }

            val replyRef = activeReplyTarget?.let { target ->
                QuotedReplyFormatter.buildReplyReference(
                    target = target,
                    targetExistingReply = currentState.replyReferencesByMessageKey[target.selectionKey],
                    contactName = currentState.contactName,
                    formattedAddress = currentState.formattedAddress
                )
            }

            val wireBody = if (replyRef != null) {
                if (baseBody.isNotBlank()) {
                    replyRef.wirePrefix + baseBody
                } else {
                    replyRef.wirePrefix.trimEnd()
                }
            } else {
                baseBody
            }

            val dispatchTimestamp = System.currentTimeMillis()
            val pendingReplyFingerprint = if (replyRef != null) {
                PendingMessageFingerprint(
                    normalizedAddress = ContactsDataSource.normalizePhoneKey(address).ifBlank { address.trim() },
                    body = wireBody.trim(),
                    timestamp = dispatchTimestamp,
                    protocol = if (hasMmsMedia) MessageProtocol.MMS else MessageProtocol.SMS
                )
            } else {
                null
            }
            val targetFingerprint = if (activeReplyTarget != null && activeReplyTarget.id <= 0L) {
                PendingMessageFingerprint.fromMessage(activeReplyTarget)
            } else {
                null
            }
            if (replyRef != null && pendingReplyFingerprint != null) {
                preferencesRepository.savePendingReplyReference(
                    fingerprint = pendingReplyFingerprint,
                    replyReference = replyRef,
                    targetFingerprint = targetFingerprint
                )
            }

            val result = if (hasMmsMedia) {
                smsRepository.sendMms(
                    address = address,
                    body = wireBody,
                    attachments = attachments,
                    existingThreadId = currentState.threadId,
                    subscriptionId = currentState.selectedSimId
                )
            } else {
                smsRepository.sendSms(
                    address = address,
                    body = wireBody,
                    existingThreadId = currentState.threadId,
                    subscriptionId = currentState.selectedSimId
                )
            }

            _isSending.value = false
            result.onSuccess {
                if (replyRef != null) {
                    val latestMessages = smsRepository.observeMessages(initialThreadId, address).first()
                    preferencesRepository.resolvePendingAnnotationsForMessages(latestMessages)
                }
            }.onFailure { err ->
                if (pendingReplyFingerprint != null) {
                    preferencesRepository.discardPendingReplyReference(pendingReplyFingerprint)
                }
                if (_replyTarget.value == null && activeReplyTarget != null) {
                    _replyTarget.value = activeReplyTarget
                }
                // Restore message text and attachments if pre-flight failed before dispatch
                if (_inputText.value.isEmpty() && rawBody.isNotEmpty()) {
                    _inputText.value = rawBody
                    preferencesRepository.saveDraft(draftKey, rawBody)
                }
                if (_pendingAttachments.value.isEmpty() && attachments.isNotEmpty()) {
                    _pendingAttachments.value = attachments
                }
                _events.tryEmit(err.message ?: "Unable to send message")
            }
        }
    }

    fun retryMessage(message: SmsMessage) {
        viewModelScope.launch {
            val result = smsRepository.retryFailedSms(
                failedMessage = message,
                subscriptionId = uiState.value.selectedSimId
            )
            result.onFailure { err ->
                _events.tryEmit(err.message ?: "Retry failed")
            }
        }
    }

    fun deleteMessage(message: SmsMessage) {
        viewModelScope.launch {
            val ok = smsRepository.deleteMessage(message.id, message.localTag, message.protocol)
            if (!ok) {
                _events.tryEmit("Set Dauson SMS as default app to delete stored messages")
            } else {
                preferencesRepository.removeAnnotationsForKeys(listOf(message.selectionKey))
                _selectedMessageKeys.value = _selectedMessageKeys.value - message.selectionKey
            }
        }
    }

    fun toggleReaction(message: SmsMessage, reaction: MessageReactionType) {
        viewModelScope.launch {
            val fingerprint = if (message.id <= 0L) {
                PendingMessageFingerprint.fromMessage(message)
            } else {
                null
            }
            preferencesRepository.toggleMessageReaction(
                messageKey = message.selectionKey,
                reaction = reaction,
                pendingFingerprint = fingerprint
            )
            _selectedMessageKeys.value = emptySet()
        }
    }

    fun removeReaction(message: SmsMessage) {
        viewModelScope.launch {
            preferencesRepository.removeMessageReaction(message.selectionKey)
            _selectedMessageKeys.value = emptySet()
        }
    }

    fun startReplyToMessage(message: SmsMessage) {
        _replyTarget.value = message
        _selectedMessageKeys.value = emptySet()
    }

    fun cancelReply() {
        _replyTarget.value = null
    }

    fun enterMessageSelection(message: SmsMessage) {
        _selectedMessageKeys.value = _selectedMessageKeys.value + message.selectionKey
    }

    fun toggleMessageSelection(message: SmsMessage) {
        val key = message.selectionKey
        val current = _selectedMessageKeys.value
        _selectedMessageKeys.value = if (key in current) current - key else current + key
    }

    fun selectAllMessages() {
        _selectedMessageKeys.value = uiState.value.messages.map { it.selectionKey }.toSet()
    }

    fun clearMessageSelection() {
        _selectedMessageKeys.value = emptySet()
    }

    fun deleteSelectedMessages() {
        val state = uiState.value
        val targets = state.messages.filter { it.selectionKey in state.selectedMessageKeys }
        if (targets.isEmpty()) return
        val hasPersistedTargets = targets.any { it.id > 0L }
        val allPersisted = targets.all { it.id > 0L }
        if (allPersisted && !state.isDefaultSmsApp) {
            _events.tryEmit("Set Dauson SMS as default app to delete stored messages")
            return
        }
        viewModelScope.launch {
            val deletedCount = smsRepository.deleteMessages(targets)
            if (deletedCount <= 0) {
                _events.tryEmit("Set Dauson SMS as default app to delete stored messages")
            } else {
                val actuallyDeletedKeys = if (state.isDefaultSmsApp) {
                    targets.map { it.selectionKey }
                } else {
                    targets.filter { it.id <= 0L && !it.localTag.isNullOrBlank() }
                        .map { it.selectionKey }
                }
                _selectedMessageKeys.value =
                    _selectedMessageKeys.value - targets.map { it.selectionKey }.toSet()
                if (actuallyDeletedKeys.isNotEmpty()) {
                    preferencesRepository.removeAnnotationsForKeys(actuallyDeletedKeys)
                }
                val message = when {
                    hasPersistedTargets && !state.isDefaultSmsApp && deletedCount < targets.size ->
                        "Removed local pending messages. Set Dauson SMS as default app to delete stored messages."
                    deletedCount == 1 -> "Message deleted"
                    else -> "Deleted $deletedCount messages"
                }
                _events.tryEmit(message)
            }
        }
    }

    fun togglePin() {
        val current = uiState.value
        val nextPinned = !current.isPinned
        viewModelScope.launch {
            preferencesRepository.setPinned(listOf(current.conversationKey), nextPinned)
            _events.tryEmit(if (nextPinned) "Conversation pinned" else "Conversation unpinned")
        }
    }

    fun toggleArchive() {
        val current = uiState.value
        val nextArchived = !current.isArchived
        viewModelScope.launch {
            preferencesRepository.setArchived(listOf(current.conversationKey), nextArchived)
            _events.tryEmit(
                if (nextArchived) "Conversation archived" else "Restored to inbox"
            )
        }
    }

    fun muteConversation(option: MuteDurationOption) {
        val current = uiState.value
        val until = ConversationStateManager.computeMuteUntilTimestamp(option)
        viewModelScope.launch {
            preferencesRepository.muteConversations(listOf(current.conversationKey), until)
            _events.tryEmit("Notifications muted (${option.label})")
        }
    }

    fun unmuteConversation() {
        val current = uiState.value
        viewModelScope.launch {
            preferencesRepository.unmuteConversations(listOf(current.conversationKey))
            _events.tryEmit("Notifications unmuted")
        }
    }

    fun markAsUnread(onMarked: () -> Unit) {
        val state = uiState.value
        val keys = listOf(conversationKey, state.conversationKey).distinct()
        isMarkingUnreadAndExiting = true
        viewModelScope.launch {
            preferencesRepository.setManualUnread(keys, unread = true)
            onMarked()
        }
    }

    fun deleteConversation(onDeleted: () -> Unit) {
        viewModelScope.launch {
            val state = uiState.value
            val tid = state.threadId
            val ok = smsRepository.deleteThread(tid)
            if (ok) {
                preferencesRepository.cleanupConversationPrefs(listOf(state.conversationKey))
                onDeleted()
            } else {
                _events.tryEmit("Set Dauson SMS as default app to delete stored conversations")
            }
        }
    }

    fun scheduleMessage(scheduledAtMillis: Long) {
        val scheduler = scheduledSmsScheduler ?: run {
            _events.tryEmit("Scheduling is unavailable right now.")
            return
        }
        val currentState = uiState.value
        val body = _inputText.value.trim()
        when (val check = ScheduledMessageValidator.validate(address, body, scheduledAtMillis)) {
            is ScheduleValidationResult.Invalid -> {
                _events.tryEmit(check.message)
                return
            }
            ScheduleValidationResult.Valid -> Unit
        }
        if (!currentState.hasSendPermission) {
            _events.tryEmit("Grant SMS permission before scheduling a message.")
            return
        }

        viewModelScope.launch {
            val scheduled = ScheduledMessage(
                id = UUID.randomUUID().toString(),
                conversationKey = currentState.conversationKey,
                threadId = currentState.threadId,
                address = address,
                body = body,
                scheduledAtMillis = scheduledAtMillis,
                subscriptionId = currentState.selectedSimId,
                status = ScheduledMessageStatus.SCHEDULED,
                isExactAlarm = scheduler.canScheduleExactAlarms()
            )
            val result = scheduler.scheduleNew(scheduled)
            if (result.scheduled) {
                _inputText.value = ""
                preferencesRepository.saveDraft(draftKey, "")
                val notice = if (result.isExact) {
                    "SMS scheduled"
                } else {
                    "SMS scheduled (exact alarm restricted; delivery may be approximate)"
                }
                _events.tryEmit(notice)
            } else {
                _events.tryEmit(result.errorMessage ?: "Failed to schedule SMS.")
            }
        }
    }

    fun cancelScheduledMessage(id: String) {
        val scheduler = scheduledSmsScheduler ?: return
        viewModelScope.launch {
            scheduler.cancelAndDelete(id)
            _events.tryEmit("Scheduled SMS removed")
        }
    }

    fun retryScheduledMessage(id: String) {
        val scheduler = scheduledSmsScheduler ?: return
        viewModelScope.launch {
            val result = scheduler.dispatch(id, allowRetryFromFailed = true)
            result.onSuccess {
                _events.tryEmit("Scheduled SMS sent")
            }.onFailure { err ->
                _events.tryEmit(err.message ?: "Retry failed")
            }
        }
    }

    class Factory(
        private val threadId: Long,
        private val address: String,
        private val initialDraft: String?,
        private val smsRepository: SmsRepository,
        private val preferencesRepository: UserPreferencesRepository,
        private val scheduledMessageStore: ScheduledMessageStore? = null,
        private val scheduledSmsScheduler: ScheduledSmsScheduler? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChatViewModel(
                initialThreadId = threadId,
                address = address,
                initialDraft = initialDraft,
                smsRepository = smsRepository,
                preferencesRepository = preferencesRepository,
                scheduledMessageStore = scheduledMessageStore,
                scheduledSmsScheduler = scheduledSmsScheduler
            ) as T
        }
    }
}
