package com.example.ui.screens.offline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.offline.OfflineGroupStore
import com.example.domain.model.OfflineCompatibilityStatus
import com.example.domain.model.OfflineConnectionState
import com.example.domain.model.OfflineGroup
import com.example.domain.model.OfflineGroupMessage
import com.example.domain.model.OfflineGroupRole
import com.example.domain.model.OfflineParticipant
import com.example.domain.model.OfflinePeerDevice
import com.example.platform.offline.WifiDirectGroupManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

data class OfflineGroupChatUiState(
    val groups: List<OfflineGroup> = emptyList(),
    val selectedGroupId: String? = null,
    val messagesForSelectedGroup: List<OfflineGroupMessage> = emptyList(),
    val localDisplayName: String = "",
    val compatibility: OfflineCompatibilityStatus? = null,
    val connectionState: OfflineConnectionState = OfflineConnectionState.IDLE,
    val statusMessage: String? = null,
    val discoveredPeers: List<OfflinePeerDevice> = emptyList(),
    val inputText: String = ""
) {
    val selectedGroup: OfflineGroup?
        get() = groups.firstOrNull { it.id == selectedGroupId } ?: groups.firstOrNull()
}

class OfflineGroupChatViewModel(
    private val store: OfflineGroupStore,
    private val wifiDirectManager: WifiDirectGroupManager
) : ViewModel() {

    private val _selectedGroupId = MutableStateFlow<String?>(null)
    private val _inputText = MutableStateFlow("")
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    private var selfId: String = ""

    init {
        viewModelScope.launch {
            selfId = store.getOrCreateLocalDeviceId()
            wifiDirectManager.refreshCompatibility()
        }
    }

    val uiState: StateFlow<OfflineGroupChatUiState> = combine(
        store.groups,
        store.allMessages,
        store.localDisplayName,
        _selectedGroupId,
        wifiDirectManager.compatibility,
        wifiDirectManager.connectionState,
        wifiDirectManager.statusMessage,
        wifiDirectManager.discoveredPeers,
        _inputText
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val groups = values[0] as List<OfflineGroup>
        @Suppress("UNCHECKED_CAST")
        val allMessages = values[1] as List<OfflineGroupMessage>
        val selfName = values[2] as String
        val selectedId = values[3] as String?
        val compatibility = values[4] as OfflineCompatibilityStatus
        val connState = values[5] as OfflineConnectionState
        val statusMsg = values[6] as String?
        @Suppress("UNCHECKED_CAST")
        val peers = values[7] as List<OfflinePeerDevice>
        val input = values[8] as String

        val resolvedGroup = groups.firstOrNull { it.id == selectedId } ?: groups.firstOrNull()
        val groupMessages = if (resolvedGroup != null) {
            allMessages.filter { it.groupId == resolvedGroup.id }
        } else {
            emptyList()
        }

        OfflineGroupChatUiState(
            groups = groups,
            selectedGroupId = resolvedGroup?.id,
            messagesForSelectedGroup = groupMessages,
            localDisplayName = selfName,
            compatibility = compatibility,
            connectionState = connState,
            statusMessage = statusMsg,
            discoveredPeers = peers,
            inputText = input
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = OfflineGroupChatUiState()
    )

    fun refreshCompatibility() {
        wifiDirectManager.refreshCompatibility()
    }

    fun selectGroup(groupId: String) {
        _selectedGroupId.value = groupId
    }

    fun onInputChanged(text: String) {
        _inputText.value = text
    }

    fun createGroup(name: String, participantNames: List<String>) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            _events.tryEmit("Enter a group name.")
            return
        }
        viewModelScope.launch {
            val resolvedSelfId = selfId.ifBlank { store.getOrCreateLocalDeviceId().also { selfId = it } }
            val selfName = uiState.value.localDisplayName.ifBlank { OfflineGroupStore.defaultDeviceName() }
            val created = store.createGroup(
                name = cleanName,
                role = OfflineGroupRole.HOST,
                selfName = selfName,
                selfId = resolvedSelfId
            )
            participantNames
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
                .forEach { participantName ->
                    store.addParticipant(
                        groupId = created.id,
                        participant = OfflineParticipant(
                            id = UUID.randomUUID().toString(),
                            displayName = participantName,
                            isSelf = false,
                            isConnected = false
                        )
                    )
                }
            _selectedGroupId.value = created.id
            _events.tryEmit("Offline group \"$cleanName\" created")
        }
    }

    fun addParticipantToSelectedGroup(name: String) {
        val group = uiState.value.selectedGroup ?: return
        val clean = name.trim()
        if (clean.isEmpty()) {
            _events.tryEmit("Enter a participant name.")
            return
        }
        viewModelScope.launch {
            store.addParticipant(
                groupId = group.id,
                participant = OfflineParticipant(
                    id = UUID.randomUUID().toString(),
                    displayName = clean,
                    isSelf = false,
                    isConnected = false
                )
            )
            _events.tryEmit("Added $clean to ${group.name}")
        }
    }

    fun hostSelectedGroup() {
        val group = uiState.value.selectedGroup ?: return
        viewModelScope.launch {
            val resolvedSelfId = selfId.ifBlank { store.getOrCreateLocalDeviceId().also { selfId = it } }
            val selfName = uiState.value.localDisplayName.ifBlank { OfflineGroupStore.defaultDeviceName() }
            wifiDirectManager.startHostingGroup(group.id, resolvedSelfId, selfName)
        }
    }

    fun discoverNearbyPeers() {
        val group = uiState.value.selectedGroup ?: return
        viewModelScope.launch {
            val resolvedSelfId = selfId.ifBlank { store.getOrCreateLocalDeviceId().also { selfId = it } }
            val selfName = uiState.value.localDisplayName.ifBlank { OfflineGroupStore.defaultDeviceName() }
            wifiDirectManager.discoverNearbyPeers(group.id, resolvedSelfId, selfName)
        }
    }

    fun connectToPeer(peer: OfflinePeerDevice) {
        val group = uiState.value.selectedGroup ?: return
        viewModelScope.launch {
            val resolvedSelfId = selfId.ifBlank { store.getOrCreateLocalDeviceId().also { selfId = it } }
            val selfName = uiState.value.localDisplayName.ifBlank { OfflineGroupStore.defaultDeviceName() }
            wifiDirectManager.connectToPeer(peer, group.id, resolvedSelfId, selfName)
        }
    }

    fun disconnect() {
        wifiDirectManager.disconnect()
    }

    fun sendMessage() {
        val group = uiState.value.selectedGroup ?: return
        val text = _inputText.value.trim()
        if (text.isEmpty()) return
        _inputText.value = ""
        viewModelScope.launch {
            val resolvedSelfId = selfId.ifBlank { store.getOrCreateLocalDeviceId().also { selfId = it } }
            val selfName = uiState.value.localDisplayName.ifBlank { OfflineGroupStore.defaultDeviceName() }
            wifiDirectManager.sendGroupMessage(
                OfflineGroupMessage(
                    groupId = group.id,
                    senderId = resolvedSelfId,
                    senderName = selfName,
                    body = text,
                    timestampMillis = System.currentTimeMillis(),
                    isIncoming = false
                )
            )
        }
    }

    fun deleteSelectedGroup() {
        val group = uiState.value.selectedGroup ?: return
        wifiDirectManager.disconnect()
        viewModelScope.launch {
            store.deleteGroup(group.id)
            _selectedGroupId.value = null
            _events.tryEmit("Deleted ${group.name}")
        }
    }

    class Factory(
        private val store: OfflineGroupStore,
        private val wifiDirectManager: WifiDirectGroupManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return OfflineGroupChatViewModel(store, wifiDirectManager) as T
        }
    }
}
