# `:prootkit` — Play Store-Compliant PRoot SDK for Android (`arm64-v8a`)

Standalone Android Library Gradle module providing a fast, screen-off-capable Debian/Ubuntu Linux environment via `PRoot` (`PROOT_LOADER`), compatible with Google Play (`targetSdk 35–37`, 16 KB page-size aligned).

## Quick Integration

1. **Include `:prootkit` in `settings.gradle.kts` and `app/build.gradle.kts`:**
   ```kotlin
   dependencies {
       implementation(project(":prootkit"))
   }
   ```
2. **Enable `useLegacyPackaging = true` in your app's `build.gradle.kts`** (required so `libproot.so` and `libproot-loader.so` extract to `nativeLibraryDir` for Android 10+ `W^X`):
   ```kotlin
   android {
       packaging {
           jniLibs {
               useLegacyPackaging = true
           }
       }
   }
   ```
3. **Use `ProotEngine`:**
   ```kotlin
   val engine = ProotEngine(
       context = applicationContext,
       config = ProotConfig(
           rootfsSource = RootfsSource.Remote("https://example.com/debian-trixie-arm64.json"),
           distroId = "debian",
           workspaceDir = File(filesDir, "workspace"),
           fastIo = true, // libfastio.so + dpkg force-unsafe-io
           maxConcurrentJobs = 4 // Phantom Process Killer guardrail
       )
   )

   engine.ensureReady { state -> /* Checking / Downloading / Verifying / Extracting / Ready */ }

   // 1) Programmatic tool execution (git, rg, node, npm, apt):
   engine.openShell().use { shell ->
       val res = shell.exec("git status --short")
   }

   // 2) Interactive PTY session (vim, claude, codex, bash -i):
   val term = engine.openTerminal(rows = 32, cols = 100)
   ```

## Rootfs Manifest JSON Format (`RootfsSource.Remote`)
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
To use **Ubuntu 24.04 LTS (`noble`)**, point `RootfsSource.Remote` (or `Asset`/`LocalFile`) at an Ubuntu `arm64` rootfs tarball and set `distroId = "ubuntu"`.

## Play Store & Screen-Off Checklist
- Request `POST_NOTIFICATIONS` on Android 13+ (`ProotWakeGuard.requestNotificationPermissionIfNeeded(activity)`).
- Use `ProotForegroundService` or hold `ProotWakeGuard` inside your app's own `specialUse` Foreground Service.
- Keep `THIRD_PARTY_NOTICES.md` / GPL-2.0 source offer accessible for `libproot.so` + `libproot-loader.so`.
