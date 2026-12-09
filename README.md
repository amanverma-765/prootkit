# Prootkit

Play Store-compliant, standalone PRoot Linux SDK for Android (`arm64-v8a`).

## Modules

- [`:prootkit`](prootkit/README.md) — Reusable Android Library module (`com.ark.proot`) providing `ProotEngine`, persistent pipe-backed `ProotShellSession`, interactive PTY-backed `ProotTerminalSession` (`libproot_pty.so` JNI), `RootfsProvisioner` (`Remote` resumable + SHA-256, `Asset`, `LocalFile`), `ProotForegroundService`, `ProotWakeGuard`, and `ProotOrphanSweeper`.
- [`:app`](app/src/main/java/com/ark/prootkit/MainActivity.kt) — Jetpack Compose example app demonstrating rootfs provisioning, persistent shell execution, interactive PTY sessions, and screen-off foreground service management.

## Requirements & Play Store Compliance

- **ABI:** `arm64-v8a` (`16 KB` page-size aligned ELFs: `libproot.so`, `libproot-loader.so`, `libfastio.so`, `libproot_pty.so`).
- **W^X (`targetSdk 29+`):** Host apps must set `android.packaging.jniLibs.useLegacyPackaging = true` so `libproot.so` and `libproot-loader.so` extract to `nativeLibraryDir`.
- **Foreground Service:** Uses `specialUse` foreground service type + `POST_NOTIFICATIONS` helper for Android 13+.
- **Licensing:** See [prootkit/THIRD_PARTY_NOTICES.md](prootkit/THIRD_PARTY_NOTICES.md) for GPL-2.0-or-later (`termux/proot`) and LGPL-3.0-or-later (`talloc`) compliance notes.

## Quick Build

```bash
./gradlew :prootkit:assembleRelease :app:assembleDebug test
```
