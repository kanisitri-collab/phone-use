package com.danielealbano.androidremotecontrolmcp.services.gateway

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class GatewayLinksTest {
    private val id = "12345678-1234-4234-8234-123456789abc"
    private val challenge = "a".repeat(43)
    private val query get() = "pairing_id=$id&approval_challenge=$challenge"

    @Test
    fun `https origin is canonical and has no path`() {
        assertEquals("https://gateway.example", gatewayOrigin(" https://Gateway.Example:443/ ", false))
        assertEquals("https://gateway.example:8443", gatewayOrigin("https://gateway.example:8443", false))
    }

    @ParameterizedTest
    @ValueSource(strings = ["localhost", "127.0.0.1", "[::1]"])
    fun `plain http is limited to explicit debug loopback`(host: String) {
        assertEquals("http://$host:53038", gatewayOrigin("http://$host:53038", true))
        assertNull(gatewayOrigin("http://$host:53038", false))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "http://10.0.2.2", "http://gateway.example", "https://user:secret@gateway.example",
            "https://gateway.example/path", "https://gateway.example?token=secret", "https://gateway.example#fragment",
            "https://gateway.example:0", "https://gateway.example:65536", "file:///tmp", "https://",
        ],
    )
    fun `origin rejects alternate destinations and credentials`(value: String) {
        assertNull(gatewayOrigin(value, true))
    }

    @Test
    fun `pair link carries only id and temporary challenge in either order`() {
        val expected = GatewayPairingLink(id, challenge)
        assertEquals(expected, gatewayPairingLink("phoneuse://pair?$query"))
        assertEquals(expected, gatewayPairingLink("phoneuse://pair?approval_challenge=$challenge&pairing_id=$id"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://pair", "phoneuse://other", "phoneuse://pair/", "phoneuse://user@pair", "phoneuse://pair:80",
        ],
    )
    fun `other deep link authorities and paths are rejected`(base: String) {
        assertNull(gatewayPairingLink("$base?$query"))
    }

    @Test
    fun `extra duplicate missing and malformed fields are rejected`() {
        listOf(
            "phoneuse://pair?$query&origin=https://other.example",
            "phoneuse://pair?$query#fragment",
            "phoneuse://pair?pairing_id=$id&pairing_id=$id",
            "phoneuse://pair?approval_challenge=$challenge",
            "phoneuse://pair?pairing_id=bad&approval_challenge=$challenge",
            "phoneuse://pair?pairing_id=$id&approval_challenge=short",
            "phoneuse://pair?pairing_id=$id&approval_challenge=%XX",
        ).forEach { assertNull(gatewayPairingLink(it), it) }
        assertNull(gatewayPairingLink(null))
    }
}
