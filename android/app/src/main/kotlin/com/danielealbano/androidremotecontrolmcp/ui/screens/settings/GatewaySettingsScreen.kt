@file:Suppress("FunctionNaming")

package com.danielealbano.androidremotecontrolmcp.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danielealbano.androidremotecontrolmcp.services.mcp.restartMcpServerForConfiguration
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.GatewaySettingsState
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.GatewaySettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GatewaySettingsScreen(
    onBack: () -> Unit,
    viewModel: GatewaySettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("ChatGPT connection") },
            windowInsets = WindowInsets(0),
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(if (state.origin == null) "This phone is not enrolled with a gateway." else "Gateway enrolled")
            state.origin?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text("Start a connection from ChatGPT, then review the matching code on this phone.")
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (state.origin != null) {
                GatewayGrants(state, viewModel::revoke)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = viewModel::refresh, enabled = !state.busy) { Text("Refresh") }
                    OutlinedButton(onClick = viewModel::disconnect, enabled = !state.busy) {
                        Text("Disconnect gateway")
                    }
                }
                Text(
                    "Disconnect revokes this gateway's access before removing its saved enrollment. " +
                        "Direct access stays unchanged.",
                )
            }
            GatewayDeveloperSetup(
                state,
                viewModel::enroll,
                viewModel::enrollManaged,
                viewModel::resumeManaged,
                onUseManaged = { viewModel.useManaged { restartMcpServerForConfiguration(context) } },
            )
        }
    }
}

@Composable
private fun GatewayGrants(
    state: GatewaySettingsState,
    onRevoke: (String) -> Unit,
) {
    Text("Connected apps", style = MaterialTheme.typography.titleMedium)
    if (!state.grantsLoaded) Text("Connections have not loaded. Use Refresh to try again.")
    if (state.grantsLoaded && state.grants.isEmpty()) {
        Text("No completed connections. Finish pairing in the original browser first.")
    }
    state.grants.forEach { grant ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(grant.clientName.ifBlank { "Unnamed client" }, style = MaterialTheme.typography.titleMedium)
                Text("Client name is self-reported", style = MaterialTheme.typography.bodySmall)
                if (grant.revoked) {
                    Text("Revoked")
                } else {
                    OutlinedButton(onClick = { onRevoke(grant.id) }, enabled = !state.busy) { Text("Revoke access") }
                }
            }
        }
    }
}

@Composable
private fun GatewayDeveloperSetup(
    state: GatewaySettingsState,
    onEnroll: (String, String) -> Unit,
    onEnrollManaged: (String, String) -> Unit,
    onResume: (String?) -> Unit,
    onUseManaged: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf("") }
    var ticket by remember { mutableStateOf("") }
    var managed by remember { mutableStateOf(false) }
    LaunchedEffect(state.origin, state.pendingOrigin) {
        if (state.origin != null || state.pendingOrigin != null) ticket = ""
    }
    TextButton(onClick = { expanded = !expanded }) { Text("Developer setup") }
    if (!expanded) return
    Text("This beta uses a one-time operator enrollment ticket. It is development setup, not a consumer API key.")
    if (state.origin != null) {
        Text("The gateway address is pinned to this enrollment. Disconnect it before setting up another.")
        GatewayManagedSettings(state, onUseManaged)
    } else if (state.pendingOrigin != null) {
        Text("Managed setup is pending at ${state.pendingOrigin}.")
        Text("Resume uses the saved enrollment details. A conflict needs operator assistance.")
        if (state.ticketRejected) {
            Text("This ticket was not reserved. Enter a valid replacement; phone identity stays the same.")
            GatewayTicketField(ticket, { ticket = it }, state.busy, "Replacement enrollment ticket")
        }
        Button(onClick = { onResume(if (state.ticketRejected) ticket else null) }, enabled = !state.busy) {
            Text("Resume setup")
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Checkbox(checked = managed, onCheckedChange = { managed = it }, enabled = !state.busy)
            Text("Provision a managed connection")
        }
        if (managed) {
            Text("Uses the existing enabled native bearer and port. Public routing is applied after your review.")
        }
        OutlinedTextField(
            value = origin,
            onValueChange = { origin = it },
            label = { Text("Gateway origin") },
            singleLine = true,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        )
        GatewayTicketField(ticket, { ticket = it }, state.busy, "One-time enrollment ticket")
        Button(
            onClick = { if (managed) onEnrollManaged(origin, ticket) else onEnroll(origin, ticket) },
            enabled = !state.busy,
        ) {
            Text(if (state.busy) "Enrolling…" else "Enroll phone")
        }
    }
}

@Composable
private fun GatewayTicketField(
    ticket: String,
    onChange: (String) -> Unit,
    busy: Boolean,
    label: String,
) {
    OutlinedTextField(
        value = ticket,
        onValueChange = onChange,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun GatewayManagedSettings(
    state: GatewaySettingsState,
    onUseManaged: () -> Unit,
) {
    val publicUrl = state.managedPublicUrl ?: return
    Text(if (state.managedApplied) "Managed connection settings applied" else "Managed connection ready to apply")
    Text(publicUrl)
    Text(
        "This replaces the public address override and tunnel settings, then restarts the server. " +
            "Existing direct clients may need the new phone address. Native credentials stay unchanged.",
    )
    OutlinedButton(onClick = onUseManaged, enabled = !state.busy) { Text("Use managed connection") }
}
