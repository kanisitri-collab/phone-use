package com.danielealbano.androidremotecontrolmcp.services.gateway

import com.danielealbano.androidremotecontrolmcp.BuildConfig
import com.danielealbano.androidremotecontrolmcp.data.model.CloudflareTunnelMode
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelProviderType
import com.danielealbano.androidremotecontrolmcp.data.repository.GatewayConnectionStore
import com.danielealbano.androidremotecontrolmcp.data.repository.SettingsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val MAX_ENROLLMENT_TICKET_LENGTH = 256

@Singleton
class GatewayConnectionRepository
    @Inject
    constructor(
        private val store: GatewayConnectionStore,
        private val api: GatewayApi,
        private val settings: SettingsRepository,
    ) {
        private val mutations = Mutex()

        suspend fun connection(): GatewayConnection? = store.load()

        suspend fun pending(): GatewayPendingEnrollment? = store.pending()

        suspend fun enroll(
            rawOrigin: String,
            ticket: String,
        ) = mutations.withLock {
            val origin = store.requireNewEnrollment(rawOrigin, ticket)
            val enrolled = api.enroll(origin, ticket)
            if (enrolled.provisioning != "operator_configured_local_fixture" || enrolled.tunnel != null) {
                throw GatewayException(GatewayFailure.INVALID, "The gateway returned an unexpected enrollment type.")
            }
            store.saveNew(GatewayConnection(origin, enrolled.deviceId, enrolled.credential))
        }

        suspend fun enrollManaged(
            rawOrigin: String,
            ticket: String,
        ) = mutations.withLock {
            val origin = store.requireNewEnrollment(rawOrigin, ticket)
            val config = settings.getServerConfig()
            requireManagedNativeConfig(config)
            val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val request =
                ManagedEnrollmentRequest(
                    ticket,
                    UUID.randomUUID().toString(),
                    Base64.getUrlEncoder().withoutPadding().encodeToString(secret),
                    config.bearerToken,
                    config.port,
                )
            val pending = GatewayPendingEnrollment(origin, request)
            // Save every field before the first request; retries reuse exactly this possession proof.
            store.savePending(pending)
            finishManagedEnrollment(store, api, pending)
        }

        suspend fun resumeManaged(replacementTicket: String? = null) =
            mutations.withLock {
                val pending =
                    store.pending()
                        ?: throw GatewayException(
                            GatewayFailure.INVALID,
                            "There is no pending managed setup to resume.",
                        )
                val resumed = correctedManagedTicket(pending, replacementTicket)
                if (resumed != pending) store.replacePending(pending, resumed)
                finishManagedEnrollment(store, api, resumed)
            }

        /** Called only by the explicit migration button. Existing auth identities are never changed. */
        suspend fun applyManaged() =
            mutations.withLock {
                val connection = store.requireGatewayConnection()
                val managed =
                    connection.managed
                        ?: throw GatewayException(GatewayFailure.INVALID, "No managed connection is ready.")
                val config = settings.getServerConfig()
                requireManagedNativeConfig(config)
                if (config.bearerToken != managed.nativeBearer || config.port != managed.tunnel.localPort) {
                    throw GatewayException(
                        GatewayFailure.CONFLICT,
                        "The native credential or port changed after enrollment. Managed setup has not been applied.",
                    )
                }
                settings.updateTunnelProvider(TunnelProviderType.CLOUDFLARE)
                settings.updateCloudflareTunnelMode(CloudflareTunnelMode.TOKEN)
                settings.updateCloudflareTunnelToken(managed.tunnel.token)
                settings.updatePublicUrlOverride(managed.tunnel.publicUrl)
                settings.updateTunnelEnabled(true)
                store.markManagedApplied(connection)
            }

        suspend fun pairing(link: GatewayPairingLink): GatewayPairingSession =
            mutations.withLock {
                val connection = store.requireGatewayConnection()
                val details = api.details(connection, link)
                if (!Regex("[0-9]{6}").matches(details.confirmationCode) || details.expiresAtMs <= 0) {
                    throw GatewayException(GatewayFailure.INVALID, "The gateway returned invalid pairing details.")
                }
                GatewayPairingSession(connection, link, details)
            }

        suspend fun approve(session: GatewayPairingSession) =
            mutations.withLock {
                if (store.load() != session.connection) {
                    throw GatewayException(
                        GatewayFailure.CONFLICT,
                        "The gateway connection changed. Open the pairing again.",
                    )
                }
                if (System.currentTimeMillis() >= session.details.expiresAtMs) {
                    throw GatewayException(
                        GatewayFailure.EXPIRED,
                        "This pairing has expired. Start again from ChatGPT.",
                    )
                }
                api.approve(session)
            }

        suspend fun grants(): List<GatewayGrant> = mutations.withLock { api.grants(store.requireGatewayConnection()) }

        suspend fun revokeGrant(bindingId: String) =
            mutations.withLock {
                api.revokeGrant(store.requireGatewayConnection(), bindingId)
            }

        suspend fun disconnect() =
            mutations.withLock {
                val connection = store.requireGatewayConnection()
                api.revokeDevice(connection)
                store.clearRevoked(connection)
            }
    }

private suspend fun GatewayConnectionStore.requireGatewayConnection(): GatewayConnection =
    load()
        ?: throw GatewayException(GatewayFailure.UNAUTHORIZED, "Set up this phone's gateway connection first.")

private suspend fun GatewayConnectionStore.requireNewEnrollment(
    rawOrigin: String,
    ticket: String,
): String {
    val origin = gatewayOrigin(rawOrigin, BuildConfig.DEBUG)
    val error =
        when {
            origin == null -> "Use an HTTPS gateway origin without a path or query."
            ticket.isBlank() -> "Enter the developer enrollment ticket."
            ticket.length > MAX_ENROLLMENT_TICKET_LENGTH -> "The enrollment ticket is too long for this gateway."
            load() != null -> "Disconnect the existing gateway before enrolling."
            pending() != null -> "A managed setup is pending. Resume it with its saved details."
            else -> null
        }
    if (error != null) throw GatewayException(GatewayFailure.INVALID, error)
    return requireNotNull(origin)
}

private suspend fun finishManagedEnrollment(
    store: GatewayConnectionStore,
    api: GatewayApi,
    pending: GatewayPendingEnrollment,
) {
    val enrolled =
        try {
            api.enrollManaged(pending)
        } catch (failure: GatewayException) {
            if (failure.failure == GatewayFailure.INVALID_ENROLLMENT_TICKET) {
                store.replacePending(pending, pending.copy(ticketRejected = true))
            }
            throw failure
        }
    val tunnel = enrolled.tunnel
    val valid =
        enrolled.deviceId == pending.request.installationId &&
            enrolled.credential == pending.request.deviceCredential && enrolled.provisioning == "cloudflare" &&
            tunnel?.provider == "CLOUDFLARE" && tunnel.mode == "TOKEN" && tunnel.token.isNotBlank() &&
            tunnel.localPort == pending.request.nativePort &&
            gatewayOrigin(tunnel.publicUrl, false) == tunnel.publicUrl
    if (!valid || tunnel == null) {
        throw GatewayException(GatewayFailure.INVALID, "The gateway returned an invalid managed connection.")
    }
    store.completeManaged(
        pending,
        GatewayConnection(
            pending.origin,
            enrolled.deviceId,
            enrolled.credential,
            GatewayManagedConnection(tunnel, pending.request.nativeBearer),
        ),
    )
}

private fun correctedManagedTicket(
    pending: GatewayPendingEnrollment,
    replacementTicket: String?,
): GatewayPendingEnrollment {
    val error =
        when {
            replacementTicket != null && replacementTicket.length > MAX_ENROLLMENT_TICKET_LENGTH -> {
                "The enrollment ticket is too long for this gateway."
            }

            pending.ticketRejected && replacementTicket.isNullOrBlank() -> {
                "Enter a valid replacement enrollment ticket."
            }

            !pending.ticketRejected && replacementTicket != null -> {
                "Resume with the saved ticket while its result is uncertain."
            }

            else -> {
                null
            }
        }
    if (error != null) throw GatewayException(GatewayFailure.INVALID, error)
    return if (replacementTicket == null) {
        pending
    } else {
        pending.copy(
            request = pending.request.copy(enrollmentTicket = replacementTicket),
            ticketRejected = false,
        )
    }
}

private fun requireManagedNativeConfig(config: ServerConfig) {
    val error =
        when {
            !config.bearerTokenEnabled || !Regex("[\\x21-\\x7E]{32,4096}").matches(config.bearerToken) -> {
                "Managed setup requires an enabled native bearer with 32–4096 printable non-space ASCII characters. " +
                    "Change it explicitly in access settings if needed; this setup will not rotate it."
            }

            config.httpsEnabled -> {
                "Managed tunnels require the native server's HTTP mode. Change it in connection settings first."
            }

            config.port !in ServerConfig.MIN_PORT..ServerConfig.MAX_PORT -> {
                "The native server port is invalid."
            }

            else -> {
                null
            }
        }
    if (error != null) throw GatewayException(GatewayFailure.INVALID, error)
}
