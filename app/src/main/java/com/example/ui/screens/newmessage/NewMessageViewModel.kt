package com.example.ui.screens.newmessage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PhoneNumberValidator
import com.example.data.sms.PhoneValidationResult
import com.example.data.sms.SmsRepository
import com.example.domain.model.ContactInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class NewMessageUiState(
    val query: String = "",
    val contacts: List<ContactInfo> = emptyList(),
    val hasContactsPermission: Boolean = false,
    val directNumberCandidate: String? = null,
    val inputError: String? = null
)

class NewMessageViewModel(
    private val smsRepository: SmsRepository
) : ViewModel() {

    private val _query = MutableStateFlow("")

    val uiState: StateFlow<NewMessageUiState> = combine(
        _query,
        smsRepository.contacts,
        smsRepository.permissions
    ) { query, allContacts, perms ->
        val trimmed = query.trim()
        val queryDigits = trimmed.filter { it.isDigit() }

        val filteredContacts = if (trimmed.isBlank()) {
            allContacts
        } else {
            allContacts.filter { contact ->
                contact.displayName.contains(trimmed, ignoreCase = true) ||
                    contact.phoneNumber.contains(trimmed, ignoreCase = true) ||
                    (queryDigits.length >= 2 && contact.normalizedNumber.contains(queryDigits))
            }
        }

        val validation = if (trimmed.isNotBlank() && trimmed.none { it.isLetter() }) {
            PhoneNumberValidator.validate(trimmed)
        } else {
            null
        }

        val formattedCandidate = when (validation) {
            is PhoneValidationResult.Valid -> ContactsDataSource.formatDisplayNumber(validation.sanitizedAddress)
            else -> null
        }

        val inputError = if (validation is PhoneValidationResult.Invalid && trimmed.length >= 3) {
            validation.reason
        } else {
            null
        }

        NewMessageUiState(
            query = query,
            contacts = filteredContacts,
            hasContactsPermission = perms.hasReadContacts,
            directNumberCandidate = formattedCandidate,
            inputError = inputError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NewMessageUiState()
    )

    fun onQueryChanged(value: String) {
        _query.value = value
    }

    fun findExistingThreadId(address: String): Long {
        return smsRepository.findThreadIdForAddress(address) ?: -1L
    }

    class Factory(
        private val smsRepository: SmsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return NewMessageViewModel(smsRepository) as T
        }
    }
}
