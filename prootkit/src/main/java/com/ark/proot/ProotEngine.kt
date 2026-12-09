package com.ark.proot

import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.Collections

/**
 * Single entrypoint for Play Store-compliant PRoot Linux sessions on Android (`arm64-v8a`, `x86_64`).
 */
class ProotEngine(
    context: Context,
    private val config: ProotConfig
) {
    private val appContext = context.applicationContext
    private val provisioner = RootfsProvisioner(appContext, config)
    private val activeShells = Collections.synchronizedSet(mutableSetOf<ProotShellSession>())
    private val activeTerminals = Collections.synchronizedSet(mutableSetOf<ProotTerminalSession>())

    val hostAbi: String get() = provisioner.hostAbi
    val rootfsDir: File get() = provisioner.rootfsDir
    val sessions: ProotSessionManager by lazy { ProotSessionManager(this, appContext) }

    fun isReady(): Boolean = provisioner.isReady()

    fun ensureReady(
        forceReextract: Boolean = false,
        onProgress: (ProvisionState) -> Unit = {}
    ): File {
        if (config.sweepOrphansOnReady) {
            ProotOrphanSweeper.sweep(activeTerminalPids())
        }
        return provisioner.provision(
            forceReextract = forceReextract,
            onProgress = onProgress,
            bootstrapExec = { cmd -> exec(cmd) }
        )
    }

    fun openShell(): ProotShellSession {
        provisioner.preflight()
        val pb = buildProcessBuilder(listOf("/bin/sh"))
        return ProotShellSession(pb) { closed ->
            activeShells.remove(closed)
        }.also { activeShells.add(it) }
    }

    fun openTerminal(
        rows: Int = 24,
        cols: Int = 80,
        command: List<String> = listOf("/bin/bash", "--login")
    ): ProotTerminalSession {
        provisioner.preflight()
        val argv = buildProotArgs(command).toTypedArray()
        val envMap = buildEnvMap()
        val envp = envMap.entries.map { "${it.key}=${it.value}" }.toTypedArray()
        val cwd = config.workspaceDir?.takeIf { it.isDirectory }?.absolutePath
        val res = ProotPtyNative.createSubprocess(
            provisioner.prootBin.absolutePath,
            cwd,
            argv,
            envp,
            rows,
            cols
        ) ?: throw IllegalStateException("Failed to allocate PTY for proot subprocess")

        val pid = res[0]
        val ptmFd = ParcelFileDescriptor.adoptFd(res[1])
        return ProotTerminalSession(pid, ptmFd) { closed ->
            activeTerminals.remove(closed)
        }.also { activeTerminals.add(it) }
    }

    fun exec(cmd: String, timeoutMs: Long = 0L): CmdResult {
        provisioner.preflight()
        val t0 = System.nanoTime()
        val proc = buildProcessBuilder(listOf("/bin/sh", "-c", cmd)).start()
        var timer: java.util.Timer? = null
        if (timeoutMs > 0L) {
            timer = java.util.Timer("proot-oneshot-timeout", true).apply {
                schedule(object : java.util.TimerTask() {
                    override fun run() {
                        try { proc.destroyForcibly() } catch (_: Throwable) {}
                    }
                }, timeoutMs)
            }
        }
        try {
            val out = proc.inputStream.bufferedReader().readText()
            val rc = proc.waitFor()
            val ms = (System.nanoTime() - t0) / 1_000_000L
            return CmdResult(rc, out, ms)
        } finally {
            timer?.cancel()
        }
    }

    fun shutdownAll() {
        sessions.closeAll()
        activeShells.toList().forEach { runCatching { it.close() } }
        activeTerminals.toList().forEach { runCatching { it.close() } }
        ProotOrphanSweeper.sweep()
    }

    private fun activeTerminalPids(): Set<Int> = activeTerminals.map { it.pid }.toSet()

    private fun buildProotArgs(guestCmd: List<String>): List<String> {
        val defaultCwd = if (config.workspaceDir != null) "/workspace" else "/root"
        val args = mutableListOf(
            provisioner.prootBin.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "--sysvipc",
            "-0",
            "-r", provisioner.rootfsDir.absolutePath,
            "-w", defaultCwd,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${provisioner.shmDir.absolutePath}:/dev/shm",
            "-b", "${provisioner.resolvFile.absolutePath}:/etc/resolv.conf",
            "-b", "${provisioner.hostsFile.absolutePath}:/etc/hosts"
        )
        if (File("/proc/self/fd").exists()) {
            args.add("-b")
            args.add("/proc/self/fd:/dev/fd")
        }
        for ((fakeFile, guestProcPath) in provisioner.procFakeBinds()) {
            args.add("-b")
            args.add("${fakeFile.absolutePath}:$guestProcPath")
        }
        config.workspaceDir?.let { ws ->
            args.add("-b")
            args.add("${ws.absolutePath}:/workspace")
        }
        for (bind in config.extraBinds) {
            args.add("-b")
            args.add("${bind.hostPath.absolutePath}:${bind.guestPath}")
        }
        args.addAll(guestCmd)
        return args
    }

    private fun buildEnvMap(): MutableMap<String, String> {
        val env = linkedMapOf<String, String>()
        env["PROOT_LOADER"] = provisioner.prootLoader.absolutePath
        env["PROOT_TMP_DIR"] = provisioner.tmpDir.absolutePath
        env["PROOT_DIRCACHE"] = "1"
        env["PROOT_NO_MOUNTINFO"] = "1"
        env["PROOT_ASSUME_NEW_SECCOMP"] = "1"
        env["HOME"] = "/root"
        env["USER"] = "root"
        env["LANG"] = "C.UTF-8"
        env["LC_ALL"] = "C.UTF-8"
        env["TZ"] = "UTC"
        env["TMPDIR"] = "/tmp"
        env["TEMP"] = "/tmp"
        env["TMP"] = "/tmp"
        env["TERM"] = "xterm-256color"
        env["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        env["DEBIAN_FRONTEND"] = "noninteractive"
        env["UV_USE_IO_URING"] = "0"
        val jobs = config.maxConcurrentJobs.coerceIn(1, 8)
        env["MAKEFLAGS"] = "-j$jobs"
        env["npm_config_maxsockets"] = "$jobs"
        env.putAll(config.extraEnv)
        return env
    }

    private fun buildProcessBuilder(guestCmd: List<String>): ProcessBuilder {
        val pb = ProcessBuilder(buildProotArgs(guestCmd))
        pb.redirectErrorStream(true)
        val env = pb.environment()
        env.putAll(buildEnvMap())
        env.remove("LD_PRELOAD")
        return pb
    }
}
