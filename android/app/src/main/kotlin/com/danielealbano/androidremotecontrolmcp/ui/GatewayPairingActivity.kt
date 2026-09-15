package com.danielealbano.androidremotecontrolmcp.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.danielealbano.androidremotecontrolmcp.ui.screens.GatewayPairingScreen
import com.danielealbano.androidremotecontrolmcp.ui.theme.AndroidRemoteControlMcpTheme
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.GatewayPairingViewModel
import dagger.hilt.android.AndroidEntryPoint

/** A link displays a request. Only the review screen's explicit approval button can approve it. */
@AndroidEntryPoint
class GatewayPairingActivity : ComponentActivity() {
    private val viewModel: GatewayPairingViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!viewModel.opened) viewModel.open(intent.dataString)
        intent.data = null
        setContent {
            AndroidRemoteControlMcpTheme { GatewayPairingScreen(viewModel, onClose = ::finish) }
        }
    }
}
