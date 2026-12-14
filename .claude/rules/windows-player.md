---
paths:
  - "src-tauri/**"
---
# Windows Player Rules (SPEC §10; pending vote)
- Target: Tauri 2 (Rust) shell + libmpv, Windows 10/11 x64. Code under `src-tauri/src/{input,system,media}/`; Android rules (`player-core.md`, `media-engine.md`) stay Android-only.
- libmpv via FFI (`libmpv-2.dll` next to the exe); one `Mpv` handle owned by a single Rust thread, commands sent over a channel; never call mpv from the WebView thread.
- Embedding (`wid` child HWND vs render API) is an open risk (SPEC §5.2): spike first, decide with evidence.
- Win32 calls (`windows` crate) wrapped in safe fns; every `unsafe` block has a `// SAFETY:` line. No `unwrap()` on FFI results.
- Timer lock: `NtSetTimerResolution` is undocumented; resolve from `ntdll.dll` at runtime, fall back silently if missing, release on exit. Resolution is hardware-limited; log the value actually granted.
- Latency claims ("<30 ms seek") are targets: measure, log in `FEATURE_PROGRESS.md`, never assert untested.
- UI: zero animation (`transition:none; animation:none`), tokens from `tv-ui.md`; 44 px min target.
- Logs: redact `Authorization`, cookies, API keys → `[REDACTED]`; never log raw header values.
- Build: `cargo check 2>&1 | head -50` (in `src-tauri/`).
