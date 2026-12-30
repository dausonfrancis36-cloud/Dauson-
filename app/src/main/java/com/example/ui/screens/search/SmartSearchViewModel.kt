package com.example.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.SmsRepository
import com.example.domain.model.ContactInfo
import com.example.domain.model.SearchAttachmentFilter
import com.example.domain.model.SearchCriteria
import com.example.domain.model.SearchDateFilter
import com.example.domain.model.SearchProtocolFilter
import com.example.domain.model.SearchSortOrder
import com.example.domain.model.SmartSearchOutput
import com.example.domain.model.SmartSearchResult
import com.example.domain.search.SmartSearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SmartSearchUiState(
    val criteria: SearchCriteria = SearchCriteria(),
    val results: List<SmartSearchResult> = emptyList(),
    val matchingContacts: List<ContactInfo> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val isSearching: Boolean = false,
    val isRepositoryLoading: Boolean = false,
    val errorMessage: String? = null,
    val hasReadSmsPermission: Boolean = true
) {
    val showHistoryEmptyState: Boolean
        get() = !criteria.isActive

    val showErrorState: Boolean
        get() = criteria.isActive && !isSearching && !isRepositoryLoading &&
            errorMessage != null && results.isEmpty() && matchingContacts.isEmpty()

    val showNoResults: Boolean
        get() = criteria.isActive && !isSearching && !isRepositoryLoading &&
            errorMessage == null && hasReadSmsPermission &&
            results.isEmpty() && matchingContacts.isEmpty()
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SmartSearchViewModel(
    private val smsRepository: SmsRepository,
    private val preferencesRepository: UserPreferencesRepository,
    initialQuery: String = ""
) : ViewModel() {

    private val _criteria = MutableStateFlow(SearchCriteria(query = initialQuery))
    private val _isComputing = MutableStateFlow(false)
    private val _searchError = MutableStateFlow<String?>(null)
    private val _retryNonce = MutableStateFlow(0)

    private data class SearchInputs(
        val messages: List<com.example.domain.model.SmsMessage>,
        val contacts: List<ContactInfo>,
        val criteria: SearchCriteria,
        val conversationManagement: com.example.domain.model.ConversationManagementPrefs,
        val retryNonce: Int
    )

    private data class SearchStatus(
        val isComputing: Boolean,
        val isRepositoryLoading: Boolean,
        val errorMessage: String?,
        val hasReadSmsPermission: Boolean
    )

    private val searchResultsFlow = combine(
        smsRepository.allMessages,
        smsRepository.contacts,
        _criteria
            .debounce(90L)
            .distinctUntilChanged(),
        preferencesRepository.conversationManagement,
        _retryNonce
    ) { messages, contacts, criteria, mgmtPrefs, retryNonce ->
        SearchInputs(messages, contacts, criteria, mgmtPrefs, retryNonce)
    }.mapLatest { inputs ->
        if (!inputs.criteria.isActive) {
            _searchError.value = null
            _isComputing.value = false
            SmartSearchOutput()
        } else {
            _isComputing.value = true
            _searchError.value = null
            try {
                withContext(Dispatchers.Default) {
                    SmartSearchEngine.search(
                        messages = inputs.messages,
                        contacts = inputs.contacts,
                        criteria = inputs.criteria,
                        conversationManagement = inputs.conversationManagement
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _searchError.value = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Something went wrong while searching your messages."
                SmartSearchOutput()
            } finally {
                _isComputing.value = false
            }
        }
    }

    private val statusFlow = combine(
        _isComputing,
        smsRepository.isLoading,
        _searchError,
        smsRepository.lastSyncError,
        smsRepository.permissions
    ) { computing, repoLoading, searchErr, syncErr, perms ->
        SearchStatus(
            isComputing = computing,
            isRepositoryLoading = repoLoading,
            errorMessage = searchErr ?: syncErr,
            hasReadSmsPermission = perms.hasReadSms
        )
    }

    val uiState: StateFlow<SmartSearchUiState> = combine(
        _criteria,
        searchResultsFlow,
        preferencesRepository.recentSearches,
        statusFlow
    ) { criteria, output, history, status ->
        SmartSearchUiState(
            criteria = criteria,
            results = output.results,
            matchingContacts = output.matchingContacts,
            recentSearches = history,
            isSearching = status.isComputing,
            isRepositoryLoading = status.isRepositoryLoading,
            errorMessage = status.errorMessage,
            hasReadSmsPermission = status.hasReadSmsPermission
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SmartSearchUiState(
            criteria = SearchCriteria(query = initialQuery),
            hasReadSmsPermission = smsRepository.permissions.value.hasReadSms
        )
    )

    fun onQueryChanged(query: String) {
        _criteria.value = _criteria.value.copy(query = query)
    }

    fun onProtocolFilterSelected(filter: SearchProtocolFilter) {
        _criteria.value = _criteria.value.copy(protocolFilter = filter)
    }

    fun onAttachmentFilterSelected(filter: SearchAttachmentFilter) {
        _criteria.value = _criteria.value.copy(attachmentFilter = filter)
    }

    fun onDateFilterSelected(filter: SearchDateFilter) {
        _criteria.value = if (filter == SearchDateFilter.CUSTOM_RANGE) {
            _criteria.value.copy(dateFilter = filter)
        } else {
            _criteria.value.copy(
                dateFilter = filter,
                customStartMillis = null,
                customEndMillis = null
            )
        }
    }

    fun onCustomDateRangeSelected(startMillis: Long, endMillis: Long) {
        _criteria.value = _criteria.value.copy(
            dateFilter = SearchDateFilter.CUSTOM_RANGE,
            customStartMillis = startMillis,
            customEndMillis = endMillis
        )
    }

    fun onSortOrderSelected(sortOrder: SearchSortOrder) {
        _criteria.value = _criteria.value.copy(sortOrder = sortOrder)
    }

    fun retrySearch() {
        _searchError.value = null
        smsRepository.clearSyncError()
        _retryNonce.value += 1
        viewModelScope.launch {
            smsRepository.refreshAll()
        }
    }

    fun resetFilters() {
        _criteria.value = SearchCriteria(query = _criteria.value.query)
    }

    fun clearAll() {
        _searchError.value = null
        _criteria.value = SearchCriteria()
    }

    fun commitCurrentQueryToHistory() {
        val q = _criteria.value.trimmedQuery
        if (q.length >= 2) {
            viewModelScope.launch {
                preferencesRepository.addSearchHistory(q)
            }
        }
    }

    fun applyRecentSearch(query: String) {
        _criteria.value = _criteria.value.copy(query = query)
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            preferencesRepository.removeSearchHistoryItem(query)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            preferencesRepository.clearSearchHistory()
        }
    }

    fun resolveThreadIdForAddress(address: String): Long {
        return smsRepository.findThreadIdForAddress(address) ?: -1L
    }

    class Factory(
        private val smsRepository: SmsRepository,
        private val preferencesRepository: UserPreferencesRepository,
        private val initialQuery: String = ""
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SmartSearchViewModel(
                smsRepository = smsRepository,
                preferencesRepository = preferencesRepository,
                initialQuery = initialQuery
            ) as T
        }
    }
}
