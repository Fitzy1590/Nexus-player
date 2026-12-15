# Windows test checklist

Run on Windows 10/11 x64. Mark each item Pass / Fail / N/A and paste results into the table at the end (or into `FEATURE_PROGRESS.md`). Stop at the first **CRITICAL** failure and report it: later items depend on it.

## 0. Setup
- [ ] Install Rust (MSVC), WebView2 runtime; put 64-bit `libmpv-2.dll` beside the exe (see `WINDOWS.md`). Record the libmpv build/version: `____`
- [ ] Use a **debug** build (`cd src-tauri && cargo run`): it keeps a console, so `mpv option …` / `mpv: …` errors on stderr are visible (release builds have no console).
- [ ] Test files: a 1080p H.264 MKV, a 4K HEVC HDR10 file, a 23.976 fps file, a 25 fps file, a file with soft subtitles, an HLS `.m3u8` URL.

- [ ] **Run Settings -> Diagnostics -> Run self-test first**: every line should be PASS (checks libmpv load, option names, event decoding, `loadfile ... start=`, speech filter chain, shutdown). Paste the output (or export diagnostics: it is included).

## 1. Video embedding — CRITICAL (SPEC §5.2)
- [ ] App starts, window opens, no panic. `mpv:` error on stderr? `____`
- [ ] Settings → **Playlist** → add a local file path → play. Video visible?
- [ ] Controls (bottom bar, drawers) draw **over** the video, video not hidden behind the WebView2 layer, transparent areas show video.
- [ ] Resize and maximise: video follows the window; no flicker/black bars from stale size.
- [ ] If video is hidden or the controls are opaque: note which. Since 0.1.5 the default is **mpv's own video window** (mpv's keys/OSC; this window is the playlist/settings panel). Embedded video is opt-in: Settings -> **Embedded video (experimental)** or `--embedded-video`. In 0.1.4 the embedded video was NOT visible (the transparent window showed what was behind it).
- [ ] If libmpv is missing/fails to load, a "Startup problem" toast shows within ~2 s.

- [ ] **Overlay (experimental)**: Settings -> Video mode -> *overlay on mpv* (restarts) or start with `--overlay-video`. mpv's window opens and our transparent controls sit exactly on top. Check: controls appear when you move the mouse and hide after ~3 s; when hidden, clicks reach mpv (double-click = fullscreen); controls follow when you move/resize mpv's window; fullscreen (button or `f`) keeps the overlay on top; multi-monitor / 125 %+ DPI placement; Space/arrows work (focus on either window); closing mpv's window recreates a fresh player instead of breaking the app.

## 1b. 0.1.8 additions
- [ ] **Keys in mpv's window**: with mpv's window focused (not this panel), press Space, arrows, `f`, `m`, `,` `.`: they run *our* profile. Rebind "Seek +10 s" in Settings -> Hotkeys to a new key, then press it in mpv's window (works without restarting). A key you cleared does nothing in mpv's window.
- [ ] **Mouse in mpv's window**: double-click = fullscreen, wheel = volume, Esc leaves fullscreen.
- [ ] **Saved playlist**: add 3 items, close the app, reopen: list, current item, loop/shuffle are back. Invalid/edited entries are dropped.
- [ ] **Resume**: play an item past 30 s, close, reopen, play the same item: it resumes (within ~5 s of where you left). An item watched to the last 30 s starts from the beginning.
- [ ] **Saved settings**: set volume 150, subtitle offset 90, speech isolator on; restart: values and mpv audio match. Change volume in mpv's window (wheel): the slider here follows and survives a restart.
- [ ] **Survives mpv restart**: close mpv's window (or trigger a fallback): new instance keeps volume, subtitle offset, speech, speed, zoom and aspect, and the same keys work.
- [ ] Embedded mode is gone (old saved "embedded" setting is ignored).

## 1c. 0.1.11 fixes
- [ ] **Space / c / v with an old hotkeys.json**: keep your existing `hotkeys.json` (%APPDATA%\com.fitzy.nexusplayer, "Custom"), start 0.1.11, focus mpv's window: Space pauses, `c` cycles audio, `v` cycles subtitles (text shows top-left). Settings -> Hotkeys lists them.
- [ ] **Snapping**: mpv's window drags to a screen edge / Win+Left / a PowerToys FancyZones zone (Shift while dragging) and fills it. Started from the installer's "Run" checkbox: Task Manager -> Details -> Elevated column = No. If it still fails: Logging ON, play a file, export diagnostics, send the `window:` line (`elevated=`, `thickframe=`, `maxbox=`, `overlay=`).

## 2. Playback + hotkeys
- [ ] Space/seek keys do nothing until bound: confirm default **mpv** preset binds only `,` `.` `S` `Backspace`.
- [ ] Settings → Hotkeys → rebind "Seek +10 s" to `Ctrl+ArrowRight`; press it: video jumps 10 s.
- [ ] Rebind to a key already used: message names the owner; nothing changes.
- [ ] Frame step `.` / back `,`; screenshot `S` (where does the file go? `____`).
- [ ] Restart app: custom bindings persisted (`hotkeys.json` in app config dir).
- [ ] Volume slider to 200 %: audible gain, no crash. Speed toggles.

## 3. Subtitles
- [ ] Subtitle offset slider 0 → 250 px moves subtitles up live; value at which they leave the frame: `____`
- [ ] Hotkey subtitles up/down clamps at 0 and 250.
- [ ] Note: `sub-margin-y` may not move ASS-styled subtitles; record which files.

## 4. Speech isolator
- [ ] Toggle on at +6.5 dB, then +12 dB: dialogue clearer? clipping/pumping? (subjective: `____`)
- [ ] Toggle off restores the original sound. No glitch/pop on toggle.
- [ ] stderr shows no `lavfi` filter error (a bad filter string fails silently otherwise).

## 5. Timer lock (0.5 ms)
- [ ] With Sysinternals `clockres.exe` (or `NtQueryTimerResolution`) while the app runs: current timer interval `____ ms` (expect ≈0.5 ms; hardware may grant more).
- [ ] After closing the app the interval returns to the system default.
- [ ] Windows 11: minimise the window for 1 min, check again (SPEC §10.2 says per-process behaviour may change).

## 6. Auto frame rate
- [ ] Play the 23.976 fps file with "Auto frame rate" on: panel refresh switches to a multiple (Settings → Display shows `____ Hz`).
- [ ] Play the 25 fps file on a panel with no 25/50 Hz mode: refresh restored to default (not stuck).
- [ ] Toggle AFR off: refresh restored. Close the app: refresh restored. Screen goes black/flashes? `____`

## 7. Hardware profiler / tuner
- [ ] Settings → Auto-tuner readout: cores, RAM, refresh, **VRAM**, **Vulkan** values plausible vs Task Manager / dxdiag.
- [ ] Hybrid CPU: efficiency-core count correct (if shown); otherwise `0`.
- [ ] Options shown: `vo=gpu-next`, `gpu-api` (vulkan if loader present else d3d11), `hwdec=auto-copy`, cache bytes within 100 MB–2 GiB. Check mpv actually decodes with hardware (`hwdec-current` or GPU decode % in Task Manager).

## 8. Seek + buffering (record numbers; SPEC §7.2 targets are unmeasured)
- [ ] Local file: backward seek 5 s inside the played range — time to first frame `____ ms` (target <30 ms is a goal, not a claim).
- [ ] HTTP stream: backward seek within 15 s — zero new HTTP requests? (check server log or Wireshark) `____`
- [ ] Forward cache fills to ≈60–120 s on a fast link `____ s`; RAM use at steady state `____ MB`.

## 9. Playlist
- [ ] Drag-and-drop a `.mkv`/`.mp4`/`.ts` onto the window: item added with `[Local]`. (Tauri file-drop shape is unverified.)
- [ ] Drag a URL or magnet text from a browser: works? `____` (expected unreliable; paste is the fallback)
- [ ] Paste URL → `[Stream]`; paste `ftp://…` → rejected with message.
- [ ] Filter, loop off/one/all, shuffle, remove, clear.
- [ ] Import an `.m3u8` (drop the file); export produces a valid file (re-import it).
- [ ] Auto-next: end of file plays the next item within ~1 s (0.1.7: driven by the backend, works with the window minimised/hidden; a file that fails to play is NOT skipped).

## 10. Magnet streaming (stage 2)
- [ ] Use a legally redistributable torrent (e.g. an open Blender movie from its official site). Paste its magnet → `[Magnet]` → play.
- [ ] Time to metadata `____ s`, time to first frame `____ s`.
- [ ] Seek forward/backward and to near the end (MKV cues / MP4 moov): works? stalls? `____`
- [ ] Windows firewall prompt appears? (should not: no inbound listener) `____`
- [ ] Netstat: only `127.0.0.1:<port>` listens for the proxy; opening `http://127.0.0.1:<port>/x/0/0/a.mkv` without the token → 403.
- [ ] Remove the item: downloaded data deleted from the app cache `torrents` folder.

## 11. HDR / Dolby Vision
- [ ] HDR10 file on an HDR display with Windows HDR on: colours/brightness correct (no washed-out image)? `____`
- [ ] HDR file on an SDR display: tone-mapped, not clipped.
- [ ] Dolby Vision P5 / P8 / P7 samples: correct colours (P5 wrong = purple/green)? `____` (build dependent, SPEC §7.2)
- [ ] HLG file.

## 12. Stability
- [ ] 1 h playback: no memory growth beyond the cache cap; no stutter at 144 Hz+ (note panel `____ Hz`).
- [ ] Closing the app leaves no orphan processes; no crash on exit.

## Results
| Section | Result | Notes / measurements |
|---|---|---|
| 1 Embedding | | |
| 2 Hotkeys | | |
| 3 Subtitles | | |
| 4 Speech DSP | | |
| 5 Timer | | |
| 6 AFR | | |
| 7 Tuner | | |
| 8 Seek/buffer | | |
| 9 Playlist | | |
| 10 Magnet | | |
| 11 HDR/DV | | |
| 12 Stability | | |
- [ ] OSD/keys 0.1.9: in mpv's window press → / ← (shows `+5`/`-5` right edge, vanishes ~1 s), `c`/`v` (Audio/Subtitles text), Space (pause both in mpv's window and after clicking a UI button). Drag-resize mpv's window freely: video scales, black bars, no stretch.
- [ ] End of video / resume (0.1.10, SPEC §15): play a file >60 s, seek into its last 30 s, close the app, reopen and play it (must start from 0, not resume); play to the end with a next item queued (next item starts within ~1 s) and with none queued (last frame held); quit 3 s after a resume point was reached with the UI window minimised and note whether the position was kept. Record: `____`

## 0.1.12 additions (all unverified)
- [ ] Seek bar: played / buffered-ahead / remaining draw as one bar; label `+m:ss ahead · to h:mm:ss` follows the buffer edge (stream a URL).
- [ ] Stall: throttle the network mid-playback; Diagnostics log shows `buffer stall #n: resume target …`; target grows 2→5→10→20→40 s and resets after 90 s.
- [ ] Seeks: ±10 s / slider jumps ≥ 5 s forward land on keyframes (fast); short hops stay exact.
- [ ] Clarity slider: audible, no errors in the log for `deesser` / `acompressor`; combined with the speech isolator.
- [ ] Themes: four cards preview on hover/focus, click saves, survives restart.
- [ ] Icon: Explorer, taskbar, installer show the Glass Play icon.
- [ ] AI subtitles: with `whisper-cli.exe` in place, a short file gets subtitles; status line shows speed (x real time); auto-stop above 1.0x.


## 0.1.13 additions (all unverified)
- [ ] Settings → Tuner readout: `demuxer-max-bytes` ≈ ¼ of free RAM (max 2 GiB), `demuxer-readahead-secs` 300–1800, `scale=spline36`.
- [ ] Stream a URL for 2 minutes: seek bar buffer edge keeps extending far ahead; ±60 s seek inside the buffer is instant; backward seek within 60 s needs no re-buffer.
- [ ] Smooth motion toggle: 24/30 fps file on a 60 Hz display looks smoother, no audio glitches, toggle off restores.
- [ ] Disk cache toggle, then open a new file: file appears in `%TEMP%\nexus-player-cache`, deleted when closed; check size after 10 min.
- [ ] Export diagnostic package: note shows full path in Downloads, file opens; Open folder opens Explorer there.
