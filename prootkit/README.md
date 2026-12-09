# `:prootkit` — PRoot Linux SDK for Android (`arm64-v8a`, `x86_64`)

A headless, Play Store-compliant Android Library (`com.ark.proot`) for running Debian/Ubuntu Linux environments on **Android 10+ (`minSdk 29`, `targetSdk 35–37`)**.

---

## Key Capabilities

- **Multi-ABI & 16 KB Aligned:** Bundles `arm64-v8a` and `x86_64` `libproot.so`, `libproot-loader.so`, `libfastio.so`, and `libproot_pty.so` with `0x4000` (16 KB) `PT_LOAD` alignment.
- **Safe Rootfs Provisioning:** Supports `Remote` (HTTPS-only, resumable `.part` downloads + SHA-256 verification), `Asset`, `LocalFile`, and `PerAbi` sources with atomic staging extraction.
- **Android-Hardened PRoot Environment:**
  - Dynamic host DNS detection via `ConnectivityManager` (with fallback to `ProotConfig.dnsServers`).
  - Synthetic `/proc` fallbacks (`loadavg`, `stat`, `uptime`, `version`, `vmstat`, `cap_last_cap`) when SELinux blocks host `/proc/*`.
  - Separate `PROOT_TMP_DIR` and `/dev/shm`, `/proc/self/fd -> /dev/fd` bind, and `LANG=C.UTF-8` / `LC_ALL=C.UTF-8`.
  - Guest `fastIo` via `/etc/ld.so.preload` (`libfastio.so`) + `dpkg` `force-unsafe-io`.
- **Process-Scoped Session Management:** `ProotSessionManager` (`engine.sessions`) tracks multiple interactive PTY sessions (`StateFlow`) and persistent pipe-backed shells across Activity rotations.
- **Clean Lifecycle & Orphan Sweeping:** Reaps closed PTY children (`waitpid`), closes inherited JVM/ART FDs before `execve()`, and gracefully sweeps orphaned `libproot.so` processes (`SIGTERM` -> `SIGKILL`).

---

## Gradle Setup

```kotlin
// app/build.gradle.kts
android {
    defaultConfig {
        minSdk = 29
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true // Required on Android 10+ so libproot.so extracts to nativeLibraryDir
        }
    }
}

dependencies {
    implementation(project(":prootkit"))
}
```

---

## SDK API Examples

### 1. Configure & Provision `ProotEngine`

```kotlin
val engine = ProotEngine(
    context = applicationContext,
    config = ProotConfig(
        rootfsSource = RootfsSource.PerAbi(
            mapOf(
                "arm64-v8a" to RootfsSource.Remote("https://cdn.example.com/debian-arm64.json"),
                "x86_64" to RootfsSource.Remote("https://cdn.example.com/debian-amd64.json")
            )
        ),
        distroId = "debian",
        workspaceDir = File(filesDir, "workspace"),
        extraBinds = listOf(BindMount(File(filesDir, "cache"), "/mnt/cache")),
        fastIo = true,
        maxConcurrentJobs = 4,
        bootstrapPackages = listOf("git", "curl", "ca-certificates")
    )
)

if (!engine.isReady()) {
    engine.ensureReady { state ->
        when (state) {
            ProvisionState.Checking -> Unit
            is ProvisionState.Downloading -> println("${state.bytesRead}/${state.totalBytes}")
            ProvisionState.Verifying -> println("Verifying SHA-256...")
            ProvisionState.Extracting -> println("Extracting rootfs...")
            ProvisionState.Bootstrapping -> println("Configuring guest...")
            is ProvisionState.Ready -> println("Ready on ${engine.hostAbi}: ${state.rootfsDir}")
        }
    }
}
```

### 2. Programmatic Command Execution (`ProotShellSession`)

Use `ProotShellSession` for fast, deterministic tool calls without paying `proot` cold-start overhead on every command:

```kotlin
// Option A: Managed persistent shell via ProotSessionManager
val shell = engine.sessions.getOrCreateShell("agent")
val gitStatus = shell.exec("git status --short", timeoutMs = 15_000L)

// Option B: Scoped shell
engine.openShell().use { sh ->
    val res = sh.exec("python3 --version")
    println("rc=${res.exitCode} (${res.durationMs} ms): ${res.output}")
}

// Option C: One-shot command
val oneShot = engine.exec("uname -m", timeoutMs = 5_000L)
```

### 3. Multi-Session PTY Management (`ProotSessionManager`)

`engine.sessions` manages multiple interactive PTY sessions with `StateFlow` state:

```kotlin
val sessions = engine.sessions

// Create & switch interactive PTY sessions
val s1 = sessions.createTerminal(title = "Main", rows = 32, cols = 100)
val s2 = sessions.createTerminal(title = "Server", command = listOf("/bin/bash", "-lc", "htop"))
sessions.selectTerminal(s1.id)
sessions.renameTerminal(s1.id, "Workspace")

// Interact with raw PTY streams or pass to :prootkit-terminal's ProotTerminal
s1.session.outputStream.write("ls -la /workspace\n".toByteArray())
s1.session.outputStream.flush()
s1.session.resize(rows = 40, cols = 120)
s1.session.sendSignal(2) // SIGINT

// Close individual or all sessions
sessions.closeTerminal(s2.id)
engine.shutdownAll()
```

### 4. Screen-Off Execution (`ProotForegroundService` & `ProotWakeGuard`)

```kotlin
// Request Android 13+ notification permission in your Activity
ProotWakeGuard.requestNotificationPermissionIfNeeded(activity)

// Option A: Let ProotSessionManager start/stop ProotForegroundService automatically
engine.sessions.autoManageForegroundService = true

// Option B: Toggle ProotForegroundService explicitly
engine.sessions.syncForegroundService(
    enable = true,
    title = "Linux Runtime Active",
    text = "Running background build"
)
```

---

## Remote Manifest JSON Format (`RootfsSource.Remote`)

`RootfsSource.Remote` requires `https://` URLs and validates `arch` against the device's `hostAbi` (`arm64`/`aarch64` for `arm64-v8a`, `amd64`/`x86_64` for `x86_64`):

```json
{
  "id": "debian-trixie-arm64-20261209",
  "distro": "debian",
  "version": "13-trixie-slim",
  "arch": "arm64",
  "tarUrl": "https://cdn.example.com/debian-13-arm64.tar.gz",
  "sha256": "<64-hex-sha256>",
  "sizeBytes": 30400000
}
```

---

## Third-Party Notices

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for GPL-2.0 (`termux/proot`) and LGPL-3.0 (`talloc`) source-offer details, and [scripts/build_proot_ndk.sh](scripts/build_proot_ndk.sh) for pinned reproducible NDK builds.
