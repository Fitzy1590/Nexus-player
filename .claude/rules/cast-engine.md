---
paths:
  - "app/src/**/cast/**"
  - "app/src/**/service/ShieldCastDaemon.kt"
---
# Cast Engine Rules (SPEC §24)
- Option B: phone sends a lightweight JSON command; TV fetches and decodes the stream itself. It proxies nothing. Exception (SPEC §39): a `content:`/`file:` video is served by the phone's `FileShare` (HTTP, random token path, only while that cast lasts, `CastShareService` keeps it alive).
- Transport: Ktor WebSocket server in `ShieldCastDaemon` (foreground service on TV), port `8942`. Pin the Ktor version and engine (CIO) after checking current docs; do not guess.
- Messages (JSON, `action` field): `CAST_PLAY` (`stream_url`, `title`, `headers`, `start_position_ms`, `audio_track_id`, `subtitles`), `SEEK` (`position_ms`), `PLAY`/`PAUSE`, `VOLUME` (`delta` or `level`), `HEARTBEAT` (TV→phone, 1 s: `position_ms`, `duration_ms`, `state`). Unknown `action` → ignore + log, never crash.
- Security: no unauthenticated command. Pairing token per device (stored in `CastDeviceEntity`); reject sockets without it. `stream_url` scheme allowlist `http`/`https` only (SPEC P5). `headers` may hold `Authorization`/cookies: never log, redact as `[REDACTED]`.
- TV reuses the existing `PlaybackController` / `PlayerFactory` path (AFR, DSP, fallback). No second player.
- Volume maps to the app software gain (SPEC P4, 0–200 %), not system volume.
- Pure logic (JSON codec, heartbeat, seek clamp) lives in classes with JVM unit tests.
