package com.ark.prootkit.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
fun ProvisioningCard(
    statusText: String,
    isReady: Boolean,
    isBusy: Boolean,
    onProvision: (force: Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("1. Rootfs Provisioning", style = MaterialTheme.typography.titleMedium)
            Text(statusText, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onProvision(false) }, enabled = !isBusy) {
                    Text(if (isReady) "Verify Ready" else "Provision Debian")
                }
                OutlinedButton(onClick = { onProvision(true) }, enabled = !isBusy) {
                    Text("Re-extract")
                }
            }
        }
    }
}

@Composable
fun ShellCard(
    isReady: Boolean,
    isBusy: Boolean,
    commandInput: String,
    onCommandInputChange: (String) -> Unit,
    shellOutput: String,
    onRunShell: (String) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("2. Persistent Shell (openShell)", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("uname -a", "nproc && free -m", "ls -la /workspace", "id").forEach { sample ->
                    AssistChip(
                        onClick = {
                            onCommandInputChange(sample)
                            onRunShell(sample)
                        },
                        label = { Text(sample) },
                        enabled = isReady && !isBusy
                    )
                }
            }
            OutlinedTextField(
                value = commandInput,
                onValueChange = onCommandInputChange,
                label = { Text("Shell command") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Button(
                onClick = { onRunShell(commandInput) },
                enabled = isReady && !isBusy && commandInput.isNotBlank()
            ) {
                Text("Run Command")
            }
            if (shellOutput.isNotEmpty()) {
                Text(
                    text = shellOutput,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
fun ForegroundServiceCard(
    foregroundActive: Boolean,
    onToggleForeground: (Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("4. Screen-Off Foreground Service", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Holds WakeLock + WifiLock via ProotForegroundService",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(4.dp))
            Switch(
                checked = foregroundActive,
                onCheckedChange = onToggleForeground
            )
        }
    }
}
