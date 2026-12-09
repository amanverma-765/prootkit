# Glossary

- **ProotEngine**: The host-side runtime facade that provisions a Linux rootfs and launches isolated guest processes via `libproot.so`.
- **ProotSessionManager**: The process-scoped coordinator that owns, tracks, and cleans up active terminal and shell sessions across UI lifecycle changes.
- **ProotTerminalSession**: An interactive, PTY-backed guest session (`inputStream`, `outputStream`, window resize, signals, exit reaping) suitable for full-screen TUIs and interactive shells.
- **ProotShellSession**: A headless, pipe-backed persistent shell session optimized for deterministic programmatic command execution.
- **ProotTerminalView**: The Android `View` widget (wrapping Termux `TerminalView`) that renders VT100/ANSI output and forwards keyboard/touch input to a `ProotTerminalSession`.
- **ProotTerminal**: The Jetpack Compose wrapper around `ProotTerminalView` with state management and optional extra-keys bar integration.
