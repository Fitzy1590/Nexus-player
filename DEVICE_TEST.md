# Device test (phone or Android TV)

Install the debug APK, then in Settings turn **Diagnostics** on. After each section use **Export Diagnostic Package** (Settings) and send the `.txt`.
Tags below are what to look for in the log. Header values and tokens are redacted automatically.

## 1. Seek latency (target < 30 ms inside the buffer; unverified)
1. Play any 1080p/4K file or stream for 60 s so the buffer fills.
2. Seek forward 10 s ten times. Then set Disk buffer to 2 GB, reopen, play 60 s and repeat.
3. Read `[seek] latency stage=ready` and `stage=first-frame`. `first-frame` may not fire after every seek [UNCERTAIN]; use `ready` then.
4. Pass: with the disk buffer on, seeks into downloaded video show no new `[http]` line; median latency is recorded in FEATURE_PROGRESS.md (no pass/fail threshold is claimed until measured).

## 2. Memory governor
1. Start playback; check `[governor] targetBytes=… fwdMs=… backMs=0` and the `engine=… cacheBytes=…` state line (100–500 MB, never above heap/2).
2. Open several heavy apps, then return. Look for `[governor] trim level=… critical=true`. After that, buffer ahead should stop growing past ~15 s.

## 3. Software audio (FFmpeg)
1. Play a file with DTS, TrueHD or E-AC3 audio with **Passthrough** set to Off.
2. Expect sound, and `[audio] track enc=… passthrough=false` in the log. Change speed to 1.25× and check the pitch and lip sync.
3. Report any `No playable audio track` message with the format it names.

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

## 9. HTTP, subtitles Off and casting (SPEC §36)
1. Open an `http://` stream. It must play, with no `CLEARTEXT` error.
2. Turn subtitles Off, play for 15 s, leave and reopen the same video: they stay off.
3. Enter a wrong cast PIN five times: the TV shows a new PIN, and it works after 30 s.
4. On the phone, open a stored file and tap Cast: a message says the TV can't open it.
5. On the TV home screen choose **Allow casts to open Nexus**, allow it, press Home, then cast from the phone: Nexus opens and shows the title. Report whether the settings screen exists on the Shield.

## 10. Casting a video stored on the phone (SPEC §39)
1. Install the same build on phone and Shield.
2. On the phone, open a local video, press Cast and pick the Shield. It should play from the same position.
3. Test play/pause, seek, double-tap and volume keys on the phone, then play/pause and seek on the Shield remote.
4. Turn the phone screen off for 5 minutes, then seek. Playback should continue.
5. Pause on the Shield for 10 minutes, then resume.
6. Press Stop on the phone. The Shield pauses and the phone notification disappears.
