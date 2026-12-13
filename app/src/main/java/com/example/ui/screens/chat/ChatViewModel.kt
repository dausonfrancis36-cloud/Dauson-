package com.example.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PhoneNumberValidator
import com.example.data.sms.PhoneValidationResult
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.MessageType
import com.example.domain.model.SimCardInfo
import com.example.domain.model.SmsMessage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChatUiState(
    val threadId: Long = -1L,
    val address: String = "",
    val formattedAddress: String = "",
    val contactName: String? = null,
    val contactPhotoUri: String? = null,
    val messages: List<SmsMessage> = emptyList(),
    val inputText: String = "",
    val isSending: Boolean = false,
    val isDefaultSmsApp: Boolean = false,
    val hasSendPermission: Boolean = false,
    val cellularStatus: CellularStatus = CellularStatus(CellularReadiness.READY),
    val selectedSimId: Int? = null,
    val validationError: String? = null
) {
    val displayTitle: String
        get() = contactName?.takeIf { it.isNotBlank() } ?: formattedAddress.ifBlank { address }

    val availableSims: List<SimCardInfo>
        get() = cellularStatus.activeSims
}

class ChatViewModel(
    private val initialThreadId: Long,
    private val address: String,
    initialDraft: String?,
    private val smsRepository: SmsRepository,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val _inputText = MutableStateFlow(initialDraft.orEmpty())
    private val _isSending = MutableStateFlow(false)
    private val _selectedSimId = MutableStateFlow<Int?>(null)
    private val _validationError = MutableStateFlow<String?>(null)
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    private val draftKey = ContactsDataSource.normalizePhoneKey(address).ifBlank { address }

    init {
        viewModelScope.launch {
            smsRepository.refreshCellularStatus()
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
                val unreadThreadId = list.lastOrNull {
                    !it.isRead && it.type == MessageType.INBOX && it.threadId > 0L
                }?.threadId
                if (unreadThreadId != null) {
                    smsRepository.markThreadAsRead(unreadThreadId)
                }
            }
        }
    }

    val uiState: StateFlow<ChatUiState> = combine(
        smsRepository.observeMessages(initialThreadId, address),
        smsRepository.contacts,
        smsRepository.permissions,
        smsRepository.cellularStatus,
        _inputText,
        _isSending,
        _selectedSimId,
        _validationError
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val messages = values[0] as List<SmsMessage>
        val perms = values[2] as com.example.data.sms.PermissionSnapshot
        val cellular = values[3] as CellularStatus
        val text = values[4] as String
        val sending = values[5] as Boolean
        val selectedSim = values[6] as Int?
        val validationError = values[7] as String?

        val contact = smsRepository.resolveContactForAddress(address)
        val resolvedThreadId = messages.lastOrNull { it.threadId > 0L }?.threadId ?: initialThreadId
        val activeSims = cellular.activeSims
        val effectiveSimId = when {
            activeSims.isEmpty() -> null
            selectedSim != null && activeSims.any { it.subscriptionId == selectedSim } -> selectedSim
            else -> activeSims.first().subscriptionId
        }

        ChatUiState(
            threadId = resolvedThreadId,
            address = address,
            formattedAddress = ContactsDataSource.formatDisplayNumber(address),
            contactName = contact?.displayName,
            contactPhotoUri = contact?.photoUri,
            messages = messages,
            inputText = text,
            isSending = sending,
            isDefaultSmsApp = perms.isDefaultSmsApp,
            hasSendPermission = perms.hasSendSms,
            cellularStatus = cellular,
            selectedSimId = effectiveSimId,
            validationError = validationError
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

    fun sendMessage() {
        if (_isSending.value) return
        val rawBody = _inputText.value
        val textToSend = rawBody.trim()
        if (textToSend.isEmpty()) {
            _validationError.value = "Enter a message before sending."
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

        viewModelScope.launch {
            _isSending.value = true
            _validationError.value = null
            _inputText.value = ""
            preferencesRepository.saveDraft(draftKey, "")

            val result = smsRepository.sendSms(
                address = address,
                body = textToSend,
                existingThreadId = currentState.threadId,
                subscriptionId = currentState.selectedSimId
            )

            _isSending.value = false
            result.onFailure { err ->
                // Restore message text if pre-flight failed before dispatch
                if (_inputText.value.isEmpty()) {
                    _inputText.value = rawBody
                    preferencesRepository.saveDraft(draftKey, rawBody)
                }
                _events.tryEmit(err.message ?: "Unable to send SMS")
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
            val ok = smsRepository.deleteMessage(message.id, message.localTag)
            if (!ok) {
                _events.tryEmit("Set Dauson SMS as default app to delete stored messages")
            }
        }
    }

    fun deleteConversation(onDeleted: () -> Unit) {
        viewModelScope.launch {
            val tid = uiState.value.threadId
            val ok = smsRepository.deleteThread(tid)
            if (ok) {
                onDeleted()
            } else {
                _events.tryEmit("Set Dauson SMS as default app to delete conversations")
            }
        }
    }

    class Factory(
        private val threadId: Long,
        private val address: String,
        private val initialDraft: String?,
        private val smsRepository: SmsRepository,
        private val preferencesRepository: UserPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChatViewModel(
                initialThreadId = threadId,
                address = address,
                initialDraft = initialDraft,
                smsRepository = smsRepository,
                preferencesRepository = preferencesRepository
            ) as T
        }
    }
}
