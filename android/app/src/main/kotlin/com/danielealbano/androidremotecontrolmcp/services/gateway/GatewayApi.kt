package com.danielealbano.androidremotecontrolmcp.services.gateway

import com.danielealbano.androidremotecontrolmcp.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val GATEWAY_CONNECT_TIMEOUT_MS = 10_000L
private const val GATEWAY_REQUEST_TIMEOUT_MS = 20_000L
private const val INVALID_RESPONSE = "The gateway returned an invalid response."

interface GatewayApi {
    suspend fun enroll(
        origin: String,
        ticket: String,
    ): GatewayEnrollment

    suspend fun enrollManaged(pending: GatewayPendingEnrollment): GatewayEnrollment

    suspend fun details(
        connection: GatewayConnection,
        link: GatewayPairingLink,
    ): GatewayPairingDetails

    suspend fun approve(session: GatewayPairingSession)

    suspend fun grants(connection: GatewayConnection): List<GatewayGrant>

    suspend fun revokeGrant(
        connection: GatewayConnection,
        bindingId: String,
    )

    suspend fun revokeDevice(connection: GatewayConnection)

    suspend fun availability(
        connection: GatewayConnection,
        available: Boolean,
    )
}

/** A dedicated client prevents redirects or transport retries from forwarding/replaying credentials. */
internal fun gatewayHttpClient(): HttpClient =
    HttpClient(OkHttp) {
        followRedirects = false
        engine {
            config {
                followRedirects(false)
                followSslRedirects(false)
                retryOnConnectionFailure(false)
            }
        }
        install(HttpTimeout) {
            connectTimeoutMillis = GATEWAY_CONNECT_TIMEOUT_MS
            requestTimeoutMillis = GATEWAY_REQUEST_TIMEOUT_MS
        }
    }

class GatewayApiClient(
    private val client: HttpClient,
) : GatewayApi {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun enroll(
        origin: String,
        ticket: String,
    ): GatewayEnrollment =
        read(
            origin,
            null,
            GatewayRequest(
                "/devices/enroll",
                buildJsonObject { put("enrollment_ticket", ticket) },
                changesState = true,
            ),
        )

    override suspend fun enrollManaged(pending: GatewayPendingEnrollment): GatewayEnrollment =
        read(
            pending.origin,
            null,
            GatewayRequest(
                "/devices/enroll",
                json.encodeToJsonElement(pending.request).jsonObject,
                changesState = true,
            ),
        )

    override suspend fun details(
        connection: GatewayConnection,
        link: GatewayPairingLink,
    ): GatewayPairingDetails =
        read(
            connection.origin,
            connection,
            GatewayRequest(
                "/pairings/${link.pairingId}/details",
                buildJsonObject { put("approval_challenge", link.approvalChallenge) },
            ),
        )

    override suspend fun approve(session: GatewayPairingSession) {
        val result =
            read<ApprovalResult>(
                session.connection.origin,
                session.connection,
                GatewayRequest(
                    "/pairings/${session.link.pairingId}/approve",
                    buildJsonObject {
                        put("approval_challenge", session.link.approvalChallenge)
                        put("confirmation_code", session.details.confirmationCode)
                    },
                    changesState = true,
                ),
            )
        if (!result.approved) invalidResponse()
    }

    override suspend fun grants(connection: GatewayConnection): List<GatewayGrant> {
        val result =
            read<GrantsResult>(
                connection.origin,
                connection,
                GatewayRequest("/devices/${connection.deviceId}/grants"),
            )
        return result.grants
            ?: throw GatewayException(GatewayFailure.UNAVAILABLE, "The gateway connection is unavailable.")
    }

    override suspend fun revokeGrant(
        connection: GatewayConnection,
        bindingId: String,
    ) {
        if (!validGatewayBinding(bindingId)) {
            throw GatewayException(GatewayFailure.INVALID, "The connection is invalid.")
        }
        val result =
            read<RevokeResult>(
                connection.origin,
                connection,
                GatewayRequest(
                    "/devices/${connection.deviceId}/revoke-grant",
                    buildJsonObject { put("binding_id", bindingId) },
                    changesState = true,
                ),
            )
        if (!result.revoked) invalidResponse()
    }

    override suspend fun revokeDevice(connection: GatewayConnection) {
        val result =
            read<RevokeResult>(
                connection.origin,
                connection,
                GatewayRequest("/devices/${connection.deviceId}/revoke", buildJsonObject {}, changesState = true),
            )
        if (!result.revoked) invalidResponse()
    }

    override suspend fun availability(
        connection: GatewayConnection,
        available: Boolean,
    ) {
        val result =
            read<AvailabilityResult>(
                connection.origin,
                connection,
                GatewayRequest(
                    "/devices/${connection.deviceId}/availability",
                    buildJsonObject { put("available", available) },
                ),
            )
        if (result.available != available) invalidResponse()
    }

    private suspend inline fun <reified T> read(
        origin: String,
        connection: GatewayConnection?,
        request: GatewayRequest,
    ): T {
        requireGatewayDestination(origin, connection)
        return runCatching {
            val response =
                client.request(origin + request.path) {
                    method = if (request.body == null) HttpMethod.Get else HttpMethod.Post
                    header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                    if (connection != null) {
                        header(HttpHeaders.Authorization, "Device ${connection.deviceId}.${connection.credential}")
                    }
                    request.body?.let {
                        contentType(ContentType.Application.Json)
                        setBody(it.toString())
                    }
                }
            val body = response.bodyAsText()
            requireSuccess(response.status.value, request.path, body)
            try {
                json.decodeFromString<T>(body)
            } catch (_: SerializationException) {
                invalidResponse()
            }
        }.getOrElse { failure ->
            if (failure !is Exception) throw failure
            throw gatewayRequestFailure(failure, request.changesState)
        }
    }

    private fun requireSuccess(
        status: Int,
        path: String,
        body: String,
    ) {
        val rejectedTicket =
            status == 403 && path == "/devices/enroll" &&
                runCatching {
                    json
                        .parseToJsonElement(body)
                        .jsonObject["error"]
                        ?.jsonPrimitive
                        ?.content
                }.getOrNull() == "invalid_enrollment_ticket"
        val failure =
            when (status) {
                200, 201 -> {
                    return
                }

                202 -> {
                    GatewayException(
                        GatewayFailure.PENDING,
                        "Setup is still in progress. Resume with the same details.",
                    )
                }

                401 -> {
                    GatewayException(
                        GatewayFailure.UNAUTHORIZED,
                        "This gateway enrollment is unavailable or revoked.",
                    )
                }

                403 -> {
                    GatewayException(
                        if (rejectedTicket) GatewayFailure.INVALID_ENROLLMENT_TICKET else GatewayFailure.INVALID,
                        "The developer enrollment ticket was not accepted. Use a valid ticket.",
                    )
                }

                409 -> {
                    GatewayException(
                        GatewayFailure.CONFLICT,
                        "This request was already used or conflicts with existing setup.",
                    )
                }

                410 -> {
                    GatewayException(GatewayFailure.EXPIRED, "This pairing is expired or no longer available.")
                }

                else -> {
                    GatewayException(GatewayFailure.UNAVAILABLE, "The gateway could not complete the request.")
                }
            }
        throw failure
    }

    private fun invalidResponse(): Nothing = throw GatewayException(GatewayFailure.UNAVAILABLE, INVALID_RESPONSE)

    private data class GatewayRequest(
        val path: String,
        val body: JsonObject? = null,
        val changesState: Boolean = false,
    )

    @Serializable
    private data class ApprovalResult(
        val approved: Boolean,
    )

    @Serializable
    private data class RevokeResult(
        val revoked: Boolean,
    )

    @Serializable
    private data class GrantsResult(
        val grants: List<GatewayGrant>?,
    )

    @Serializable
    private data class AvailabilityResult(
        val available: Boolean,
    )
}

private fun requireGatewayDestination(
    origin: String,
    connection: GatewayConnection?,
) {
    if (gatewayOrigin(origin, BuildConfig.DEBUG) != origin ||
        (connection != null && !validGatewayDevice(connection.deviceId, connection.credential))
    ) {
        throw GatewayException(GatewayFailure.INVALID, "The gateway connection is invalid.")
    }
}

private fun gatewayRequestFailure(
    failure: Exception,
    changesState: Boolean,
): Exception =
    when (failure) {
        is CancellationException, is GatewayException -> {
            failure
        }

        else -> {
            GatewayException(
                if (changesState) GatewayFailure.UNCERTAIN else GatewayFailure.UNAVAILABLE,
                if (changesState) {
                    "The result could not be confirmed. Return to the browser to check."
                } else {
                    "The gateway could not be reached. Try again when it is available."
                },
            )
        }
    }
