package com.danielealbano.androidremotecontrolmcp.services.gateway

import com.danielealbano.androidremotecontrolmcp.data.model.CloudflareTunnelMode
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import com.danielealbano.androidremotecontrolmcp.data.model.ServerStatus
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelEndpoint
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelProviderType
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelStatus
import com.danielealbano.androidremotecontrolmcp.data.repository.GatewayConnectionStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GatewayAvailabilityTest {
    private val tunnel = GatewayTunnel("CLOUDFLARE", "TOKEN", "run-token", "https://phone.example", 8080)
    private val managed = GatewayManagedConnection(tunnel, "native", applied = true)
    private val connection = GatewayConnection("https://gateway.example", "phone", "a".repeat(43), managed)
    private val running = ServerStatus.Running(8080, "127.0.0.1", oauthEnabled = true)
    private val config =
        ServerConfig(
            bearerToken = "native",
            tunnelEnabled = true,
            cloudflareTunnelMode = CloudflareTunnelMode.TOKEN,
            cloudflareTunnelToken = "run-token",
            publicUrlOverride = tunnel.publicUrl,
        )
    private val connected =
        TunnelStatus.Connected(
            listOf(TunnelEndpoint(tunnel.publicUrl, true)),
            TunnelProviderType.CLOUDFLARE,
        )

    @Test
    fun `managed route becomes available only when applied server and tunnel match`() {
        assertTrue(gatewayReady(connection, running, config, connected))
        assertFalse(gatewayReady(connection.copy(managed = managed.copy(applied = false)), running, config, connected))
        assertFalse(gatewayReady(connection, ServerStatus.Starting, config, connected))
        assertFalse(gatewayReady(connection, ServerStatus.Stopped, config, connected))
        assertFalse(gatewayReady(connection, running, null, connected))
    }

    @Test
    fun `native auth port or public configuration drift prevents readiness`() {
        listOf(
            config.copy(bearerToken = "different"),
            config.copy(bearerTokenEnabled = false),
            config.copy(port = 9090),
            config.copy(httpsEnabled = true),
            config.copy(tunnelEnabled = false),
            config.copy(tunnelProvider = TunnelProviderType.NGROK),
            config.copy(cloudflareTunnelMode = CloudflareTunnelMode.FREE),
            config.copy(cloudflareTunnelToken = "different"),
            config.copy(publicUrlOverride = "https://manual.example"),
        ).forEach { assertFalse(gatewayReady(connection, running, it, connected)) }
    }

    @Test
    fun `unready wrong and invalid routes never report managed availability`() {
        listOf(
            TunnelStatus.Disconnected,
            TunnelStatus.Connecting,
            TunnelStatus.Error("offline"),
            connected.copy(providerType = TunnelProviderType.NGROK),
            connected.copy(endpoints = emptyList()),
            connected.copy(endpoints = listOf(TunnelEndpoint(tunnel.publicUrl, false))),
            connected.copy(endpoints = listOf(TunnelEndpoint("https://other.example", true))),
        ).forEach { assertFalse(gatewayReady(connection, running, config, it)) }
    }

    @Test
    fun `operator fixture readiness follows server lifecycle without changing routing`() {
        assertTrue(gatewayReady(connection.copy(managed = null), running, config, TunnelStatus.Disconnected))
        assertFalse(gatewayReady(connection.copy(managed = null), ServerStatus.Stopping, config, connected))
    }

    @Test
    fun `periodic current report repairs a delayed already received stale availability write`() =
        runTest {
            val store = mockk<GatewayConnectionStore>()
            val api = mockk<GatewayApi>()
            val saved = MutableStateFlow(GatewaySnapshot(connection.copy(managed = null), null))
            every { store.snapshots } returns saved
            val status = MutableStateFlow<ServerStatus>(ServerStatus.Stopped)
            val route = MutableStateFlow<TunnelStatus>(TunnelStatus.Disconnected)
            val delayedOldWrite = CompletableDeferred<Unit>()
            var gatewayAvailable = false
            coEvery { api.availability(any(), false) } coAnswers {
                // The simulated server has received this write; cancelling its client cannot retract it.
                backgroundScope.launch {
                    delayedOldWrite.await()
                    gatewayAvailable = false
                }
                awaitCancellation()
            }
            coEvery { api.availability(any(), true) } answers { gatewayAvailable = true }
            backgroundScope.launch { GatewayAvailabilityReporter(store, api).observe(status, route) { config } }
            runCurrent()
            status.value = running
            runCurrent()
            assertTrue(gatewayAvailable)
            delayedOldWrite.complete(Unit)
            runCurrent()
            assertFalse(gatewayAvailable)
            advanceTimeBy(30_000)
            runCurrent()
            assertTrue(gatewayAvailable)
        }
}
