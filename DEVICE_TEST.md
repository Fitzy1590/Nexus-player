# Device test (phone or Android TV)

Install the debug APK, then in Settings turn **Diagnostics** on. After each section use **Export Diagnostic Package** (Settings) and send the `.txt`.
Tags below are what to look for in the log. Header values and tokens are redacted automatically.

## 1. Seek latency (target < 30 ms inside the buffer; unverified)
1. Play any 1080p/4K file or stream for 60 s so the buffer fills.
2. Seek back 5 s ten times (inside the 15 s back-buffer), then forward 10 s ten times.
3. Read `[seek] latency stage=ready` and `stage=first-frame`. `first-frame` may not fire after every seek [UNCERTAIN]; use `ready` then.
4. Pass: back-seeks inside 15 s show no new `[http]` line with a `range=` header; median latency is recorded in FEATURE_PROGRESS.md (no pass/fail threshold is claimed until measured).

## 2. Memory governor
1. Start playback; check `[governor] targetBytes=… fwdMs=… backMs=15000` and the `engine=… cacheBytes=…` state line (100–500 MB, never above heap/2).
2. Open several heavy apps, then return. Look for `[governor] trim level=… critical=true`. After that, buffer ahead should stop growing past ~15 s and back-buffer is released.

## 3. libmpv fallback
1. Open a file Exo cannot decode on your device (e.g. AV1 10-bit, VC-1, or DTS-HD MA/TrueHD where unsupported).
2. Expect `[player] decoder/format error: falling back to libmpv`, then `[mpv] start …`, then the picture continues from the same position.
3. Check: play/pause, seek, speed, volume (max 100 %), Audio and Subs menus list tracks, subtitles render, DSP shows PASSTHROUGH.
4. Report: does the picture show? Does audio play? Do subtitles render (needs libass in the build)?

## 4. Scrub thumbnails (local files only)
1. Open a local video via the file picker; wait ~10 s. Look for `[sprites] frames=60/60 ms=…`.
2. Hold seek or drag the bar: a 160×90 preview should appear above the timecode.

## 5. Track-switch measurement (SPEC §16/§17)
1. Settings → Diagnostics ON. Play a remote MKV with ≥2 audio tracks, then switch audio, then subtitles, 3 times each.
2. Export the diagnostic package. Look for `[track] track-switch audio ms=… buffered=… newHttpRequests=…` (and `subtitle`). `newHttpRequests` > 0 means the switch re-requested the source; `ms` is the stall until READY (a line with `buffered=false` printed after ~4 s means no stall).
3. libmpv path (force by opening an unsupported codec): drop Wi-Fi for ~3 s and restore; playback should resume (`reconnect` is set on the mpv engine; untested on device). Report the lines.
