# Wayfinder Map: Default Terminal View & Session Management SDK

- **Label:** `wayfinder:map`
- **Status:** Completed

## Destination

Ship a Play Store-compliant, multi-ABI (`arm64-v8a`, `x86_64`) `:prootkit-terminal` UI module (Termux `TerminalView` + `TerminalEmulator` bridged to `libproot_pty.so`, Compose `ProotTerminal`, and `ProotExtraKeysBar`), a process-scoped `ProotSessionManager` SDK API in `:prootkit`, and a multi-session interactive terminal demo in `:app`.

## Notes

- Target Android 10+ (`minSdk 29`, `targetSdk 37`), `arm64-v8a` + `x86_64`.
- `:prootkit` remains UI-free; `:prootkit-terminal` (`GPL-3.0-or-later` due to Termux `terminal-view` / `terminal-emulator`) depends on `:prootkit`.
- Single native PTY implementation: `libproot_pty.so` (`proot_pty.c`) — do not vendor Termux `termux.c` / `JNI.java`.
- Consult [GLOSSARY.md](../../GLOSSARY.md) for canonical domain terms.

## Decisions so far

- **Module packaging**: Separate `:prootkit-terminal` module depending on `:prootkit` so headless apps stay UI-free and avoid GPL-3.0 UI dependencies.
- **Native PTY unification**: Bridge Termux `TerminalEmulator` directly to `ProotTerminalSession` / `libproot_pty.so` instead of duplicating `termux.c`.
- **Session management SDK API**: Add process-scoped `ProotSessionManager` (`engine.sessions`) with `StateFlow` session/active-session state, lifecycle survival, and optional foreground-service sync.
- **Default terminal UI**: Provide `ProotTerminalView` (View), `ProotTerminal` (Compose), and `ProotExtraKeysBar` (`ESC`, `TAB`, `CTRL`, `ALT`, arrows) in `:prootkit-terminal`.
- **Demo app scope**: Build a multi-session interactive terminal demo in `:app` alongside quick shell/provisioning controls.

## Frontier Tickets

1. **`[wayfinder:task]` Add `ProotSessionManager` & `ProotTerminalSession` stream/title/bell hooks in `:prootkit`**
   - *Question / Scope:* Design and implement `ProotSessionManager` (`engine.sessions`) with `StateFlow<List<TerminalSessionEntry>>`, `activeSessionId`, `createTerminal(...)`, `selectSession(...)`, `renameSession(...)`, `closeSession(...)`, `closeAll()`, and clean `ProotForegroundService` sync.
2. **`[wayfinder:task]` Create `:prootkit-terminal` module with Termux `TerminalEmulator` + `TerminalView` bridged to `ProotTerminalSession`**
   - *Question / Scope:* Vendor `com.termux.terminal` (excluding `JNI.java`) and `com.termux.view`, adapt `TerminalSession` / bridge to `ProotTerminalSession` (`inputStream`, `outputStream`, `resize`, `sendSignal`, `waitFor`), add `THIRD_PARTY_NOTICES.md` GPL-3.0 notice, and expose `ProotTerminalView`, `ProotTerminal`, and `ProotExtraKeysBar`.
   - *Blocked by:* Ticket 1.
3. **`[wayfinder:task]` Build multi-session terminal demo in `:app`**
   - *Question / Scope:* Wire `:prootkit-terminal` and `engine.sessions` into `:app` (`ProotDemoController`, tab/session switcher, `ProotTerminal`, `ProotExtraKeysBar`, font zoom, Ctrl-C, foreground service toggle) and verify `:prootkit:assembleRelease`, `:prootkit-terminal:assembleRelease`, `:app:assembleDebug`, and `test`.
   - *Blocked by:* Ticket 2.

## Not yet specified

- Optional persistence/scrollback serialization across full OS process kills (out of scope for in-process `ProotSessionManager`, unless requested later).

## Out of scope

- Replacing `libproot_pty.so` with Termux `libtermux.so` (`termux.c`).
- Bundling Termux UI directly inside `:prootkit`.
