package com.danielealbano.androidremotecontrolmcp.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayConnection
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayPendingEnrollment
import com.danielealbano.androidremotecontrolmcp.services.gateway.ManagedEnrollmentRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class GatewayConnectionStoreTest {
    @TempDir lateinit var directory: File

    @Test
    fun `enrollment survives datastore recreation without regenerating possession credential`() =
        runTest {
            val expected = GatewayConnection("https://gateway.example", "phone", "a".repeat(43))
            val file = File(directory, "persisted.preferences_pb")
            val firstJob = SupervisorJob()
            val first =
                GatewayConnectionStore(
                    PreferenceDataStoreFactory.create(
                        scope = CoroutineScope(firstJob + Dispatchers.IO),
                        produceFile = { file },
                    ),
                )
            first.saveNew(expected)
            firstJob.cancelAndJoin()
            val reopened =
                GatewayConnectionStore(
                    PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file }),
                )
            assertEquals(expected, reopened.load())
        }

    @Test
    fun `pending managed request survives recreation with all retry fields unchanged`() =
        runTest {
            val pending =
                GatewayPendingEnrollment(
                    "https://gateway.example",
                    ManagedEnrollmentRequest(
                        "bootstrap-ticket-secret",
                        "12345678-1234-4234-8234-123456789abc",
                        "b".repeat(43),
                        "native",
                        8080,
                    ),
                )
            val file = File(directory, "pending.preferences_pb")
            val firstJob = SupervisorJob()
            val first =
                GatewayConnectionStore(
                    PreferenceDataStoreFactory.create(
                        scope = CoroutineScope(firstJob + Dispatchers.IO),
                        produceFile = { file },
                    ),
                )
            first.savePending(pending)
            firstJob.cancelAndJoin()
            val reopened =
                GatewayConnectionStore(
                    PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file }),
                )
            assertEquals(pending, reopened.pending())
            assertFalse(pending.toString().contains(pending.request.enrollmentTicket))
            assertFalse(pending.toString().contains("native"))
            assertFalse(pending.toString().contains(pending.request.deviceCredential))
        }
}
