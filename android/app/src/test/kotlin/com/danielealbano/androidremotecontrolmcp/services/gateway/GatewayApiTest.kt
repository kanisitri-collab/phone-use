package com.danielealbano.androidremotecontrolmcp.services.gateway

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class GatewayApiTest {
    private val connection = GatewayConnection("https://gateway.example", "test-phone", "a".repeat(43))
    private val link = GatewayPairingLink("12345678-1234-4234-8234-123456789abc", "b".repeat(43))

    @Test
    fun `device proof stays in header and approval is an explicit separate request`() =
        runTest {
            val requests = mutableListOf<HttpRequestData>()
            val engine =
                MockEngine { request ->
                    requests += request
                    respond(
                        if (request.url.encodedPath.endsWith("/details")) {
                            """{"client_name":"Test","callback_origin":"https://chatgpt.com","scopes":["mcp"],""" +
                                """"confirmation_code":"123456","expires_at":9999999999999}"""
                        } else {
                            """{"approved":true,"binding_id":"grant"}"""
                        },
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            HttpClient(engine).use { client ->
                val api = GatewayApiClient(client)
                val details = api.details(connection, link)
                assertEquals(1, requests.size)
                api.approve(GatewayPairingSession(connection, link, details))
            }
            assertEquals(2, requests.size)
            requests.forEach {
                assertEquals(
                    "Device ${connection.deviceId}.${connection.credential}",
                    it.headers[HttpHeaders.Authorization],
                )
                assertFalse(it.url.toString().contains(connection.credential))
                assertFalse(it.url.toString().contains(link.approvalChallenge))
            }
            val body = Json.parseToJsonElement((requests.last().body as TextContent).text).jsonObject
            assertEquals(setOf("approval_challenge", "confirmation_code"), body.keys)
            assertEquals("123456", body.getValue("confirmation_code").jsonPrimitive.content)
        }

    @ParameterizedTest
    @CsvSource("202,PENDING", "401,UNAUTHORIZED", "403,INVALID", "409,CONFLICT", "410,EXPIRED", "503,UNAVAILABLE")
    fun `errors are classified without copying raw body or retrying`(
        status: Int,
        expected: GatewayFailure,
    ) = runTest {
        var calls = 0
        val engine =
            MockEngine {
                calls++
                respond("unsafe-secret-server-body", HttpStatusCode.fromValue(status))
            }
        HttpClient(engine).use { client ->
            val failure = assertThrows<GatewayException> { GatewayApiClient(client).revokeDevice(connection) }
            assertEquals(expected, failure.failure)
            assertFalse(failure.message.orEmpty().contains("unsafe-secret"))
        }
        assertEquals(1, calls)
    }

    @Test
    fun `cancelled request is not turned into failure or replayed`() =
        runTest {
            var calls = 0
            val engine =
                MockEngine {
                    calls++
                    throw CancellationException("test cancellation")
                }
            HttpClient(engine).use { client ->
                assertThrows<CancellationException> { GatewayApiClient(client).revokeDevice(connection) }
            }
            assertEquals(1, calls)
        }

    @Test
    fun `malformed success does not claim revocation`() =
        runTest {
            val engine = MockEngine { respond("""{"revoked":false}""") }
            HttpClient(engine).use { client ->
                assertThrows<GatewayException> { GatewayApiClient(client).revokeDevice(connection) }
            }
        }

    @Test
    fun `only exact enrollment rejection code enables invalid ticket recovery`() =
        runTest {
            val engine =
                MockEngine {
                    respond("""{"error":"invalid_enrollment_ticket"}""", HttpStatusCode.Forbidden)
                }
            HttpClient(engine).use { client ->
                val api = GatewayApiClient(client)
                val enrollment = assertThrows<GatewayException> { api.enroll(connection.origin, "ticket") }
                assertEquals(GatewayFailure.INVALID_ENROLLMENT_TICKET, enrollment.failure)
                val other = assertThrows<GatewayException> { api.revokeDevice(connection) }
                assertEquals(GatewayFailure.INVALID, other.failure)
            }
        }

    @Test
    fun `production client refuses redirects before credentials can be forwarded`() =
        runTest {
            val received = AtomicInteger()
            val redirected = AtomicInteger()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/devices/enroll") { exchange ->
                received.incrementAndGet()
                exchange.responseHeaders.add("Location", "/redirected")
                exchange.sendResponseHeaders(307, -1)
                exchange.close()
            }
            server.createContext("/redirected") { exchange ->
                redirected.incrementAndGet()
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
            }
            server.start()
            try {
                gatewayHttpClient().use { client ->
                    assertThrows<GatewayException> {
                        GatewayApiClient(client).enroll("http://127.0.0.1:${server.address.port}", "synthetic-ticket")
                    }
                }
                assertEquals(1, received.get())
                assertEquals(0, redirected.get())
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun `managed enrollment sends the saved contract with no gateway origin in body`() =
        runTest {
            val pending =
                GatewayPendingEnrollment(
                    connection.origin,
                    ManagedEnrollmentRequest(
                        "ticket",
                        "12345678-1234-4234-8234-123456789abc",
                        "c".repeat(43),
                        "native",
                        8080,
                    ),
                )
            var sent = ""
            val engine =
                MockEngine { request ->
                    sent = (request.body as TextContent).text
                    respond("{}", HttpStatusCode.Accepted)
                }
            HttpClient(engine).use { client ->
                assertThrows<GatewayException> { GatewayApiClient(client).enrollManaged(pending) }
            }
            val body = Json.parseToJsonElement(sent).jsonObject
            assertEquals(
                setOf("enrollment_ticket", "installation_id", "device_credential", "native_bearer", "native_port"),
                body.keys,
            )
            assertTrue(body.getValue("device_credential").jsonPrimitive.content == pending.request.deviceCredential)
        }
}
