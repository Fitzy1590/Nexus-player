# FEATURE_PROGRESS.md

## Phase 1 — Audit & Voting Card
- [x] Repository audit (empty repo; no existing features to de-dup)
- [x] SPEC.md drafted
- [x] VOTING_CARD.html + .claude/VOTING_CARD.md generated
- [x] Governance: CLAUDE.md, .claude/rules/*, .claude/settings.json, agents
- [x] **User vote** — Option A [x] / Option B [ ] (2026-11-26)

## Phase 2 — Build
| # | Pillar | Status |
|---|---|---|
| P1 | Dual-core Media3 + libmpv decode, 60 s / 5 s buffer | 🟡 Media3 core done (60 s fwd / 5 s back, heap-capped bytes, decoder fallback); libmpv deferred |
| P2 | Dialogue Boost + Bass Preservation DSP | ✅ DspEngine + AudioProcessor; unit-tested |
| P3 | EQ presets + Voice Boost slider | ✅ 5 presets, Voice Boost 0–12 dB, custom 5-band |
| P4 | SW volume 0–200 % + D-pad HUD / seek | ✅ 0–200 % + limiter, D-pad HUD, 2/3/5/10 s seek; thumbnails → timecode fallback |
| P5 | VIEW intent interceptor + header relay | 🟡 VIEW filter + `headers` String[] / Browser.EXTRA_HEADERS; Stremio/Nuvio keys unverified |
| P6 | Room/SQLite resume + track/speed state | ✅ Room resume, track ids, global/per-item speed |
| P7 | AFR + Compose TV HUD | ✅ AFR mode switch + Compose TV HUD (tv-material 1.0.0) |
| X1 | Diagnostic logging + export | ✅ toggle, redaction, export .txt |
| X2 | Windows Tauri 2 + libmpv shell | ⬜ todo |

## Iteration 2 (2026-11-26)
- [x] Touch taps on HUD buttons (tv-material ignores touch — proven by HudTouchTest)
- [x] Retry clears error; double-tap edge seek + chained taps
- [x] Buffer: continuous fill, 180 s / 30 s back, heap/2 cap, OkHttp
- [x] Seeking: coalesced targets, hold-accelerate, focusable/touch scrub bar, sync seeks for ≥60 s jumps
- [x] Pinch-to-zoom 100–300 %
- [x] Caller handoff: result on completion/back (MX + VLC extras), caller start position, 10 s autosave
- [ ] Device-verify Stremio/Nuvio read the result extras
- [x] Adaptive stall recovery (2→40 s resume target, HUD line) + NEXT_SYNC forward seeks, 0.4.24 (SPEC §20); unit-tested, not device-tested

## Verification (2026-11-26)
- `./gradlew assembleDebug testDebugUnitTest lintDebug --offline` → BUILD SUCCESSFUL; 18/18 unit tests pass; lint 0 errors.
- Not verified on device: no emulator (no KVM) in build container. Needs a real Android TV / phone smoke test.

## Phase 3 — Cinema Glass UI/UX Redesign (2026-11-27)
- [x] UI audit (SPEC §6.1–6.2)
- [x] VOTING_CARD.html + .claude/VOTING_CARD.md regenerated for UI vote
- [x] Governance: `.claude/rules/audio-dsp.md` added; Stop hook (SDK-guarded, pipefail) added
- [x] **User vote** — Option A [x] / B [ ] / C [ ] · rename to com.fitzy.nexusplayer · violet accent · keep 2/3/5/10 seek (2026-11-27)
- [x] applicationId → `com.fitzy.nexusplayer` (namespace/Kotlin packages stay `com.nexus.player`)
- [x] Tokens: Cinema Glass 75 % + white hairline, violet selected state; Outfit / Inter / JetBrains Mono bundled in `res/font`
- [x] Icon + label transport bar (`HudIcons`), larger mono timecode
- [x] Right-edge Sound drawer: presets, Voice Boost, Night mode (DRC) toggle, volume, 5-band EQ bars
- [x] Format badges (4K/HDR10/HLG/Dolby Vision · fps · Mbps), seek chip `+30s ▸ 01:13:14`
- [x] `./gradlew assembleDebug testDebugUnitTest lintDebug` → BUILD SUCCESSFUL, 34 tests pass, lint 0 errors (2026-11-27)
- [ ] Visual/device check on Android TV + phone (no emulator; Robolectric screen capture timed out)
- [ ] Windows Tauri 2 shell (X2) — not started; libmpv embedding risk open (SPEC §5)

## In-app updates (2026-11-27)
- [x] `Updater`: checks this repo's GitHub Releases (`Fitzy1590/Nexus-player`, must be public) latest release (12 h throttle + manual), downloads APK, verifies GitHub sha256 digest when present, installs via PackageInstaller session
- [x] Update row on Home + player Settings; `REQUEST_INSTALL_PACKAGES`; unknown-sources prompt
- [x] Release signing via `keystore.properties` / `NEXUS_*` env; versionCode derived from `appVersion` (0.2.0); `scripts/release.sh`, `RELEASING.md`
- [x] Debug + release (R8) build, 38 unit tests, lint 0 errors
- [ ] User: make repo public + signing key; first signed install; device-test an update

## Known gaps
- libmpv fallback + Windows Tauri shell pending (licensing / embedding risks, SPEC §5).

## 2026-11-27 playback tuning
- [x] Speeds 0.5–3.0× in 0.1 steps; seek settle 200 ms; resume after 0.5 s / 1 s rebuffer
- [x] Buffer ahead setting 3 / 10 / 20 / 30 min (heap/2 byte cap unchanged)
- [x] Tunneled playback (off by default, DSP bypassed), Passthrough Auto/Off, display HDR types in Stats
- [x] Speeds 0.05 steps 0.5–1.3×, then 0.1 to 3.0×; seek settle 80 ms; CLOSEST_SYNC ≥15 s; rebuffer resume 250 ms / 500 ms; defaults: buffer 10 min, auto-resume on

## Phase 4 — Performance Engine Update (2026-11-27)
- [x] Audit (SPEC §7.1–7.2); `.claude/rules/media-engine.md` added
- [x] VOTING_CARD.html + .claude/VOTING_CARD.md regenerated
- [x] **User vote** — Option A [x] / Option B [ ] (2026-11-29)
- [x] Governor: `media/DemuxerMemoryGovernor` — bytes = ¼ avail RAM clamped 100–500 MB, ≤ heap/2; back-buffer 15 s; `onTrimMemory(≥RUNNING_CRITICAL)` stops fill beyond 15 s ahead and releases back-buffer (buffered forward data drains, not flushed). `assembleDebug` + unit-test compile OK; 4 new unit tests pass (run directly with JUnit; full `testDebugUnitTest`+lint blocked by Maven Central 429 on robolectric jar); device check pending.
- [x] Sprite trick-play: `media/seek/TrickplaySprites` — 60 keyframe thumbnails (160×90, ≈3.5 MB), min-priority background thread, scrub preview above the seek chip; **local file/content sources only** (remote would open a connection per frame); remote stays timecode-only. Index math unit-tested; build+tests+lint green; not device-tested.
- [ ] Cue-index cache — deliberately not built: Exo already keeps the MP4/MKV seek map in RAM for the playback session (backward seeks don't re-read the index) [PLAUSIBLE]; a cross-session cache means a custom DataSource/extractor wrapper for ~1–2 RTTs saved on re-open. Needs your call.
- [ ] Remote trick-play (HLS I-frame playlist / sprite VTT) — not started
- [x] libmpv vote: Option A (prebuilt AAR, 2026-11-29). Using `dev.jdtech.mpv:libmpv:1.0.0` (1.1.0 needs compileSdk 37; AGP 8.13.2 / compileSdk 36 stays). Its pom says MIT, 1.1.0's says GPL-3.0+; bundled natives' licence [UNCERTAIN] — verify before release; app licence decision (GPLv3+) still to be written into a LICENSE file.
- [x] `media/FallbackPolicy` (decoder/format errors only, tested) + `media/MpvEngine` (libmpv wrapper, cache options mirror governor); full `assembleDebug testDebugUnitTest lintDebug` green via Maven-Central mirror (approved; Maven 429)
- [x] `MpvEngine` wired: Exo decoder/format error → `PlaybackController.useMpv` → PlayerScreen swaps PlayerView for SurfaceView; play/pause/seek/position/duration/speed/volume(≤100 %) routed; DSP shown as PASSTHROUGH. Build+tests+lint green; NOT device-tested. Not covered on mpv: zoom, >100 % volume, content:// URIs [UNKNOWN]
- [ ] Device test of fallback; Vulkan/gpu-next/DV [UNKNOWN] — currently `gpu-context=android` default
- [ ] Seek-latency measurement (<30 ms target) — needs device

- [x] Vote 7.6: Option A (2026-11-29) — mpv audio/subtitle menus: `MpvEngine.tracks()/select()` (mpv `track-list`, `aid`/`sid`), `MpvTrackPanel` (polls 1 s while open); label builder unit-tested; build+tests+lint green; not device-tested; subtitle rendering needs libass in the build [UNKNOWN]; mpv selections not persisted to Room
- [x] Vote 7.7: Option A (2026-11-29) — device-test kit: DiagLog seek latency (`ready`/`first-frame`), governor sizing + trim, mpv start, sprite timing, engine/cache in diagnostic state; `DEVICE_TEST.md` checklist. Build+tests+lint green. [ ] User: run on device, paste export; record measured seek latency here.
- [x] Version bumped to 0.3.0 (2026-11-29); PR opened. Release blockers: native-lib licence + LICENSE file, signing secrets, public repo (RELEASING.md).
- [x] Licence: `LICENSE` (GPLv3 text) + README licence section; libmpv AAR effective licence GPL-3.0+ per its maintainers' README (statement read from main; GPL/version3 FFmpeg flags confirmed in the v1.0.0 build script); the pom's MIT covers only the wrapper source. [ ] Optional legal review.

## Phase 5 — 0.4 scope (2026-11-29)
- [x] Audit (SPEC §8.1); VOTING_CARD.html + .claude/VOTING_CARD.md regenerated
- [x] **User vote** — A+B+C (2026-11-29)
- [x] Vote 8.2 A+B+C built (0.4.0): mint buffered-ahead segment + `+m:ss ahead` readout; mpv real cache (`demuxer-cache-time`); seek log adds `inBuffer`/`aheadMs`. Clarity Engine v2 (`DspParams.clarity`: 80 Hz HPF, 3.2 kHz presence ≤+4 dB, split-band de-esser >5.5 kHz, gentle compressor), Clarity slider, persisted. One global "? Explain settings" toggle (not per-control) shows captions under every Sound/Settings control.
- [x] `assembleDebug` OK; 16 DSP/explainer tests pass (run directly with JUnit); full `testDebugUnitTest`/`lintDebug` blocked by Maven Central 429 on robolectric jar; not device-tested.
## Phase 6 — Subtitle position & style (2026-11-30)
- [x] Audit (SPEC §9.1): dual-engine, governor, AFR, DSP, D-pad volume, HUD already shipped; only subtitle offset + persisted style new
- [x] VOTING_CARD.html + .claude/VOTING_CARD.md regenerated
- [x] **User vote** — A [x] / B [ ] (2026-11-30)

## Phase 5 carry-over
- [ ] Fill-speed thresholds unchanged (already 250/500 ms start/rebuffer; lowering risks stutter) — measure `seek` log `inBuffer`/`aheadMs` on device first. Seek latency and clarity quality need your device/ears.
- [x] Vote 9.2 A built: `player/SubtitleStyle` (offset 0–250 px, size 50–200 %, outline, shadow, box 0–100 %), persisted in `Prefs`; live on Exo (`SubtitleView` style/size/`setBottomPaddingFraction` via `AndroidView.update`) and mpv (`sub-margin-y`, `sub-scale`, `sub-border-size`, `sub-shadow-offset`, `sub-back-color`); controls under Subs panel. 3 unit tests pass (run directly with JUnit).
- [ ] `assembleDebug`/`lintDebug` NOT run: this container cannot reach Maven/Google plugin repos (Gradle offline cache empty), so PlayerScreen/MpvEngine/PlaybackController edits are uncompiled. Not device-tested. Exo draws outline OR shadow (outline wins); mpv sub-margin-y ignores ASS-styled subs; libass in AAR [UNKNOWN]; no explainer text added for the new controls.

## Phase 7 — Windows Ultra Performance Suite (2026-11-30)
- [x] Audit (SPEC §10.1–10.2); no Rust/Tauri code exists
- [x] `.claude/rules/{windows-player,hotkey-engine,auto-tuner}.md`; CLAUDE.md pointers; settings.json deny + guarded cargo Stop hook
- [x] VOTING_CARD.html + .claude/VOTING_CARD.md regenerated (browser launch impossible: Linux container)
- [x] **User vote** — A [x] / B [ ] (2026-11-30)

## Phase 8 — Windows build, slice 1 (2026-11-30, SPEC §10 Option A)
- [x] `src-tauri/` lib crate `nexus_core` (no Tauri/mpv yet): `input/hotkeys` (chords, mpv/PotPlayer/VLC/Custom profiles, conflict + fork-to-Custom, JSON, action→mpv commands), `system/{profiler,auto_tuner}` (pure tuner: cache 100–500 MB from RAM, back-buffer ≈15 s bounded, readahead 60–120 s), `media/speech_dsp` (+6.5–12 dB 1–4 kHz, low-shelf 20–250 Hz, float `aformat`, limiter), `media/subtitle` (0–250 px → `sub-margin-y`), `win32/timer` (`NtSetTimerResolution(5000)` + `timeBeginPeriod(1)`), `win32/display` (AFR refresh picker + `ChangeDisplaySettingsExW`).
- [x] `cargo test` 11/11 pass (Linux); `cargo check --target x86_64-pc-windows-gnu` OK. No Windows run: timer, display switch, profiler untested on hardware.
- [ ] Not built: Tauri shell, libmpv FFI/embedding (SPEC §5.2 spike), HDR/DV tone-mapping, zero-copy/DWM bypass, profiler probes (DXGI VRAM, Vulkan, P/E cores, decoders), PotPlayer/VLC default tables [UNKNOWN], 0 ms UI.
- [ ] Held, needs your vote: playlist drawer + magnet/torrent proxy — not in the SPEC §10 vote; `ARCHITECTURE.md` and `.claude/rules/torrent-stream.md` do not exist.
- [ ] Release build not run (no MSVC/WebView2 here; Tauri shell absent).

## Phase 9 — Playlist & magnet proxy vote (2026-11-30)
- [x] Audit (SPEC §11.1–11.2); `.claude/rules/torrent-stream.md` added; `ARCHITECTURE.md` not created
- [x] VOTING_CARD.html + .claude/VOTING_CARD.md regenerated
- [x] **User vote** — A [x] / B [ ] / C [ ] (2026-11-30)
- [x] Stage 1 logic: `src-tauri/src/playlist.rs` — scheme allowlist (http/https/file/magnet/local path), magnet btih validation, badges, search filter, loop off/one/all, shuffle, next, `.m3u8` import/export. 3 new tests; `cargo test` 14/14, Windows-target check OK.
- [ ] Stage 1 UI (drawer, drag-drop, `src/components/playlist/`) — not started: no frontend/Tauri shell; `Stremio` badge needs addon format [UNKNOWN]
- [ ] Stage 2 torrent engine + loopback proxy — blocked on engine/licence check (SPEC §11.2)

## Phase 10 — Tauri shell + libmpv spike (2026-11-30)
- [x] `src-tauri/`: Tauri 2 shell (`main.rs`, `tauri.conf.json`, capabilities, placeholder icon, 0 ms transparent frontend in `src/`); `tauri` is a Windows-only dep so Linux `cargo test` stays light
- [x] `media/mpv_engine.rs`: libmpv via `libloading` (`libmpv-2.dll`, runtime load, `wid` + options before init, `command`/`set`); `win32/video_window.rs`: child HWND for `wid` at bottom z-order; commands `mpv_load` (scheme allowlist, magnets rejected) and `hotkey` (profile → mpv commands); startup: tuner options + timer lock; async commands keep mpv off the WebView thread
- [x] `cargo test` 16/16 (Linux); `cargo check --target x86_64-pc-windows-gnu` OK (mingw installed in this container)
- [ ] **Spike NOT proven**: never run on Windows. Open: does a `wid` child render under/over the transparent WebView2 overlay (SPEC §5.2); fallback = render API (OpenGL/D3D11 callback) or separate top-level video window. Needs a Windows run with `libmpv-2.dll` beside the exe.
- [ ] Bundling/release build (`cargo tauri build`, WebView2, DLL packaging, libmpv GPL licence file) not done
- [x] Playlist drawer UI (SPEC §11 stage 1): `src/components/playlist/{playlist.js,playlist.css}` — right drawer (toggle `P` / button, 0 ms), source badges, filter, loop off/one/all, shuffle, add URL/path/magnet (paste or input), remove/clear, `.m3u8` export (Blob download), Tauri file drop incl. `.m3u/.m3u8` import (5 MB cap), auto-next via 500 ms `eof-reached` poll; Rust commands `pl_*`, `mpv_eof`; plain JS modules (no Vite/TS build — deviates from SPEC §11.2 default).
- [x] Verified in headless Chromium against a mocked `invoke` (render, add/validate, filter, loop/shuffle, magnet rejection, 44 px targets, 0 s transitions); `cargo test` 17/17, Windows-target check OK.
- [ ] Not verified on Windows: Tauri drag-drop event shape (`__TAURI__.webview`), URL/text drops from a browser [UNCERTAIN], Blob download prompt in WebView2, auto-next, Stremio badge (format [UNKNOWN]); bundled Inter/Outfit fonts not added (system fallback).
- [x] Torrent engine licence check (SPEC §11.4): librqbit 9.1.0 Apache-2.0, 296 transitive Windows-target packages all permissive plus one MPL-2.0 (`option-ext`) and bundled `aws-lc-sys`; libtorrent-rasterbar BSD-3. Recommendation librqbit; [ ] your confirmation; [ ] optional legal review; stage 2 not started.
- [x] Stage 2 (SPEC §11, librqbit 9.1.0 confirmed 2026-11-30): `src-tauri/src/torrent/stream_proxy.rs` — loopback-only HTTP/1.1 proxy (127.0.0.1, random port, 128-bit session token, Host check, GET/HEAD, single-range 206/416, 6 h cap, 8 KB head cap); `torrent/engine.rs` — librqbit `Session` (LSD off, no inbound listener/UPnP, no persistence), picks the largest video file, `only_files` = that file, streams via `FileStream`; magnets start the engine lazily in `pl_play`; `forget` deletes data on remove/clear. `cargo test` 21/21 (proxy tested over real loopback TCP: 206 range, 416, bad token/host 403, 404, file picker); Windows-target check OK.
- [ ] Stage 2 NOT proven against a real swarm (no network peers/torrent in this container): metadata fetch time, start latency, seek behaviour, resume-on-restart, deleting data while streaming; librqbit's own head/tail piece priority is from its source, untested here. No listener means no inbound peers/seeding (fewer peers) — deliberate.
- [ ] Not done: download-folder setting UI, torrent progress/buffering readout in the drawer, `Cargo.lock`/NOTICE licence file for bundled deps, legal review.

## Phase 11 — Autonomous pass (2026-11-30)
- [x] Settings drawer (`src/components/settings/`): volume 0–200 %, subtitle offset 0–250 px, speech isolator +6.5–12 dB, Auto frame rate toggle, hotkey preset + rebind/clear (conflict message, persisted `hotkeys.json`), auto-tuner readout; bundled Inter/Outfit/JetBrains Mono (`src/fonts`)
- [x] Rust commands: `keys_get/keys_preset/keys_bind`, `set_sub_margin`, `set_volume`, `set_speech`, `set_afr`, `tuner_info`; `Action::catalog`, `Profile::rebind/by_name`
- [x] AFR wired: after load, polls mpv `container-fps` (≤5 s) → `pick_refresh` → `ChangeDisplaySettingsExW` (temporary); restored on window destroy
- [x] Profiler probes (Windows, compile-checked only): efficiency-class cores, DXGI dedicated VRAM, Vulkan loader presence. Decoder probes not done. X3D CCD detection not done.
- [x] HDR/DV: tuner adds `target-colorspace-hint=yes`, `hdr-compute-peak=auto`; libmpv option failures are now logged, not fatal. DV P5/P7/P8, HDR10+, HLG behaviour is build-dependent [UNKNOWN] — not verified.
- [x] `ARCHITECTURE.md`, `WINDOWS.md`, `THIRD_PARTY_LICENSES.md` (404 crates, SPDX only)
- [x] UI verified in headless Chromium with mocked `invoke`; `cargo test` 22/22; Windows-target `cargo check` OK
- [ ] Still not verified on Windows: embedding/z-order, timer lock, AFR switching, probes, drag-drop, real magnets, HDR; PotPlayer/VLC default key tables [UNKNOWN]
- [x] Release build: `cargo build --release --target x86_64-pc-windows-gnu` → Finished in 3m 00s, 0 warnings (mingw cross-compile on Linux, 2026-11-30). Binary not inspected (`src-tauri/target/**` is read-denied by `.claude/settings.json`) and never run; not an MSVC build, not a `cargo tauri build` installer; WebView2 + `libmpv-2.dll` must be supplied on the target.

## Phase 12 — Windows test kit (2026-11-30)
- [x] `WINDOWS_TEST.md` checklist (embedding → hotkeys → subtitles → DSP → timer → AFR → tuner → seek → playlist → magnet → HDR/DV → stability) with a results table
- [x] Debug builds keep a console (`windows_subsystem` only in release) so mpv option/filter errors are visible
- [ ] **User: run on Windows, paste results.** Item 1 (video embedding under WebView2) is critical; everything else depends on it.

## Phase 13 — Diagnostics + self-repair + test package (2026-11-30)
- [x] `diag.rs`: logging toggle (default OFF; message closures not evaluated when off), ring buffer 5000 lines + optional 5 MB rotating file (`diagnostics/nexus.log`), errors (100) and auto-fix history always kept, redaction (Authorization/cookies/api keys/tokens/proxy token/magnets/usernames/URL credentials), `export()` package, crash report on panic
- [x] libmpv event thread (`mpv_wait_event`): log messages + end-file errors feed diagnostics; `find_library` searches exe dir, cwd, Program Files, scoop, PATH
- [x] Rule-based diagnosis (E001–E070) + self-repair loop (≤4 fixes/min): GPU/hwdec fallback ladder (vulkan → d3d11 → software → `vo=gpu`) by rebuilding libmpv and resuming file/position, speech filter off, AFR off, hotkeys reset (backup kept), network retry ×2; unfixable errors show advice
- [x] Settings → Diagnostics (Logging toggle, Export diagnostic package, error/fix history); JS errors reported; "Auto-fixed" toast
- [x] `cargo test` 28/28, Windows-target release build OK, UI checked in headless Chromium (mock backend)
- [x] Test package `nexus-player-windows-0.1.0-test1.zip` (exe, libmpv-2.dll 20261108 build, WebView2Loader.dll 1.0.4370.26, licences, checklist). NOT a GitHub Release: no valid GitHub token/release tool in this session.
- [ ] Unverified: all repair paths on real failures, mpv event-struct layouts (`mpv_event`, log message, end-file) against the bundled DLL, option names in the bundled libmpv, `loadfile … start=` syntax, exe never run on Windows.

## Phase 14 — test2 package (2026-11-30)
- [x] Fallback video mode: Settings → "Separate video window" (or `--separate-video`, persisted in `separate_video` in the app config dir) rebuilds libmpv without `wid` and with mpv's own window/OSC/keys; startup problems (e.g. libmpv missing) now show as a toast; exported diagnostics list the video mode; version 0.1.1
- [x] `cargo test` 28/28, Windows-target release build OK; package `nexus-player-windows-0.1.1-test2.zip`
- [ ] Unverified: separate-window mode and everything in Phase 13 on real Windows

## Phase 15 — test3 package (2026-11-30)
- [x] Repair-loop hardening: GPU-backend fixes now trigger only from mpv `error`/`fatal` lines (only hwdec failures escalate from warnings) to avoid false fallbacks; ladder steps that change no option are skipped; no libmpv rebuild when hardware decoding is already off; version 0.1.2
- [x] `cargo test` 28/28, Windows-target release build OK; package `nexus-player-windows-0.1.2-test3.zip`. Still never run on Windows.

## Phase 16 — complete Windows package 0.1.2 (2026-12-01)
- [x] Built from `main` d9b0671 (includes the Windows seek-message change from another session): `cargo test` 28/28, Windows-target release build OK
- [x] `Nexus-Player-Setup-0.1.2.exe` (NSIS: license page, WebView2-runtime check, Program Files install, Start Menu incl. `--separate-video`, uninstaller) + `nexus-player-windows-0.1.2-portable.zip`; installer script in `scripts/windows-installer.nsi`
- [ ] Installer and exe never run on Windows; not code-signed (SmartScreen warning); not a GitHub Release (no release tooling in this session); libmpv/WebView2 provenance per README

## Phase 17 — 0.1.3 self-test (2026-12-01)
- [x] Settings → Diagnostics → "Run self-test": headless libmpv instance (vo/ao null) checks library load, tuned option acceptance, versions, `loadfile … replace -1 start=`, speech `af` chain apply/clear, `sub-margin-y`, volume, end-file + log event decoding (verifies the FFI event structs), shutdown time, display modes; result shown in the UI and included in the diagnostic export
- [x] `cargo test` 28/28, Windows-target release build OK; packages 0.1.3 (installer + portable zip). Self-test itself has never run (needs Windows).

## Phase 18 — first Windows run results + idle backdrop (2026-12-01)
- [x] First run on Windows 11 (user): shell, WebView2 UI, fonts and transparent window work. Tuner readout on that machine: 32 cores, 21.8/32.4 GB RAM, 144 Hz, 16.2 GB VRAM, Vulkan loader true → `vo=gpu-next`, `gpu-api=vulkan`, `hwdec=auto-copy`, cache 500 MB / 150 MB back / 60 s. libmpv build mpv v0.42.0-5-g55d3feb45 / ffmpeg N-128607 loaded from the portable folder; no recent errors, no auto-fixes.
- [x] Self-test 11/12 PASS (load, tuned options accepted, `loadfile … replace -1 start=` syntax, speech filter chain apply/clear, `sub-margin-y`, volume 150, end-file decoded, shutdown 327 ms, display modes 59/60/100/120/144 Hz). The one FAIL (0 log events) was a test flaw: the app requests `warn` logs only, which a clean run never emits; the test now requests verbose logs so the log-event struct decode is actually exercised.
- [x] Dark idle backdrop: window background is `#0B0E14` while no file is loaded (mpv `idle-active`) and in separate-video mode; transparent only while video is loaded. Verified in headless Chromium; not yet seen on Windows.
- [ ] Still unknown: whether embedded video shows through the transparent WebView2 layer (needs a file played; try "Separate video window" if hidden).

## Phase 19 — Windows update checker + auto-updater, 0.1.4 (2026-12-01)
- [x] `update.rs`: GitHub Releases check (`Nexus-Player-Setup-X.Y.Z.exe` asset, repo-URL allowlist, drafts skipped, strict X.Y.Z compare), download with 300 MB cap + SHA-256 verification against GitHub's asset digest (refuses assets without a digest); 4 unit tests incl. a loopback download test (match / mismatch / no digest)
- [x] Shell: `update_get/update_check/update_prefs/update_install`; startup auto-check (8 s after launch, 12 h throttle, toggle persisted as `no_update_check`); installed copies run the installer silently via a detached `cmd` (UAC prompt; relaunches the old app if declined) and exit; portable copies only download + verify; update failures are logged but not fed to auto-repair
- [x] Settings → Updates UI (version, Check for updates, Install update with progress, Check automatically); toast when an update is found; NSIS prompt made silent-safe (`/SD IDNO`)
- [x] Android already has an updater (Phase "In-app updates"); no Android change. Windows releases must be pre-releases tagged `win-vX.Y.Z` so `releases/latest` (Android) is not shadowed — `RELEASING_WINDOWS.md`
- [x] `cargo test` 32/32, Windows-target release build OK; UI checked in headless Chromium (mock); 0.1.4 packages
- [ ] Unverified: the whole update path against a real release (none exists for Windows yet), silent install + relaunch, UAC fallback, `/S` handling of the NSIS installer on Windows

## Phase 20 — embedded video fails on Windows; separate window is now the default, 0.1.5 (2026-12-01)
- [x] User run of 0.1.4 on Windows 11: two `[Stream]` items loaded, mpv reported a file loaded (UI went transparent) but **no video drawn in the embedded area**; the transparent window showed another window behind it; diagnostics: no errors, no auto-fixes, self-test 12/12 expected. Conclusion [PLAUSIBLE]: the child-HWND video is not composited through the transparent WebView2 window (SPEC §5.2 risk confirmed); cause not proven.
- [x] Default is now mpv's own window (mpv keys/OSC) with this window as playlist/settings panel; embedded video is opt-in (Settings → "Embedded video (experimental)", `--embedded-video`, flag file `embedded_video`); `force-window=no` so mpv's window appears when a video loads; drawers 95 % opaque; NSIS shortcut now "(embedded video, experimental)"
- [x] `cargo test` 32/32, Windows-target release build OK
- [ ] Unverified: that mpv's own window shows the video and accepts keys on the user's machine; embedded mode remains unfixed (candidates: render API into the WebView-free region, or WebView bounds override)

## Phase 21 — transport bar + mpv default keys, 0.1.6 (2026-12-01)
- [x] User report on 0.1.4: no media controls or progress bar, no video, maybe faint audio. Cause: the Windows UI had no transport at all and the mpv preset bound only `, . s Backspace` (no play/pause). 0.1.5 (not sent) made mpv's own window the default; 0.1.6 adds the missing UI.
- [x] Transport bar in the app window (works in both video modes): Play/Pause, −10/+10, time / seek slider / duration (drag to seek), Mute, Full(screen); backed by `player_status` (polled 500 ms) and `player_cmd`; fullscreen toggles mpv's window in separate mode, the app window in embedded mode
- [x] mpv preset now includes mpv's documented default keys for the actions we have: Space pause, `f` fullscreen, `m` mute, ←/→ ±5 s, ↓/↑ ∓/±60 s (+ new catalog actions Play/pause, Mute, Fullscreen, ±5 s, ±60 s)
- [x] Fixed a DOM id collision (`#seek` was also the seek-message HUD from another session's change) — caught by the headless UI test; slider id is `seekbar`
- [x] `cargo test` 33/33, Windows-target release build OK; UI test (mock): time/seek maths, pause toggle, seek_abs/rel, mute, fullscreen, 44 px targets
- [ ] Unverified on Windows: video in mpv's own window, volume/“quiet audio” (mpv volume 100 %, WASAPI shared mode; slider goes to 200 %), transport bar

## Phase 22 — backend autoplay + overlay video mode, 0.1.7 (2026-12-01)
- [x] Autoplay moved to the backend (`autoplay_loop`, 500 ms `eof-reached` check, independent of the WebView; clean EOF only, so failing files are not skipped; emits `nexus:playlist` so the drawer refreshes); the JS poll is gone
- [x] Video modes: `separate` (default), `overlay` (experimental), `embedded` (experimental, known invisible); chosen in Settings (restart) or `--overlay-video` / `--embedded-video`, persisted as flag files
- [x] Overlay: mpv opens its own window (`force-window=immediate`, no OSC); our transparent undecorated UI window is owned by it, placed on its client rect every 40 ms (move/resize/fullscreen/minimise), controls show on mouse movement (3 s) or while hovered / a drawer is open, otherwise click-through (`set_ignore_cursor_events`) so mpv gets the clicks; falls back to a normal window if libmpv or its window handle is unavailable (5 s)
- [x] Closing mpv's own window now recreates a fresh libmpv (`Event::Shutdown`, rate-limited) instead of leaving the app without a player
- [x] `cargo test` 34/34, Windows-target release build OK; UI checks (mock): overlay class/transparency, show/hide, hold reporting, mode selector, transport bar, update panel (restored after I accidentally dropped it mid-edit and the test caught it)
- [ ] Unverified on Windows: overlay placement/click-through/focus/DPI/fullscreen, backend autoplay, shutdown recreate

## Phase 23 — keys in mpv, saved playlist/settings, resume, 0.1.8 (2026-12-01)
- [x] Hotkeys in mpv's own window: bindings registered with mpv's `keybind … script-message nexus-key "<chord>"`, received as client-message events (new FFI decode) and run through the same engine (stateful actions included); chord → mpv key-name map (`hotkeys::mpv_key`, tested); mpv built-in bindings off, mouse essentials kept (dbl-click fullscreen, wheel volume, Esc); re-synced on preset/rebind/rebuild
- [x] `settings.json` (volume, mute, subtitle offset, speech on/dB, AFR): sanitised load, applied at launch and on every libmpv rebuild; volume/mute changed inside mpv are synced back (status poll) and the UI sliders follow; rebuild also restores speed, zoom, aspect, sub delay
- [x] `playlist.json`: items (re-validated on load), current, loop, shuffle and per-item resume positions (saved every 5 s while playing; ≥30 s resumes via `loadfile … start=`; last 30 s counts as finished; position dropped when autoplay advances)
- [x] Embedded video mode and its child window removed (a saved embedded flag is ignored)
- [x] `cargo test` 37/37 (settings, saved-playlist round trip, mpv key names added), Windows-target release build OK; UI mock tests (settings restore + status sync)
- [ ] Unverified on Windows: `keybind`/`script-message` round trip, client-message struct decode, resume, persistence files
- [x] Windows: mpv-window OSD (ASS overlay, 0.9 s: seeks `+2` right edge; track/volume/speed/pause text top-left); `c` audio-track and `v` subtitle-track cycle (mpv preset; saved preset profiles are refreshed on load); `keepaspect-window=no` + `keepaspect=yes` so the window resizes freely and the video scales with letterboxing; Space in the app window preventDefault'd synchronously (focused button double-toggled pause). Compiles (`cargo check --target x86_64-pc-windows-gnu`), unit tests pass; on-Windows behaviour UNVERIFIED — see WINDOWS_TEST.md.

## Phase 24 — Universal 4K Suite audit (2026-12-02)
- [x] Audit: dual engine, governor, subtitle offset/style, DSP, D-pad volume, resume, AFR, HUD already shipped (SPEC §13.1)
- [x] SPEC §13 + `VOTING_CARD.html` + `.claude/VOTING_CARD.md` written; rules/settings unchanged (already present)
- [x] **User vote** — Option A [x] / Option B [ ] (2026-12-02)
- [x] MediaSession: `media3-session` 1.11.1; `media/PlaybackService` (`MediaSessionService`, `mediaPlayback` FGS type) hosts a session built by `PlaybackController` around the Exo player (tap → back to the player). libmpv fallback drops the session (adapter not built). Settings → Background: Keep playing (default phones) / Pause (default TV); `MainActivity.onStop` pauses only when off or on libmpv.
- [x] Caller result: `setResult` refreshed every 5 s (`RESULT_HEARTBEAT_MS`) as well as in `finish()`. No Stremio/Nuvio broadcast actions (unverified, SPEC §13.2).
- [x] Zoom resume: `PlaybackState.zoom` (Room v2, `MIGRATION_1_2` adds a nullable column); restored on open, saved with progress. No separate aspect-ratio control exists on Android, so zoom is the persisted "aspect".
- [x] Subtitle font: Sub font → Choose TTF/OTF (SAF, ≤20 MB, copied to `files/subfonts/`); family read from the sfnt `name` table (ID 16 > 1, Windows > Mac). Exo `CaptionStyleCompat` typeface; mpv `sub-fonts-dir` + `sub-font`. Pickerless TVs show a message.
- [x] D-pad click: `navSound` → `View.playSoundEffect` (directions only, first press, honours the system sound-effects setting).
- [x] `assembleDebug testDebugUnitTest lintDebug` → BUILD SUCCESSFUL; 82 tests pass (new: SubtitleFontsTest 5, NavSoundTest 2, DbMigrationTest 2); lint 0 errors. Built with a local Google-hosted Maven Central mirror init script (Maven Central 429).
- [ ] Unverified on device: notification / lock-screen controls, background audio and FGS start on Android 12–15, result delivered after task swipe, libass `sub-font` match, font picker on TV, nav sounds.
- [x] mpv MediaSession adapter: `media/MpvSessionPlayer` (`SimpleBasePlayer` over `MpvTransport`, implemented by `MpvEngine`): play/pause, seek, ±seek step, title/duration/position/buffered; state re-published every 1 s and on in-app play/pause/seek. On fallback `session.player` switches to it (was: session dropped). Background audio now covers libmpv: `detach()` sets `vo=null` + `force-window=no`, `attach()` restores them (mpv-android `MPVView` sequence). 5 Robolectric tests with a fake transport; 87 tests total, lint 0 errors.
- [ ] Unverified on device: mpv audio continuing with `vo=null`, video restore on return, notification controls on the mpv path. (EOF gap closed below.)
- [x] mpv end-of-file → session: `keep-open=yes` (mpv pauses on the last frame at EOF instead of unloading to idle, per mpv manual: without it `eof-reached` clears immediately) and `MpvTransport.ended` = `eof-reached` → `STATE_ENDED`; seeking back returns to READY. Test `endOfFileIsReportedAsEnded` (failed to compile before, passes after); 88 tests, lint 0 errors.
- [x] libmpv completion flow: `PlaybackController.onEnded()` shared by Exo `STATE_ENDED` and the adapter's `STATE_ENDED` (1 s poll) → short-clip notice, or `save(completed)` + `onCompleted` (external caller gets `end_by=playback_completion` and the player closes). Repro was static: `onCompleted` was reachable only from the Exo listener. Test `pollAloneEmitsEndedOnce` failed first (SimpleBasePlayer captured its first state lazily, so an EOF before any read emitted nothing); fixed by capturing state in `init`. 89 tests, lint 0 errors. Not device-tested.

## Phase 25 — foreground only, speed lock, mpv EOF → progress (2026-12-02)
- [x] Removed MediaSession (`PlaybackService`, `MpvSessionPlayer`, `media3-session`, FGS permissions + service entry), background-audio setting and D-pad click sound; `MainActivity.onStop` always pauses; mpv `attach`/`detach` back to the plain surface calls
- [x] libmpv end-of-video: `keep-open=yes` + 500 ms `eof-reached` poll (`EofLatch`, one event per end, re-armed by seek back) → `onEnded()` → `save(completed)` + caller `end_by=playback_completion`
- [x] Speed: `Prefs.snapSpeed` (nearest of 1.00…1.30 step 0.05, NaN → 1×) applied to prefs, saved per-item speed (was unclamped: a stored 2.0 would have played at 2×) and `setSpeed`. Test failed to compile before, passes after
- [x] `assembleDebug testDebugUnitTest lintDebug` → BUILD SUCCESSFUL, 82 tests, lint 0 errors. Not device-tested

## Phase 26 — Windows 0.1.10 parity audit (2026-12-02)
- [x] Audit of Windows vs Android 0.4.4–0.4.5 (SPEC §15.1): speed unclamped on Windows, no subtitle font, EOF/resume equivalent in effect, no Windows code since 0.1.9, no `win-v*` release yet
- [x] SPEC §15 + `VOTING_CARD.html` + `.claude/VOTING_CARD.md` written
- [x] **User vote** — 1A + 2A + 3A + 4B (2026-12-02): Windows speed unclamped (not wanted: 1.30× lock stays Android-only), no Windows subtitle font (not wanted), end-of-video unchanged (checklist line added to `WINDOWS_TEST.md`), release 0.1.10, user closes PR #11
- [ ] Unverified on Windows: everything above (static read only)

## Phase 27 — Windows 0.1.10 packages (2026-12-02)
- [x] Code identical to 0.1.9; version bumped, SPEC §15 vote recorded. `cargo check` OK, `cargo test` 39/39, `cargo build --release --target x86_64-pc-windows-gnu` OK (Linux cross-build, stripped exe 25.5 MB)
- [x] `Nexus-Player-Setup-0.1.10.exe` (makensis 3.09, 42.1 MB) + `nexus-player-windows-0.1.10-portable.zip`; libmpv-2.dll = the build from the 0.1.8 test package (mpv v0.42.0-5-g55d3feb45, user-supplied via a draft release), provenance in `THIRD_PARTY_LICENSES.md`
- [x] `WebView2Loader.dll` is now 1.0.3800.47 (from the `webview2-com-sys` 0.39.1 crate), not the 1.0.4370.26 of earlier test packages
- [ ] Unverified on Windows: installer, exe, the 3800.47 loader with the Edge runtime, in-app update check/download against this release, everything listed in `WINDOWS_TEST.md` (incl. the new end-of-video/resume line). Not code-signed.

## Phase 28 — Windows 0.1.11: Space / c / v / window-snap report (2026-12-02)
- [x] Round trip checked on Linux libmpv 0.37 (ctypes, same options: `input-default-bindings=no`, `input-vo-keyboard=yes`): `keybind SPACE|c|v|LEFT … script-message nexus-key "<chord>"` + `keypress` deliver `['nexus-key', '<chord>']` client messages. So the mpv-window key path works; the bug is on our side
- [x] Root cause (Space/c/v): 0.1.9 refreshed saved *preset* profiles only. Anyone who ever rebound a key had a saved `Custom` fork of the old preset (only `,` `.` `S` Backspace), so Space/c/v/f/m/arrows were never bound. Failing test first (`old_custom_profile_gains_missing_defaults`), then `Profile::migrate` (schema v1 → v2): adds each mpv default whose action and chord are both unbound; moved/rebound actions are kept; `hotkeys.json` rewritten once at startup
- [x] Window snapping: mpv v0.40 `w32_common.c` read (frame style `WS_OVERLAPPEDWINDOW`; `WM_SIZING` aspect lock only when `keepaspect-window=yes`, already `no`; custom snapping only with `snap-window`), so mpv's window should snap natively. One concrete cause found in our packaging: the NSIS finish-page "Run Nexus Player" started the app from the elevated installer, and an elevated window cannot be moved by non-elevated PowerToys FancyZones. Finish page now launches through `explorer.exe` (normal user). [UNCERTAIN] this explains the edge-snap report; not reproducible on Linux
- [x] Evidence for the next report: once per run the log gets `window: mpv hwnd=… style=… thickframe=… maxbox=… elevated=… overlay=…` (Settings -> Diagnostics -> Logging ON)
- [ ] Unverified on Windows: all of the above (see `WINDOWS_TEST.md` 0.1.11 lines)

- [x] Packages: `Nexus-Player-Setup-0.1.11.exe` (42.1 MB) + `nexus-player-windows-0.1.11-portable.zip` (Linux cross-build, stripped exe 25.6 MB; libmpv-2.dll and WebView2Loader.dll unchanged from 0.1.10). `cargo test` 40/40, `cargo check --target x86_64-pc-windows-gnu` OK. Not code-signed

## Phase 29 — Next-improvements vote (2026-12-07)
- [x] Audit (SPEC §16.1); `VOTING_CARD.html` (CSS mock-ups, pros/cons, recommendations) + `.claude/VOTING_CARD.md` written
- [x] **User vote** — A + B + H (2026-12-07)
- [ ] User: run `DEVICE_TEST.md` and `WINDOWS_TEST.md`, capture a Stremio/Nuvio intent dump
- [x] Vote 16.2 A built: `IntentParser.subtitleRefs/subtitleMime` read MX-style `subs` (Uri[]) + `subs.name` (String[]) extras (allowlisted schemes, max 8, names aligned to source index); `PlaybackController.sideloadedSubtitles` → `MediaItem.SubtitleConfiguration` (SRT/VTT/SSA/ASS/TTML by extension; unknown type skipped). 3 tests failed to compile first, then pass. [UNKNOWN] Stremio/Nuvio send these keys; [UNCERTAIN] ASS renders on the Exo path; sideloaded tracks are not auto-selected; not device-tested.
- [x] Vote 16.2 B built: `DspParams.audioDelayMs` 0–500 ms, delay-line stage after the limiter in `DspEngine` (ring allocated in `configure`, cleared on `reset`/seek, silent start when raised from 0), persisted in `Prefs`, "Audio delay" slider + explainer in the Sound drawer, non-zero delay counts as non-neutral for tunneling. 6 tests failed to compile first, then pass. Known limits: audio later only; up to 500 ms of tail is dropped at end of file; PCM only (disabled on passthrough/tunneled); Exo clock behaviour with processor latency [UNCERTAIN], not device-tested.
- [x] `assembleDebug testDebugUnitTest lintDebug` → BUILD SUCCESSFUL, 86 unit tests, 0 failures (Android SDK 36 installed in this container; Gradle online, not `--offline`).
- [x] Vote 16.2 H: job snippet in `scripts/ci-rust-job.yml` (`cargo test --locked`, Windows-target `cargo check`). `.github/workflows/**` is deny-listed, so [ ] **User: append it under `jobs:` in `ci.yml`.**
- [x] Version bumped to 0.4.14 for release (A, B).

## Phase 30 — Governance audit (2026-12-14)
- [x] Governance files already present; added `paths:` frontmatter to all `.claude/rules/*.md`, `nuvio-sync-reaper.md` (pending vote), SPEC §17 vote card
- [ ] Nuvio progress sync to remote API (not in code; API [UNKNOWN])
- [x] 3-min delayed WorkManager reaper (vote §17 A): `MemoryReaper` + `NexusMemoryReaperWorker`, scheduled in `onStop`, cancelled in `onStart`; releases player/buffers + `System.gc()` hint; Room rows untouched; player rebuilt from Room on return. Not compiled or tested locally (no Android SDK in container); no disk cache exists to clear; not device-tested
- [x] Seeking: 15 s back-buffer, CLOSEST_SYNC for ≥15 s jumps, SeekAccumulator (code + tests)
- [x] HUD: Cinema Glass tokens, 44 dp targets, `snap()` transitions (`tv-ui.md`)
- [ ] `./gradlew check --offline` in this container: FAILED at configuration, `Plugin com.android.application:8.13.2 was not found` (no AGP/Android SDK in the offline Gradle cache; Gradle 8.14.3 wrapper downloaded). Not a code failure; earlier online run: 86 tests pass.
- [x] Version bumped to 0.4.15 for release (0.4.14 was never published; includes external subtitles, audio delay, memory reaper).

## Phase 31 — Theme engine, picker, seek bar (2026-12-14, SPEC §18)
- [x] `ui/theme/NexusTheme.kt` (4 token sets, per-theme fonts) + `NexusThemeManager` (DataStore `ThemeStore`, snapshot state; one blocking read in `onCreate` so frame 1 is already themed). `Hud` colours/fonts/shape are now getters over the active theme, so a switch recomposes the HUD only: PlayerView/ExoPlayer are not touched or recreated.
- [x] Themes: Minimalist Cinema (default; bare scrim, 2 dp line, amber badges, 300 ms fade-out, Manrope), Frosted Glassmorphism (65 % `#0F141E` layers + cyan→indigo edge light, pills, glowing handle, Plus Jakarta Sans), Tactical Obsidian HUD (`#0B0E14`, cyan `#00F2FE` progress, emerald `#10B981` buffer, JetBrains Mono), Cyberpunk Telemetry (void + magenta/cyan, Chakra Petch + JetBrains Mono, status cards from real values only).
- [x] Android 11 fake glass: no `RenderEffect`/backdrop blur (API 31+, and nothing blurs a SurfaceView). Translucent fill + lighter top layer + gradient border; zero offscreen layers.
- [x] Theme picker (Settings, top): 4 preview cards drawn with each theme's own tokens, D-pad Left/Right, focus = 1.05× + 3 dp `#00F2FE` ring + live preview, OK saves, leaving without OK restores the saved theme; touch tap saves.
- [x] Seek bar (`NexusSeekBar`): elapsed / total, `−remaining left`, buffer chip `+m:ss ahead · to hh:mm:ss` (amber under 10 s ahead, "fully buffered" at the end), buffered span 0→edge with edge cap, position/buffer edge glide between 250 ms samples (draw-phase only, no recomposition), focus grows the line/handle.
- [x] Atmos / Atmos Passthrough badge from the real `audio/eac3-joc` format; Dolby Vision, HDR, fps, bitrate, speech boost already real.
- [x] Not shown (code cannot provide it): 120 s demuxer gauge (buffer is 3–30 min, default 10), speech DSP formant meters, libmpv stats (no libmpv on Android since 0.4.12). AFR is shown as the setting + display Hz only.
- [x] Fonts bundled: Manrope, Plus Jakarta Sans (static 400/600 cut from variable), Chakra Petch (OFL, `THIRD_PARTY_LICENSES.md`).
- [x] Tests added (`NexusThemeTest`): theme keys, default fallback, DataStore round trip, seek geometry/buffer state.
- [ ] `./gradlew check` NOT run: this container cannot fetch AGP/Android SDK (Google Maven blocked), so none of this is compiled or tested locally. CI is the first compile. Not device-tested (Shield TV 2019): 4K frame pacing during a switch/seek, 300 ms fade, glass legibility over bright video, `tnum` digits in each font, font rendering on-device.
- [x] Version bumped to 0.4.16 for release (theme engine, picker, seek bar).

## Phase 32 — Seek bar legibility + settings layout fix (2026-12-14, device feedback on 0.4.16)
- [x] Seek bar redone as two lanes: main track (played = theme accent, remaining = dim track, 4–8 dp) and a buffer lane beneath (0→edge faint, playhead→edge full) ending in an edge marker (tick + triangle). The `+m:ss ahead · to hh:mm:ss` label rides under the marker and moves with the animated edge. Times moved above the bar (elapsed / total left, `−remaining left` right). Fills grow in on first show, then glide; handle/line grow on focus. Minimal buffer colour is now amber (was sand) so played (white) and buffered are distinct.
- [x] Theme cards draw the same renderer (two lanes, marker, label stub), so the picker shows the real bar of each theme; the live bar and picker already read the active theme token.
- [x] Fix: with Settings open on a phone the panel took all the height and squeezed the transport row/bar (screenshots). Panel is now `weight(1f, fill=false)`, so the transport is measured first and the panel scrolls.
- [x] Minimal panels 85 % black (were 60 %, unreadable over video); "ACTIVE" is a badge on the card, not beside the title.
- [x] Version 0.4.19 (after 0.4.18 from main). [ ] Not device-tested: bar legibility on Shield, entrance animation.

## Phase 32 — Video/audio quality review (2026-12-14, SPEC §19)
- [x] Audit of upscaling (none in app; Shield system upscaler not app-triggerable), DSP, AFR, A/V sync, 30→60 fps, AI subtitles written to SPEC §19 with sources and UNCERTAIN markers
- [x] `FrameRateMatcher`: loose 0.15 % tier bridges 24 ↔ 23.976 when no stricter mode exists; exact-error tiebreak; `FrameRateMatcherTest` (5 tests)
- [x] `DiagLog` lines for `onDroppedVideoFrames` and `onAudioUnderrun`
- [ ] Not compiled locally (no Android SDK); CI first compile. Not device-tested on Shield TV 2019
- [ ] Vote §19.3 B–E (DSP quality pass, negative audio offset, AI subtitles, interpolation)
- [x] Vote §19.3 B (partial): stereo dialogue/presence/mud on mid only, TDF2 biquads, TPDF dither (non-neutral DSP, 16-bit); new test `stereoVoiceBoostLeavesSideSignalUntouched`. Look-ahead limiter and click-free delay not built. Not compiled locally, not listened to on a Shield.
- [x] Version bumped to 0.4.18 for release (AFR bridge, DSP quality pass; 0.4.17 reserved for PR 40).
- [x] Version bumped to 0.4.19 for release (supersedes unpublished 0.4.18: AFR bridge, DSP quality pass, drop diagnostics).
- [x] Version bumped to 0.4.20 for release (seek bar legibility, picker, Settings layout; 0.4.19 shipped AFR/DSP).
- [x] Vote §19.3 D built (not merged/released, owner decision pending): whisper.cpp vendored under `app/src/main/cpp`, `subs/` package (model store, fast PCM sink, decode session, controller), prompt + Subtitles-panel button + Settings row, RTF readout and auto-stop; unit tests `subs/AiSubsTest`. Native code compiled on an x86 host only; the Android NDK build, Kotlin, and everything on-device are untested until CI/Shield.
- [x] Version bumped to 0.4.21 for release (AI English subtitles, opt-in).
- [x] Audio low-end fix (SPEC §19.3 addendum): neutral DSP bit-exact, limiter ceiling 0 dBFS when nothing boosts; tests neutralLeavesLoudBassBitExact, cutOnlySettingsDoNotLimitLoudBass. Cause is a simulation + code reading, not heard on a Shield.

## Phase 33 — MX-style single seek bar (2026-12-14)
- [x] Seek bar is one continuous track (MX Player style): remaining dim, buffered-ahead extends from the playhead in the same bar (buffer colour), played in accent on top, taller tick at the buffer edge; `+m:ss ahead · to hh:mm:ss` label stays tied to the edge. Replaces the two-lane design of Phase 32. Theme cards use the same renderer. No version bump (release owned by the quality thread). Not device-tested.
- [x] Version bumped to 0.4.22 for release (audio low-end fix + seek bar PR 44).
- [x] App icon: adaptive launcher icon (Glass Play) + TV banner, replaces placeholder; untested on device
- [x] Version bumped to 0.4.23 for release (new Glass Play app icon + TV banner, PR 46).

## Phase 34 — Windows parity with Android 0.4.24, 0.1.12 (2026-12-15, SPEC §21)
- [x] Owner chose the full scope. Pure logic in `nexus_core` with tests: `media::{stall,seek,buffer,clarity}`, `subs` (SRT merge, block planning, RTF governor, model table), `subs_io` (SHA-1-verified download over loopback test, whisper discovery), settings `clarity`/`theme`/`ai_model`.
- [x] Shell: stall driver in `player_status`, seek flags in `player_cmd` and hotkeys, `set_clarity`, `set_theme`, `ai_subs_*`; UI: single-bar seek bar with buffer edge + label, theme tokens + picker, clarity slider, AI subtitles section; Glass Play `icon.ico` (7 sizes); `scripts/ci/windows.yml` proposed.
- [x] `cargo test` 59 passed (Linux); `cargo check --target x86_64-pc-windows-gnu` clean; UI checked in headless Chromium with a mocked `invoke` (theme preview/save, clarity, seek bar fill/label, 44 px targets, AI button).
- [ ] Nothing run on Windows. `whisper-cli.exe` must be supplied by hand. CI workflow needs a person to copy it into `.github/workflows/`. No release built; merge/release not approved.


## Phase 35 — Windows buffering, seeking, diagnostics path, 0.1.13 (2026-12-15, SPEC §22)
- [x] Tuner: forward cache ¼ free RAM up to 2 GiB, 60 s back buffer, read-ahead ceiling 1800 s, seekable cache, 2 MiB stream buffer; proxy copy buffer 1 MiB; scalers `spline36`/`mitchell` (no shaders); `hwdec` unchanged.
- [x] Settings: Smooth motion (frame blending, default off) and Disk cache (default off) with persisted flags; export writes a file to Downloads and shows its path, Open folder button.
- [x] Tests: tuner caps/pairs, smooth/disk pairs, export filename, settings round trip. Version 0.1.13.
- [ ] Nothing run on Windows; merge/release not approved.

## Phase 36 — Windows release job (2026-12-15)
- [x] `scripts/ci/windows.yml`: `release` job on `win-v*` tags (mingw cross build, SHA-256 checks of libmpv archive/DLL and WebView2Loader.dll, NSIS installer + portable zip, pre-release, not latest). `scripts/windows/package.sh` + `README.txt` template + `WEBVIEW2_LICENSE.txt`; `windows-installer.nsi` takes `-DSRC`/`-DOUTFILE`.
- [x] Checked locally: `cargo build --release --locked --target x86_64-pc-windows-gnu` (3m27s), package.sh produced installer and zip (with 0.1.12 exe), YAML parses.
- [ ] Workflow never run on GitHub; a person must copy it to `.github/workflows/windows.yml`. SourceForge download from a runner untested.

## Phase 37 — Performance audit F7 + F1 + F6 + F3 (owner vote, 2026-12-18)
- [x] F7 `diag/SessionStats.kt`: dropped frames/events, underruns, stalls, seek p50/p95, decoder, displayHz, ART GC count → `session:` line in the diagnostics State.
- [x] F1 `PlayerScreen` UI clock writes `now` only while overlay, stats, scrub or a HUD timer (+500 ms) is live; idle playback no longer recomposes 4×/s.
- [x] F3 `afr/FrameRateEstimator.kt`: fps from 30 rendered-frame PTS deltas (median, snapped to a standard rate within 1 %) when the container has none; display mode id cleared in `release()`.
- [x] F6 `scripts/ci-android-release-job.yml` (`assembleRelease lintVitalRelease`); DEVICE_TEST sections 5–8.
- [ ] Not compiled locally (no Android SDK); CI is the first compile. Not run on a Shield. **User: append the F6 job to `ci.yml`.** Merge/release not approved.

## Phase 38 — Phone-to-Shield casting, Phase 1 scaffold (2026-12-20, SPEC §24)
- [x] Audit: no Ktor/NSD code; double-tap, seek bar, soft volume, AFR already exist and are reused.
- [x] Rules: `.claude/rules/cast-engine.md`, `device-discovery.md`, `ui-hud.md`; `CLAUDE.md` pointers; settings: `defaultMode: auto`, Edit deny for workflows/keystores/.env (Stop build hook already existed).
- [x] Design skills `taste`, `unslop`, `impeccable` already installed as plugins; `ui-hud.md` sets the pass order.
- [x] Vote SPEC §24: Option A (C1+C2 first, HUD in PR 2), 2026-12-20.
- [ ] Verification build not run: no Android SDK in this container; CI is the first compile.
- [x] C1+C2 code (SPEC §24 Option A): `cast/` (`CastRules`, `CastMessage` codec, `Pairing`, `CastServer` Ktor CIO, `CastProtocolEngine` client, `DeviceDiscoveryManager` NSD + ping, `CastBus`), `service/ShieldCastDaemon`, Room v3 `CastDeviceEntity`/`CastDeviceDao` + `MIGRATION_2_3`, MainActivity heartbeat + command hook + TV-only daemon start + PIN on Home. Ktor 3.3.3.
- [x] Tests written: codec, rules, pairing, loopback server (auth, PIN→token, commands, heartbeat), DB 2→3.
- [x] CI green (assembleDebug, 146+ unit tests incl. loopback server, lint). Not run on a device. Unverified on device: background `startActivity` from the daemon, `connectedDevice` FGS permission set, NSD `resolveService` on API 34+, R8 with Ktor.
- [ ] Not built yet: Cast bottom sheet + Remembered Devices UI, phone-side pairing UI, auto-start on boot, C3 HUD (next PR).
- [x] Phone side (SPEC §24 C1 sheet + C3): `CastSession` (scan, remembered devices, ping, connect/PIN, cast, stop), `ui/cast/CastSheet` (Remembered Devices, Online/Offline), `ui/remote/SmartRemoteHUD` (double-tap halves ∓10 s + LongPress haptic, `isScrubbing` bar, `mm:ss / mm:ss` heartbeat clock, edge overlay), Cast button in `PlayerScreen` (phone only), volume keys → TV while casting, `RemoteLogicTest`.
- [ ] Design skills `taste`/`unslop`/`impeccable` were NOT executed on the HUD; the rules were applied by hand (no emoji, no glow/gradient, 44 dp targets, mono timecode). Run them once on a device screenshot.

## Share to player (SPEC §25, 2026-12-22)
- [x] `ShareActivity` + `ShareLink` parser, `ShareLinkTest`.
- [ ] Unverified on a phone: YouTube and Facebook embed playback, Facebook short-link redirect, shared-file permission hand-off.

## Audit and 0.6.0 (SPEC §26, 2026-12-22)
- [x] Playback, resume, AFR, memory-reaper and cast fixes; CI green.
- [ ] Unverified on device: all of the above.
- [x] 0.6.1: Facebook short links resolved with a non-browser User-Agent (0.6.0 showed "Video unavailable" on a shared Reel); Direct Share shortcut.
- [ ] Unverified on a phone: the Reel fix (facebook.com is blocked in the build container) and top-row placement.
- [x] 0.6.2: speeds 1.5/1.75/2×; embed controls, Facebook autoplay, double-tap seek, rotation fit.
- [ ] Unverified on a phone: every 0.6.2 embed behaviour (facebook.com and youtube.com are blocked in the build container).

## Full review (SPEC §29, 2026-12-23)
- [x] Android: video opened after a memory reap was replaced by the old one; AI subtitle stop/restart races; upload dialog on a closed screen; redaction gaps; credential backup; resume key collision.
- [x] Windows: log rotation across restarts; redaction gap; AI subtitle temp files per run.
- [x] `cargo test` 63 pass; `cargo check --target x86_64-pc-windows-gnu` passes; redaction tests run with standalone kotlinc (fail before, pass after).
- [ ] No Android SDK here: CI is the first full compile. MainActivity, AI subtitle and upload-dialog fixes have no automated test. Nothing run on a device.

## UI and performance pass (2026-12-23)
- [x] Windows: playlist remove button was pushed off-screen by long titles; sliders were 16 px tall; inputs used the system font; 11 px gap under drawers. Screenshot with a mocked backend: all controls ≥ 44 px.
- [x] Windows: settings no longer hashes the 75–142 MB AI model to show "downloaded" (use still verifies SHA-1).
- [x] Android: seek bar touch strip 40 → 44 dp. Buttons, sliders, theme cards, cast sheet and share bar already ≥ 44 dp; idle HUD tick already guarded.
- [ ] Not run on a device or on Windows.

## UI/UX overhaul (SPEC §30, 2026-12-24)
- [x] Phase 1: audit and voting card (5 concepts + current).
- [x] Concept pick: 2 Projection Booth.
- [x] Phase 2: theme, fonts and layout (Android, Windows); Windows bar screenshot with a mocked backend.
- [ ] Not run on Shield, phone or Windows hardware.

## Projection Booth tuning (SPEC §31, 2026-12-24)
- [x] Tungsten focus ring, full button row, small title, solid seek bar.
- [ ] Not run on a device.

## Review pass (SPEC §35, 2026-12-26)
- [x] Bug, memory and UI fixes with tests; governance and docs updated. Device behaviour unverified.

## Phase 1 audit (SPEC §36, 2026-12-26)
- [x] Audit N1–N10; `cargo test` 63 pass; 0.7.4 APK manifest checked.
- [x] Rules corrected and re-scoped; `ARCHITECTURE.md` playback path and trust boundaries; DEVICE_TEST section 3 (libmpv was removed in 0.4.12).
- [x] Token-skill repositories reviewed, nothing vendored.
- [x] `VOTING_CARD.html` and `.claude/VOTING_CARD.md`.
- [x] Owner vote: 1A, 2A, 3A, 4B (2026-12-26).
- [x] Phase 2 code and tests for 1A and 4B (SPEC §36.4).
- [ ] Nothing run on a device; no Android SDK in this container.

## Speed changes (SPEC §37, 2026-12-27)
- [x] No back-buffer, async decoder queueing, 1 s start on fast downloads, optional disk buffer. DiskBuffer and StartPolicy tests pass with standalone kotlinc.
- [ ] Nothing run on a device.

## Audit and features (SPEC §38, 2026-12-30)
- [x] Two cast/resume bug fixes, Picture mode, sleep timer, ends-at time.
- [ ] Not run on a device.
