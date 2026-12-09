package com.ark.prootkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ark.proot.terminal.ProotTerminal
import com.ark.prootkit.ProotDemoController

@Composable
fun TerminalTabScreen(
    controller: ProotDemoController,
    isReady: Boolean,
    modifier: Modifier = Modifier
) {
    val sessions by controller.terminals.collectAsState()
    val activeId by controller.activeTerminalId.collectAsState()
    val active = sessions.firstOrNull { it.id == activeId }

    LaunchedEffect(isReady, sessions.size) {
        if (isReady && sessions.isEmpty()) {
            controller.createTerminalSession()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1B1B1B))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            sessions.forEach { entry ->
                FilterChip(
                    selected = entry.id == activeId,
                    onClick = { controller.selectTerminalSession(entry.id) },
                    label = { Text(entry.title) }
                )
            }
            Button(
                onClick = controller::createTerminalSession,
                enabled = isReady
            ) {
                Text("+ New")
            }
            if (active != null) {
                OutlinedButton(onClick = { controller.closeTerminalSession(active.id) }) {
                    Text("Close")
                }
                OutlinedButton(onClick = controller::sendCtrlC) {
                    Text("Ctrl-C")
                }
            }
        }

        if (active == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (!isReady) {
                    Text("Provision the Debian rootfs in the Setup tab first.", color = Color.White)
                } else {
                    Button(onClick = controller::createTerminalSession) {
                        Text("Open New Terminal Session")
                    }
                }
            }
        } else {
            ProotTerminal(
                session = active.session,
                sessionId = active.id,
                controller = controller.terminalController,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }
    }
}
