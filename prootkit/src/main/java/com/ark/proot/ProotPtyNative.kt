package com.ark.proot

internal object ProotPtyNative {
    init {
        System.loadLibrary("proot_pty")
    }

    external fun createSubprocess(
        cmd: String,
        cwd: String?,
        argv: Array<String>,
        envp: Array<String>,
        rows: Int,
        cols: Int
    ): IntArray?

    external fun setWindowSize(fd: Int, rows: Int, cols: Int)

    external fun waitFor(pid: Int): Int

    external fun killProcess(pid: Int, sig: Int)
}
