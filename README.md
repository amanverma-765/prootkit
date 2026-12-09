# Prootkit

A Play Store-compliant, multi-ABI (`arm64-v8a`, `x86_64`) **PRoot Linux SDK** for Android 10+ (`minSdk 29`, `targetSdk 35–37`). Run Debian/Ubuntu environments inside your Android app with headless command execution, persistent shells, process-scoped multi-session management, and an optional Termux-powered VT100/ANSI terminal UI.

---

## Modules

| Module | License | Purpose |
| :--- | :--- | :--- |
| **[`:prootkit`](prootkit/README.md)** | Apache-2.0 / GPL-2.0 (`libproot.so` subprocess) | Headless PRoot runtime: `ProotEngine`, `ProotSessionManager`, `ProotShellSession`, `ProotTerminalSession` (`libproot_pty.so`), `RootfsProvisioner`, `ProotForegroundService`, `ProotWakeGuard`, `ProotOrphanSweeper`. |
| **`:prootkit-terminal`** | GPL-3.0-or-later (`termux/terminal-view`) | Optional UI module providing Termux `TerminalEmulator` + `TerminalView` bridged to `libproot_pty.so`, `ProotTerminalController`, `ProotTerminalView`, Compose `ProotTerminal`, and `ProotExtraKeysBar`. |
| **`:app`** | Sample App | Jetpack Compose demo showcasing rootfs provisioning, persistent shells, multi-tab interactive terminals, and screen-off foreground service management. |

> **Why separate `:prootkit` and `:prootkit-terminal`?**  
> Headless apps and AI coding agents that only need `ProotEngine` / `ProotShellSession` can depend solely on `:prootkit` without pulling in UI dependencies or Termux's GPL-3.0 `TerminalView`.

---

## Quick Start

### 1. Add Dependencies

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(project(":prootkit"))

    // Optional: include if you want the default Termux TerminalView + Compose ProotTerminal
    implementation(project(":prootkit-terminal"))
}
```

### 2. Enable `useLegacyPackaging = true` (Android 10+ W^X)

Android 10+ forbids `execve()` from `filesDir`. Extracting `libproot.so` and `libproot-loader.so` to `nativeLibraryDir` keeps execution Play Store-compliant:

```kotlin
// app/build.gradle.kts
android {
    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}
```

### 3. Provision & Run Commands

```kotlin
val engine = ProotEngine(
    context = applicationContext,
    config = ProotConfig(
        rootfsSource = RootfsSource.PerAbi(
            mapOf(
                "arm64-v8a" to RootfsSource.Remote("https://example.com/debian-arm64.json"),
                "x86_64" to RootfsSource.Remote("https://example.com/debian-amd64.json")
            )
        ),
        distroId = "debian",
        workspaceDir = File(filesDir, "workspace"),
        fastIo = true,
        maxConcurrentJobs = 4
    )
)

// Download, verify SHA-256, extract atomically, and configure DNS + /etc/ld.so.preload
engine.ensureReady { state ->
    // Checking -> Downloading -> Verifying -> Extracting -> Bootstrapping -> Ready
}

// Persistent pipe-backed shell (reuses a single proot process)
val shell = engine.sessions.getOrCreateShell()
val result = shell.exec("uname -a && git --version", timeoutMs = 10_000L)
println("exit=${result.exitCode}, output=${result.output}")
```

### 4. Multi-Session Terminal UI (`:prootkit-terminal`)

```kotlin
// Process-scoped sessions survive rotation and tab switches
val managed = engine.sessions.createTerminal(title = "Shell 1")
val terminals by engine.sessions.terminals.collectAsState()
val activeId by engine.sessions.activeTerminalId.collectAsState()
val active = terminals.firstOrNull { it.id == activeId }

if (active != null) {
    ProotTerminal(
        session = active.session,
        sessionId = active.id,
        controller = terminalController,
        modifier = Modifier.fillMaxSize(),
        showExtraKeys = true // Termux-style 2-row helper bar (ESC, TAB, CTRL, ALT, arrows)
    )
}
```

---

## Play Store & Modern Android Compliance

- **Android 10+ (`minSdk 29`, `targetSdk 37`):** Uses `useLegacyPackaging = true` for W^X-compliant `execve()` from `nativeLibraryDir`.
- **16 KB Page Size:** `libproot.so`, `libproot-loader.so`, `libfastio.so`, and `libproot_pty.so` are compiled and verified with `0x4000` (16 KB) `PT_LOAD` alignment for both `arm64-v8a` and `x86_64`.
- **Backup Exclusions:** Sample [backup_rules.xml](app/src/main/res/xml/backup_rules.xml) and [data_extraction_rules.xml](app/src/main/res/xml/data_extraction_rules.xml) exclude `proot/` and `workspace/` so rootfs files never exceed Android Auto Backup's 25 MB quota.
- **Foreground Service (`specialUse`):** [ProotForegroundService](prootkit/src/main/java/com/ark/proot/ProotForegroundService.kt) uses `START_NOT_STICKY` and `ProotWakeGuard` (`WakeLock` + `WifiLock`) for screen-off sessions. Remember to submit the Play Console `FOREGROUND_SERVICE_SPECIAL_USE` declaration if distributing on Google Play.
- **Open-Source Compliance:** See [prootkit/THIRD_PARTY_NOTICES.md](prootkit/THIRD_PARTY_NOTICES.md) (GPL-2.0 for `termux/proot`, LGPL-3.0 for `talloc`) and [prootkit-terminal/THIRD_PARTY_NOTICES.md](prootkit-terminal/THIRD_PARTY_NOTICES.md) (GPL-3.0 for Termux `terminal-view`).

---

## Build & Verify

```bash
# Verify 16 KB ELF alignment and rebuild libfastio.so
./prootkit/scripts/build_proot_ndk.sh

# Build release AARs, debug APK, and run unit tests
./gradlew :prootkit:assembleRelease :prootkit-terminal:assembleRelease :app:assembleDebug test
```
