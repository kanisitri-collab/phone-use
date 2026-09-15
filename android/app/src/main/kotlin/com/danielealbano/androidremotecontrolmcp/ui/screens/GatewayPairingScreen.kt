@file:Suppress("FunctionNaming")

package com.danielealbano.androidremotecontrolmcp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayPairingDetails
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.GatewayPairingStage
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.GatewayPairingViewModel
import kotlinx.coroutines.delay

private const val SECOND_MS = 1000L

@Composable
fun GatewayPairingScreen(
    viewModel: GatewayPairingViewModel,
    onClose: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.stage) {
        if (state.stage == GatewayPairingStage.APPROVED) onClose()
    }
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text("Connect your phone", style = MaterialTheme.typography.headlineMedium)
            when (state.stage) {
                GatewayPairingStage.LOADING -> {
                    CircularProgressIndicator()
                    Text("Loading the connection request…")
                }

                GatewayPairingStage.REVIEW, GatewayPairingStage.APPROVING -> {
                    state.details?.let { details ->
                        GatewayReviewCard(details, state.stage == GatewayPairingStage.APPROVING, viewModel::approve) {
                            viewModel.deny()
                            onClose()
                        }
                    }
                }

                GatewayPairingStage.APPROVED -> {
                    Text("Approved", style = MaterialTheme.typography.titleLarge)
                    Text("Returning to your browser to finish connecting…")
                    Button(onClick = onClose) { Text("Return to browser") }
                }

                GatewayPairingStage.DENIED -> {
                    Text("This request was not approved.")
                    OutlinedButton(onClick = onClose) { Text("Back to browser") }
                }

                GatewayPairingStage.UNAVAILABLE -> {
                    Text(state.message ?: "This request is unavailable.")
                    OutlinedButton(onClick = onClose) { Text("Back to browser") }
                }
            }
        }
    }
}

@Composable
private fun GatewayReviewCard(
    details: GatewayPairingDetails,
    approving: Boolean,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    var now by remember(details.expiresAtMs) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(details.expiresAtMs) {
        while (now < details.expiresAtMs) {
            delay(SECOND_MS)
            now = System.currentTimeMillis()
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(details.clientName.ifBlank { "Unnamed client" }, style = MaterialTheme.typography.titleLarge)
            Text("Client name is self-reported", style = MaterialTheme.typography.bodySmall)
            Text("Callback destination", style = MaterialTheme.typography.labelLarge)
            Text(details.callbackOrigin)
            Text("Requested access", style = MaterialTheme.typography.labelLarge)
            Text(
                details.scopes
                    .joinToString("\n") { scope ->
                        when (scope) {
                            "mcp" -> "Use the phone controls you enable in Phone Use"
                            "offline_access" -> "Keep this connection between visits"
                            else -> scope
                        }
                    }.ifEmpty { "No access requested" },
            )
            Text("Check that this code matches the original browser.")
            Text(
                details.confirmationCode,
                style = MaterialTheme.typography.displaySmall,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                if (now >= details.expiresAtMs) {
                    "This request has expired."
                } else {
                    "Expires in ${(details.expiresAtMs - now + SECOND_MS - 1) / SECOND_MS} seconds"
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDeny, enabled = !approving) { Text("Cancel") }
                Button(onClick = onApprove, enabled = !approving && now < details.expiresAtMs) {
                    Text(if (approving) "Approving…" else "Approve")
                }
            }
        }
    }
}
