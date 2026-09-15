package com.danielealbano.androidremotecontrolmcp.services.gateway

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import com.danielealbano.androidremotecontrolmcp.data.repository.GatewayConnectionStore
import com.danielealbano.androidremotecontrolmcp.data.repository.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class GatewayConnectionRepositoryTest {
    @TempDir lateinit var directory: File
    private val api = mockk<GatewayApi>(relaxed = true)
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val nativeProof = "n".repeat(32)
    private val connection = GatewayConnection("https://gateway.example", "phone", "a".repeat(43))
    private val link = GatewayPairingLink("12345678-1234-4234-8234-123456789abc", "b".repeat(43))
    private val details =
        GatewayPairingDetails("Client", "https://chatgpt.com", listOf("mcp"), "123456", Long.MAX_VALUE)

    @Test
    fun `local enrollment persists separate possession credential and does not touch native settings`() =
        runTest {
            val store = store(backgroundScope)
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { api.enroll(connection.origin, "ticket") } returns
                GatewayEnrollment(connection.deviceId, connection.credential, "operator_configured_local_fixture")
            repository.enroll(connection.origin, "ticket")
            assertEquals(connection, store.load())
            coVerify(exactly = 0) { settings.updateBearerToken(any()) }
            coVerify(exactly = 0) { settings.updatePublicUrlOverride(any()) }
            assertThrows<GatewayException> { repository.enroll("https://other.example", "ticket") }
        }

    @Test
    fun `fetching details never approves and changed enrollment prevents approval`() =
        runTest {
            val store = store(backgroundScope)
            store.saveNew(connection)
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { api.details(connection, link) } returns details
            val session = repository.pairing(link)
            coVerify(exactly = 0) { api.approve(any()) }
            store.clearRevoked(connection)
            store.saveNew(connection.copy(origin = "https://other.example"))
            assertThrows<GatewayException> { repository.approve(session) }
            coVerify(exactly = 0) { api.approve(any()) }
        }

    @Test
    fun `explicit valid approval sends original details and expired approval is not sent`() =
        runTest {
            val store = store(backgroundScope)
            store.saveNew(connection)
            val repository = GatewayConnectionRepository(store, api, settings)
            val session = GatewayPairingSession(connection, link, details)
            repository.approve(session)
            coVerify(exactly = 1) { api.approve(session) }
            val failure =
                assertThrows<GatewayException> {
                    repository.approve(
                        session.copy(details = details.copy(expiresAtMs = 1)),
                    )
                }
            assertEquals(GatewayFailure.EXPIRED, failure.failure)
            coVerify(exactly = 1) { api.approve(any()) }
        }

    @Test
    fun `uncertain disconnect retains enrollment and confirmed retry clears only gateway`() =
        runTest {
            val store = store(backgroundScope)
            store.saveNew(connection)
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { api.revokeDevice(connection) } throws GatewayException(GatewayFailure.UNCERTAIN, "Unconfirmed")
            assertThrows<GatewayException> { repository.disconnect() }
            assertEquals(connection, store.load())
            coEvery { api.revokeDevice(connection) } returns Unit
            repository.disconnect()
            assertNull(store.load())
            coVerify(exactly = 0) { settings.updateBearerToken(any()) }
            coVerify(exactly = 0) { settings.updatePublicUrlOverride(any()) }
        }

    @Test
    fun `managed proof is durable before request and reused after pending response`() =
        runTest {
            val store = store(backgroundScope)
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { settings.getServerConfig() } returns ServerConfig(bearerToken = nativeProof)
            coEvery { api.enrollManaged(any()) } coAnswers {
                assertEquals(firstArg<GatewayPendingEnrollment>(), store.pending())
                throw GatewayException(GatewayFailure.PENDING, "Pending")
            }
            assertThrows<GatewayException> { repository.enrollManaged(connection.origin, "ticket") }
            val pending = requireNotNull(store.pending())
            assertEquals(43, pending.request.deviceCredential.length)
            assertEquals(nativeProof, pending.request.nativeBearer)
            val tunnel = GatewayTunnel("CLOUDFLARE", "TOKEN", "phone-tunnel-token", "https://phone.example", 8080)
            coEvery { api.enrollManaged(pending) } returns
                GatewayEnrollment(
                    pending.request.installationId,
                    pending.request.deviceCredential,
                    "cloudflare",
                    tunnel,
                )
            GatewayConnectionRepository(store, api, settings).resumeManaged()
            assertNull(store.pending())
            val enrolled = requireNotNull(store.load())
            assertEquals(pending.request.installationId, enrolled.deviceId)
            assertFalse(requireNotNull(enrolled.managed).applied)
            coVerify(exactly = 2) { api.enrollManaged(pending) }
            coVerify(exactly = 0) { settings.updatePublicUrlOverride(any()) }
            coVerify(exactly = 0) { settings.updateBearerToken(any()) }
        }

    @Test
    fun `conflicting managed response retains proof and rejects a new enrollment`() =
        runTest {
            val store = store(backgroundScope)
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { settings.getServerConfig() } returns ServerConfig(bearerToken = nativeProof)
            coEvery { api.enrollManaged(any()) } throws GatewayException(GatewayFailure.CONFLICT, "Conflict")
            assertThrows<GatewayException> { repository.enrollManaged(connection.origin, "ticket") }
            val pending = store.pending()
            assertNotNull(pending)
            assertThrows<GatewayException> { repository.enrollManaged(connection.origin, "another ticket") }
            assertThrows<GatewayException> { repository.enroll(connection.origin, "another ticket") }
            assertEquals(pending, store.pending())
            coVerify(exactly = 1) { api.enrollManaged(any()) }
        }

    @Test
    fun `managed application is explicit and preserves native credentials`() =
        runTest {
            val store = store(backgroundScope)
            val tunnel = GatewayTunnel("CLOUDFLARE", "TOKEN", "run-token", "https://phone.example", 8080)
            store.saveNew(connection.copy(managed = GatewayManagedConnection(tunnel, nativeProof)))
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { settings.getServerConfig() } returns
                ServerConfig(bearerToken = nativeProof, publicUrlOverride = "https://manual.example")
            repository.applyManaged()
            coVerifyOrder {
                settings.updateCloudflareTunnelToken("run-token")
                settings.updatePublicUrlOverride("https://phone.example")
                settings.updateTunnelEnabled(true)
            }
            assertTrue(requireNotNull(store.load()?.managed).applied)
            coVerify(exactly = 0) { settings.updateBearerToken(any()) }
            coVerify(exactly = 0) { settings.updateBearerTokenEnabled(any()) }
        }

    @Test
    fun `changed native bearer blocks managed settings migration`() =
        runTest {
            val store = store(backgroundScope)
            val tunnel = GatewayTunnel("CLOUDFLARE", "TOKEN", "run-token", "https://phone.example", 8080)
            store.saveNew(connection.copy(managed = GatewayManagedConnection(tunnel, nativeProof)))
            coEvery { settings.getServerConfig() } returns ServerConfig(bearerToken = "c".repeat(32))
            val repository = GatewayConnectionRepository(store, api, settings)
            assertThrows<GatewayException> { repository.applyManaged() }
            coVerify(exactly = 0) { settings.updatePublicUrlOverride(any()) }
            assertFalse(requireNotNull(store.load()?.managed).applied)
        }

    @Test
    fun `only definitive invalid ticket permits replacement while installation proof stays unchanged`() =
        runTest {
            val store = store(backgroundScope)
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { settings.getServerConfig() } returns ServerConfig(bearerToken = nativeProof)
            coEvery { api.enrollManaged(any()) } throws
                GatewayException(
                    GatewayFailure.INVALID_ENROLLMENT_TICKET,
                    "Rejected unreserved ticket",
                )
            assertThrows<GatewayException> { repository.enrollManaged(connection.origin, "bad-ticket") }
            val rejected = requireNotNull(store.pending())
            assertTrue(rejected.ticketRejected)
            val replacement =
                rejected.copy(
                    request = rejected.request.copy(enrollmentTicket = "valid-ticket"),
                    ticketRejected = false,
                )
            coEvery { api.enrollManaged(replacement) } throws GatewayException(GatewayFailure.PENDING, "Provisioning")
            assertThrows<GatewayException> { repository.resumeManaged("valid-ticket") }
            assertEquals(replacement, store.pending())
            assertThrows<GatewayException> { repository.resumeManaged("another-ticket") }
            coVerify(exactly = 1) { api.enrollManaged(replacement) }
            coVerify(exactly = 0) { settings.updateBearerToken(any()) }
        }

    @Test
    fun `generic forbidden response preserves pending request without enabling ticket replacement`() =
        runTest {
            val store = store(backgroundScope)
            val repository = GatewayConnectionRepository(store, api, settings)
            coEvery { settings.getServerConfig() } returns ServerConfig(bearerToken = nativeProof)
            coEvery { api.enrollManaged(any()) } throws GatewayException(GatewayFailure.INVALID, "Forbidden")
            assertThrows<GatewayException> { repository.enrollManaged(connection.origin, "ticket") }
            val pending = requireNotNull(store.pending())
            assertFalse(pending.ticketRejected)
            assertThrows<GatewayException> { repository.resumeManaged("different") }
            assertEquals(pending, store.pending())
        }

    @Test
    fun `unsupported bearer is rejected before persisting pending setup without rotating it`() =
        runTest {
            val store = store(backgroundScope)
            val repository = GatewayConnectionRepository(store, api, settings)
            listOf("short", "n".repeat(31) + " ", "n".repeat(31) + "é", "n".repeat(4097)).forEach { bearer ->
                coEvery { settings.getServerConfig() } returns ServerConfig(bearerToken = bearer)
                assertThrows<GatewayException> { repository.enrollManaged(connection.origin, "ticket") }
                assertNull(store.pending())
            }
            coVerify(exactly = 0) { api.enrollManaged(any()) }
            coVerify(exactly = 0) { settings.updateBearerToken(any()) }
        }

    private fun store(scope: kotlinx.coroutines.CoroutineScope): GatewayConnectionStore =
        GatewayConnectionStore(
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(directory, "gateway.preferences_pb") },
            ),
        )
}
