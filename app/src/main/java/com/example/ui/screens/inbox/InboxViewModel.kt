package com.example.ui.screens.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class InboxFilter {
    ALL,
    UNREAD
}

data class InboxUiState(
    val conversations: List<Conversation> = emptyList(),
    val matchingContacts: List<ContactInfo> = emptyList(),
    val searchQuery: String = "",
    val filter: InboxFilter = InboxFilter.ALL,
    val totalUnreadCount: Int = 0,
    val permissions: PermissionSnapshot = PermissionSnapshot(
        hasReadSms = false,
        hasSendSms = false,
        hasReceiveSms = false,
        hasReadContacts = false,
        hasReadPhoneState = false,
        isDefaultSmsApp = false
    ),
    val cellularStatus: CellularStatus = CellularStatus(CellularReadiness.READY),
    val isLoading: Boolean = false,
    val syncError: String? = null,
    val showDefaultSmsBanner: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val chatAppearance: ChatAppearancePreferences = ChatAppearancePreferences()
)

class InboxViewModel(
    private val smsRepository: SmsRepository,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _filter = MutableStateFlow(InboxFilter.ALL)

    val uiState: StateFlow<InboxUiState> = combine(
        smsRepository.conversations,
        smsRepository.contacts,
        smsRepository.permissions,
        smsRepository.cellularStatus,
        smsRepository.isLoading,
        smsRepository.lastSyncError,
        _searchQuery,
        _filter,
        preferencesRepository.isDefaultSmsBannerDismissed,
        preferencesRepository.themeMode,
        preferencesRepository.chatAppearance
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allConversations = values[0] as List<Conversation>
        @Suppress("UNCHECKED_CAST")
        val allContacts = values[1] as List<ContactInfo>
        val perms = values[2] as PermissionSnapshot
        val cellular = values[3] as CellularStatus
        val loading = values[4] as Boolean
        val syncError = values[5] as String?
        val query = values[6] as String
        val filter = values[7] as InboxFilter
        val bannerDismissed = values[8] as Boolean
        val themeMode = values[9] as ThemeMode
        val chatAppearance = values[10] as ChatAppearancePreferences

        val trimmedQuery = query.trim()
        val normalizedQueryDigits = trimmedQuery.filter { it.isDigit() }

        val filteredConversations = allConversations.filter { conv ->
            val matchesFilter = when (filter) {
                InboxFilter.ALL -> true
                InboxFilter.UNREAD -> conv.unreadCount > 0
            }
            if (!matchesFilter) return@filter false
            if (trimmedQuery.isBlank()) return@filter true

            val nameMatch = conv.contactName?.contains(trimmedQuery, ignoreCase = true) == true
            val addressMatch = conv.address.contains(trimmedQuery, ignoreCase = true) ||
                conv.formattedAddress.contains(trimmedQuery, ignoreCase = true) ||
                (normalizedQueryDigits.length >= 2 &&
                    conv.address.filter { it.isDigit() }.contains(normalizedQueryDigits))
            val bodyMatch = conv.latestMessage.contains(trimmedQuery, ignoreCase = true)

            nameMatch || addressMatch || bodyMatch
        }

        val existingAddressKeys = allConversations.map {
            ContactsDataSource.normalizePhoneKey(it.address)
        }.toSet()

        val matchingContacts = if (trimmedQuery.isBlank()) {
            emptyList()
        } else {
            allContacts.filter { contact ->
                contact.normalizedNumber !in existingAddressKeys && (
                    contact.displayName.contains(trimmedQuery, ignoreCase = true) ||
                        contact.phoneNumber.contains(trimmedQuery, ignoreCase = true) ||
                        (normalizedQueryDigits.length >= 2 &&
                            contact.normalizedNumber.contains(normalizedQueryDigits))
                    )
            }.take(15)
        }

        val totalUnread = allConversations.sumOf { it.unreadCount }

        InboxUiState(
            conversations = filteredConversations,
            matchingContacts = matchingContacts,
            searchQuery = query,
            filter = filter,
            totalUnreadCount = totalUnread,
            permissions = perms,
            cellularStatus = cellular,
            isLoading = loading,
            syncError = syncError,
            showDefaultSmsBanner = perms.hasCoreSmsPermissions && !perms.isDefaultSmsApp && !bannerDismissed,
            themeMode = themeMode,
            chatAppearance = chatAppearance
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = InboxUiState()
    )

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun onFilterSelected(filter: InboxFilter) {
        _filter.value = filter
    }

    fun onPermissionsUpdated() {
        viewModelScope.launch {
            smsRepository.refreshAll()
        }
    }

    fun markThreadAsRead(threadId: Long) {
        viewModelScope.launch {
            smsRepository.markThreadAsRead(threadId)
        }
    }

    fun deleteThread(threadId: Long) {
        viewModelScope.launch {
            smsRepository.deleteThread(threadId)
        }
    }

    fun dismissDefaultSmsBanner() {
        viewModelScope.launch {
            preferencesRepository.setDefaultSmsBannerDismissed(true)
        }
    }

    fun dismissSyncError() {
        smsRepository.clearSyncError()
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferencesRepository.setThemeMode(mode)
        }
    }

    fun setChatAppearance(appearance: ChatAppearancePreferences) {
        viewModelScope.launch {
            preferencesRepository.setChatAppearance(appearance)
        }
    }

    fun resolveThreadIdForAddress(address: String): Long {
        return smsRepository.findThreadIdForAddress(address) ?: -1L
    }

    class Factory(
        private val smsRepository: SmsRepository,
        private val preferencesRepository: UserPreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return InboxViewModel(smsRepository, preferencesRepository) as T
        }
    }
}
