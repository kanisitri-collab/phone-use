package com.danielealbano.androidremotecontrolmcp.services.gateway

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

private val PAIRING_ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private val OPAQUE_SECRET = Regex("[A-Za-z0-9_-]{43}")
private val DEVICE_ID = Regex("[A-Za-z0-9_-]{1,100}")
private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1")
private const val MAX_PORT = 65535
private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443

/** An origin is configured on the phone. Pairing links never select or replace it. */
fun gatewayOrigin(
    value: String,
    allowDebugLoopback: Boolean,
): String? =
    runCatching {
        val uri = URI(value.trim())
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val loopback = host.removePrefix("[").removeSuffix("]") in LOOPBACK_HOSTS
        val allowed = scheme == "https" || (scheme == "http" && allowDebugLoopback && loopback)
        val clean = uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
        val pathAndPort = uri.rawPath in listOf(null, "", "/") && (uri.port == -1 || uri.port in 1..MAX_PORT)
        if (!allowed || !clean || !pathAndPort) return null
        URI(scheme, null, host, canonicalGatewayPort(scheme, uri.port), null, null, null).toASCIIString()
    }.getOrNull()

/** The short-lived link contains only the pairing ID and possession challenge, never credentials. */
fun gatewayPairingLink(value: String?): GatewayPairingLink? =
    runCatching {
        val uri = URI(value ?: return null)
        val correctOrigin = uri.scheme == "phoneuse" && uri.rawAuthority == "pair"
        if (!correctOrigin || !uri.rawPath.isNullOrEmpty() || uri.rawFragment != null) {
            return null
        }
        val parts = uri.rawQuery?.split('&') ?: return null
        if (parts.size != 2) return null
        val values = parts.map { it.split('=', limit = 2) }
        if (values.any { it.size != 2 }) return null
        val decoded = values.map { decode(it[0]) to decode(it[1]) }
        if (decoded.map { it.first }.toSet() != setOf("pairing_id", "approval_challenge")) return null
        val fields = decoded.toMap()
        val id = fields.getValue("pairing_id")
        val challenge = fields.getValue("approval_challenge")
        if (!PAIRING_ID.matches(id) || !OPAQUE_SECRET.matches(challenge)) return null
        GatewayPairingLink(id, challenge)
    }.getOrNull()

internal fun validGatewayDevice(
    deviceId: String,
    credential: String,
): Boolean = DEVICE_ID.matches(deviceId) && OPAQUE_SECRET.matches(credential)

internal fun validGatewayBinding(bindingId: String): Boolean = DEVICE_ID.matches(bindingId)

private fun decode(value: String): String = URLDecoder.decode(value, StandardCharsets.UTF_8.name())

private fun canonicalGatewayPort(
    scheme: String?,
    port: Int,
): Int {
    val default = if (scheme == "https") HTTPS_PORT else HTTP_PORT
    return if (port == default) -1 else port
}
