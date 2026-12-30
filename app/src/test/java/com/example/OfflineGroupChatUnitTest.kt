package com.example

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.offline.OfflineGroupStore
import com.example.domain.model.OfflineConnectionState
import com.example.domain.model.OfflineGroupConstants
import com.example.domain.model.OfflineGroupMessage
import com.example.domain.model.OfflineGroupRole
import com.example.domain.model.OfflineParticipant
import com.example.platform.offline.OfflineGroupCompatibility
import com.example.platform.offline.OfflineGroupSocketTransport
import com.example.platform.offline.OfflineTransportEvent
import com.example.ui.screens.offline.OfflineGroupChatScreen
import com.example.ui.screens.offline.OfflineGroupChatUiState
import com.example.ui.theme.SwiftSmsTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineGroupChatUnitTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `compatibility check enforces hardware wifi and API-level nearby permissions`() {
        assertEquals(
            Manifest.permission.NEARBY_WIFI_DEVICES,
            OfflineGroupCompatibility.requiredRuntimePermission(Build.VERSION_CODES.TIRAMISU)
        )
        assertEquals(
            Manifest.permission.ACCESS_FINE_LOCATION,
            OfflineGroupCompatibility.requiredRuntimePermission(Build.VERSION_CODES.S)
        )

        val noHw = OfflineGroupCompatibility.evaluate(
            hasWifiDirectHardware = false,
            isWifiEnabled = true,
            hasNearbyPermission = true
        )
        assertFalse(noHw.canUseWifiDirect)
        assertNotNull(noHw.blockingMessage)

        val noPerm = OfflineGroupCompatibility.evaluate(
            hasWifiDirectHardware = true,
            isWifiEnabled = true,
            hasNearbyPermission = false
        )
        assertFalse(noPerm.canUseWifiDirect)
        assertNotNull(noPerm.blockingMessage)

        val wifiOff = OfflineGroupCompatibility.evaluate(
            hasWifiDirectHardware = true,
            isWifiEnabled = false,
            hasNearbyPermission = true
        )
        assertFalse(wifiOff.canUseWifiDirect)
        assertNotNull(wifiOff.blockingMessage)

        val ready = OfflineGroupCompatibility.evaluate(
            hasWifiDirectHardware = true,
            isWifiEnabled = true,
            hasNearbyPermission = true
        )
        assertTrue(ready.canUseWifiDirect)
        assertEquals(null, ready.blockingMessage)
    }

    @Test
    fun `offline groups participants and messages persist across store recreation`() = runBlocking {
        val store1 = OfflineGroupStore(app)
        store1.clearAllForTest()
        val selfId = store1.getOrCreateLocalDeviceId()
        val group = store1.createGroup("Field Team", OfflineGroupRole.HOST, "Dauson", selfId)
        store1.addParticipant(group.id, OfflineParticipant("p2", "Amina", isSelf = false, isConnected = false))
        store1.appendMessage(
            OfflineGroupMessage(
                id = "m1",
                groupId = group.id,
                senderId = selfId,
                senderName = "Dauson",
                body = "Testing local offline relay",
                isIncoming = false
            )
        )

        val store2 = OfflineGroupStore(app)
        val reloadedGroups = store2.groups.first()
        assertEquals(1, reloadedGroups.size)
        assertEquals("Field Team", reloadedGroups.first().name)
        assertEquals(2, reloadedGroups.first().participants.size)
        assertEquals("Testing local offline relay", store2.allMessages.first().single().body)
        assertEquals(selfId, store2.getOrCreateLocalDeviceId())
    }

    @Test
    fun `loopback TCP star topology relays messages between host and two clients without internet`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val hostStartedPort = CompletableDeferred<Int>()
        val hostReceivedMsg = CompletableDeferred<OfflineGroupMessage>()
        val hostSawClient2Join = CompletableDeferred<String>()
        val client1Connected = CompletableDeferred<Unit>()
        val client2Connected = CompletableDeferred<Unit>()
        val client2ReceivedMsg = CompletableDeferred<OfflineGroupMessage>()
        val client1ReceivedFromHost = CompletableDeferred<OfflineGroupMessage>()

        val host = OfflineGroupSocketTransport(scope) { event ->
            when (event) {
                is OfflineTransportEvent.HostStarted -> hostStartedPort.complete(event.port)
                is OfflineTransportEvent.ParticipantJoined -> {
                    if (event.participant.id == "client_2") hostSawClient2Join.complete(event.participant.displayName)
                }
                is OfflineTransportEvent.MessageReceived -> {
                    if (event.message.id == "msg_from_c1") hostReceivedMsg.complete(event.message)
                }
                else -> Unit
            }
        }
        val client1 = OfflineGroupSocketTransport(scope) { event ->
            when (event) {
                is OfflineTransportEvent.ConnectedToHost -> client1Connected.complete(Unit)
                is OfflineTransportEvent.MessageReceived -> {
                    if (event.message.id == "msg_from_host") client1ReceivedFromHost.complete(event.message)
                }
                else -> Unit
            }
        }
        val client2 = OfflineGroupSocketTransport(scope) { event ->
            when (event) {
                is OfflineTransportEvent.ConnectedToHost -> client2Connected.complete(Unit)
                is OfflineTransportEvent.MessageReceived -> {
                    if (event.message.id == "msg_from_c1") client2ReceivedMsg.complete(event.message)
                }
                else -> Unit
            }
        }

        try {
            host.startHost(groupId = "grp_loopback", port = 0)
            val port = withTimeout(5_000L) { hostStartedPort.await() }

            client1.connectToHost("127.0.0.1", port, "grp_loopback", "client_1", "Amina")
            client2.connectToHost("127.0.0.1", port, "grp_loopback", "client_2", "Juma")
            withTimeout(5_000L) {
                client1Connected.await()
                client2Connected.await()
                assertEquals("Juma", hostSawClient2Join.await())
            }

            // Client 1 sends message -> Host receives AND relays to Client 2
            client1.sendMessage(
                OfflineGroupMessage(
                    id = "msg_from_c1",
                    groupId = "grp_loopback",
                    senderId = "client_1",
                    senderName = "Amina",
                    body = "Hello nearby team!"
                )
            )
            assertEquals("Hello nearby team!", withTimeout(5_000L) { hostReceivedMsg.await().body })
            assertEquals("Hello nearby team!", withTimeout(5_000L) { client2ReceivedMsg.await().body })

            // Host broadcasts -> Client 1 receives
            host.sendMessage(
                OfflineGroupMessage(
                    id = "msg_from_host",
                    groupId = "grp_loopback",
                    senderId = "host_1",
                    senderName = "Dauson",
                    body = "Host received loud and clear"
                )
            )
            assertEquals("Host received loud and clear", withTimeout(5_000L) { client1ReceivedFromHost.await().body })
        } finally {
            client1.stop()
            client2.stop()
            host.stop()
            scope.cancel()
        }
    }

    @Test
    fun `offline group chat screen shows honest disclaimer connection status and compatibility warning`() {
        var hostClicked = false
        val compat = OfflineGroupCompatibility.evaluate(
            hasWifiDirectHardware = false,
            isWifiEnabled = false,
            hasNearbyPermission = false
        )
        val group = com.example.domain.model.OfflineGroup(
            id = "g1",
            name = "Camp Group",
            participants = listOf(OfflineParticipant("self", "Me", isSelf = true, isConnected = true))
        )
        composeTestRule.setContent {
            SwiftSmsTheme {
                OfflineGroupChatScreen(
                    uiState = OfflineGroupChatUiState(
                        groups = listOf(group),
                        selectedGroupId = "g1",
                        compatibility = compat,
                        connectionState = OfflineConnectionState.DISCONNECTED,
                        messagesForSelectedGroup = listOf(
                            OfflineGroupMessage("m1", "g1", "other", "Amina", "At basecamp", isIncoming = true)
                        )
                    ),
                    events = emptyFlow(),
                    showBackButton = true,
                    onBackClick = {},
                    onRefreshCompatibility = {},
                    onSelectGroup = {},
                    onCreateGroup = { _, _ -> },
                    onAddParticipant = {},
                    onHostGroup = { hostClicked = true },
                    onDiscoverPeers = {},
                    onConnectPeer = {},
                    onDisconnect = {},
                    onInputChanged = {},
                    onSendMessage = {},
                    onDeleteGroup = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("offline_transport_disclaimer").assertIsDisplayed()
        composeTestRule.onNodeWithText(OfflineGroupConstants.TRANSPORT_DISCLAIMER).assertIsDisplayed()
        composeTestRule.onNodeWithTag("offline_connection_status").assertIsDisplayed()
        composeTestRule.onNodeWithTag("offline_compatibility_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("offline_messages_list")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("offline_host_button"))
        composeTestRule.onNodeWithTag("offline_host_button").performClick()
        assertTrue(hostClicked)
        composeTestRule.onNodeWithTag("offline_messages_list")
            .performScrollToNode(androidx.compose.ui.test.hasText("At basecamp"))
        composeTestRule.onNodeWithText("At basecamp").assertIsDisplayed()
    }
}
