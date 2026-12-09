# Third-Party Notices (`:prootkit`)

## 1. PRoot (`libproot.so`, `libproot-loader.so`)
- **Upstream:** `termux/proot` (fork of `proot-me/proot`)
- **License:** GNU General Public License v2.0 or later (`GPL-2.0-or-later`)
- **Play Store Compliance Note:** `:prootkit` invokes `libproot.so` as a separate process via `execve()` (`ProcessBuilder` / `fork+execve`), so your Kotlin/Java host application is not a derivative work under GPL-2.0. However, distributing `libproot.so` and `libproot-loader.so` inside an APK/AAB requires complying with **GPL-2.0 Section 3** (provide or offer exact corresponding source code and build instructions, e.g. via `scripts/build_proot_ndk.sh` + your app's open-source/about screen or release page).

## 2. talloc (statically linked into `libproot.so`)
- **Upstream:** Samba `talloc`
- **License:** GNU Lesser General Public License v3.0 or later (`LGPL-3.0-or-later`), compatible with `GPL-2.0-or-later`.

## 3. `libfastio.so`
- Minimal guest-side `LD_PRELOAD` shim (`fsync`/`fdatasync`/`sync`/`syncfs` no-op for `aarch64-linux-gnu`), built from `scripts/build_proot_ndk.sh`.
