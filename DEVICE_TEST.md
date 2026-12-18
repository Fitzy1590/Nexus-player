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

## 5. Session summary (SPEC §23 F7)
1. Play 5+ min with Diagnostics on; seek a few times; Export Diagnostic Package.
2. Find the `session:` line under State: dropped frames/events, underruns, stalls, seek p50/p95, decoder, displayHz, `gc=` count. Record it in FEATURE_PROGRESS.md as the Shield baseline before any tuning.

## 6. UI idle recomposition (F1)
1. Start playback, leave the HUD hidden 60 s; compare `dropped=` and `gc=` against 0.4.24 on the same file. Volume/zoom/seek HUDs must still appear and hide after ~1.5 s.

## 7. AFR without container fps (F3)
1. Play a TS/VFR file whose log shows `format … fps=-1.0`. Expect `[afr] measured fps=…` after ~1 s, then `[afr] fps=… -> …`.
2. Exit the player: the display must return to its UI mode (Shield: 60 Hz or your set UI rate).

## 8. Release build smoke test (F6)
1. Install the minified release APK; play one file, open Settings, export diagnostics, run AI subtitles if supported. Any crash with `ClassNotFoundException`/`NoSuchMethodError` means a missing R8 keep rule.
