---
paths:
  - "app/src/**/player/**"
  - "app/src/**/intent/**"
---
# Player Core Rules
- ExoPlayer (Media3) primary; libmpv fallback only on decoder failure or known-unsupported codec.
- Buffer: continuous fill (min = max = 10 min default; Settings: 10/20/30 min), 15 s back-buffer, capped at heap/2 (≤768 MB) target bytes.
- HTTP via OkHttp (pooled connections). Seeks coalesced (SeekAccumulator); ≥15 s jumps use CLOSEST_SYNC (settle 80 ms).
- External launches: return MX (`position`/`duration`/`end_by`) + VLC (`extra_*`) result on every exit.
- HTTP headers enter via `OkHttpDataSource.Factory.setDefaultRequestProperties` (Exo) / `http-header-fields` (mpv). Never log raw header values.
- Intent schemes allowlist: http, https, content, file. Reject everything else.
- AFR: `preferredDisplayModeId` for mode switch; `Surface.setFrameRate` for seamless.
- Foreground only: no background playback, MediaSession or foreground service; pause in `onStop`. Speed 1.00–1.30× in 0.05 steps (`Prefs.snapSpeed` clamps every source). libmpv EOF: `keep-open=yes` + `eof-reached` poll → shared `onEnded()` (save completed + caller result).
