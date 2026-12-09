package com.ark.prootkit

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ark.proot.ProotConfig
import com.ark.proot.ProotEngine
import com.ark.proot.ProotForegroundService
import com.ark.proot.ProotShellSession
import com.ark.proot.ProotTerminalSession
import com.ark.proot.ProotWakeGuard
import com.ark.proot.ProvisionState
import com.ark.proot.RootfsSource
import com.ark.prootkit.ui.theme.ProotkitTheme
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val executor = Executors.newCachedThreadPool()

    private lateinit var engine: ProotEngine
    private var shellSession: ProotShellSession? = null
    private var terminalSession: ProotTerminalSession? = null

    private var statusText by mutableStateOf("Idle (not provisioned)")
    private var isReady by mutableStateOf(false)
    private var isBusy by mutableStateOf(false)
    private var commandInput by mutableStateOf("uname -a && cat /etc/os-release | head -n 3")
    private var shellOutput by mutableStateOf("")
    private var ptyInput by mutableStateOf("ls -la /workspace")
    private var ptyOutput by mutableStateOf("")
    private var ptyActive by mutableStateOf(false)
    private var foregroundActive by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        ProotWakeGuard.requestNotificationPermissionIfNeeded(this)

        // Example: Bundled asset rootfs. For Play Store apps with smaller APKs,
        // use RootfsSource.Remote("https://example.com/debian-trixie-arm64.json").
        engine = ProotEngine(
            context = applicationContext,
            config = ProotConfig(
                rootfsSource = RootfsSource.Asset("proot/debian-arm64.tar.gz"),
                distroId = "debian",
                workspaceDir = File(filesDir, "workspace"),
                fastIo = true,
                maxConcurrentJobs = 4
            )
        )

        if (engine.isReady()) {
            isReady = true
            statusText = "Ready: ${engine.rootfsDir.absolutePath}"
        }

        setContent {
            ProotkitTheme {
                ProotkitDemoScreen(
                    statusText = statusText,
                    isReady = isReady,
                    isBusy = isBusy,
                    commandInput = commandInput,
                    onCommandInputChange = { commandInput = it },
                    shellOutput = shellOutput,
                    ptyInput = ptyInput,
                    onPtyInputChange = { ptyInput = it },
                    ptyOutput = ptyOutput,
                    ptyActive = ptyActive,
                    foregroundActive = foregroundActive,
                    onProvision = { force -> provisionRootfs(force) },
                    onRunShell = { cmd -> runShellCommand(cmd) },
                    onTogglePty = { togglePtySession() },
                    onSendPty = { line -> sendPtyLine(line) },
                    onSendPtySigint = { terminalSession?.sendSignal(2) },
                    onToggleForeground = { enabled -> toggleForegroundService(enabled) }
                )
            }
        }
    }

    private fun provisionRootfs(forceReextract: Boolean) {
        if (isBusy) return
        isBusy = true
        executor.execute {
            try {
                shellSession?.close()
                shellSession = null
                val dir = engine.ensureReady(forceReextract = forceReextract) { state ->
                    statusText = when (state) {
                        ProvisionState.Checking -> "Checking rootfs..."
                        is ProvisionState.Downloading -> {
                            val mb = state.bytesRead / (1024 * 1024)
                            val totalMb = state.totalBytes / (1024 * 1024)
                            if (totalMb > 0) "Downloading: $mb / $totalMb MB" else "Downloading: $mb MB"
                        }
                        ProvisionState.Verifying -> "Verifying SHA-256..."
                        ProvisionState.Extracting -> "Extracting Debian rootfs..."
                        ProvisionState.Bootstrapping -> "Configuring guest environment..."
                        is ProvisionState.Ready -> "Ready: ${state.rootfsDir.absolutePath}"
                    }
                }
                isReady = true
                statusText = "Ready: ${dir.absolutePath}"
            } catch (t: Throwable) {
                statusText = "Error: ${t.message}"
            } finally {
                isBusy = false
            }
        }
    }

    private fun runShellCommand(cmd: String) {
        if (!isReady || isBusy) return
        isBusy = true
        executor.execute {
            try {
                val sh = shellSession ?: engine.openShell().also { shellSession = it }
                val res = sh.exec(cmd)
                shellOutput = buildString {
                    appendLine("$ $cmd")
                    appendLine("[exit=${res.exitCode}, ${res.durationMs} ms]")
                    append(res.output)
                }
            } catch (t: Throwable) {
                shellOutput = "Shell error: ${t.message}"
                shellSession?.close()
                shellSession = null
            } finally {
                isBusy = false
            }
        }
    }

    private fun togglePtySession() {
        if (!isReady) return
        if (ptyActive) {
            terminalSession?.close()
            terminalSession = null
            ptyActive = false
            return
        }
        executor.execute {
            try {
                val term = engine.openTerminal(rows = 24, cols = 80)
                terminalSession = term
                ptyActive = true
                ptyOutput = "[PTY started pid=${term.pid}]\n"

                val buf = ByteArray(4096)
                val ins = term.inputStream
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    val chunk = String(buf, 0, n, Charsets.UTF_8)
                    ptyOutput = (ptyOutput + chunk).takeLast(8000)
                }
            } catch (t: Throwable) {
                ptyOutput = (ptyOutput + "\n[PTY closed: ${t.message}]\n").takeLast(8000)
            } finally {
                ptyActive = false
                terminalSession = null
            }
        }
    }

    private fun sendPtyLine(line: String) {
        val term = terminalSession ?: return
        executor.execute {
            runCatching {
                term.outputStream.write("$line\n".toByteArray(Charsets.UTF_8))
                term.outputStream.flush()
            }
        }
    }

    private fun toggleForegroundService(enable: Boolean) {
        val intent = Intent(this, ProotForegroundService::class.java).apply {
            if (enable) {
                action = ProotForegroundService.ACTION_START
                putExtra(ProotForegroundService.EXTRA_TITLE, "Prootkit Demo Active")
                putExtra(ProotForegroundService.EXTRA_TEXT, "Linux session running screen-off")
            } else {
                action = ProotForegroundService.ACTION_STOP
            }
        }
        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        foregroundActive = enable
    }

    override fun onDestroy() {
        super.onDestroy()
        shellSession?.close()
        terminalSession?.close()
        engine.shutdownAll()
        executor.shutdownNow()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProotkitDemoScreen(
    statusText: String,
    isReady: Boolean,
    isBusy: Boolean,
    commandInput: String,
    onCommandInputChange: (String) -> Unit,
    shellOutput: String,
    ptyInput: String,
    onPtyInputChange: (String) -> Unit,
    ptyOutput: String,
    ptyActive: Boolean,
    foregroundActive: Boolean,
    onProvision: (force: Boolean) -> Unit,
    onRunShell: (String) -> Unit,
    onTogglePty: () -> Unit,
    onSendPty: (String) -> Unit,
    onSendPtySigint: () -> Unit,
    onToggleForeground: (Boolean) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Prootkit SDK Examples") })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Provisioning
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

            // 2. Persistent Pipe Shell
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2. Persistent Shell (openShell)", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "uname -a",
                            "nproc && free -m",
                            "ls -la /workspace",
                            "id"
                        ).forEach { sample ->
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

            // 3. Interactive PTY Terminal
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("3. Interactive PTY (openTerminal)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onTogglePty, enabled = isReady) {
                            Text(if (ptyActive) "Close PTY" else "Start Bash PTY")
                        }
                        if (ptyActive) {
                            OutlinedButton(onClick = onSendPtySigint) {
                                Text("Ctrl-C")
                            }
                        }
                    }
                    if (ptyActive) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = ptyInput,
                                onValueChange = onPtyInputChange,
                                label = { Text("PTY input") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            Button(onClick = { onSendPty(ptyInput) }) {
                                Text("Send")
                            }
                        }
                    }
                    if (ptyOutput.isNotEmpty()) {
                        Text(
                            text = ptyOutput,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // 4. Foreground Service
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
    }
}
