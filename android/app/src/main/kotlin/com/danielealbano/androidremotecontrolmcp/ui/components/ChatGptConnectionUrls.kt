package com.danielealbano.androidremotecontrolmcp.ui.components

import com.danielealbano.androidremotecontrolmcp.data.model.ServerStatus
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelEndpoint
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelStatus
import java.net.URI

private const val HTTPS_PORT = 443

/** Copyable OAuth endpoints from the active tunnel, without credentials or local connection details. */
internal fun chatGptConnectionUrls(
    oauthEnabled: Boolean,
    tunnelEnabled: Boolean,
    serverStatus: ServerStatus,
    tunnelStatus: TunnelStatus,
): List<String> {
    val running = serverStatus as? ServerStatus.Running
    if (!oauthEnabled || !tunnelEnabled || running?.oauthEnabled != true) return emptyList()
    val connected = tunnelStatus as? TunnelStatus.Connected
    return connected
        ?.endpoints
        .orEmpty()
        .mapNotNull(::chatGptEndpointUrl)
        .distinct()
}

private fun chatGptEndpointUrl(endpoint: TunnelEndpoint): String? {
    val uri = runCatching { URI(endpoint.url) }.getOrNull()
    return uri
        ?.takeIf { endpoint.valid && isChatGptEndpoint(it) }
        ?.let { "https://${it.host.lowercase().trimEnd('.')}/mcp" }
}

private fun isChatGptEndpoint(uri: URI): Boolean =
    uri.scheme?.lowercase() == "https" &&
        isPublicTunnelHostname(uri.host) &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        uri.port in listOf(-1, HTTPS_PORT) &&
        uri.rawPath in listOf("", "/", "/mcp", "/mcp/")

private fun isPublicTunnelHostname(hostname: String?): Boolean {
    val host = hostname?.lowercase()?.trimEnd('.') ?: return false
    return host.contains('.') && host.any { it in 'a'..'z' } && !host.contains(':') &&
        listOf(".localhost", ".local", ".internal", ".invalid", ".test", ".home.arpa").none(host::endsWith)
}
