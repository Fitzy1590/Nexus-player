---
paths:
  - "app/src/**/share/**"
  - "app/src/**/update/**"
  - "src-tauri/src/update.rs"
---
# Share & Update Rules (SPEC §25)
- Shared text is untrusted: http/https/content/file only, through `ShareLink` / `IntentParser`.
- Updates: assets from this repository only. Windows refuses to install without a matching SHA-256.
- Cutting a release needs the owner's go-ahead (`RELEASING.md`).
