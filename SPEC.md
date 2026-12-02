# Nexus Player — SPEC.md (V2 Build)

<!-- Source of truth for reviewer.md. Confidence tags: [ESTABLISHED] [PLAUSIBLE] [UNCERTAIN] [UNKNOWN]. -->

## 0. Phase 1 Audit (2026-11-26)
- Repo state: 1 commit (`f1eb8dc`), only `README.md` (1 line). No `CLAUDE.md`, `SPEC.md`, `FEATURE_PROGRESS.md`, Gradle, or Cargo project existed. [ESTABLISHED]
- De-dup result: zero existing implementations → no feature collisions; every pillar is net-new. [ESTABLISHED]

## 1. Vote
- [x] **Option A [RECOMMENDED]** — Full 7-pillar build (dual-core decode + DSP + EQ/Voice Boost + SW volume/D-pad HUD + intent header relay + SQLite resume + AFR + Compose TV HUD).
- [ ] **Option B** — Basic video player view only (no DSP, no D-pad volume mapping).

Status: **VOTED — Option A (2026-11-26).** Phase 2 unlocked.

## 2. Targets & Stack
| Target | Stack |
|---|---|
| Android Mobile + TV | Kotlin, Media3 ExoPlayer, Jetpack Compose + `androidx.tv:tv-material` 1.0.0, Room (SQLite), libmpv (mpv-android build) |
| Windows desktop | Tauri 2 (Rust) + libmpv; DSP via mpv `--af=lavfi=[...]` |

## 3. Seven Pillars — Acceptance Criteria

### P1 Dual-Core HW Decode
- Primary: Media3 ExoPlayer with `DefaultRenderersFactory` (HW MediaCodec first). Fallback to libmpv on `PlaybackException` decoder errors or known-unsupported codec (VC-1, AV1 10-bit on devices lacking HW AV1).
- `DefaultLoadControl`: min = max = user setting 3 (default) / 10 / 20 / 30 min (continuous refill), start 0.5 s / rebuffer 1 s, back-buffer 15 s (2026-11-29, §7). Byte cap = min(heap/2, 100–500 MB from getMemoryInfo) is the effective limit for 4K. (Revised 2026-11-26 per user request; was 60 s / 5 s.)
- Constraint: 60 s @ ~80 Mbps 4K ≈ 600 MB; must cap via `setTargetBufferBytes` + `setPrioritizeTimeOverSizeThresholds(false)` on low-RAM TV boxes. [PLAUSIBLE: arithmetic]
- "Zero-buffer" is a goal, not a guarantee — network-bound. [ESTABLISHED]

### P2 Dialogue Boost + Bass Preservation DSP
- Custom `androidx.media3.common.audio.AudioProcessor` chain injected via `DefaultAudioSink.Builder().setAudioProcessors(...)` in overridden `DefaultRenderersFactory.buildAudioSink`. [ESTABLISHED]
- Peaking/band boost 1–4 kHz + DRC compressor; low-shelf preserve 20–250 Hz; output limiter.
- **Hard constraint:** AudioProcessors run on PCM only. Passthrough/bitstream (DTS-HD, TrueHD, E-AC-3 to AVR) bypasses all DSP. UI must disable DSP controls and show "PASSTHROUGH" when active. [ESTABLISHED]

### P3 EQ Suite
- Presets: Off (Flat), Dialogue Boost, Vocal Isolation, Night Mode (DRC), Custom 5-Band.
- Voice Boost slider 0–12 dB, applied live (atomic param swap, no sink re-init).

### P4 Software Volume + D-Pad
- 0–200 % gain. `Player.setVolume` is 0.0–1.0 only → >100 % done in DSP gain stage with true-peak limiter. [ESTABLISHED: Media3 volume range]
- D-Pad Up/Down ±5 % with vertical HUD bar — **only when controls overlay is hidden** (otherwise D-pad = focus navigation). [PLAUSIBLE: avoids focus conflict]
- D-Pad Left/Right seek 2/3/5/10 s (user setting). Thumbnail preview requires source trickplay (HLS I-frame / sprite sheet); degrade to timecode-only when absent. [PLAUSIBLE]

### P5 Intent Interceptor
- `ACTION_VIEW` filters for `http(s)`, `content`, `file`, MIME `video/*`, `application/x-mpegURL`, `application/dash+xml`.
- Header extraction: support `headers` String[] key/value extra (MX Player convention). [PLAUSIBLE] Stremio/Nuvio exact extra keys: [UNKNOWN] — must be captured from a real intent dump (`adb shell dumpsys activity intents` / log) before implementation.
- Headers injected via `DefaultHttpDataSource.Factory().setDefaultRequestProperties(...)`; mpv via `http-header-fields`. [ESTABLISHED]
- `magnet:` links: neither ExoPlayer nor mpv streams torrents natively → out of scope unless a torrent engine is added. [ESTABLISHED]
- Validate URL scheme allowlist; redact `Authorization`/cookies in logs.

### P6 SQLite Resume
- Room entity: `mediaKey, positionMs, durationMs, completed, audioTrackId, subtitleTrackId, speed, updatedAt`.
- Auto-resume or prompt (setting). Speed 0.5–3.0× global + per-item override via `PlaybackParameters`.

### P7 AFR + Compose TV
- AFR: match `Display.Mode.refreshRate` to source fps via `WindowManager.LayoutParams.preferredDisplayModeId`; `Surface.setFrameRate` (API 30+) for seamless cases. [ESTABLISHED]
- Compose TV: focus scale 1.05×, 3 dp `#00F2FE` border, `snap()` transitions.

## 4. Cross-Cutting
- Diagnostic logging: toggle, default OFF, zero overhead when off; secret redaction (`Authorization`, cookies, API keys → `[REDACTED]`); 1-tap "Export Diagnostic Package" → single `.txt`.
- UI tokens: Obsidian `#0B0E14`, Mint `#10B981`, Amber `#F59E0B`, Cyan `#00F2FE`; Inter (UI), JetBrains Mono (metrics); 44 dp touch, 8 dp grid.

## 5. Open Risks
1. libmpv licensing — resolved 2026-11-29 by choosing GPLv3+ for the app (LICENSE added). Basis: the AAR maintainers' README (main branch) states effective binary licence GPL-3.0-or-later (mpv GPL-2.0+, FFmpeg `--enable-gpl --enable-version3`). Verified at tag v1.0.0: `buildscripts/scripts/ffmpeg.sh` configures FFmpeg with `--enable-gpl --enable-version3` [ESTABLISHED]; the "effective licence" statement is from the maintainers' README on `main` [PLAUSIBLE for 1.0.0]; not legal advice
2. Tauri 2 + libmpv window embedding on Windows (wid embed vs render API). [UNCERTAIN]
3. Stremio/Nuvio header extra format. [UNKNOWN]

## 6. UI/UX Redesign — Cinema Glass (Phase 1 audit, 2026-11-27)

### 6.1 Audit of current UI (`app/src/main/java/com/nexus/player/ui/`)
- Tokens already in `Hud` object: Obsidian `#0B0E14`, Cyan `#00F2FE`, Mint `#10B981`, Amber `#F59E0B`; panel `#CC121822`; 8 dp radius glass = tint + 1 dp cyan-16 % border, **no blur**. [ESTABLISHED: Hud.kt]
- Overlays toggle via plain `if (...)` blocks — no `AnimatedVisibility`/`tween` anywhere → already 0 ms snap. [ESTABLISHED: grep of app/src/main/java]
- Transport: single bottom glass card (seek bar + timecode + `LazyRow` of 10 text buttons: −Ns, Play, +Ns, Sound, Audio, Subs, Speed, Stats, Settings, Zoom reset); panels open **above** the bar, not as a side drawer. [ESTABLISHED: PlayerScreen.kt:287–335]
- TV focus: `HudButton` = tv-material `Button`, 1.05× scale, 3 dp cyan border, ≥44 dp. Seek bar + `StepSlider` mirror it manually. [ESTABLISHED: Hud.kt]
- Volume HUD: right-edge 56×280 dp glass column, 0–200 %, amber above 100 %. Seek HUD: centered timecode text only. [ESTABLISHED: PlayerScreen.kt:242–262]
- Fonts: system Sans/Monospace stand-ins; Inter / JetBrains Mono not bundled. [ESTABLISHED: Hud.kt comment, FEATURE_PROGRESS]
- Icons: none — every control is a text label. [ESTABLISHED]
- Windows (Tauri 2) shell: does not exist yet (FEATURE_PROGRESS X2 ⬜). Desktop "redesign" = new build. [ESTABLISHED]
- Package/applicationId is `com.nexus.player`, not `com.fitzy.nexusplayer`. [ESTABLISHED: app/build.gradle.kts]

### 6.2 Technical constraints on the requested design
- Compose has no CSS-style `backdrop-filter`; `Modifier.blur` blurs the composable's own content (API 31+). Real backdrop blur needs a library (e.g. Haze) and cannot sample a `SurfaceView` video layer. [PLAUSIBLE: SurfaceView renders on a separate compositor layer] → Android glass = translucent tint + hairline border; true blur only on Windows WebView2 (CSS `backdrop-filter`). I'm not certain — verify before acting.
- Scrub thumbnails need source trickplay (HLS I-frame playlist / sprite sheet); fallback remains timecode-only. [ESTABLISHED: SPEC §3 P4]
- EQ "visualizer bars" can show configured band gains; a live spectrum needs a new PCM FFT tap in `DspEngine`. [ESTABLISHED: no FFT code in repo]
- Violet `#7C3AED` as a solid accent is compatible with the anti-slop rule (which bans purple→pink *gradients*), but adds a 5th accent. [PLAUSIBLE]

### 6.3 Vote
- [x] **Option A [RECOMMENDED] — Material Cinema Glass HUD**: Obsidian `#0B0E14`, translucent glass transport bar, right-side Sound drawer (Voice Boost 0–12 dB, DRC, 5-band EQ bars), vertical volume HUD, `#00F2FE` 3 dp focus, icon+label buttons, 0 ms snap.
- [ ] **Option B — Material 3 Adaptive Media Surfaces**: M3 tonal surfaces, tonal control cards, standard bottom-sheet/drawer menus.
- [ ] **Option C — Minimalist Monochrome HUD**: `#000000` black glass, sharp white outline controls, monospace timecode focus.
- Sub-decisions: [x] rename applicationId → `com.fitzy.nexusplayer` (breaks in-place update / Room data of installed builds) · [x] include Violet `#7C3AED` secondary accent (selected tracks / active presets) · [x] keep current 2/3/5/10 s seek setting.

Status: **VOTED — Option A (2026-11-27).** Phase 3 build unlocked.

## 7. Performance Engine Update — Dual-Engine, Memory Governor, Fast Seek (Phase 1 audit, 2026-11-27)

### 7.1 Audit vs request (`app/src/main/java/com/nexus/player/`)
- Already built: Media3 + `DefaultLoadControl` (user buffer 3/10/20/30 min, default 10; 30 s back; byte cap heap/2 ≤ 768 MB); `SeekAccumulator` + `CLOSEST_SYNC` ≥15 s, 80 ms settle; `DspEngine` (Voice Boost 0–12 dB, 5-band EQ, DRC, 0–200 % limiter, passthrough/tunneled bypass); AFR via `preferredDisplayModeId`; `PlayerView` (SurfaceView default → MediaCodec→Surface is already zero-copy); Cinema Glass HUD. [ESTABLISHED: PlayerFactory.kt, PlaybackController.kt]
- Missing: libmpv/NDK/JNI (no `cpp/`), `DualPlaybackEngine`, `onTrimMemory`/`getMemoryInfo` use, in-RAM cue index, sprite-sheet trick-play, Vulkan tone-mapping. [ESTABLISHED: grep]
- Request paths `src/media/…` do not exist → use `com.nexus.player.media.*`. `ui-hud.md` request = existing `tv-ui.md` (no duplicate). `audio-dsp.md` already exists (unchanged).

### 7.2 Conflicts / constraints
- Buffer: request 60–120 s fwd, 100–500 MB, 15 s back vs current user-set 10 min, ≤768 MB, 30 s back. Proposal: governor sizes bytes (100–500 MB), time ceiling stays the user setting (add 1/2 min presets), back-buffer 15 s. [PLAUSIBLE]
- Exo has no "demuxer packet ring buffer"; its `SampleQueue`/`Allocator` is the equivalent. mpv exposes `demuxer-max-bytes`/`demuxer-max-back-bytes`. [ESTABLISHED]
- "<30 ms" seek: network-independent only for in-buffer targets; untested. [UNCERTAIN]
- libmpv on Android via Vulkan (`gpu-next`) and Dolby Vision P5/P7/P8 mapping: build/driver dependent. [UNCERTAIN — verify before acting]
- libmpv licence (LGPL vs GPL) and NDK build cost: SPEC §5 risk 1 still open. [UNCERTAIN]
- Dolby Atmos/DTS-HD passthrough already follows `audio-dsp.md`; 32-bit float = `setEnableFloatOutput` (device dependent). [PLAUSIBLE]

### 7.3 Scope of build if approved
Governor + trim hook + 15 s back-buffer; cue-index cache + sprite trick-play; `DualPlaybackEngine` + libmpv JNI (staged, behind licence gate); gesture/engine-toggle HUD additions.

### 7.4 Vote
- [x] **Option A [RECOMMENDED] — Dual-engine suite**: Exo + libmpv Vulkan fallback + memory governor (100–500 MB, 15 s back, trim hook) + fast seek/cue cache/sprites + AFR + speech DSP + Obsidian HUD.
- [ ] **Option B** — Standard Exo only (no libmpv, no new DSP); governor + seek work limited to Exo.

Status: **VOTED — Option A (2026-11-29).** Phase 2 build unlocked.

### 7.5 libmpv source vote (2026-11-29)
- Verified: `dev.jdtech.mpv:libmpv:1.1.0` pom = GPL-3.0-or-later, AAR 51.5 MB. [ESTABLISHED: Maven pom] Vulkan/gpu-next/DV in that build: [UNKNOWN]. GPL impact on the whole APK: [UNCERTAIN] — verify.
- [x] **Option A [RECOMMENDED]** — Prebuilt AAR, app released GPLv3+.
- [ ] **Option B** — Self-built LGPL libmpv/FFmpeg in CI.
- [ ] **Option C** — Defer libmpv; build cue-index cache, sprites, gesture HUD on Exo.

Status: **VOTED — Option A (2026-11-29).** App licence: GPLv3+.

### 7.6 Next-step vote (2026-11-29)
- [x] **Option A [RECOMMENDED]** — mpv audio/subtitle track menus.
- [ ] **Option B** — Remote trick-play (HLS I-frame / sprite VTT).
- [ ] **Option C** — Cue-index cache wrapper.
- [ ] **Option D** — Pause; device-test governor, fallback, sprites.

Status: **VOTED — Option A (2026-11-29).**

### 7.7 Next-step vote (2026-11-29)
- [x] **Option A [RECOMMENDED]** — Device-test kit (seek/fallback/governor logging + checklist).
- [ ] **Option B** — libmpv parity (zoom, >100 % volume, saved tracks).
- [ ] **Option C** — Release readiness (native-lib licence check, LICENSE file, version bump).
- [ ] **Option D** — Remote trick-play (HLS I-frame / sprite VTT).

Status: **VOTED — Option A (2026-11-29).**

## 8. Seek/Buffer Visibility, Clarity Engine v2, Explainers, Polish (Phase 1 audit, 2026-11-29)

### 8.1 Audit vs request
- Buffered bar exists (`PlayerScreen.SeekBar`, `bar(buf/d, 0x4000F2FE)`) but is 25 % cyan under cyan progress → low contrast; no "ahead" readout; on libmpv `buffered = positionMs` (wrong, no cache value read). [ESTABLISHED: PlayerScreen.kt:153,483]
- Seek: `SeekAccumulator` (80 ms settle), CLOSEST_SYNC ≥15 s, 10 min fwd buffer, 15 s back, rebuffer resume 250/500 ms, OkHttp pooled. [ESTABLISHED]
- DSP: dialogue peak 2 kHz Q0.67 (+preset+Voice Boost ≤18 dB), low-shelf 120 Hz bass preserve, M/S side cut (stereo only), feed-forward DRC, −1 dBFS sample-peak limiter, 5-band EQ. No high-pass, no presence/sibilance control, no look-ahead, no adaptive speech detection. [ESTABLISHED: DspEngine.kt]
- No per-setting explanations in Settings/Sound panels. [ESTABLISHED: grep]
- "Instant" seek is network/server bound outside the buffered range; in-buffer seeks are bounded by decoder restart. Latency unmeasured. [UNCERTAIN]
- "Best possible" voice clarity is subjective and content-dependent; needs A/B on real files. [UNCERTAIN]

### 8.2 Vote (pick any combination)
- [x] **A [RECOMMENDED]** — Buffer-ahead bar + faster fill (mint segment, `+Ns` readout, real mpv cache, lower start/rebuffer thresholds, seek-into-buffer logged).
- [x] **B [RECOMMENDED]** — Clarity Engine v2 (80 Hz high-pass, 3 kHz presence, soft de-esser, speech-weighted compressor, `Clarity` 0–100 %; atomic swap, tests).
- [x] **C [RECOMMENDED]** — Explainers: `?` text for every Sound/Settings control.
- [ ] **D** — App-wide audit pass (findings list first, fixes only to what you approve).
- [ ] **E** — Hold.

Status: **VOTED — A+B+C (2026-11-29).**

## 9. Subtitle Position & Style Controls (Phase 1 audit, 2026-11-30)

### 9.1 Audit vs request
- Already built and voted (§1, §7.4, §7.5, §8.2): Exo→libmpv fallback (`FallbackPolicy` + `MpvEngine`, no class named `DualPlaybackEngine`), `DemuxerMemoryGovernor` (100–500 MB, 15 s back, trim hook), AFR, `DspEngine` (Voice Boost/EQ/DRC/Clarity, 0–200 %), D-pad volume HUD, Cinema Glass HUD. [ESTABLISHED: SPEC §7–8, FEATURE_PROGRESS]
- Net-new: subtitle vertical offset + persisted subtitle style. `SubtitleView` style is hard-coded (white, outline, 1.15× size) and nothing is persisted; no `sub-margin-y`/`sub-pos` use on mpv. [ESTABLISHED: PlayerScreen.kt:217-220, grep]
- Conflicts resolved to existing rules: paths `src/…` → `com.nexus.player.*`; 60–120 s forward cache → user setting 10/20/30 min stays (`media-engine.md`); Space Grotesk → bundled Outfit/Inter (`tv-ui.md`); `ui-hud.md` = existing `tv-ui.md`; 32-bit float = `setEnableFloatOutput`, device-dependent. [ESTABLISHED]
- Exo has no px margin, only `setBottomPaddingFraction` (fraction of view height), so 0–250 px is converted per view height; mpv `sub-margin-y` is in OSD pixels. [PLAUSIBLE]
- mpv subtitle rendering in the prebuilt AAR needs libass. [UNKNOWN]

### 9.2 Vote
- [x] **Option A [RECOMMENDED] — Subtitle offset + persisted style**: 0–250 px slider (Exo bottom-padding fraction, mpv `sub-margin-y`), font size, outline, shadow, background opacity; persisted, live apply, unit-tested px↔fraction math. Everything else requested is already shipped.
- [ ] **Option B** — Hold; device-test 0.4.0 first.

Status: **VOTED — Option A (2026-11-30).**

## 10. Windows Ultra Performance Suite — Hotkeys, Profiler/Auto-Tuner, Fast Seek, Speech DSP (Phase 1 audit, 2026-11-30)

### 10.1 Audit vs request
- No `src-tauri/`, `Cargo.toml` or Rust code exists; Windows shell (FEATURE_PROGRESS X2) not started. Every item below is net-new on Windows. [ESTABLISHED: repo listing]
- Android already ships: governor (100–500 MB, 15 s back, trim hook), `SeekAccumulator`, 0 ms snap HUD, AFR, DSP (Voice Boost, Clarity, EQ, DRC, 0–200 %), zoom. [ESTABLISHED: SPEC §6–9]
- Android has no key remapping (hard-coded `onPreviewKeyEvent` in `PlayerScreen.kt`), no aspect cycle, frame step, screenshot, or hardware profiler (only `getMemoryInfo`). [ESTABLISHED: grep]
- Request paths/rules mapped: `src-tauri/src/{input,system,media}/`; new rules `windows-player.md`, `hotkey-engine.md`, `auto-tuner.md`. `.claude/settings.json`: added `Read(src-tauri/target/**)` deny and a guarded `cargo check` Stop hook (no-op until `src-tauri/Cargo.toml` exists).

### 10.2 Corrections / risks in the request
- "VRAM ring-buffer 100–500 MB": mpv's demuxer cache lives in system RAM, not VRAM; sized from available RAM. [ESTABLISHED: mpv `demuxer-max-bytes`]
- "`gpu-api=vulkan` or `d3d11va`": `gpu-api` takes `vulkan`/`d3d11`/`opengl`; `d3d11va` is a `hwdec` value. [ESTABLISHED]
- 15 s back-buffer: mpv exposes bytes (`demuxer-max-back-bytes`), not seconds; seconds need a bitrate-based sizing. [ESTABLISHED]
- 60–120 s forward cache (`demuxer-readahead-secs`) is a Windows setting; Android keeps the 10/20/30 min user setting (`media-engine.md`). [ESTABLISHED]
- `NtSetTimerResolution(5000, TRUE, …)` = 0.5 ms in 100 ns units; undocumented API; granted value is hardware-limited; Windows 10 2004+/11 changed timer-resolution to per-process and may ignore it for occluded windows. [PLAUSIBLE — verify before acting]
- "<30 ms" backward seek: only plausible inside the cache; still bounded by keyframe/decoder restart. [UNCERTAIN]
- X3D CCD detection has no direct API; infer from L3 size per cache group. P/E cores via `EfficiencyClass`. [PLAUSIBLE]
- PotPlayer/VLC default key tables: [UNKNOWN] — must be sourced from each app's documentation before presets ship.
- 32-bit float: mpv filters run float internally; WASAPI shared mode converts to the mixer format. [PLAUSIBLE]
- Tauri 2 + libmpv embedding (wid vs render API) and WebView2 transparency over video: SPEC §5.2 still open. [UNCERTAIN]
- Browser launch: build container is Linux, `cmd.exe` unavailable; open `VOTING_CARD.html` manually.

### 10.3 Vote
- [x] **Option A [RECOMMENDED] — Full Ultra Suite**: Rebindable Keyboard Shortcuts (PotPlayer/MPV/VLC Presets) + Device Hardware Profiler & Auto-Tuner + Zero-Animation 0 ms Snap UI + Dual-Stage Instant Seeking (15 s Back-Buffer / 120 s Forward Buffer) + Speech Isolation DSP + 0.5 ms Kernel Timer Lock.
- [ ] **Option B** — Basic Hotkeys Only (No Auto-Tuner or Instant Back-Buffer).

Status: **VOTED — Option A (2026-11-30).** Phase 2 build unlocked.

## 11. Playlist Drawer & Magnet Stream Proxy (Phase 1 audit, 2026-11-30)

### 11.1 Audit vs request
- Net-new: no playlist, torrent, `src/` frontend, `package.json` or Tauri shell exists (only `src-tauri/` logic crate, FEATURE_PROGRESS Phase 8). [ESTABLISHED: repo listing]
- `ARCHITECTURE.md` and `.claude/rules/torrent-stream.md` were referenced but missing; the rules file is now written (pending this vote), `ARCHITECTURE.md` is not created. [ESTABLISHED]
- Android has no playlist either; scope is Windows only. [ESTABLISHED: grep]

### 11.2 Corrections / risks
- `SEEK_SEQUENTIAL` is not a known API flag; sequential download plus read-offset piece priority is the mechanism. Pure sequential order stalls seeks to file tail. [PLAUSIBLE]
- Torrent engine choice (pure-Rust crate such as `librqbit` vs libtorrent-rasterbar FFI): suitability, streaming support and licence unverified. [UNKNOWN — verify before acting]
- Loopback proxy: `127.0.0.1` only, Host check, token (see `torrent-stream.md`). The request's address text was garbled; loopback is assumed. [PLAUSIBLE]
- Stremio/Nuvio "streams" are treated as HTTP URLs plus headers; addon protocol and header keys are unverified (SPEC §5.3). [UNKNOWN]
- Drag-drop: Tauri 2 delivers dropped file paths; dropped URL/magnet text arrives via the WebView. M3U/M3U8 import-export (`#EXTM3U`/`#EXTINF`) is plain text. [PLAUSIBLE]
- Frontend stack is unspecified; default plain TypeScript + Vite, no framework, `snap` 0 ms UI, tokens from `tv-ui.md`. [PLAUSIBLE]
- No indexers or content sources are bundled; content legality is the user's responsibility.

### 11.3 Vote
- [x] **Option A [RECOMMENDED] — Playlist + magnet proxy, staged**: stage 1 drawer (drag-drop local/URL/magnet/Stremio/IPTV, badges `[Local]` `[Magnet]` `[Stream]` `[Stremio]`, search filter, loop/shuffle, auto-next, `.m3u8` export); stage 2 torrent engine + loopback Range proxy.
- [ ] **Option B** — Playlist only (no torrent engine; magnet links rejected).
- [ ] **Option C** — Hold; finish Tauri shell + libmpv spike first.

Status: **VOTED — Option A (2026-11-30).** Stage 1 (playlist) unlocked; stage 2 (torrent engine) needs the engine/licence check first.

### 11.4 Torrent engine licence check (2026-11-30)
- App licence is GPLv3+ (SPEC §5.1). Apache-2.0, MIT, BSD, ISC, Zlib and Unicode-3.0 code can be combined into a GPLv3 work; Apache-2.0 is not GPLv2-only compatible, irrelevant here. MPL-2.0 is file-level copyleft with a GPL secondary-licence clause. Not legal advice. [PLAUSIBLE]
- **librqbit 9.1.0** (Rust, embeddable): crates.io licence `Apache-2.0`; repo LICENSE header is Apache 2.0 (© 2021 Igor Katson). [ESTABLISHED: `cargo info`, raw LICENSE]
- Its README states streaming with seeking (`GET /torrents/{id}/stream/{file_idx}`, Range header) with stream pieces prioritised; also lists sequential download as "the default and only option". [ESTABLISHED: README text; behaviour untested]
- Dependency licences, Windows target, 296 packages (via `cargo metadata`): all MIT / Apache-2.0 / BSD / ISC / Zlib / Unicode-3.0 / Unlicense-or-MIT, plus one `MPL-2.0` crate (`option-ext`, via `directories`) and `aws-lc-sys` (bundled C library, ISC/OpenSSL-style mix; needs a C toolchain at build time). No GPL-incompatible or GPL-only entry found. [ESTABLISHED: crate metadata; transitive text not read]
- **libtorrent-rasterbar** (C++): BSD-3-Clause licence file confirmed; would need C++ FFI/build and Boost dependency. [ESTABLISHED: LICENSE header; Boost/build cost PLAUSIBLE]
- Risks for any engine: default features may open LAN/UPnP/DHT listeners and an HTTP API; we embed it as a library, bind our own proxy to 127.0.0.1 only (`torrent-stream.md`) and disable LAN advertisement. Real streaming latency and seek behaviour: [UNKNOWN] until run on Windows.
- Recommendation: **librqbit** as library (permissive, Rust, streaming built in). Awaiting your confirmation before adding the dependency; first add must record the exact version and `Cargo.lock`.

## 12. Backend Hardening Audit (Phase 1, 2026-11-30)

### 12.1 Findings (static read; not compiled or device-tested)
1. No auto-retry on transient network IO errors (`PlaybackController.onPlayerError`). [ESTABLISHED]
2. Caller `position` read with `getIntExtra`; a Long extra yields 0 (`StreamRequest.startPosition`). [PLAUSIBLE]
3. libmpv fallback drops selected audio/subtitle tracks. [PLAUSIBLE]
4. Windows mpv handle is shared via `Mutex`, contrary to `windows-player.md` (single owner thread + channel). Latency impact unmeasured. [ESTABLISHED / PLAUSIBLE]
5. `DspEngine` filter/limiter state is not reset when leaving bypass. [PLAUSIBLE]

### 12.2 Vote
- [x] **Option A [RECOMMENDED]** — Playback reliability (1 + 2).
- [ ] **Option B** — A + 3 + 5.
- [ ] **Option C** — B + 4.
- [ ] **Option D** — Hold.

Status: **VOTED — Option A (2026-11-30).** Items 1 + 2 unlocked.

## 13. Universal 4K Suite request — MediaSession, Caller Sync, Resume, Subtitle Font (Phase 1 audit, 2026-12-02)

### 13.1 Audit vs request
- Already built and voted (§1, §7.4, §8.2, §9.2, §12.2): Exo→libmpv fallback (`FallbackPolicy` + `MpvEngine`), `DemuxerMemoryGovernor` (100–500 MB, 15 s back, `onTrimMemory`), subtitle offset 0–250 px (Exo `setBottomPaddingFraction`, mpv `sub-margin-y`) + outline/shadow/bg opacity, AFR, `DspEngine` (Voice Boost/Clarity/EQ/DRC, low-shelf bass, 0–200 % + limiter), D-pad Up/Down volume ±5 % with HUD, Room resume (position, tracks, speed), header relay, Cinema Glass HUD, `LEANBACK_LAUNCHER`. [ESTABLISHED: grep, PlayerScreen.kt:185, SubtitleStyle.kt, PlaybackState.kt]
- Net-new: no MediaSession / background playback (no `media3-session` dependency, no service in manifest); no custom TTF/OTF subtitle font; aspect/zoom not persisted per item; no D-pad click sound/haptic; result intent is set only once in `MainActivity.kt:88`. [ESTABLISHED: build.gradle.kts, grep]
- Existing rules win: paths `src/media/…` → `com.nexus.player.media.*`; Space Grotesk → bundled Outfit/Inter/JetBrains Mono (`tv-ui.md`); `ui-hud.md` = `tv-ui.md`; `media-engine.md`, `audio-dsp.md`, settings `permissions.deny` already exist (unchanged). [ESTABLISHED]

### 13.2 Corrections / risks
- `com.stremio.action.PROGRESS_UPDATE`, `com.stremio.action.COMPLETED`, `nuvio.action.WATCH_PROGRESS`, `nuvio.action.EPISODE_WATCHED`: no public source found; broadcasting them likely reaches no receiver. [UNKNOWN — verify before acting]
- NuvioTV docs describe progress being updated when the user returns from the external player, i.e. from the result intent we already return (MX + VLC extras). [PLAUSIBLE: NuvioTV docs; source not read]
- Stremio watched threshold: one secondary source summarises stremio-core as 70 %, not 85 %; the caller decides, we only report position/duration. [UNCERTAIN]
- `MediaSessionCompat` is legacy; Media3 `MediaSession` + `MediaSessionService` wraps the Exo `Player` directly. `MpvEngine` is not a Media3 `Player`, so the mpv path needs an adapter (staged second). Android 14+ requires `FOREGROUND_SERVICE_MEDIA_PLAYBACK`. [PLAUSIBLE]
- Speed 0.5–3.0× conflicts with the 1.0–1.3× range set in `5f2204e`; excluded unless you ask. [ESTABLISHED: Prefs.kt:18]
- `magnet:` on Android conflicts with `player-core.md` scheme allowlist; no Android torrent engine exists. Excluded. [ESTABLISHED]
- 32-bit float output = `setEnableFloatOutput`, device-dependent; already noted §7.2. [PLAUSIBLE]

### 13.3 Vote
- [x] **Option A [RECOMMENDED] — Remaining net-new suite**: Media3 `MediaSession` + `MediaSessionService` (lock-screen/notification controls, background audio on mobile; Exo first, mpv adapter second) + caller result kept current via `setResult` every 5 s + per-item aspect/zoom resume + custom TTF/OTF subtitle font (SAF pick; Exo `CaptionStyleCompat` typeface, mpv `sub-font`/`sub-fonts-dir`) + D-pad click sound (`playSoundEffect`). No unverified broadcast actions.
- [ ] **Option B** — Hold; no new code (basic player already exceeded).

Status: **VOTED — Option A (2026-12-02).** Phase 2 build unlocked.

## 14. Scope reduction (user instruction, 2026-12-02)
- Removed from §13 Option A: MediaSession / `PlaybackService` / `MpvSessionPlayer`, background audio, D-pad click sound. Video plays in the foreground only; `onStop` always pauses. Kept: result heartbeat, zoom resume, subtitle font. [ESTABLISHED: user request]
- Speed range fixed at 1.00–1.30× in 0.05 steps; every source (prefs, per-item DB, requests) snaps into it. [ESTABLISHED: `Prefs.snapSpeed`]
- libmpv end-of-video now reaches saved progress and the caller result via an `eof-reached` poll in `PlaybackController`.

## 15. Windows release 0.1.10 — Android parity audit (Phase 1, 2026-12-02)

### 15.1 Audit vs Android 0.4.4–0.4.5 (static read; nothing run on Windows)
- Not applicable (Android-only, per request): MediaSession / background audio, D-pad click sound, Room zoom migration, 5 s caller-result heartbeat. [ESTABLISHED: user request]
- a) Speed: Windows sets mpv `speed` with no clamp (mpv's own range); hotkeys `add speed ±0.1`, `set speed 1.0`, `cycle-values speed 1.5|2.0 1` (`hotkeys.rs:37-38,64-66`, `hotkey-engine.md`); the mpv preset binds only `Backspace`→1.0 (`hotkeys.rs:180`); no speed control in `src/`; speed is not in `settings.json` (restored only across an in-session libmpv rebuild, `main.rs:136`). Android lock 1.00–1.30× (§14) is therefore not enforced on Windows. [ESTABLISHED: grep]
- a) Open PR #11 (Android, 4 `app/` files) sets 1.00–1.50×, contradicting §14; `mergeable_state: dirty`. [ESTABLISHED: GitHub API]
- b) Subtitle font: Windows sets only `sub-margin-y` (`main.rs:107`); no `sub-font`/`sub-fonts-dir`, no file dialog dependency (`Cargo.toml`, `capabilities/default.json`). mpv documents `sub-fonts-dir`/`sub-font`; whether the bundled libmpv's libass honours them, and ASS-styled subtitles overriding `sub-font`, are unverified. System-installed fonts already work in libass. [PLAUSIBLE]
- c) End of video: EOF = `eof-reached` with `keep-open=yes` (`main.rs:33,328`); backend `autoplay_loop` polls every 500 ms, drops the resume position, plays the next item or holds the last frame; a seek back re-arms it. Matches Android's `EofLatch` flow for resume and auto-next. Differences: no persisted `completed` flag; "finished" = last 30 s (Android: EOF or ≥95 %); resume ≥30 s, saved ≥10 s; no caller result (not applicable). Resume saving runs inside the `player_status` command, driven by the UI's 500 ms poll (5 s throttle, `main.rs:583-593`), and nothing saves on exit (`main.rs:810`); impact when the UI window is hidden/minimised: [UNCERTAIN].
- d) Windows work merged since 0.1.9: none (`git diff 347ac9a HEAD -- src src-tauri scripts WINDOWS*.md RELEASING_WINDOWS.md` is empty). No `win-v*` release exists, so 0.1.2–0.1.9 are all unpublished; FEATURE_PROGRESS records no Windows run of 0.1.5–0.1.9. [ESTABLISHED: git, GitHub API]

### 15.2 Risks
- Release tooling: this session has no `makensis`, no Windows Rust target and no `libmpv-2.dll`; `RELEASING_WINDOWS.md` states in-session tools cannot create releases. Step 3 may need your machine. [ESTABLISHED: `which`, rustup]
- Installer is unsigned and the whole update path is untested against a real release (FEATURE_PROGRESS Phase 19). [ESTABLISHED]
- `parse_version` compares numerically, so 0.1.10 > 0.1.9. [ESTABLISHED: `update.rs`]

### 15.3 Vote (one per question)
- Q1 Speed: [x] **1A [RECOMMENDED]** leave Windows as is · [ ] **1B** clamp 1.00–1.30×, step 0.05, change hotkeys/rule
- Q2 Subtitle font: [x] **2A [RECOMMENDED]** skip · [ ] **2B** font path in Settings → `sub-fonts-dir` + `sub-font`
- Q3 End of video: [x] **3A [RECOMMENDED]** no code, add a test-checklist line · [ ] **3B** backend + on-exit resume save, boundary tests
- Q4 Release: [ ] **4A** 0.1.10, PR #11 stays open · [x] **4B [RECOMMENDED]** 0.1.10, you close PR #11 · [ ] **4C** ship as 0.1.9

Status: **VOTED — 1A + 2A + 3A + 4B (2026-12-02).** No app code approved: speed and subtitle font stay as they are on Windows; end-of-video gets a test-checklist line only. Release 0.1.10 as a `win-v0.1.10` pre-release; the user closes PR #11 (not done by the assistant).

## 16. Universal Parity request — WinUI 3, 1000 MB cache, track-cycle fix, sync relay (Phase 1 audit, 2026-12-02)

### 16.1 Audit vs request
- Target detection: `build.gradle.kts` + `AndroidManifest.xml` (Android) and `src-tauri/Cargo.toml` (Windows, Tauri 2). No `.csproj` or `CMakeLists.txt` exists, so no WinUI/C++ target. [ESTABLISHED: `find`]
- Already built: subtitle offset 0–250 px (Exo `setBottomPaddingFraction`, mpv `sub-margin-y`, `subtitle.rs`); AFR (Android `preferredDisplayModeId`, Windows `ChangeDisplaySettingsExW`, `win32/display.rs`); Windows speech chain 6.5–12 dB over 1–4 kHz + 20–250 Hz bass shelf + limiter (`speech_dsp.rs`); Android Clarity incl. de-esser > 5.5 kHz; 0–200 % volume both platforms (Windows `Volume ±5` hotkeys, `hotkeys.rs:41`); Android float output (`setEnableFloatOutput`); startup keymap fallback (`or_defaults`, Phase 29); Obsidian HUD; rules + `permissions.deny` + `opusplan`/haiku routing in `.claude/settings.json`; root `CLAUDE.md` is 18 lines. [ESTABLISHED: grep, FEATURE_PROGRESS]
- Net-new: mpv `stream-lavf-o` reconnect, `demuxer-mkv-subtitle-preroll`, Windows de-esser, WASAPI exclusive, Windows SMTC, WinUI 3 shell. [ESTABLISHED: grep]
- `ui-hud.md` = existing `tv-ui.md`; Space Grotesk → bundled Outfit/Inter/JetBrains Mono (`tv-ui.md`). No new rule file needed unless §16.3 S4 is chosen.

### 16.2 Corrections / risks
- Track-cycle freeze: Phase 29 repro (libmpv 0.42, 1 MB/s range server) with `cache-pause=no` + 1000 MiB cache removed `paused-for-cache` but position still stalled ≈ 2 s after an audio cycle. These options do not fix the freeze. [ESTABLISHED: FEATURE_PROGRESS Phase 29]
- 1000 MiB / 250 MiB / 300 s conflicts with `media-engine.md` + `auto-tuner.md` (100–500 MB from available RAM). Android Exo allocator is Java heap, capped heap/2 → 1000 MB impossible on Exo; mpv path only. [ESTABLISHED: rules]
- `hr-seek=yes` is exact (non-keyframe) seeking, the opposite of keyframe snap and slower; current mpv default stays. "Sub-10 ms" seek is unmeasured. [ESTABLISHED: mpv option semantics; latency UNCERTAIN]
- `reconnect`/`reconnect_streamed` are FFmpeg HTTP protocol options, not mpv options; mpv passes them via `stream-lavf-o`. [ESTABLISHED: `ffmpeg -h protocol=http`; local libmpv accepts `stream-lavf-o`]
- **Correction (Phase 2, 2026-12-02):** FFmpeg `deesser`'s `f` is a 0–1 value, not Hz. Measured with `ffmpeg` on a vowel tone + sibilant noise: `i=1` changed nothing, `i=0.5` cut every band (`f=0.1` also cut a ≤1 kHz band by ~17 dB), so it cannot target 5–8 kHz. Implemented instead as a split-band stage: `acrossover=split=5000 8000` → `acompressor` (threshold 0.02, ratio 6, attack 1 ms, release 30 ms, knee 2) on the 5–8 kHz band → `amix=inputs=3:normalize=0`, before the speech boost. [ESTABLISHED: measurements, FEATURE_PROGRESS Phase 32]
- Local libmpv (client API 2.2, Linux) accepts `stream-lavf-o`, `demuxer-mkv-subtitle-preroll=yes`, `hr-seek`, `cache-pause`, `audio-exclusive`, `audio-format=floatp` and an `af` string with FFmpeg `deesser`. Not checked against the bundled Windows `libmpv-2.dll` or the Android AAR. [ESTABLISHED local / UNKNOWN bundled]
- WASAPI exclusive (`audio-exclusive=yes`) locks the device: other apps go silent, Windows mixer volume and system effects (e.g. FxSound, Phase 29) are bypassed. [PLAUSIBLE]
- `com.stremio.action.PROGRESS_UPDATE` etc.: no public receiver found (§13.2); a `nexusplayer://` scheme is inbound only and cannot report back to Stremio/Nuvio. ≥85 % "watched" is the caller's decision; we report position/duration (MX + VLC result). Excluded. [UNKNOWN / ESTABLISHED]
- Android `MediaSessionCompat`: removed by you (§14, foreground only). Windows SMTC would be Windows-only. [ESTABLISHED]
- WinUI 3 / C++/WinRT / MSIX replaces the voted Tauri 2 shell (§2, §10) and discards 0.1.x Windows work. [ESTABLISHED]
- Browser launch: container is Linux; card shown in the app panel instead.

### 16.3 Vote
- [x] **Option A [RECOMMENDED] — Corrected net-new suite**: mpv `stream-lavf-o=reconnect=1,reconnect_streamed=1` (Windows + Android libmpv) + `demuxer-mkv-subtitle-preroll=yes` (both mpv paths) + Windows de-esser 5–8 kHz before the speech boost (FFmpeg `deesser`; parity with Android Clarity) + test-checklist lines. Keeps Tauri 2, 100–500 MB governor, current seek mode; track-cycle stall stays open (needs a Windows log with Logging ON).
- [ ] **Option B** — Basic video player view only (hold; no new code).
- Sub-decisions (any, none recommended): [ ] **S1** Windows cache override 1000 MiB / 250 MiB / 300 s + `cache-pause=no` (amends `auto-tuner.md`; repro says it does not fix the stall) · [ ] **S2** WASAPI exclusive + `floatp` toggle, default Off · [ ] **S3** Windows SMTC media controls · [ ] **S4** WinUI 3 / C++/WinRT / MSIX rewrite (replaces Tauri 2).

Status: **VOTED — Option A, no sub-decisions (2026-12-02).** Phase 2 build unlocked.

## 17. Universal 4K Suite request (repeat of §13) — Android re-audit (Phase 1, 2026-12-02)

### 17.1 Audit vs request
- Already built (no work): Exo→libmpv fallback (`FallbackPolicy` + `MpvEngine`); `DemuxerMemoryGovernor` (100–500 MB from `getMemoryInfo`, `onTrimMemory`, `MainActivity.kt:106`); back-buffer 15 s `setBackBuffer(…, true)` (`PlayerFactory.kt:66`); subtitle offset 0–250 px + style (§9); `CLOSEST_SYNC` ≥15 s; caller result every 5 s (`MainActivity.kt:63`); SurfaceView (MediaCodec→Surface); AFR; `setEnableFloatOutput`; passthrough bypass; Voice Boost 0–12 dB, Clarity, 1–4 kHz dialogue band, DRC, low-shelf bass, 0–200 % + limiter; D-pad Up/Down ±5 % HUD, Left/Right seek 2/3/5/10 s; Room resume (position, tracks, zoom, speed); header relay; Cinema Glass HUD; `LEANBACK_LAUNCHER`. [ESTABLISHED: grep, SPEC §7–14]
- Rules: `media-engine.md`, `audio-dsp.md`, `tv-ui.md` (= `ui-hud.md`) and `settings.json` deny list + `opusplan`/haiku routing already exist; not recreated. Paths `src/media/…` → `com.nexus.player.media.*`. Space Grotesk → bundled Outfit (`tv-ui.md`). [ESTABLISHED]
- Already approved, not yet built: §16.3 Option A (mpv `stream-lavf-o` reconnect + `demuxer-mkv-subtitle-preroll=yes` on the Android libmpv path).

### 17.2 Conflicts with your earlier decisions
- MediaSession / background audio and D-pad click feedback: built in Phase 24, removed at your instruction (§14, foreground only, `player-core.md`). [ESTABLISHED]
- Speed 0.5–3.0×: conflicts with the 1.00–1.30× lock (`Prefs.snapSpeed`, §14). [ESTABLISHED]
- Exo `minBufferMs 60 s / maxBufferMs 300 s`: replaces the user setting 10/20/30 min (min = max, `player-core.md`); bytes stay capped by the governor either way. [ESTABLISHED]

### 17.3 Corrections / risks
- `cache-pause=no` is an mpv option; it does nothing on Exo. On mpv it did not remove the track-change stall in the Phase 29 repro (Windows engine, same mpv core). [ESTABLISHED]
- Exo track-switch behaviour on our remote MKV (re-request vs reuse of loaded samples) is unmeasured. [UNKNOWN]
- `com.stremio.action.*` / `nuvio.action.*`: no public receiver found (§13.2). An implicit broadcast is readable by any installed app (URL/position leak). ≥85 % is the caller's rule; we report position/duration via the MX + VLC result. [UNKNOWN / PLAUSIBLE]
- "Sub-30 ms" backward scrub: unmeasured target (`media-engine.md`). [UNCERTAIN]
- "48 kHz resampling": Android's audio stack resamples to the device rate; no app resampler is needed for correctness. [PLAUSIBLE]
- Browser launch: Linux container; card shown in the app panel.

### 17.4 Vote
- [x] **Option A [RECOMMENDED] — No rebuild; finish what is open**: build §16 Option A (mpv reconnect + subtitle preroll on Android libmpv; Windows de-esser) + a track-switch diagnostic line (time from track change to READY and whether a new HTTP range request was made, via the existing OkHttp interceptor; Logging OFF by default) so the freeze can be measured on your device.
- [ ] **Option B** — Basic video player view only (hold).
- Reversals of earlier decisions (any, none recommended): [ ] **R1** restore MediaSession + background audio (reverts §14) · [ ] **R2** restore D-pad click sound · [ ] **R3** speed 0.5–3.0× (drops the 1.30× lock) · [ ] **R4** Exo 60 s / 300 s buffer instead of the 10/20/30 min setting · [ ] **R5** Stremio/Nuvio broadcast actions + 85 % completion (unverified receivers).

Status: **VOTED — Option A, no reversals (2026-12-02).** Phase 2 build unlocked.
