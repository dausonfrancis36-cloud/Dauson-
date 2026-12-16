package com.example.ui.screens.inbox

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.PermissionSnapshot
import com.example.data.sms.SmsRepository
import com.example.data.update.GitHubReleaseInfo
import com.example.data.update.UpdateCheckResult
import com.example.data.update.UpdateClient
import com.example.data.update.UpdateUiState
import com.example.domain.conversation.ConversationStateManager
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.MuteDurationOption
import com.example.domain.model.ThemeMode
import com.example.platform.update.ApkVerificationResult
import com.example.platform.update.UpdateInstaller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

enum class InboxFilter {
    ALL,
    UNREAD
}

sealed interface UpdateIntentEvent {
    data class OpenUnknownSourcesSettings(val intent: Intent) : UpdateIntentEvent
    data class OpenPackageInstaller(val intent: Intent) : UpdateIntentEvent
}

data class InboxUiState(
    val conversations: List<Conversation> = emptyList(),
    val archivedConversations: List<Conversation> = emptyList(),
    val archivedCount: Int = 0,
    val matchingContacts: List<ContactInfo> = emptyList(),
    val searchQuery: String = "",
    val filter: InboxFilter = InboxFilter.ALL,
    val totalUnreadCount: Int = 0,
    val selectedKeys: Set<String> = emptySet(),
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
    val showNotificationBanner: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val chatAppearance: ChatAppearancePreferences = ChatAppearancePreferences(),
    val installedVersionName: String = "1.0",
    val updateState: UpdateUiState = UpdateUiState.Hidden
) {
    val isSelectionMode: Boolean
        get() = selectedKeys.isNotEmpty()
}

class InboxViewModel(
    private val smsRepository: SmsRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val updateClient: UpdateClient? = null,
    private val updateInstaller: UpdateInstaller? = null,
    autoCheckUpdatesOnInit: Boolean = true
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _filter = MutableStateFlow(InboxFilter.ALL)
    private val _selectedKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Hidden)
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()
    private val _updateIntentEvents = MutableSharedFlow<UpdateIntentEvent>(extraBufferCapacity = 4)
    val updateIntentEvents = _updateIntentEvents.asSharedFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var laterDismissedTag: String? = null

    init {
        if (autoCheckUpdatesOnInit && updateClient != null && updateInstaller != null) {
            checkForUpdates(manual = false)
        }
    }

    val uiState: StateFlow<InboxUiState> = combine(
        smsRepository.conversations,
        smsRepository.contacts,
        smsRepository.permissions,
        smsRepository.cellularStatus,
        smsRepository.isLoading,
        smsRepository.lastSyncError,
        _searchQuery,
        _filter,
        _selectedKeys,
        preferencesRepository.conversationManagement,
        preferencesRepository.isDefaultSmsBannerDismissed,
        preferencesRepository.isNotificationBannerDismissed,
        preferencesRepository.themeMode,
        preferencesRepository.chatAppearance,
        _updateState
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
        @Suppress("UNCHECKED_CAST")
        val selectedKeys = values[8] as Set<String>
        val mgmtPrefs = values[9] as ConversationManagementPrefs
        val defaultBannerDismissed = values[10] as Boolean
        val notificationBannerDismissed = values[11] as Boolean
        val themeMode = values[12] as ThemeMode
        val chatAppearance = values[13] as ChatAppearancePreferences
        val updateState = values[14] as UpdateUiState

        val partitioned = ConversationStateManager.applyAndPartition(
            baseConversations = allConversations,
            prefs = mgmtPrefs
        )

        val trimmedQuery = query.trim()
        val normalizedQueryDigits = trimmedQuery.filter { it.isDigit() }
        val normalizedQueryKey = if (normalizedQueryDigits.length >= 6) {
            ContactsDataSource.normalizePhoneKey(trimmedQuery)
        } else {
            ""
        }

        val filteredConversations = partitioned.activeInbox.filter { conv ->
            val matchesFilter = when (filter) {
                InboxFilter.ALL -> true
                InboxFilter.UNREAD -> conv.hasUnread
            }
            if (!matchesFilter) return@filter false
            if (trimmedQuery.isBlank()) return@filter true

            val nameMatch = conv.contactName?.contains(trimmedQuery, ignoreCase = true) == true
            val convCanonical = ContactsDataSource.normalizePhoneKey(conv.address)
            val addressMatch = conv.address.contains(trimmedQuery, ignoreCase = true) ||
                conv.formattedAddress.contains(trimmedQuery, ignoreCase = true) ||
                (normalizedQueryDigits.length >= 2 &&
                    (conv.address.filter { it.isDigit() }.contains(normalizedQueryDigits) ||
                        convCanonical.contains(normalizedQueryDigits))) ||
                (normalizedQueryDigits.startsWith("0") && normalizedQueryDigits.length >= 4 &&
                    convCanonical.contains(normalizedQueryDigits.substring(1))) ||
                (normalizedQueryKey.isNotBlank() && normalizedQueryKey == convCanonical)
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
                val contactKey = ContactsDataSource.normalizePhoneKey(
                    contact.normalizedNumber.ifBlank { contact.phoneNumber }
                )
                contactKey !in existingAddressKeys &&
                    ContactsDataSource.matchesContactQuery(contact, trimmedQuery)
            }.take(15)
        }

        val validAllKeys = (partitioned.activeInbox + partitioned.archived)
            .map { it.conversationKey }
            .toSet()
        val sanitizedSelection = selectedKeys.intersect(validAllKeys)

        InboxUiState(
            conversations = filteredConversations,
            archivedConversations = partitioned.archived,
            archivedCount = partitioned.archived.size,
            matchingContacts = matchingContacts,
            searchQuery = query,
            filter = filter,
            totalUnreadCount = partitioned.totalUnreadCount,
            selectedKeys = sanitizedSelection,
            permissions = perms,
            cellularStatus = cellular,
            isLoading = loading,
            syncError = syncError,
            showDefaultSmsBanner = perms.hasCoreSmsPermissions && !perms.isDefaultSmsApp && !defaultBannerDismissed,
            showNotificationBanner = perms.hasCoreSmsPermissions && !perms.hasPostNotifications && !notificationBannerDismissed,
            themeMode = themeMode,
            chatAppearance = chatAppearance,
            installedVersionName = updateInstaller?.getInstalledVersion()?.versionName ?: "1.0",
            updateState = updateState
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = InboxUiState(
            permissions = smsRepository.permissions.value,
            cellularStatus = smsRepository.cellularStatus.value,
            isLoading = smsRepository.isLoading.value,
            installedVersionName = updateInstaller?.getInstalledVersion()?.versionName ?: "1.0"
        )
    )

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun onFilterSelected(filter: InboxFilter) {
        _filter.value = filter
    }

    fun onPermissionsUpdated() {
        smsRepository.refreshPermissionSnapshot()
        smsRepository.refreshCellularStatus()
        viewModelScope.launch {
            smsRepository.refreshAll()
        }
    }

    fun toggleSelection(conversationKey: String) {
        val current = _selectedKeys.value
        _selectedKeys.value = if (conversationKey in current) {
            current - conversationKey
        } else {
            current + conversationKey
        }
    }

    fun enterSelection(conversationKey: String) {
        _selectedKeys.value = _selectedKeys.value + conversationKey
    }

    fun selectAllVisibleInbox() {
        _selectedKeys.value = uiState.value.conversations.map { it.conversationKey }.toSet()
    }

    fun selectAllArchived() {
        _selectedKeys.value = uiState.value.archivedConversations.map { it.conversationKey }.toSet()
    }

    fun clearSelection() {
        _selectedKeys.value = emptySet()
    }

    fun togglePin(conversation: Conversation) {
        val nextPinned = !conversation.isPinned
        pinConversations(setOf(conversation.conversationKey), nextPinned)
    }

    fun pinConversations(keys: Set<String>, pinned: Boolean) {
        if (keys.isEmpty()) return
        viewModelScope.launch {
            preferencesRepository.setPinned(keys, pinned)
            clearSelection()
            val count = keys.size
            _events.tryEmit(
                if (pinned) {
                    if (count == 1) "Conversation pinned" else "Pinned $count conversations"
                } else {
                    if (count == 1) "Conversation unpinned" else "Unpinned $count conversations"
                }
            )
        }
    }

    fun archiveConversations(keys: Set<String>) {
        if (keys.isEmpty()) return
        viewModelScope.launch {
            preferencesRepository.setArchived(keys, archived = true)
            clearSelection()
            val count = keys.size
            _events.tryEmit(
                if (count == 1) "Conversation archived" else "Archived $count conversations"
            )
        }
    }

    fun restoreConversations(keys: Set<String>) {
        if (keys.isEmpty()) return
        viewModelScope.launch {
            preferencesRepository.setArchived(keys, archived = false)
            clearSelection()
            val count = keys.size
            _events.tryEmit(
                if (count == 1) "Restored to inbox" else "Restored $count conversations"
            )
        }
    }

    fun markConversationsAsRead(conversations: List<Conversation>) {
        if (conversations.isEmpty()) return
        viewModelScope.launch {
            val isDefault = uiState.value.permissions.isDefaultSmsApp
            val fallbackNow = System.currentTimeMillis()
            val readUntilByKey = conversations.associate { conv ->
                val watermark = if (conv.latestTimestamp > 0L) conv.latestTimestamp else fallbackNow
                conv.conversationKey to watermark
            }
            preferencesRepository.markConversationsReadLocally(readUntilByKey)

            conversations.forEach { conv ->
                if (conv.threadId > 0L && conv.unreadCount > 0 && isDefault) {
                    smsRepository.markThreadAsRead(conv.threadId)
                }
            }
            clearSelection()
            _events.tryEmit(
                if (conversations.size == 1) "Marked as read" else "Marked ${conversations.size} as read"
            )
        }
    }

    fun markConversationsAsUnread(keys: Set<String>) {
        if (keys.isEmpty()) return
        viewModelScope.launch {
            preferencesRepository.setManualUnread(keys, unread = true)
            clearSelection()
            val count = keys.size
            _events.tryEmit(
                if (count == 1) "Marked as unread" else "Marked $count conversations as unread"
            )
        }
    }

    fun muteConversations(keys: Set<String>, option: MuteDurationOption) {
        if (keys.isEmpty()) return
        val until = ConversationStateManager.computeMuteUntilTimestamp(option)
        viewModelScope.launch {
            preferencesRepository.muteConversations(keys, until)
            clearSelection()
            _events.tryEmit("Notifications muted (${option.label})")
        }
    }

    fun unmuteConversations(keys: Set<String>) {
        if (keys.isEmpty()) return
        viewModelScope.launch {
            preferencesRepository.unmuteConversations(keys)
            clearSelection()
            val count = keys.size
            _events.tryEmit(
                if (count == 1) "Notifications unmuted" else "Unmuted $count conversations"
            )
        }
    }

    fun deleteConversations(
        conversations: List<Conversation>,
        onDeletedThreadIds: (Set<Long>) -> Unit = {}
    ) {
        if (conversations.isEmpty()) return
        viewModelScope.launch {
            val persistedTargets = conversations.filter { it.threadId > 0L }
            val localOnlyTargets = conversations.filter { it.threadId <= 0L }
            if (persistedTargets.isNotEmpty() && !uiState.value.permissions.isDefaultSmsApp) {
                _events.tryEmit("Set Dauson SMS as default app to delete stored conversations.")
                return@launch
            }

            val deletedThreadIds = if (persistedTargets.isNotEmpty()) {
                smsRepository.deleteThreads(persistedTargets.map { it.threadId })
            } else {
                emptySet()
            }
            localOnlyTargets.forEach { conv ->
                com.example.platform.sms.SmsDeliveryTracker.removeByAddress(conv.address)
            }

            val deletedConversations = persistedTargets.filter { it.threadId in deletedThreadIds } + localOnlyTargets
            val deletedKeys = deletedConversations.map { it.conversationKey }.distinct()
            if (deletedKeys.isNotEmpty()) {
                preferencesRepository.cleanupConversationPrefs(deletedKeys)
            }
            clearSelection()
            if (deletedThreadIds.isNotEmpty()) {
                onDeletedThreadIds(deletedThreadIds)
            }
            val deletedCount = deletedConversations.size
            _events.tryEmit(
                when {
                    deletedCount == 0 -> "No stored conversations were deleted."
                    deletedCount == 1 -> "Conversation deleted"
                    else -> "Deleted $deletedCount conversations"
                }
            )
        }
    }

    fun dismissDefaultSmsBanner() {
        viewModelScope.launch {
            preferencesRepository.setDefaultSmsBannerDismissed(true)
        }
    }

    fun dismissNotificationBanner() {
        viewModelScope.launch {
            preferencesRepository.setNotificationBannerDismissed(true)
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

    fun checkForUpdates(manual: Boolean = true) {
        val client = updateClient ?: return
        val installer = updateInstaller ?: return
        if (downloadJob?.isActive == true) return

        checkJob?.cancel()
        checkJob = viewModelScope.launch {
            val installed = installer.getInstalledVersion()
            if (manual) {
                laterDismissedTag = null
                _updateState.value = UpdateUiState.Checking
            }
            when (val result = client.fetchLatestRelease(installed.versionName)) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val hiddenForSession = !manual && result.release.tagName == laterDismissedTag
                    _updateState.value = if (hiddenForSession) {
                        UpdateUiState.Hidden
                    } else {
                        UpdateUiState.Available(
                            release = result.release,
                            installedVersionName = installed.versionName
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _updateState.value = if (manual) {
                        UpdateUiState.UpToDate(installed.versionName)
                    } else {
                        UpdateUiState.Hidden
                    }
                }
                is UpdateCheckResult.Error -> {
                    _updateState.value = if (manual) {
                        UpdateUiState.Error(
                            message = result.message,
                            release = null,
                            visibleInInbox = false
                        )
                    } else {
                        UpdateUiState.Hidden
                    }
                }
            }
        }
    }

    fun startUpdateDownload() {
        val client = updateClient ?: return
        val installer = updateInstaller ?: return
        val release: GitHubReleaseInfo = when (val current = _updateState.value) {
            is UpdateUiState.Available -> current.release
            is UpdateUiState.Error -> current.release
            else -> null
        } ?: return

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _updateState.value = UpdateUiState.Downloading(
                release = release,
                progress = null,
                bytesDownloaded = 0L,
                totalBytes = release.apkSizeBytes
            )

            val destination = installer.updateDestinationFile()
            val downloadResult = client.downloadApk(
                url = release.apkDownloadUrl,
                destinationFile = destination
            ) { downloaded, total ->
                val effectiveTotal = if (total > 0L) total else release.apkSizeBytes
                val fraction = if (effectiveTotal > 0L) {
                    (downloaded.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                _updateState.value = UpdateUiState.Downloading(
                    release = release,
                    progress = fraction,
                    bytesDownloaded = downloaded,
                    totalBytes = effectiveTotal
                )
            }

            downloadResult.fold(
                onSuccess = { downloadedFile ->
                    when (val verification = installer.verifyDownloadedApk(downloadedFile)) {
                        is ApkVerificationResult.Valid -> {
                            launchOrPromptInstaller(release, verification.apkFile)
                        }
                        is ApkVerificationResult.Invalid -> {
                            runCatching { downloadedFile.delete() }
                            _updateState.value = UpdateUiState.Error(
                                message = verification.reason,
                                release = release,
                                visibleInInbox = true
                            )
                        }
                    }
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    _updateState.value = UpdateUiState.Error(
                        message = error.message?.takeIf { it.isNotBlank() }
                            ?: "Download failed. Please check your internet connection.",
                        release = release,
                        visibleInInbox = true
                    )
                }
            )
        }
    }

    fun installDownloadedApk() {
        val installer = updateInstaller ?: return
        val ready = _updateState.value as? UpdateUiState.ReadyToInstall ?: return
        val file = File(ready.apkFilePath)
        if (!file.exists()) {
            _updateState.value = UpdateUiState.Error(
                message = "Update file is no longer available. Tap Retry to download again.",
                release = ready.release,
                visibleInInbox = true
            )
            return
        }
        launchOrPromptInstaller(ready.release, file)
    }

    fun onInstallPermissionReturned() {
        val installer = updateInstaller ?: return
        val ready = _updateState.value as? UpdateUiState.ReadyToInstall ?: return
        if (installer.canRequestPackageInstalls()) {
            launchOrPromptInstaller(ready.release, File(ready.apkFilePath))
        }
    }

    fun dismissUpdateForNow() {
        val currentTag = when (val state = _updateState.value) {
            is UpdateUiState.Available -> state.release.tagName
            is UpdateUiState.ReadyToInstall -> state.release.tagName
            else -> null
        }
        if (currentTag != null) {
            laterDismissedTag = currentTag
        }
        _updateState.value = UpdateUiState.Hidden
    }

    fun cancelUpdateDownload() {
        val downloading = _updateState.value as? UpdateUiState.Downloading
        downloadJob?.cancel()
        downloadJob = null
        val installer = updateInstaller
        if (downloading != null && installer != null) {
            _updateState.value = UpdateUiState.Available(
                release = downloading.release,
                installedVersionName = installer.getInstalledVersion().versionName
            )
        } else {
            _updateState.value = UpdateUiState.Hidden
        }
    }

    fun dismissUpdateError() {
        _updateState.value = UpdateUiState.Hidden
    }

    private fun launchOrPromptInstaller(release: GitHubReleaseInfo, apkFile: File) {
        val installer = updateInstaller ?: return
        if (installer.canRequestPackageInstalls()) {
            _updateState.value = UpdateUiState.ReadyToInstall(
                release = release,
                apkFilePath = apkFile.absolutePath,
                needsPermissionGrant = false
            )
            _updateIntentEvents.tryEmit(
                UpdateIntentEvent.OpenPackageInstaller(installer.createInstallIntent(apkFile))
            )
        } else {
            _updateState.value = UpdateUiState.ReadyToInstall(
                release = release,
                apkFilePath = apkFile.absolutePath,
                needsPermissionGrant = true
            )
            _updateIntentEvents.tryEmit(
                UpdateIntentEvent.OpenUnknownSourcesSettings(installer.createUnknownSourcesIntent())
            )
        }
    }

    class Factory(
        private val smsRepository: SmsRepository,
        private val preferencesRepository: UserPreferencesRepository,
        private val updateClient: UpdateClient? = null,
        private val updateInstaller: UpdateInstaller? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return InboxViewModel(
                smsRepository = smsRepository,
                preferencesRepository = preferencesRepository,
                updateClient = updateClient,
                updateInstaller = updateInstaller
            ) as T
        }
    }
}
