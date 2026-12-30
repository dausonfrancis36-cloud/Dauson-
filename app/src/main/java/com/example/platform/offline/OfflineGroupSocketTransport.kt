package com.example.platform.offline

import com.example.domain.model.OfflineGroupConstants
import com.example.domain.model.OfflineGroupMessage
import com.example.domain.model.OfflineParticipant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

sealed interface OfflineTransportEvent {
    data class HostStarted(val port: Int) : OfflineTransportEvent
    data class ConnectedToHost(val hostAddress: String, val port: Int) : OfflineTransportEvent
    data class ParticipantJoined(val groupId: String, val participant: OfflineParticipant) : OfflineTransportEvent
    data class ParticipantLeft(val groupId: String, val participantId: String) : OfflineTransportEvent
    data class MessageReceived(val message: OfflineGroupMessage) : OfflineTransportEvent
    data class Disconnected(val reason: String) : OfflineTransportEvent
    data class Error(val message: String) : OfflineTransportEvent
}

/**
 * Local TCP star-topology transport used on top of Wi-Fi Direct (and loopback tests).
 * One device acts as Group Owner host (ServerSocket) and relays newline-delimited JSON
 * frames to every connected group member without internet or cellular connectivity.
 */
class OfflineGroupSocketTransport(
    private val scope: CoroutineScope,
    private val onEvent: (OfflineTransportEvent) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var clientWriter: BufferedWriter? = null
    private var acceptJob: Job? = null
    private var readJob: Job? = null

    private data class ClientSession(
        val participantId: String,
        val displayName: String,
        val groupId: String,
        val socket: Socket,
        val writer: BufferedWriter
    )

    private val hostClients = ConcurrentHashMap<String, ClientSession>()
    private var isHostMode = false
    private var activeGroupId: String? = null

    fun startHost(
        groupId: String,
        port: Int = OfflineGroupConstants.SOCKET_PORT
    ) {
        stop()
        isHostMode = true
        activeGroupId = groupId
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                serverSocket = server
                onEvent(OfflineTransportEvent.HostStarted(server.localPort))
                while (isActive && !server.isClosed) {
                    val incoming = runCatching { server.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) { handleHostClient(incoming) }
                }
            } catch (ex: Exception) {
                if (isActive) {
                    onEvent(OfflineTransportEvent.Error(ex.message ?: "Unable to start offline group host socket."))
                }
            }
        }
    }

    fun connectToHost(
        hostAddress: String,
        port: Int = OfflineGroupConstants.SOCKET_PORT,
        groupId: String,
        selfId: String,
        selfName: String
    ) {
        stop()
        isHostMode = false
        activeGroupId = groupId
        readJob = scope.launch(Dispatchers.IO) {
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(hostAddress, port), CONNECT_TIMEOUT_MILLIS)
                clientSocket = socket
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                clientWriter = writer
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                // Send join handshake
                val joinFrame = encodeJoinFrame(groupId, selfId, selfName)
                writeLine(writer, joinFrame)
                onEvent(OfflineTransportEvent.ConnectedToHost(hostAddress, port))

                while (isActive && !socket.isClosed) {
                    val line = reader.readLine() ?: break
                    if (line.length > OfflineGroupConstants.MAX_FRAME_BYTES) continue
                    handleIncomingFrame(line, senderSessionId = null)
                }
                onEvent(OfflineTransportEvent.Disconnected("Disconnected from group host."))
            } catch (ex: Exception) {
                if (isActive) {
                    onEvent(OfflineTransportEvent.Error(ex.message ?: "Unable to connect to group host."))
                }
            } finally {
                closeClientResources()
            }
        }
    }

    fun sendMessage(message: OfflineGroupMessage) {
        val frame = encodeChatFrame(message)
        scope.launch(Dispatchers.IO) {
            if (isHostMode) {
                broadcastFromHost(frame, excludeParticipantId = null)
            } else {
                val writer = clientWriter
                if (writer == null) {
                    onEvent(OfflineTransportEvent.Error("Not connected to the offline group."))
                    return@launch
                }
                runCatching { writeLine(writer, frame) }
                    .onFailure {
                        onEvent(OfflineTransportEvent.Error(it.message ?: "Failed to send offline message."))
                    }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        readJob?.cancel()
        acceptJob = null
        readJob = null
        hostClients.values.forEach { session ->
            runCatching { session.socket.close() }
        }
        hostClients.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        closeClientResources()
        isHostMode = false
        activeGroupId = null
    }

    private fun closeClientResources() {
        runCatching { clientWriter?.close() }
        runCatching { clientSocket?.close() }
        clientWriter = null
        clientSocket = null
    }

    private suspend fun handleHostClient(socket: Socket) {
        var session: ClientSession? = null
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            while (!socket.isClosed) {
                val line = reader.readLine() ?: break
                if (line.length > OfflineGroupConstants.MAX_FRAME_BYTES) continue
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                val type = obj.optString("type")
                if (type == TYPE_JOIN) {
                    val gid = obj.optString("groupId").ifBlank { activeGroupId.orEmpty() }
                    val pid = obj.optString("senderId").trim()
                    val pname = obj.optString("senderName").trim().ifBlank { "Member" }
                    if (pid.isEmpty()) continue
                    val created = ClientSession(pid, pname, gid, socket, writer)
                    session = created
                    hostClients[pid] = created
                    onEvent(
                        OfflineTransportEvent.ParticipantJoined(
                            groupId = gid,
                            participant = OfflineParticipant(
                                id = pid,
                                displayName = pname,
                                deviceAddress = socket.inetAddress?.hostAddress,
                                isSelf = false,
                                isConnected = true
                            )
                        )
                    )
                    // Announce to all other connected members
                    broadcastFromHost(line, excludeParticipantId = pid)
                } else if (type == TYPE_CHAT) {
                    val msg = decodeChatFrame(obj) ?: continue
                    onEvent(OfflineTransportEvent.MessageReceived(msg.copy(isIncoming = true)))
                    // Relay to every other connected participant in the group
                    broadcastFromHost(line, excludeParticipantId = session?.participantId ?: msg.senderId)
                }
            }
        } catch (_: Exception) {
            // Peer closed or dropped connection
        } finally {
            session?.let { s ->
                hostClients.remove(s.participantId)
                val leaveFrame = encodeLeaveFrame(s.groupId, s.participantId)
                broadcastFromHost(leaveFrame, excludeParticipantId = s.participantId)
                onEvent(OfflineTransportEvent.ParticipantLeft(s.groupId, s.participantId))
            }
            runCatching { socket.close() }
        }
    }

    private fun handleIncomingFrame(line: String, senderSessionId: String?) {
        val obj = runCatching { JSONObject(line) }.getOrNull() ?: return
        when (obj.optString("type")) {
            TYPE_JOIN -> {
                val gid = obj.optString("groupId").ifBlank { activeGroupId.orEmpty() }
                val pid = obj.optString("senderId").trim()
                val pname = obj.optString("senderName").trim().ifBlank { "Member" }
                if (pid.isNotEmpty() && pid != senderSessionId) {
                    onEvent(
                        OfflineTransportEvent.ParticipantJoined(
                            groupId = gid,
                            participant = OfflineParticipant(
                                id = pid,
                                displayName = pname,
                                isSelf = false,
                                isConnected = true
                            )
                        )
                    )
                }
            }
            TYPE_LEAVE -> {
                val gid = obj.optString("groupId").ifBlank { activeGroupId.orEmpty() }
                val pid = obj.optString("senderId").trim()
                if (pid.isNotEmpty()) {
                    onEvent(OfflineTransportEvent.ParticipantLeft(gid, pid))
                }
            }
            TYPE_CHAT -> {
                val msg = decodeChatFrame(obj) ?: return
                onEvent(OfflineTransportEvent.MessageReceived(msg.copy(isIncoming = true)))
            }
        }
    }

    private fun broadcastFromHost(frame: String, excludeParticipantId: String?) {
        hostClients.values.forEach { target ->
            if (excludeParticipantId != null && target.participantId == excludeParticipantId) {
                return@forEach
            }
            runCatching { writeLine(target.writer, frame) }
                .onFailure {
                    hostClients.remove(target.participantId)
                    runCatching { target.socket.close() }
                    onEvent(OfflineTransportEvent.ParticipantLeft(target.groupId, target.participantId))
                }
        }
    }

    private fun writeLine(writer: BufferedWriter, frame: String) {
        synchronized(writer) {
            writer.write(frame)
            writer.newLine()
            writer.flush()
        }
    }

    companion object {
        private const val TYPE_JOIN = "join"
        private const val TYPE_CHAT = "chat"
        private const val TYPE_LEAVE = "leave"
        private const val CONNECT_TIMEOUT_MILLIS = 8_000

        fun encodeJoinFrame(groupId: String, senderId: String, senderName: String): String =
            JSONObject().apply {
                put("type", TYPE_JOIN)
                put("groupId", groupId)
                put("senderId", senderId)
                put("senderName", senderName)
            }.toString()

        fun encodeLeaveFrame(groupId: String, senderId: String): String =
            JSONObject().apply {
                put("type", TYPE_LEAVE)
                put("groupId", groupId)
                put("senderId", senderId)
            }.toString()

        fun encodeChatFrame(message: OfflineGroupMessage): String =
            JSONObject().apply {
                put("type", TYPE_CHAT)
                put("id", message.id)
                put("groupId", message.groupId)
                put("senderId", message.senderId)
                put("senderName", message.senderName)
                put("body", message.body)
                put("timestampMillis", message.timestampMillis)
            }.toString()

        fun decodeChatFrame(obj: JSONObject): OfflineGroupMessage? {
            val id = obj.optString("id").trim()
            val groupId = obj.optString("groupId").trim()
            val body = obj.optString("body")
            if (id.isEmpty() || groupId.isEmpty() || body.isBlank()) return null
            return OfflineGroupMessage(
                id = id,
                groupId = groupId,
                senderId = obj.optString("senderId"),
                senderName = obj.optString("senderName").ifBlank { "Member" },
                body = body,
                timestampMillis = obj.optLong("timestampMillis", System.currentTimeMillis()),
                isIncoming = true
            )
        }
    }
}
