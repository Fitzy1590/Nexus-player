---
paths:
  - "app/src/**/diag/**"
  - "src-tauri/src/diag.rs"
---
# Diagnostics & Redaction Rules
- Logging is off by default; the message closure must not run when off.
- Everything exported, uploaded or crash-logged goes through `Redactor.redact` (Android) / `diag::redact` (Windows). A new secret shape needs a failing test first, on both platforms if it applies.
- The GitHub upload posts an issue to the private `nexus-diagnostics` repo: never add fields to the state without checking they are redacted.
- Credential stores (`nexus_gh`, `cast` prefs) stay out of backup (`res/xml/backup_rules.xml`, `data_extraction_rules.xml`); add any new one there.
