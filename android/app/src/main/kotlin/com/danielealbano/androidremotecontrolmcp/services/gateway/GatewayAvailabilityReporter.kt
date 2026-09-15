package com.danielealbano.androidremotecontrolmcp.services.gateway

import com.danielealbano.androidremotecontrolmcp.data.model.CloudflareTunnelMode
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import com.danielealbano.androidremotecontrolmcp.data.model.ServerStatus
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelProviderType
import com.danielealbano.androidremotecontrolmcp.data.model.TunnelStatus
import com.danielealbano.androidremotecontrolmcp.data.repository.GatewayConnectionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Runs in the existing server service. Availability is advisory and never queues or retries MCP actions. */
@Singleton
class GatewayAvailabilityReporter
    @Inject
    constructor(
        private val store: GatewayConnectionStore,
        private val api: GatewayApi,
    ) {
        suspend fun observe(
            server: Flow<ServerStatus>,
            tunnel: Flow<TunnelStatus>,
            activeConfig: () -> ServerConfig?,
        ) {
            combine(store.snapshots, server, tunnel) { saved, status, route ->
                saved.connection?.let { it to gatewayReady(it, status, activeConfig(), route) }
            }.distinctUntilChanged().collectLatest { change ->
                if (change != null) {
                    // Only the idempotent availability report is retried, with the same device proof.
                    while (true) {
                        val confirmed = report(change.first, change.second)
                        delay(if (confirmed) REPORT_REFRESH_MS else REPORT_RETRY_MS)
                    }
                }
            }
        }

        suspend fun stopped() {
            withTimeoutOrNull(STOP_REPORT_TIMEOUT_MS) {
                store.load()?.let { report(it, false) }
            }
        }

        private suspend fun report(
            connection: GatewayConnection,
            available: Boolean,
        ): Boolean =
            try {
                api.availability(connection, available)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: GatewayException) {
                false
            }

        private companion object {
            const val REPORT_RETRY_MS = 5_000L
            const val REPORT_REFRESH_MS = 30_000L
            const val STOP_REPORT_TIMEOUT_MS = 1_000L
        }
    }

internal fun gatewayReady(
    connection: GatewayConnection,
    status: ServerStatus,
    config: ServerConfig?,
    route: TunnelStatus,
): Boolean {
    if (status !is ServerStatus.Running || config == null) return false
    val managed = connection.managed
    return managed == null || (
        managed.applied && managedNativeMatches(managed, config) &&
            managedTunnelConfigured(managed, config) && managedRouteReady(managed, route)
    )
}

private fun managedNativeMatches(
    managed: GatewayManagedConnection,
    config: ServerConfig,
): Boolean =
    config.bearerTokenEnabled && config.bearerToken == managed.nativeBearer &&
        config.port == managed.tunnel.localPort && !config.httpsEnabled

private fun managedTunnelConfigured(
    managed: GatewayManagedConnection,
    config: ServerConfig,
): Boolean {
    val providerMatches =
        config.tunnelProvider == TunnelProviderType.CLOUDFLARE &&
            config.cloudflareTunnelMode == CloudflareTunnelMode.TOKEN
    return providerMatches && config.tunnelEnabled && config.cloudflareTunnelToken == managed.tunnel.token &&
        config.publicUrlOverride == managed.tunnel.publicUrl
}

private fun managedRouteReady(
    managed: GatewayManagedConnection,
    route: TunnelStatus,
): Boolean =
    route is TunnelStatus.Connected && route.providerType == TunnelProviderType.CLOUDFLARE &&
        route.endpoints.any { it.valid && gatewayOrigin(it.url, false) == managed.tunnel.publicUrl }
