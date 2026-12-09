package com.ark.prootkit

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ark.proot.ManagedTerminalSession
import com.ark.proot.ProotConfig
import com.ark.proot.ProotEngine
import com.ark.proot.ProotShellSession
import com.ark.proot.ProvisionState
import com.ark.proot.RootfsSource
import com.ark.proot.terminal.ProotTerminalController
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.Executors

data class ProotDemoUiState(
    val statusText: String = "Idle (not provisioned)",
    val isReady: Boolean = false,
    val isBusy: Boolean = false,
    val commandInput: String = "uname -a && cat /etc/os-release | head -n 3",
    val shellOutput: String = "",
    val foregroundActive: Boolean = false
)

class ProotDemoController(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()

    private val engine = ProotEngine(
        context = appContext,
        config = ProotConfig(
            rootfsSource = RootfsSource.Asset("proot/debian-arm64.tar.gz"),
            distroId = "debian",
            workspaceDir = File(appContext.filesDir, "workspace"),
            fastIo = true,
            maxConcurrentJobs = 4
        )
    )

    val sessionManager = engine.sessions
    val terminals: StateFlow<List<ManagedTerminalSession>> = sessionManager.terminals
    val activeTerminalId: StateFlow<String?> = sessionManager.activeTerminalId

    val terminalController = ProotTerminalController(
        context = appContext,
        onSessionFinished = { id ->
            mainHandler.post { sessionManager.closeTerminal(id) }
        }
    )

    private var shellSession: ProotShellSession? = null

    var uiState by mutableStateOf(
        if (engine.isReady()) {
            ProotDemoUiState(
                statusText = "Ready (${engine.hostAbi}): ${engine.rootfsDir.absolutePath}",
                isReady = true
            )
        } else {
            ProotDemoUiState()
        }
    )
        private set

    fun updateCommandInput(value: String) {
        uiState = uiState.copy(commandInput = value)
    }

    fun provisionRootfs(forceReextract: Boolean) {
        if (uiState.isBusy) return
        uiState = uiState.copy(isBusy = true)
        executor.execute {
            try {
                shellSession?.close()
                shellSession = null
                terminalController.releaseAll()
                sessionManager.closeAll()
                val dir = engine.ensureReady(forceReextract = forceReextract) { state ->
                    val label = when (state) {
                        ProvisionState.Checking -> "Checking rootfs..."
                        is ProvisionState.Downloading -> {
                            val mb = state.bytesRead / (1024 * 1024)
                            val totalMb = state.totalBytes / (1024 * 1024)
                            if (totalMb > 0) "Downloading: $mb / $totalMb MB" else "Downloading: $mb MB"
                        }
                        ProvisionState.Verifying -> "Verifying SHA-256..."
                        ProvisionState.Extracting -> "Extracting Debian rootfs..."
                        ProvisionState.Bootstrapping -> "Configuring guest environment..."
                        is ProvisionState.Ready -> "Ready (${engine.hostAbi}): ${state.rootfsDir.absolutePath}"
                    }
                    postUi { it.copy(statusText = label) }
                }
                postUi {
                    it.copy(
                        isReady = true,
                        statusText = "Ready (${engine.hostAbi}): ${dir.absolutePath}"
                    )
                }
            } catch (t: Throwable) {
                postUi { it.copy(statusText = "Error: ${t.message}") }
            } finally {
                postUi { it.copy(isBusy = false) }
            }
        }
    }

    fun runShellCommand(cmd: String) {
        if (!uiState.isReady || uiState.isBusy) return
        uiState = uiState.copy(isBusy = true)
        executor.execute {
            try {
                val sh = shellSession ?: sessionManager.getOrCreateShell().also { shellSession = it }
                val res = sh.exec(cmd)
                val formatted = buildString {
                    appendLine("$ $cmd")
                    appendLine("[exit=${res.exitCode}, ${res.durationMs} ms]")
                    append(res.output)
                }
                postUi { it.copy(shellOutput = formatted) }
            } catch (t: Throwable) {
                shellSession?.close()
                shellSession = null
                postUi { it.copy(shellOutput = "Shell error: ${t.message}") }
            } finally {
                postUi { it.copy(isBusy = false) }
            }
        }
    }

    fun createTerminalSession() {
        if (!uiState.isReady) return
        executor.execute {
            runCatching { sessionManager.createTerminal() }
                .onFailure { t -> postUi { it.copy(statusText = "Terminal error: ${t.message}") } }
        }
    }

    fun selectTerminalSession(id: String) {
        sessionManager.selectTerminal(id)
    }

    fun closeTerminalSession(id: String) {
        terminalController.releaseSession(id)
        sessionManager.closeTerminal(id)
    }

    fun sendCtrlC() {
        sessionManager.activeTerminal?.session?.sendSignal(2)
    }

    fun toggleForegroundService(enable: Boolean) {
        sessionManager.autoManageForegroundService = enable
        sessionManager.syncForegroundService(
            enable = enable,
            title = "Prootkit Demo Active",
            text = "Linux session running screen-off"
        )
        uiState = uiState.copy(foregroundActive = enable)
    }

    fun dispose() {
        shellSession?.close()
        terminalController.releaseAll()
        engine.shutdownAll()
        executor.shutdownNow()
    }

    private fun postUi(transform: (ProotDemoUiState) -> ProotDemoUiState) {
        mainHandler.post { uiState = transform(uiState) }
    }
}
