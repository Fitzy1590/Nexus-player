---
paths:
  - "src-tauri/src/torrent/**"
  - "src-tauri/src/playlist.rs"
---
# Torrent Stream Rules (SPEC §11, voted A; Windows only)
- Proxy binds `127.0.0.1` only, random port, per-session token in the path; reject requests whose `Host` is not the loopback address (DNS-rebinding guard). Never `0.0.0.0`.
- HTTP `Range` required; serve 206. No `SEEK_SEQUENTIAL` flag exists: use sequential download plus raised piece priority/deadlines at the current read offset, and prefetch file head and tail (MKV cues / MP4 moov).
- Validate `magnet:` (btih hex40/base32), cap trackers and metadata size; allow only `http`, `https`, `file`, `magnet` for playlist items.
- No bundled indexers, trackers lists or content sources. Engine dependency licence checked before adding (SPEC §5.1 precedent).
- Stop and delete partial data on item removal; download dir is user-configurable, default in app cache dir.
- Redact `Authorization`, cookies and tokens in logs `[REDACTED]`; never log full magnet URIs at default level.
