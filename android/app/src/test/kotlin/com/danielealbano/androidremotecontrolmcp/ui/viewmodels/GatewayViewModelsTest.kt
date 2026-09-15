package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayConnection
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayConnectionRepository
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayException
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayFailure
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayGrant
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayPairingDetails
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayPairingSession
import com.danielealbano.androidremotecontrolmcp.services.gateway.gatewayPairingLink
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GatewayViewModelsTest {
    private val repository = mockk<GatewayConnectionRepository>(relaxed = true)
    private val connection = GatewayConnection("https://gateway.example", "phone", "a".repeat(43))
    private val rawLink =
        "phoneuse://pair?pairing_id=12345678-1234-4234-8234-123456789abc&" +
            "approval_challenge=${"b".repeat(43)}"
    private val session =
        GatewayPairingSession(
            connection,
            requireNotNull(gatewayPairingLink(rawLink)),
            GatewayPairingDetails("Client", "https://chatgpt.com", listOf("mcp"), "123456", Long.MAX_VALUE),
        )

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { repository.pairing(any()) } returns session
        coEvery { repository.connection() } returns connection
        coEvery { repository.pending() } returns null
    }

    @AfterEach
    fun teardown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `opening only fetches details and cancel never approves`() {
        val model = GatewayPairingViewModel(repository)
        model.open(rawLink)
        assertEquals(GatewayPairingStage.REVIEW, model.state.value.stage)
        coVerify(exactly = 0) { repository.approve(any()) }
        model.deny()
        model.approve()
        assertEquals(GatewayPairingStage.DENIED, model.state.value.stage)
        coVerify(exactly = 0) { repository.approve(any()) }
    }

    @Test
    fun `explicit approval is sent once and repeated clicks do not replay`() {
        val model = GatewayPairingViewModel(repository)
        model.open(rawLink)
        model.approve()
        model.approve()
        assertEquals(GatewayPairingStage.APPROVED, model.state.value.stage)
        coVerify(exactly = 1) { repository.approve(session) }
    }

    @Test
    fun `uncertain approval surfaces unconfirmed state without retry`() {
        coEvery { repository.approve(any()) } throws
            GatewayException(GatewayFailure.UNCERTAIN, "Unconfirmed; check browser")
        val model = GatewayPairingViewModel(repository)
        model.open(rawLink)
        model.approve()
        model.approve()
        assertEquals(GatewayPairingStage.UNAVAILABLE, model.state.value.stage)
        assertEquals("Unconfirmed; check browser", model.state.value.message)
        coVerify(exactly = 1) { repository.approve(session) }
    }

    @Test
    fun `invalid link never fetches or approves`() {
        val model = GatewayPairingViewModel(repository)
        model.open("phoneuse://pair?origin=https://attacker.example")
        assertEquals(GatewayPairingStage.UNAVAILABLE, model.state.value.stage)
        coVerify(exactly = 0) { repository.pairing(any()) }
        coVerify(exactly = 0) { repository.approve(any()) }
    }

    @Test
    fun `failed first grant read is not represented as an authoritative empty list`() {
        coEvery { repository.grants() } throws GatewayException(GatewayFailure.UNAVAILABLE, "Offline")
        val model = GatewaySettingsViewModel(repository)
        assertFalse(model.state.value.grantsLoaded)
        assertNotNull(model.state.value.message)
        coEvery { repository.grants() } returns emptyList()
        model.refresh()
        assertTrue(model.state.value.grantsLoaded)
        assertTrue(
            model.state.value.grants
                .isEmpty(),
        )
    }

    @Test
    fun `failed grant refresh preserves previously loaded rows`() {
        val grants = listOf(GatewayGrant("grant", "Client", false))
        coEvery { repository.grants() } returns grants
        val model = GatewaySettingsViewModel(repository)
        coEvery { repository.grants() } throws GatewayException(GatewayFailure.UNAVAILABLE, "Offline")
        model.refresh()
        assertEquals(grants, model.state.value.grants)
        assertTrue(model.state.value.grantsLoaded)
        assertEquals("Offline", model.state.value.message)
    }
}
