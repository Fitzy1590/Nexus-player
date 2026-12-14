---
paths:
  - "app/src/**/data/**"
  - "app/src/**/player/**"
---
# Nuvio Sync & Cache Reaper Rules (SPEC §17; voted A 2026-12-14: reaper only, no remote push)
- Status: reaper implemented (`media/MemoryReaper.kt`, WorkManager 2.10.0); Nuvio push NOT approved. Before the vote:  Room resume exists (`data/PlaybackState.kt`, autosave `AUTOSAVE_MS` = 10 s); no Nuvio API client, no WorkManager dependency, no reaper exists. Nuvio today is only a launching app (result extras, `StreamRequest.kt`).
- Nuvio API endpoint, auth and payload are [UNKNOWN]: capture from the real service before coding; never invent them.
- Progress writer: position, audio/subtitle track ids, completed flag to Room on a timer (interval set by vote) and on pause/stop; remote push only on pause/exit, off the main thread, failures queued and retried, never block playback.
- Reaper: `WorkManager` one-time work scheduled in `onStop` (delay 3 min), cancelled in `onStart`; flush only caches and buffers, never the Room resume rows. Foreground-only rule (`player-core.md`) stays: no foreground service.
- Cannot force GC: `System.gc()` is a hint; release players, surfaces and buffers and let the runtime collect.
- Redact tokens/`Authorization`/cookies in logs `[REDACTED]`.
