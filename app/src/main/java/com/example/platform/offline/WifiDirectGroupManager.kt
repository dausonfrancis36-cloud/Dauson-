package com.example.platform.offline

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.data.offline.OfflineGroupStore
import com.example.domain.model.OfflineCompatibilityStatus
import com.example.domain.model.OfflineConnectionState
import com.example.domain.model.OfflineGroupConstants
import com.example.domain.model.OfflineGroupMessage
import com.example.domain.model.OfflinePeerDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Manages real Android Wi-Fi Direct (WifiP2pManager) peer discovery, group hosting,
 * connections, and wires formed P2P groups into OfflineGroupSocketTransport.
 */
class WifiDirectGroupManager(
    private val context: Context,
    private val store: OfflineGroupStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val p2pManager: WifiP2pManager? =
        context.getSystemService(WifiP2pManager::class.java)
    private var p2pChannel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false

    private val _compatibility = MutableStateFlow(OfflineGroupCompatibility.check(context))
    val compatibility: StateFlow<OfflineCompatibilityStatus> = _compatibility.asStateFlow()

    private val _connectionState = MutableStateFlow(OfflineConnectionState.IDLE)
    val connectionState: StateFlow<OfflineConnectionState> = _connectionState.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<List<OfflinePeerDevice>>(emptyList())
    val discoveredPeers: StateFlow<List<OfflinePeerDevice>> = _discoveredPeers.asStateFlow()

    private val _connectedGroupId = MutableStateFlow<String?>(null)
    val connectedGroupId: StateFlow<String?> = _connectedGroupId.asStateFlow()

    private var activeSelfId: String = ""
    private var activeSelfName: String = ""

    private val socketTransport = OfflineGroupSocketTransport(scope) { event ->
        when (event) {
            is OfflineTransportEvent.HostStarted -> {
                _connectionState.value = OfflineConnectionState.HOSTING
                _statusMessage.value = "Waiting for nearby devices to join (port ${event.port})"
            }
            is OfflineTransportEvent.ConnectedToHost -> {
                _connectionState.value = OfflineConnectionState.CONNECTED
                _statusMessage.value = "Connected directly to ${event.hostAddress}"
            }
            is OfflineTransportEvent.ParticipantJoined -> {
                _connectionState.value = OfflineConnectionState.CONNECTED
                _statusMessage.value = "${event.participant.displayName} joined"
                scope.launch {
                    store.addParticipant(event.groupId, event.participant)
                }
            }
            is OfflineTransportEvent.ParticipantLeft -> {
                scope.launch {
                    store.markParticipantConnected(event.groupId, event.participantId, connected = false)
                }
                _statusMessage.value = "A participant disconnected"
            }
            is OfflineTransportEvent.MessageReceived -> {
                scope.launch {
                    store.appendMessage(event.message)
                }
            }
            is OfflineTransportEvent.Disconnected -> {
                _connectionState.value = OfflineConnectionState.DISCONNECTED
                _statusMessage.value = event.reason
            }
            is OfflineTransportEvent.Error -> {
                _connectionState.value = OfflineConnectionState.ERROR
                _statusMessage.value = event.message
            }
        }
    }

    private val p2pReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    refreshCompatibility()
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (state != WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        _connectionState.value = OfflineConnectionState.DISCONNECTED
                        _statusMessage.value = "Wi-Fi Direct turned off"
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (OfflineGroupCompatibility.check(ctx).hasNearbyPermission) {
                        val channel = p2pChannel ?: return
                        p2pManager?.requestPeers(channel) { list ->
                            _discoveredPeers.value = list.deviceList.map { device ->
                                OfflinePeerDevice(
                                    deviceAddress = device.deviceAddress.orEmpty(),
                                    deviceName = device.deviceName.orEmpty().ifBlank { "Nearby device" },
                                    isConnected = device.status == WifiP2pDevice.CONNECTED
                                )
                            }
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val channel = p2pChannel ?: return
                    val groupId = _connectedGroupId.value ?: return
                    p2pManager?.requestConnectionInfo(channel) { info ->
                        if (info != null && info.groupFormed) {
                            if (info.isGroupOwner) {
                                socketTransport.startHost(groupId, OfflineGroupConstants.SOCKET_PORT)
                            } else {
                                val hostIp = info.groupOwnerAddress?.hostAddress
                                if (!hostIp.isNullOrBlank()) {
                                    socketTransport.connectToHost(
                                        hostAddress = hostIp,
                                        port = OfflineGroupConstants.SOCKET_PORT,
                                        groupId = groupId,
                                        selfId = activeSelfId,
                                        selfName = activeSelfName
                                    )
                                }
                            }
                        } else if (_connectionState.value == OfflineConnectionState.CONNECTED) {
                            _connectionState.value = OfflineConnectionState.DISCONNECTED
                            _statusMessage.value = "Wi-Fi Direct group closed"
                            socketTransport.stop()
                        }
                    }
                }
            }
        }
    }

    fun refreshCompatibility(): OfflineCompatibilityStatus {
        val status = OfflineGroupCompatibility.check(context)
        _compatibility.value = status
        return status
    }

    private fun ensureInitialized(): Boolean {
        val status = refreshCompatibility()
        if (!status.canUseWifiDirect) {
            _statusMessage.value = status.blockingMessage
            return false
        }
        val manager = p2pManager ?: run {
            _connectionState.value = OfflineConnectionState.ERROR
            _statusMessage.value = "Wi-Fi Direct service is unavailable on this device."
            return false
        }
        if (p2pChannel == null) {
            p2pChannel = manager.initialize(context, Looper.getMainLooper(), null)
        }
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            ContextCompat.registerReceiver(
                context,
                p2pReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        return p2pChannel != null
    }

    @SuppressLint("MissingPermission")
    fun startHostingGroup(groupId: String, selfId: String, selfName: String) {
        activeSelfId = selfId
        activeSelfName = selfName
        _connectedGroupId.value = groupId
        if (!ensureInitialized()) return
        val channel = p2pChannel ?: return
        _connectionState.value = OfflineConnectionState.HOSTING
        _statusMessage.value = "Creating Wi-Fi Direct group…"
        p2pManager?.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                socketTransport.startHost(groupId, OfflineGroupConstants.SOCKET_PORT)
            }

            override fun onFailure(reason: Int) {
                _connectionState.value = OfflineConnectionState.ERROR
                _statusMessage.value = failureReasonMessage("Unable to host group", reason)
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun discoverNearbyPeers(groupId: String, selfId: String, selfName: String) {
        activeSelfId = selfId
        activeSelfName = selfName
        _connectedGroupId.value = groupId
        if (!ensureInitialized()) return
        val channel = p2pChannel ?: return
        _connectionState.value = OfflineConnectionState.DISCOVERING
        _statusMessage.value = "Scanning for nearby Wi-Fi Direct devices…"
        p2pManager?.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _statusMessage.value = "Scanning nearby devices…"
            }

            override fun onFailure(reason: Int) {
                _connectionState.value = OfflineConnectionState.ERROR
                _statusMessage.value = failureReasonMessage("Peer discovery failed", reason)
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(peer: OfflinePeerDevice, groupId: String, selfId: String, selfName: String) {
        activeSelfId = selfId
        activeSelfName = selfName
        _connectedGroupId.value = groupId
        if (!ensureInitialized()) return
        val channel = p2pChannel ?: return
        val config = WifiP2pConfig().apply {
            deviceAddress = peer.deviceAddress
            wps.setup = WpsInfo.PBC
        }
        _connectionState.value = OfflineConnectionState.CONNECTING
        _statusMessage.value = "Connecting to ${peer.deviceName}…"
        p2pManager?.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _statusMessage.value = "Connection request sent to ${peer.deviceName}"
            }

            override fun onFailure(reason: Int) {
                _connectionState.value = OfflineConnectionState.ERROR
                _statusMessage.value = failureReasonMessage("Connection failed", reason)
            }
        })
    }

    fun sendGroupMessage(message: OfflineGroupMessage) {
        scope.launch {
            store.appendMessage(message.copy(isIncoming = false))
        }
        if (_connectionState.value == OfflineConnectionState.CONNECTED ||
            _connectionState.value == OfflineConnectionState.HOSTING
        ) {
            socketTransport.sendMessage(message)
        } else {
            _statusMessage.value = "Saved locally only. Connect to nearby group members to deliver."
        }
    }

    fun disconnect() {
        socketTransport.stop()
        p2pChannel?.let { channel ->
            runCatching { p2pManager?.removeGroup(channel, null) }
            runCatching { p2pManager?.stopPeerDiscovery(channel, null) }
        }
        _connectionState.value = OfflineConnectionState.IDLE
        _statusMessage.value = null
        _discoveredPeers.value = emptyList()
        _connectedGroupId.value = null
    }

    fun release() {
        disconnect()
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(p2pReceiver) }
            receiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { p2pChannel?.close() }
        }
        p2pChannel = null
    }

    private fun failureReasonMessage(prefix: String, code: Int): String = when (code) {
        WifiP2pManager.P2P_UNSUPPORTED -> "$prefix: Wi-Fi Direct unsupported on this device."
        WifiP2pManager.BUSY -> "$prefix: Wi-Fi Direct framework is busy. Try again shortly."
        else -> "$prefix (error code $code). Ensure Wi-Fi is enabled."
    }
}
