package com.danielealbano.androidremotecontrolmcp.services.gateway

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class GatewayConnection(
    val origin: String,
    val deviceId: String,
    val credential: String,
    val managed: GatewayManagedConnection? = null,
) {
    override fun toString(): String = "GatewayConnection(origin=$origin, deviceId=$deviceId, credential=<redacted>)"
}

@Serializable
data class ManagedEnrollmentRequest(
    @SerialName("enrollment_ticket") val enrollmentTicket: String,
    @SerialName("installation_id") val installationId: String,
    @SerialName("device_credential") val deviceCredential: String,
    @SerialName("native_bearer") val nativeBearer: String,
    @SerialName("native_port") val nativePort: Int,
) {
    override fun toString(): String = "ManagedEnrollmentRequest(installationId=$installationId, secrets=<redacted>)"
}

@Serializable
data class GatewayPendingEnrollment(
    val origin: String,
    val request: ManagedEnrollmentRequest,
    val ticketRejected: Boolean = false,
)

@Serializable
data class GatewayManagedConnection(
    val tunnel: GatewayTunnel,
    val nativeBearer: String,
    val applied: Boolean = false,
) {
    override fun toString(): String = "GatewayManagedConnection(applied=$applied, secrets=<redacted>)"
}

data class GatewaySnapshot(
    val connection: GatewayConnection?,
    val pending: GatewayPendingEnrollment?,
)

data class GatewayPairingLink(
    val pairingId: String,
    val approvalChallenge: String,
) {
    override fun toString(): String = "GatewayPairingLink(pairingId=$pairingId, approvalChallenge=<redacted>)"
}

@Serializable
data class GatewayEnrollment(
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_credential") val credential: String,
    val provisioning: String,
    val tunnel: GatewayTunnel? = null,
) {
    override fun toString(): String = "GatewayEnrollment(deviceId=$deviceId, credential=<redacted>)"
}

@Serializable
data class GatewayTunnel(
    val provider: String,
    val mode: String,
    val token: String,
    @SerialName("public_url") val publicUrl: String,
    @SerialName("local_port") val localPort: Int,
) {
    override fun toString(): String = "GatewayTunnel(provider=$provider, mode=$mode, token=<redacted>)"
}

@Serializable
data class GatewayPairingDetails(
    @SerialName("client_name") val clientName: String,
    @SerialName("callback_origin") val callbackOrigin: String,
    val scopes: List<String>,
    @SerialName("confirmation_code") val confirmationCode: String,
    @SerialName("expires_at") val expiresAtMs: Long,
)

@Serializable
data class GatewayGrant(
    val id: String,
    val clientName: String,
    val revoked: Boolean,
)

data class GatewayPairingSession(
    val connection: GatewayConnection,
    val link: GatewayPairingLink,
    val details: GatewayPairingDetails,
)

enum class GatewayFailure {
    INVALID,
    UNAUTHORIZED,
    UNAVAILABLE,
    EXPIRED,
    CONFLICT,
    UNCERTAIN,
    PENDING,
    INVALID_ENROLLMENT_TICKET,
}

class GatewayException(
    val failure: GatewayFailure,
    message: String,
) : Exception(message)
