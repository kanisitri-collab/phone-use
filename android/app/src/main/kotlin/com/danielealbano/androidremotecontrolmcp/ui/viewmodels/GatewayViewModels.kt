package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayConnectionRepository
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayException
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayGrant
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayPairingDetails
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayPairingSession
import com.danielealbano.androidremotecontrolmcp.services.gateway.gatewayPairingLink
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GatewaySettingsState(
    val origin: String? = null,
    val pendingOrigin: String? = null,
    val ticketRejected: Boolean = false,
    val managedPublicUrl: String? = null,
    val managedApplied: Boolean = false,
    val grants: List<GatewayGrant> = emptyList(),
    val grantsLoaded: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class GatewaySettingsViewModel
    @Inject
    constructor(
        private val repository: GatewayConnectionRepository,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(GatewaySettingsState())
        val state = mutableState.asStateFlow()

        init {
            refresh()
        }

        fun refresh() = perform { loadConnection() }

        fun enroll(
            origin: String,
            ticket: String,
        ) = perform {
            repository.enroll(origin, ticket)
            loadConnection()
            mutableState.update { it.copy(message = "Phone enrolled. Start connecting from ChatGPT.") }
        }

        fun enrollManaged(
            origin: String,
            ticket: String,
        ) = perform {
            try {
                repository.enrollManaged(origin, ticket)
            } finally {
                loadSavedConnection()
            }
            loadConnection()
        }

        fun resumeManaged(replacementTicket: String? = null) =
            perform {
                try {
                    repository.resumeManaged(replacementTicket)
                } finally {
                    loadSavedConnection()
                }
                loadConnection()
            }

        fun useManaged(restartServer: suspend () -> Unit) =
            perform {
                repository.applyManaged()
                loadSavedConnection()
                restartServer()
                mutableState.update {
                    it.copy(message = "Managed settings applied. The server is starting its connection.")
                }
            }

        fun revoke(bindingId: String) =
            perform {
                repository.revokeGrant(bindingId)
                loadConnection()
            }

        fun disconnect() =
            perform {
                repository.disconnect()
                mutableState.value =
                    GatewaySettingsState(
                        message = "Gateway disconnected. Existing direct access is unchanged.",
                    )
            }

        private suspend fun loadConnection() {
            loadSavedConnection()
            if (mutableState.value.origin != null) {
                val grants = repository.grants()
                mutableState.update { it.copy(grants = grants, grantsLoaded = true) }
            }
        }

        private suspend fun loadSavedConnection() {
            val connection = repository.connection()
            val pending = repository.pending()
            mutableState.update {
                it.copy(
                    origin = connection?.origin,
                    pendingOrigin = pending?.origin,
                    ticketRejected = pending?.ticketRejected == true,
                    managedPublicUrl = connection?.managed?.tunnel?.publicUrl,
                    managedApplied = connection?.managed?.applied == true,
                    grants = if (connection?.origin == it.origin) it.grants else emptyList(),
                    grantsLoaded = connection != null && connection.origin == it.origin && it.grantsLoaded,
                )
            }
        }

        private fun perform(action: suspend () -> Unit) {
            if (mutableState.value.busy) return
            mutableState.update { it.copy(busy = true, message = null) }
            viewModelScope.launch {
                try {
                    gatewayAttempt(action).onFailure { failure ->
                        mutableState.update { it.copy(message = gatewayMessage(failure)) }
                    }
                } finally {
                    mutableState.update { it.copy(busy = false) }
                }
            }
        }
    }

enum class GatewayPairingStage { LOADING, REVIEW, APPROVING, APPROVED, DENIED, UNAVAILABLE }

data class GatewayPairingState(
    val stage: GatewayPairingStage = GatewayPairingStage.UNAVAILABLE,
    val details: GatewayPairingDetails? = null,
    val message: String? = "Open the pairing link from the original browser.",
)

@HiltViewModel
class GatewayPairingViewModel
    @Inject
    constructor(
        private val repository: GatewayConnectionRepository,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(GatewayPairingState())
        val state = mutableState.asStateFlow()
        private var session: GatewayPairingSession? = null
        var opened = false
            private set

        fun open(rawLink: String?) {
            if (opened) return
            opened = true
            val link = gatewayPairingLink(rawLink)
            if (link == null) {
                mutableState.value =
                    GatewayPairingState(
                        message = "This pairing link is invalid. Start again from ChatGPT.",
                    )
                return
            }
            mutableState.value = GatewayPairingState(GatewayPairingStage.LOADING, message = null)
            viewModelScope.launch {
                gatewayAttempt { repository.pairing(link) }
                    .onSuccess { loaded ->
                        session = loaded
                        mutableState.value = GatewayPairingState(GatewayPairingStage.REVIEW, loaded.details)
                    }.onFailure { failure ->
                        mutableState.value = GatewayPairingState(message = gatewayMessage(failure))
                    }
            }
        }

        fun approve() {
            if (mutableState.value.stage != GatewayPairingStage.REVIEW) return
            val approvedSession = session ?: return
            mutableState.update { it.copy(stage = GatewayPairingStage.APPROVING, message = null) }
            viewModelScope.launch {
                try {
                    gatewayAttempt { repository.approve(approvedSession) }
                        .onSuccess {
                            mutableState.value = GatewayPairingState(GatewayPairingStage.APPROVED)
                        }.onFailure { failure ->
                            mutableState.value = GatewayPairingState(message = gatewayMessage(failure))
                        }
                } finally {
                    session = null
                }
            }
        }

        fun deny() {
            if (mutableState.value.stage == GatewayPairingStage.APPROVING) return
            session = null
            mutableState.value = GatewayPairingState(GatewayPairingStage.DENIED)
        }
    }

private suspend fun <T> gatewayAttempt(action: suspend () -> T): Result<T> =
    runCatching { action() }.onFailure {
        if (it !is Exception || it is CancellationException) throw it
    }

private fun gatewayMessage(failure: Throwable): String =
    if (failure is GatewayException) {
        failure.message ?: "Gateway request unavailable."
    } else {
        "The gateway result could not be confirmed. Your saved connection has been retained."
    }
