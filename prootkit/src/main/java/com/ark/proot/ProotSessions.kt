package com.ark.proot

import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent pipe-backed PRoot shell session for deterministic programmatic `exec()` tool calls
 * without paying per-command `proot` + `libproot-loader.so` cold-spawn overhead.
 */
class ProotShellSession internal constructor(
    pb: ProcessBuilder,
    private val onClose: (ProotShellSession) -> Unit
) : AutoCloseable {
    private val proc = pb.start()
    private val writer = proc.outputStream.bufferedWriter()
    private val reader = proc.inputStream.bufferedReader()
    private var seq = 0

    @Synchronized
    fun exec(cmd: String, timeoutMs: Long = 0L): CmdResult {
        if (!isAlive()) return CmdResult(-1, "", 0L)
        val id = ++seq
        val marker = "__PROOT_EXIT_${id}="
        val t0 = System.nanoTime()
        var timer: Timer? = null
        if (timeoutMs > 0L) {
            timer = Timer("proot-exec-timeout", true).apply {
                schedule(object : TimerTask() {
                    override fun run() {
                        try { proc.destroyForcibly() } catch (_: Throwable) {}
                    }
                }, timeoutMs)
            }
        }
        try {
            writer.write("$cmd\nprintf '$marker%d__\\n' \$?\n")
            writer.flush()

            val sb = StringBuilder()
            var rc = -1
            while (true) {
                val line = reader.readLine() ?: break
                val idx = line.indexOf(marker)
                if (idx >= 0) {
                    if (idx > 0) sb.append(line, 0, idx).append('\n')
                    val tail = line.substring(idx + marker.length)
                    val endIdx = tail.indexOf("__")
                    if (endIdx >= 0) {
                        rc = tail.substring(0, endIdx).toIntOrNull() ?: -1
                    }
                    break
                }
                sb.append(line).append('\n')
            }
            val ms = (System.nanoTime() - t0) / 1_000_000L
            return CmdResult(rc, sb.toString(), ms)
        } finally {
            timer?.cancel()
        }
    }

    fun isAlive(): Boolean = proc.isAlive

    override fun close() {
        try {
            writer.write("exit\n")
            writer.flush()
        } catch (_: Throwable) {}
        try { proc.destroyForcibly() } catch (_: Throwable) {}
        onClose(this)
    }
}

/**
 * Interactive PTY-backed PRoot session using host JNI `/dev/ptmx` + `TIOCSWINSZ`.
 * Suitable for interactive TUIs (`claude`, `codex`, `vim`, `htop`, `bash -i`).
 */
class ProotTerminalSession internal constructor(
    val pid: Int,
    private val ptmFd: ParcelFileDescriptor,
    private val onClose: (ProotTerminalSession) -> Unit
) : AutoCloseable {
    val inputStream: InputStream = FileInputStream(ptmFd.fileDescriptor)
    val outputStream: OutputStream = FileOutputStream(ptmFd.fileDescriptor)
    private val reaped = AtomicBoolean(false)
    @Volatile private var exitCode: Int = -1

    fun isAlive(): Boolean = !reaped.get()

    fun resize(rows: Int, cols: Int) {
        val fd = ptmFd.fd
        if (fd >= 0) {
            ProotPtyNative.setWindowSize(fd, rows, cols)
        }
    }

    fun sendSignal(signal: Int) {
        if (!reaped.get()) {
            ProotPtyNative.killProcess(pid, signal)
        }
    }

    fun waitFor(): Int {
        if (reaped.compareAndSet(false, true)) {
            exitCode = ProotPtyNative.waitFor(pid)
        }
        return exitCode
    }

    override fun close() {
        try { sendSignal(1 /* SIGHUP */) } catch (_: Throwable) {}
        try { ptmFd.close() } catch (_: Throwable) {}
        try {
            if (!reaped.get()) {
                sendSignal(15 /* SIGTERM */)
                waitFor()
            }
        } catch (_: Throwable) {}
        onClose(this)
    }
}
