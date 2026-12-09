package com.ark.proot

import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File

/**
 * UID-scoped sweeper that terminates orphaned `libproot.so` processes (e.g. PPid == 1
 * left behind after an app crash or process kill) without touching active sessions.
 */
object ProotOrphanSweeper {
    private const val TAG = "ProotOrphanSweeper"

    fun sweep(activePids: Set<Int> = emptySet()): Int {
        val myUid = Process.myUid()
        val myPid = Process.myPid()
        var killed = 0
        val procDir = File("/proc")
        val entries = procDir.listFiles() ?: return 0

        for (entry in entries) {
            val pid = entry.name.toIntOrNull() ?: continue
            if (pid == myPid || pid in activePids) continue

            try {
                val statusFile = File(entry, "status")
                val cmdlineFile = File(entry, "cmdline")
                if (!statusFile.canRead() || !cmdlineFile.canRead()) continue

                val statusText = statusFile.readText()
                val uid = parseStatusField(statusText, "Uid:")?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
                if (uid != myUid) continue

                val ppid = parseStatusField(statusText, "PPid:")?.toIntOrNull() ?: -1
                if (ppid != 1) continue

                val cmdline = cmdlineFile.readBytes()
                val firstArgEnd = cmdline.indexOf(0.toByte()).let { if (it < 0) cmdline.size else it }
                val exe = String(cmdline, 0, firstArgEnd, Charsets.UTF_8)
                if (exe.endsWith("libproot.so")) {
                    Log.i(TAG, "Sweeping orphan libproot.so pid=$pid")
                    try {
                        Os.kill(pid, OsConstants.SIGTERM)
                        Thread.sleep(50)
                    } catch (_: Throwable) {}
                    if (entry.exists()) {
                        Process.killProcess(pid)
                    }
                    killed++
                }
            } catch (_: Throwable) {
            }
        }
        return killed
    }

    private fun parseStatusField(text: String, prefix: String): String? {
        for (line in text.lineSequence()) {
            if (line.startsWith(prefix)) {
                return line.substring(prefix.length).trim()
            }
        }
        return null
    }
}
