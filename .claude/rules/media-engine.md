---
paths:
  - "app/src/**/media/**"
---
# Media Engine Rules (approved: SPEC §7.4 Option A, 2026-11-29)
- Package `com.nexus.player.media`. Media3 is the only Android engine (libmpv removed 0.4.12, owner decision; FFmpeg AC3/E-AC3/DTS/TrueHD audio via NextLib). Windows keeps libmpv.
- Memory governor: forward byte cap from `ActivityManager.getMemoryInfo()` (100–500 MB), time ceiling = user buffer setting; `onTrimMemory(RUNNING_CRITICAL)` → forward target 15 s + drop back-buffer. Exo allocator lives in the Java heap: never exceed heap/2.
- Back-buffer 15 s via `setBackBuffer(…, retainFromKeyframe = true)`; backward seeks inside it must issue zero HTTP requests (test with the OkHttp interceptor).
- Latency claims ("<30 ms seek") are targets, measured and logged in `FEATURE_PROGRESS.md`; never asserted untested.
- Video stays MediaCodec→Surface (zero-copy); no GL or Vulkan layer on Android.
