package com.danielealbano.androidremotecontrolmcp.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.danielealbano.androidremotecontrolmcp.BuildConfig
import com.danielealbano.androidremotecontrolmcp.di.GatewayDataStore
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayConnection
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayException
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayFailure
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayManagedConnection
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayPendingEnrollment
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewaySnapshot
import com.danielealbano.androidremotecontrolmcp.services.gateway.gatewayOrigin
import com.danielealbano.androidremotecontrolmcp.services.gateway.validGatewayDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Separate app-private storage, retained by APK updates and excluded from Android backup. */
@Singleton
class GatewayConnectionStore
    @Inject
    constructor(
        @GatewayDataStore private val dataStore: DataStore<Preferences>,
    ) {
        private val json = Json { ignoreUnknownKeys = true }

        val snapshots = dataStore.data.map { GatewaySnapshot(connection(it), pending(it)) }

        suspend fun load(): GatewayConnection? = connection(dataStore.data.first())

        suspend fun pending(): GatewayPendingEnrollment? = pending(dataStore.data.first())

        suspend fun savePending(value: GatewayPendingEnrollment) {
            dataStore.edit { preferences ->
                if (connection(preferences) != null || pending(preferences) != null) {
                    throw GatewayException(GatewayFailure.CONFLICT, "A gateway setup already exists. Resume it first.")
                }
                preferences[PENDING] = json.encodeToString(value)
            }
        }

        suspend fun replacePending(
            expected: GatewayPendingEnrollment,
            updated: GatewayPendingEnrollment,
        ) {
            dataStore.edit { preferences ->
                if (pending(preferences) != expected || connection(preferences) != null) {
                    throw GatewayException(GatewayFailure.CONFLICT, "The pending gateway setup changed.")
                }
                preferences[PENDING] = json.encodeToString(updated)
            }
        }

        suspend fun completeManaged(
            expected: GatewayPendingEnrollment,
            value: GatewayConnection,
        ) {
            requireValid(value)
            dataStore.edit { preferences ->
                if (pending(preferences) != expected || connection(preferences) != null) {
                    throw GatewayException(GatewayFailure.CONFLICT, "The pending gateway setup changed.")
                }
                writeConnection(preferences, value)
                preferences.remove(PENDING)
            }
        }

        suspend fun markManagedApplied(expected: GatewayConnection) {
            val managed =
                expected.managed ?: throw GatewayException(GatewayFailure.INVALID, "No managed tunnel is ready.")
            dataStore.edit { preferences ->
                if (connection(preferences) != expected) {
                    throw GatewayException(GatewayFailure.CONFLICT, "The gateway connection changed.")
                }
                preferences[MANAGED] = json.encodeToString(managed.copy(applied = true))
            }
        }

        suspend fun saveNew(value: GatewayConnection) {
            requireValid(value)
            dataStore.edit { preferences ->
                if (connection(preferences) != null || pending(preferences) != null) {
                    throw GatewayException(GatewayFailure.CONFLICT, "Disconnect the existing gateway before enrolling.")
                }
                writeConnection(preferences, value)
            }
        }

        suspend fun clearRevoked(expected: GatewayConnection) {
            dataStore.edit { preferences ->
                if (connection(preferences) != expected) {
                    throw GatewayException(GatewayFailure.CONFLICT, "The gateway connection changed.")
                }
                preferences.remove(ORIGIN)
                preferences.remove(DEVICE)
                preferences.remove(CREDENTIAL)
                preferences.remove(MANAGED)
                preferences.remove(PENDING)
            }
        }

        private fun connection(preferences: Preferences): GatewayConnection? {
            val values = listOf(preferences[ORIGIN], preferences[DEVICE], preferences[CREDENTIAL])
            if (values.all { it == null }) return null
            val managed = preferences[MANAGED]?.let { json.decodeFromString<GatewayManagedConnection>(it) }
            val value = GatewayConnection(values[0].orEmpty(), values[1].orEmpty(), values[2].orEmpty(), managed)
            requireValid(value)
            return value
        }

        private fun pending(preferences: Preferences): GatewayPendingEnrollment? =
            preferences[PENDING]?.let { json.decodeFromString<GatewayPendingEnrollment>(it) }

        private fun writeConnection(
            preferences: androidx.datastore.preferences.core.MutablePreferences,
            value: GatewayConnection,
        ) {
            preferences[ORIGIN] = value.origin
            preferences[DEVICE] = value.deviceId
            preferences[CREDENTIAL] = value.credential
            value.managed?.let { preferences[MANAGED] = json.encodeToString(it) }
        }

        private companion object {
            val ORIGIN = stringPreferencesKey("gateway_origin")
            val DEVICE = stringPreferencesKey("gateway_device_id")
            val CREDENTIAL = stringPreferencesKey("gateway_device_credential")
            val MANAGED = stringPreferencesKey("gateway_managed_connection")
            val PENDING = stringPreferencesKey("gateway_pending_enrollment")
        }
    }

private fun requireValid(value: GatewayConnection) {
    if (gatewayOrigin(value.origin, BuildConfig.DEBUG) != value.origin ||
        !validGatewayDevice(value.deviceId, value.credential)
    ) {
        throw GatewayException(GatewayFailure.INVALID, "The stored gateway connection is invalid.")
    }
}
