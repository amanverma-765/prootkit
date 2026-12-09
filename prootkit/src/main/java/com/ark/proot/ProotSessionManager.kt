package com.ark.proot

import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class ManagedTerminalSession(
    val id: String,
    val title: String,
    val session: ProotTerminalSession,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Process-scoped manager for multiple interactive [ProotTerminalSession]s and persistent
 * [ProotShellSession]s. Survives Activity configuration changes when held by an application-scoped
 * [ProotEngine] or singleton holder.
 */
class ProotSessionManager internal constructor(
    private val engine: ProotEngine,
    private val appContext: Context
) {
    private val seq = AtomicInteger(0)
    private val lock = Any()
    private val _terminals = MutableStateFlow<List<ManagedTerminalSession>>(emptyList())
    val terminals: StateFlow<List<ManagedTerminalSession>> = _terminals.asStateFlow()

    private val _activeTerminalId = MutableStateFlow<String?>(null)
    val activeTerminalId: StateFlow<String?> = _activeTerminalId.asStateFlow()

    private val shells = ConcurrentHashMap<String, ProotShellSession>()

    @Volatile
    var autoManageForegroundService: Boolean = false

    val activeTerminal: ManagedTerminalSession?
        get() {
            val id = _activeTerminalId.value ?: return null
            return _terminals.value.firstOrNull { it.id == id }
        }

    fun createTerminal(
        title: String? = null,
        rows: Int = 24,
        cols: Int = 80,
        command: List<String> = listOf("/bin/bash", "--login")
    ): ManagedTerminalSession {
        val num = seq.incrementAndGet()
        val id = "term-$num"
        val session = engine.openTerminal(rows = rows, cols = cols, command = command)
        val entry = ManagedTerminalSession(
            id = id,
            title = title ?: "Shell $num",
            session = session
        )
        synchronized(lock) {
            _terminals.value = _terminals.value + entry
            _activeTerminalId.value = id
            if (autoManageForegroundService) {
                syncForegroundService(true, text = "${_terminals.value.size} active terminal(s)")
            }
        }
        return entry
    }

    fun selectTerminal(id: String): Boolean {
        synchronized(lock) {
            if (_terminals.value.none { it.id == id }) return false
            _activeTerminalId.value = id
            return true
        }
    }

    fun renameTerminal(id: String, title: String): Boolean {
        synchronized(lock) {
            val list = _terminals.value
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return false
            val updated = list.toMutableList()
            updated[idx] = updated[idx].copy(title = title)
            _terminals.value = updated
            return true
        }
    }

    fun getTerminal(id: String): ManagedTerminalSession? =
        _terminals.value.firstOrNull { it.id == id }

    fun closeTerminal(id: String): Boolean {
        val removed = synchronized(lock) {
            val list = _terminals.value
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return false
            val entry = list[idx]
            val nextList = list.toMutableList().apply { removeAt(idx) }
            _terminals.value = nextList
            if (_activeTerminalId.value == id) {
                _activeTerminalId.value = nextList.getOrNull(idx.coerceAtMost(nextList.lastIndex))?.id
            }
            if (autoManageForegroundService && nextList.isEmpty()) {
                syncForegroundService(false)
            }
            entry
        }
        runCatching { removed.session.close() }
        return true
    }

    fun getOrCreateShell(key: String = "default"): ProotShellSession {
        val existing = shells[key]
        if (existing != null && existing.isAlive()) return existing
        val created = engine.openShell()
        val prev = shells.put(key, created)
        if (prev != null && prev !== created) runCatching { prev.close() }
        return created
    }

    fun closeShell(key: String = "default") {
        shells.remove(key)?.let { runCatching { it.close() } }
    }

    fun closeAll() {
        val toClose = synchronized(lock) {
            val copy = _terminals.value
            _terminals.value = emptyList()
            _activeTerminalId.value = null
            copy
        }
        toClose.forEach { runCatching { it.session.close() } }
        shells.values.forEach { runCatching { it.close() } }
        shells.clear()
        if (autoManageForegroundService) {
            syncForegroundService(false)
        }
    }

    fun syncForegroundService(
        enable: Boolean,
        title: String = "Linux Runtime Active",
        text: String = "PRoot session running"
    ) {
        val intent = Intent(appContext, ProotForegroundService::class.java).apply {
            if (enable) {
                action = ProotForegroundService.ACTION_START
                putExtra(ProotForegroundService.EXTRA_TITLE, title)
                putExtra(ProotForegroundService.EXTRA_TEXT, text)
            } else {
                action = ProotForegroundService.ACTION_STOP
            }
        }
        runCatching {
            if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
        }
    }
}
