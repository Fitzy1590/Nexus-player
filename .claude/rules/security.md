---
paths:
  - "app/src/main/AndroidManifest.xml"
  - "app/src/**/intent/**"
  - "app/src/**/share/**"
  - "app/src/**/cast/**"
  - "app/src/**/update/**"
  - "app/src/**/MainActivity.kt"
  - "src-tauri/src/torrent/**"
---
# Security rules
- Exported activities treat every URI, header and subtitle extra as untrusted: `IntentParser` scheme allowlist and header checks.
- Cast socket accepts no command before `Pairing` succeeds.
- Updates come over HTTPS from this repository only.
- Logging and redaction: `diagnostics.md`. Trust boundaries: `ARCHITECTURE.md`.
