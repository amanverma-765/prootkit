package com.ark.proot

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.system.Os
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal class RootfsProvisioner(
    private val context: Context,
    private val config: ProotConfig
) {
    val hostAbi: String = resolveHostAbi()
    val nativeDir = File(context.applicationInfo.nativeLibraryDir)
    val prootBin = File(nativeDir, "libproot.so")
    val prootLoader = File(nativeDir, "libproot-loader.so")
    val baseDir = File(context.filesDir, "proot/${config.distroId}")
    val rootfsDir = File(baseDir, "rootfs")
    val tmpDir = File(baseDir, "tmp")
    val shmDir = File(baseDir, "shm")
    val procFakesDir = File(baseDir, "proc_fakes")
    val resolvFile = File(baseDir, "resolv.conf")
    val hostsFile = File(baseDir, "hosts")
    private val readyMarker = File(rootfsDir, ".proot_ready")

    fun preflight() {
        check(hostAbi == "arm64-v8a" || hostAbi == "x86_64") {
            "Unsupported device ABI (${Build.SUPPORTED_ABIS.joinToString()}). prootkit supports arm64-v8a and x86_64."
        }
        check(prootBin.isFile) {
            "Missing ${prootBin.absolutePath}. Ensure android.packaging.jniLibs.useLegacyPackaging = true " +
                "(extractNativeLibs=\"true\") in the host app's build.gradle.kts."
        }
        check(prootLoader.isFile) {
            "Missing ${prootLoader.absolutePath}. Ensure arm64-v8a jniLibs are packaged with useLegacyPackaging = true."
        }
    }

    fun isReady(): Boolean = readyMarker.exists() && File(rootfsDir, "bin/sh").exists()

    fun procFakeBinds(): List<Pair<File, String>> {
        val fakes = mapOf(
            "loadavg" to "0.00 0.00 0.00 1/1 1\n",
            "stat" to "cpu  0 0 0 0 0 0 0 0 0 0\ncpu0 0 0 0 0 0 0 0 0 0\nintr 0\nctxt 0\nbtime 1700000000\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n",
            "uptime" to "100.00 100.00\n",
            "version" to "Linux version 6.1.0-android-proot (proot@android) #1 SMP PREEMPT\n",
            "vmstat" to "nr_free_pages 100000\n",
            "cap_last_cap" to "40\n"
        )
        procFakesDir.mkdirs()
        val binds = mutableListOf<Pair<File, String>>()
        for ((name, fallback) in fakes) {
            if (!File("/proc/$name").canRead()) {
                val fakeFile = File(procFakesDir, name)
                if (!fakeFile.isFile) fakeFile.writeText(fallback)
                binds.add(fakeFile to "/proc/$name")
            }
        }
        return binds
    }

    fun provision(
        forceReextract: Boolean = false,
        onProgress: (ProvisionState) -> Unit = {},
        bootstrapExec: (String) -> CmdResult
    ): File {
        preflight()
        onProgress(ProvisionState.Checking)
        baseDir.mkdirs()
        cleanTmpDir()
        shmDir.mkdirs()
        procFakesDir.mkdirs()

        if (forceReextract && rootfsDir.exists()) {
            rootfsDir.deleteRecursively()
        }

        if (!isReady()) {
            if (rootfsDir.exists()) rootfsDir.deleteRecursively()
            val stagingDir = File(baseDir, "rootfs.staging").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            when (val src = resolveRootfsSource(config.rootfsSource)) {
                is RootfsSource.Remote -> provisionRemote(src, stagingDir, onProgress)
                is RootfsSource.Asset -> provisionAsset(src, stagingDir, onProgress)
                is RootfsSource.LocalFile -> provisionLocalFile(src, stagingDir, onProgress)
                is RootfsSource.PerAbi -> error("Unreachable nested PerAbi")
            }
            check(stagingDir.renameTo(rootfsDir)) {
                "Failed to promote staging rootfs to ${rootfsDir.absolutePath}"
            }

            onProgress(ProvisionState.Bootstrapping)
            configureGuestRootfs()

            if (config.bootstrapPackages.isNotEmpty()) {
                val pkgs = config.bootstrapPackages.joinToString(" ")
                val res = bootstrapExec(
                    "apt-get update -qq && apt-get install -y --no-install-recommends $pkgs && rm -rf /var/lib/apt/lists/*"
                )
                check(res.exitCode == 0) {
                    "Bootstrap packages failed (rc=${res.exitCode}): ${res.output.takeLast(500)}"
                }
            }

            readyMarker.writeText("ok\n")
        } else {
            // Re-sync host-side config (DNS, fastIo toggle) on every launch
            configureGuestRootfs()
        }

        onProgress(ProvisionState.Ready(rootfsDir))
        return rootfsDir
    }

    private fun cleanTmpDir() {
        tmpDir.mkdirs()
        tmpDir.listFiles()?.forEach { f ->
            if (f.name.startsWith("proot-") || f.name.startsWith("prooted-")) {
                f.deleteRecursively()
            }
        }
    }

    private fun provisionRemote(src: RootfsSource.Remote, destDir: File, onProgress: (ProvisionState) -> Unit) {
        val manifestJson = fetchText(src.manifestUrl)
        val obj = JSONObject(manifestJson)
        val manifest = RootfsManifest(
            id = obj.getString("id"),
            distro = obj.optString("distro", config.distroId),
            version = obj.optString("version", ""),
            arch = obj.optString("arch", if (hostAbi == "x86_64") "amd64" else "arm64"),
            tarUrl = obj.getString("tarUrl"),
            sha256 = obj.getString("sha256").lowercase(),
            sizeBytes = obj.optLong("sizeBytes", -1L)
        )
        check(isCompatibleArch(manifest.arch)) {
            "Rootfs manifest arch '${manifest.arch}' is incompatible with host ABI '$hostAbi'"
        }

        val cacheTar = File(baseDir, "${manifest.id}.tar.gz")
        val partFile = File(baseDir, "${manifest.id}.tar.gz.part")
        val shaFile = File(baseDir, "${manifest.id}.sha256")

        if (!(cacheTar.isFile && shaFile.isFile && shaFile.readText().trim() == manifest.sha256)) {
            downloadResumable(manifest.tarUrl, partFile, manifest.sizeBytes, onProgress)
            onProgress(ProvisionState.Verifying)
            val actualSha = sha256(partFile)
            if (actualSha != manifest.sha256) {
                partFile.delete()
                throw IllegalStateException("Rootfs SHA-256 mismatch: expected=${manifest.sha256}, actual=$actualSha")
            }
            if (cacheTar.exists()) cacheTar.delete()
            check(partFile.renameTo(cacheTar)) { "Failed to rename ${partFile.name} -> ${cacheTar.name}" }
            shaFile.writeText(manifest.sha256)
        }

        onProgress(ProvisionState.Extracting)
        FileInputStream(cacheTar).use { fis ->
            TarExtractor.extract(fis, destDir, isGzip = isGzipMagic(cacheTar))
        }
    }

    private fun provisionAsset(src: RootfsSource.Asset, destDir: File, onProgress: (ProvisionState) -> Unit) {
        onProgress(ProvisionState.Extracting)
        val path = src.assetPath.trimStart('/')
        // aapt2 strips `.gz` from compressed assets, so try uncompressed `.tar` if `.tar.gz` is missing
        try {
            context.assets.open(path).use { ins ->
                TarExtractor.extract(ins, destDir, isGzip = path.endsWith(".gz") || path.endsWith(".tgz"))
            }
        } catch (e: FileNotFoundException) {
            if (path.endsWith(".gz")) {
                val stripped = path.removeSuffix(".gz")
                context.assets.open(stripped).use { ins ->
                    TarExtractor.extract(ins, destDir, isGzip = false)
                }
            } else {
                throw e
            }
        }
    }

    private fun provisionLocalFile(src: RootfsSource.LocalFile, destDir: File, onProgress: (ProvisionState) -> Unit) {
        require(src.file.isFile) { "Local rootfs file not found: ${src.file.absolutePath}" }
        onProgress(ProvisionState.Extracting)
        FileInputStream(src.file).use { fis ->
            TarExtractor.extract(fis, destDir, isGzip = isGzipMagic(src.file))
        }
    }

    private fun resolveDnsServers(): List<String> {
        val detected = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val net = cm?.activeNetwork
            val props = if (net != null) cm.getLinkProperties(net) else null
            props?.dnsServers?.mapNotNull { it.hostAddress?.substringBefore('%') }.orEmpty()
        }.getOrDefault(emptyList())
        return detected.ifEmpty { config.dnsServers }
    }

    private fun configureGuestRootfs() {
        resolvFile.writeText(resolveDnsServers().joinToString("\n") { "nameserver $it" } + "\n")
        hostsFile.writeText("127.0.0.1 localhost\n::1 localhost\n")

        val aptConfDir = File(rootfsDir, "etc/apt/apt.conf.d").apply { mkdirs() }
        File(aptConfDir, "00proot").writeText("APT::Sandbox::User \"root\";\n")

        val dpkgConf = File(rootfsDir, "etc/dpkg/dpkg.cfg.d/00proot")
        val ldPreload = File(rootfsDir, "etc/ld.so.preload")
        val legacyFastIoProfile = File(rootfsDir, "etc/profile.d/00proot-fastio.sh")
        if (legacyFastIoProfile.exists()) legacyFastIoProfile.delete()

        if (config.fastIo) {
            dpkgConf.parentFile?.mkdirs()
            dpkgConf.writeText("force-unsafe-io\n")
            val fastIo = File(rootfsDir, "usr/local/lib/libfastio.so")
            fastIo.parentFile?.mkdirs()
            if (!fastIo.isFile) {
                openFastIoAsset().use { ins ->
                    FileOutputStream(fastIo).use { outs -> ins.copyTo(outs) }
                }
                try { Os.chmod(fastIo.absolutePath, 493) } catch (_: Throwable) {}
            }
            ldPreload.parentFile?.mkdirs()
            ldPreload.writeText("/usr/local/lib/libfastio.so\n")
        } else {
            if (dpkgConf.exists()) dpkgConf.delete()
            if (ldPreload.exists()) ldPreload.delete()
        }

        val sudoShim = File(rootfsDir, "usr/local/bin/sudo")
        sudoShim.parentFile?.mkdirs()
        if (!sudoShim.exists()) {
            sudoShim.writeText("#!/bin/sh\nexec \"$@\"\n")
            try { Os.chmod(sudoShim.absolutePath, 493) } catch (_: Throwable) {}
        }

        File(rootfsDir, "root").mkdirs()
        File(rootfsDir, "tmp").apply {
            mkdirs()
            try { Os.chmod(absolutePath, 511) } catch (_: Throwable) {}
        }
        config.workspaceDir?.let { ws ->
            ws.mkdirs()
            File(rootfsDir, "workspace").mkdirs()
        }
    }

    private fun fetchText(urlStr: String): String {
        require(urlStr.startsWith("https://", ignoreCase = true)) {
            "Only HTTPS URLs are allowed for remote rootfs manifests: $urlStr"
        }
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code fetching $urlStr")
            return conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadResumable(
        urlStr: String,
        partFile: File,
        expectedTotal: Long,
        onProgress: (ProvisionState) -> Unit
    ) {
        require(urlStr.startsWith("https://", ignoreCase = true)) {
            "Only HTTPS URLs are allowed for remote rootfs downloads: $urlStr"
        }
        var existing = if (partFile.isFile) partFile.length() else 0L
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val code = conn.responseCode
            val append = (code == HttpURLConnection.HTTP_PARTIAL)
            if (!append) existing = 0L
            if (code !in listOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) {
                throw IllegalStateException("HTTP $code downloading $urlStr")
            }
            val contentLen = conn.contentLengthLong
            val total = when {
                append && contentLen > 0 -> existing + contentLen
                contentLen > 0 -> contentLen
                else -> expectedTotal
            }
            var bytesRead = existing
            onProgress(ProvisionState.Downloading(bytesRead, total))

            val buf = ByteArray(65536)
            conn.inputStream.use { ins ->
                FileOutputStream(partFile, append).use { fos ->
                    var lastEmit = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        bytesRead += n
                        if (bytesRead - lastEmit >= 256 * 1024) {
                            lastEmit = bytesRead
                            onProgress(ProvisionState.Downloading(bytesRead, total))
                        }
                    }
                }
            }
            onProgress(ProvisionState.Downloading(bytesRead, total))
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun resolveHostAbi(): String =
        Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" } ?: "unsupported"

    private fun resolveRootfsSource(src: RootfsSource): RootfsSource {
        var cur = src
        while (cur is RootfsSource.PerAbi) {
            cur = cur.sources[hostAbi]
                ?: throw IllegalStateException("No rootfs source configured for ABI '$hostAbi'")
        }
        return cur
    }

    private fun isCompatibleArch(arch: String): Boolean {
        val norm = arch.lowercase()
        return when (hostAbi) {
            "arm64-v8a" -> norm == "arm64" || norm == "aarch64" || norm == "arm64-v8a"
            "x86_64" -> norm == "amd64" || norm == "x86_64" || norm == "x64"
            else -> false
        }
    }

    private fun openFastIoAsset() = try {
        context.assets.open("proot/$hostAbi/libfastio.so")
    } catch (e: FileNotFoundException) {
        if (hostAbi == "arm64-v8a") context.assets.open("proot/libfastio.so") else throw e
    }

    private fun isGzipMagic(file: File): Boolean {
        val hdr = ByteArray(2)
        FileInputStream(file).use { fis ->
            if (fis.read(hdr) < 2) return false
        }
        return hdr[0] == 0x1F.toByte() && hdr[1] == 0x8B.toByte()
    }
}
