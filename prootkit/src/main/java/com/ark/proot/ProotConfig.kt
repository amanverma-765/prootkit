package com.ark.proot

import java.io.File

/** Source for provisioning a Linux arm64 rootfs tarball into app filesDir. */
sealed interface RootfsSource {
    /**
     * Play Store-recommended mode: fetches a JSON manifest ([RootfsManifest]) and
     * performs a resumable `.part` download with SHA-256 verification.
     */
    data class Remote(val manifestUrl: String) : RootfsSource

    /** Bundles rootfs inside APK/AAB assets (supports both `.tar` and `.tar.gz`). */
    data class Asset(val assetPath: String) : RootfsSource

    /** Extracts from an existing local `.tar` or `.tar.gz` file. */
    data class LocalFile(val file: File) : RootfsSource

    /** Selects a [RootfsSource] based on the device's primary supported ABI (`arm64-v8a` or `x86_64`). */
    data class PerAbi(val sources: Map<String, RootfsSource>) : RootfsSource
}

data class RootfsManifest(
    val id: String,
    val distro: String,
    val version: String,
    val arch: String,
    val tarUrl: String,
    val sha256: String,
    val sizeBytes: Long = -1L
)

data class BindMount(
    val hostPath: File,
    val guestPath: String
)

sealed interface ProvisionState {
    data object Checking : ProvisionState
    data class Downloading(val bytesRead: Long, val totalBytes: Long) : ProvisionState
    data object Verifying : ProvisionState
    data object Extracting : ProvisionState
    data object Bootstrapping : ProvisionState
    data class Ready(val rootfsDir: File) : ProvisionState
}

data class CmdResult(
    val exitCode: Int,
    val output: String,
    val durationMs: Long
)

data class ProotConfig(
    val rootfsSource: RootfsSource,
    val distroId: String = "debian",
    val workspaceDir: File? = null,
    val extraBinds: List<BindMount> = emptyList(),
    /** Skip guest fsync/fdatasync via libfastio.so + dpkg force-unsafe-io (opt-out). */
    val fastIo: Boolean = true,
    /** Caps parallel jobs (MAKEFLAGS, npm_config_maxsockets) to stay under Android's 32-process cap. */
    val maxConcurrentJobs: Int = 4,
    val dnsServers: List<String> = listOf("8.8.8.8", "1.1.1.1"),
    val bootstrapPackages: List<String> = emptyList(),
    val extraEnv: Map<String, String> = emptyMap(),
    val sweepOrphansOnReady: Boolean = true
)
