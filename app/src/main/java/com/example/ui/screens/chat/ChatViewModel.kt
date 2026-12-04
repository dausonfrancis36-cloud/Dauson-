package com.example.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsRepository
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
    val hasSendPermission: Boolean = false
) {
    val displayTitle: String
        get() = contactName?.takeIf { it.isNotBlank() } ?: formattedAddress.ifBlank { address }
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
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    private val draftKey = ContactsDataSource.normalizePhoneKey(address).ifBlank { address }

    init {
        viewModelScope.launch {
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
    }

    val uiState: StateFlow<ChatUiState> = combine(
        smsRepository.observeMessages(initialThreadId, address),
        smsRepository.contacts,
        smsRepository.permissions,
        _inputText,
        _isSending
    ) { messages, _, perms, text, sending ->
        val contact = smsRepository.resolveContactForAddress(address)
        val resolvedThreadId = messages.lastOrNull { it.threadId > 0L }?.threadId ?: initialThreadId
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
            hasSendPermission = perms.hasSendSms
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
        viewModelScope.launch {
            preferencesRepository.saveDraft(draftKey, text)
        }
    }

    fun sendMessage() {
        val textToSend = _inputText.value.trim()
        if (textToSend.isEmpty() || _isSending.value) return

        viewModelScope.launch {
            _isSending.value = true
            _inputText.value = ""
            preferencesRepository.saveDraft(draftKey, "")

            val result = smsRepository.sendSms(
                address = address,
                body = textToSend,
                existingThreadId = uiState.value.threadId
            )

            _isSending.value = false
            result.onFailure { err ->
                _events.tryEmit(err.message ?: "Unable to send SMS")
            }
        }
    }

    fun retryMessage(message: SmsMessage) {
        viewModelScope.launch {
            val result = smsRepository.retryFailedSms(message)
            result.onFailure { err ->
                _events.tryEmit(err.message ?: "Retry failed")
            }
        }
    }

    fun deleteMessage(message: SmsMessage) {
        viewModelScope.launch {
            val ok = smsRepository.deleteMessage(message.id, message.localTag)
            if (!ok) {
                _events.tryEmit("Set Swift SMS as default app to delete stored messages")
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
                _events.tryEmit("Set Swift SMS as default app to delete conversations")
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
