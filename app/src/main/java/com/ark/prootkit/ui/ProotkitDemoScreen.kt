package com.ark.prootkit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ark.prootkit.ProotDemoController

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProotkitDemoScreen(controller: ProotDemoController) {
    val state = controller.uiState
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("Prootkit SDK Examples") })
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Setup & Shell") }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Terminal") }
                    )
                }
            }
        }
    ) { innerPadding ->
        if (selectedTab == 0) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ProvisioningCard(
                    statusText = state.statusText,
                    isReady = state.isReady,
                    isBusy = state.isBusy,
                    onProvision = controller::provisionRootfs
                )
                ShellCard(
                    isReady = state.isReady,
                    isBusy = state.isBusy,
                    commandInput = state.commandInput,
                    onCommandInputChange = controller::updateCommandInput,
                    shellOutput = state.shellOutput,
                    onRunShell = controller::runShellCommand
                )
                ForegroundServiceCard(
                    foregroundActive = state.foregroundActive,
                    onToggleForeground = controller::toggleForegroundService
                )
            }
        } else {
            TerminalTabScreen(
                controller = controller,
                isReady = state.isReady,
                modifier = Modifier.padding(top = innerPadding.calculateTopPadding())
            )
        }
    }
}
