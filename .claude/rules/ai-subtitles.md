---
paths:
  - "app/src/**/subs/**"
  - "app/src/main/cpp/nexus_whisper.cpp"
  - "src-tauri/src/subs*.rs"
---
# AI Subtitle Rules (SPEC §19, §21)
- Opt-in only; on-device whisper.cpp. Models are SHA-1 pinned; keep both platforms in step.
- Android: one native handle. Clear it before `nFree`; never call `nAbort` on a freed handle.
- A stopped run may still be finishing: it must not write state or temp files of its replacement.
- `cpp/whisper/` is vendored: do not edit it.
