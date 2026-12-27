---
paths:
  - "app/src/**/player/**"
  - "app/src/**/intent/**"
---
# Player Core Rules
- Media3 (ExoPlayer) is the only Android engine; unsupported audio goes to the FFmpeg renderer (NextLib).
- Buffer: continuous fill (min = max = 10 min default; Settings: 10/20/30 min), no back-buffer (SPEC §37). Byte cap: a quarter of free RAM, 100–500 MB, never above heap/2 (`DemuxerMemoryGovernor`). Optional 2/4 GB disk buffer (`DiskBuffer`).
- HTTP via OkHttp (pooled connections). Seeks coalesced (SeekAccumulator); keyframe snapping by hop size is in `PlaybackController.seekParams`.
- External launches: return MX (`position`/`duration`/`end_by`) + VLC (`extra_*`) result on every exit.
- HTTP headers enter via `OkHttpDataSource.Factory.setDefaultRequestProperties`. Never log raw header values.
- Intent schemes allowlist: http, https, content, file. Reject everything else.
- AFR: `preferredDisplayModeId` for mode switch; `Surface.setFrameRate` for seamless.
- Foreground only: no background playback, MediaSession or foreground service; pause in `onStop`. The cast receiver on TV is the one foreground service. Speeds: 1.00–1.30× in 0.05 steps, then 1.5, 1.75 and 2× (`Prefs.snapSpeed` clamps every source).
