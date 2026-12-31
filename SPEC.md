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

## 16. Next improvements — ranked audit (Phase 1, 2026-12-07)

### 16.1 Audit (static read; nothing run on a device or Windows)
- Android `StreamRequest.parse` reads only `headers`, `title`, `position`/`extra_position`; no subtitle extras, no queue, no PiP (`supportsPictureInPicture="false"`), no audio or subtitle delay anywhere in `app/src/main`. [ESTABLISHED: grep, StreamRequest.kt, AndroidManifest.xml]
- `ci.yml` builds Android only; Rust tests are not in CI; `.github/workflows/**` is in `permissions.deny`. [ESTABLISHED]
- Windows video: embedded mode invisible (Phase 20); overlay (Phase 22) unreported. [ESTABLISHED: FEATURE_PROGRESS]
- Correction to the earlier chat ranking: audio delay is Medium effort, not Low (needs a delay line in `NexusAudioProcessor`; Exo clock behaviour with processor latency [UNCERTAIN]). Subtitle delay: no public Media3 API found [UNCERTAIN].
- MX Player `subs` / `subs.name` extra keys: [PLAUSIBLE, recalled, not verified]; Stremio/Nuvio keys [UNKNOWN] (§5.3).

### 16.2 Vote (pick any; Hold is exclusive)
- [x] **A [RECOMMENDED: BUILD]** External subtitles on Android (intent extras → `SubtitleConfiguration`, scheme allowlist)
- [x] **B [RECOMMENDED: BUILD]** Audio delay (PCM-only delay line, disabled on passthrough/tunneled)
- [ ] **C [DEFER]** Subtitle delay on Android (spike first)
- [ ] **D [DEFER]** Windows video path spike (after your `WINDOWS_TEST.md` item 1 on 0.1.10)
- [ ] **E [SKIP]** Picture-in-Picture (conflicts with foreground-only rule)
- [ ] **F [DEFER]** Remote trick-play thumbnails
- [ ] **G [SKIP]** Android "Up next" queue
- [x] **H [RECOMMENDED: BUILD]** Rust tests in CI (user applies the workflow change)
- [ ] **Hold** no new code

Status: **VOTED — A + B + H (2026-12-07).** Unlocked: external subtitles, audio delay, Rust CI snippet (workflow file stays user-applied). C–G not approved.

## 17. Nuvio Progress Sync & Delayed Cache Reaper (Phase 1 audit, 2026-12-14)

### 17.1 Audit vs request (static read; nothing run)
- Room resume exists and autosaves every 10 s (`AUTOSAVE_MS`), not 3 s. [ESTABLISHED: PlaybackController.kt:463]
- No Nuvio API client, no WorkManager dependency, no `NexusMemoryReaperWorker`. Nuvio appears only as a launching app. [ESTABLISHED: grep]
- Memory: `DemuxerMemoryGovernor.onTrimMemory` exists; no time-based flush after backgrounding. [ESTABLISHED]
- Request text names libmpv fallback, 120 s buffer, Space Grotesk: contradicted by code (libmpv removed 0.4.12; default buffer 10 min; fonts Outfit/Inter/JetBrains Mono). Not changed. [ESTABLISHED]
- Nuvio sync API (endpoint, auth, schema): [UNKNOWN].

### 17.2 Vote
- [x] **A** Reaper only: 3-min delayed `WorkManager` flush on background; no remote sync
- [ ] **B** A + Nuvio push on pause/exit (needs API details from the owner)
- [ ] **C** Change autosave 10 s → 3 s
- [ ] **Hold** no new code

Status: **VOTED — A (2026-12-14).** Unlocked: 3-min delayed WorkManager reaper (`media/MemoryReaper.kt`). B/C not approved. Research: Nuvio documents no API or return contract [UNKNOWN]; report-back stays the existing MX/VLC result extras (`position`, `duration`, `end_by`) — whether Nuvio reads them is unverified.

## 18. Theme engine, theme picker, seek bar (owner request, 2026-12-14)
Audit: HUD tokens were a fixed `Hud` object (Cinema Glass); no theme store; seek bar already drew a buffered-ahead segment. Target Shield TV 2019 = Android 11 (API 30), `minSdk` 26: no `RenderEffect`/backdrop blur, and none over a SurfaceView anyway.
- [x] **A (requested in the thread, no separate vote card)** — `NexusThemeManager` (DataStore) + 4 themes (`theme-minimal-cinema` default, `theme-glassmorphism`, `theme-obsidian-hud`, `theme-cyber-telemetry`); D-pad card picker in Settings with live preview on focus; redesigned seek bar (progress, remaining, buffered-ahead + buffered-to). Glass is faked with translucent layers + gradient edge light. Cyber telemetry shows only values the engine reports (no 120 s gauge, no formant meters: not in the code).

## 19. Video/audio quality review: upscaling, clarity engine, AFR, A/V sync, 30→60 fps, AI subtitles (owner request, 2026-12-14)

### 19.1 Audit (static read; nothing compiled or run on a device)
- **Upscaling: none in the app.** No scaler, shader or sharpening code; video is MediaCodec → `PlayerView` surface (zoom resizes the view, not a GL layer). [ESTABLISHED: grep `upscal|sharpen`, PlayerScreen.kt:216-245]
- **Shield "AI-enhanced upscaling" is a system setting** (low/medium/high) that upscales 720p/1080p to 4K for any app; the one source read names 30 fps and gives no API for apps. [Source: androidcentral.com/what-ai-enhanced-upscaling-nvidia-shield-tv-2019] No public app-side trigger found. [UNKNOWN] NVIDIA's own support page could not be fetched. Keeping video on a plain SurfaceView with the decoder output untouched is what lets it work; a GL/TextureView path would likely bypass it. [PLAUSIBLE]
- **AFR exists** (`FrameRateMatcher` + `PlaybackController.applyAfr`): picks a same-resolution mode whose refresh is an integer multiple of the stream fps and sets `preferredDisplayModeId`. Media3's own `Surface.setFrameRate` call stays at the default `VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS`, so it never forces a non-seamless switch; the app's explicit mode switch is what does that. [Source: ExoPlayer.Builder javadoc / source]
- **AFR gap fixed here:** 24.000 fps content on a display offering only 23.976 (or the reverse) matched nothing and stayed on 60 Hz with 3:2 judder.
- **AFR gaps not fixed:** no mode switch when `Format.frameRate` is unknown (VFR/some TS); switch happens at first format, so a black flash mid-start is expected; no per-device quirk list. Not device-tested.
- **Audio DSP** (`DspEngine`): float biquad chain (bass shelf, dialogue peak, 5-band EQ, 80 Hz high-pass, 3.2 kHz presence, 300 Hz mud cut), split-band de-esser, feed-forward compressor, software gain, instant-attack limiter at −1 dBFS, then delay line. Reasonable and allocation-free. [ESTABLISHED: DspEngine.kt]
- **DSP weaknesses (not changed):** (1) on stereo, Voice Boost is a 2 kHz bell on the whole mix, not on the centre/mid, so music and effects colour too; (2) limiter has no look-ahead, so fast peaks clip into a gain step; (3) float32 direct-form-I biquads at 60–80 Hz/48 kHz lose precision; (4) no dither on the 16-bit output; (5) changing the delay while non-zero jumps the read pointer (click). Audibility of each is [UNCERTAIN] until listened to on the Shield.
- **A/V sync:** audio delay is a positive-only delay line (0–500 ms) after the limiter; Exo's clock counts frames written, so delayed audio lags the picture by exactly the delay. Passthrough and tunneled playback bypass it. [PLAUSIBLE, reasoned from DefaultAudioSink; not device-tested] A *negative* offset (soundbar that plays late) cannot be done with a delay line; it needs dropped input frames after every seek. Not built.
- **Frame-rate boost (30→60):** nothing exists. See 19.2.
- **Subtitles:** external/sideloaded subs and track selection exist (SPEC §16). No speech-to-text anywhere.

### 19.2 Feasibility (sourced; numbers marked UNCERTAIN are estimates)
- **Frame interpolation on Tegra X1 (4×A57 + 256-core Maxwell):** no measurement found for this chip. RIFE-class networks do run on phones via ncnn/Vulkan (a 30→60 repo exists: Natnat999/rife-android; its numbers could not be fetched). [UNCERTAIN] At 4K the arithmetic is the problem: 2160p60 output = ~500 M pixels/s through a neural net, far beyond a 2015 SoC. [PLAUSIBLE] Even if 720p works, interpolation needs decoded frames in GL, which drops the zero-copy MediaCodec→Surface path (`media-engine.md`), likely disables the system AI upscaler and risks HDR/DV. **Recommendation: do not build.** If wanted, spike as opt-in ≤720p/30 fps only, with a dropped-frame gate that auto-disables it.
- **Cheaper smoothness already present:** AFR (24/25/30 on matching display modes) removes pulldown judder without any frame synthesis.
- **AI English subtitles, on-device:** whisper.cpp on an RK3588 (4×A76), 8 threads, 5 min of English audio: tiny 29.8 s (RTF 0.10, 299 MB RSS), base 48.6 s (0.16, 410 MB), small 141.9 s (0.47, 889 MB). [Source: turingpi.com/whisper-cpp-piper-tts-arm64-turing-pi-rk3588] A57 cores are several times slower per core than A76, so tiny/base on the Shield are roughly real-time at best and small is not. [UNCERTAIN: estimate, no Tegra X1 benchmark found]. Model files: tiny ~75 MB, base ~142 MB, small ~466 MB. [PLAUSIBLE: from memory of whisper.cpp README, not re-fetched]. Accuracy: tiny/base are noticeably worse on names, accents and non-English→English translation; small is the first acceptable tier. [PLAUSIBLE]
- **Cloud STT alternative:** faster and more accurate, but needs an API key and uploads the user's audio; conflicts with the project's "no secrets/no outbound content" stance unless the owner opts in. [UNCERTAIN: owner policy]
- **Trigger design (not built):** after `onTracksChanged`, if there is no TEXT track and no sideloaded subtitle and an audio track exists, show a non-blocking prompt "No subtitles. Generate English (AI)?" (never automatic: it costs CPU, bandwidth and a model download). Run on a background thread reading the audio track through a second data source, write cues to a sideloaded `.srt` in cache, then attach via `MediaItem.SubtitleConfiguration` (restart at same position) or feed a custom `SubtitleView`. Stream sources (torrent proxy, HTTP) pay double bandwidth. Cache per `mediaKey`.

### 19.3 Vote
- [x] **A (requested in the thread; small, safe)** — AFR 24↔23.976 bridge tier + unit tests; diag log lines for dropped video frames and audio underruns (toggle-off by default) so frame drops can be measured on the Shield before any further frame-rate work.
- [x] **B (chosen by owner 2026-12-14)** DSP quality pass. Built: stereo dialogue/presence/mud filters act on mid only; transposed-DF2 biquads; TPDF dither on 16-bit out when DSP is non-neutral. NOT built: 2 ms look-ahead limiter (adds latency and breaks the identity/delay tests; needs on-device listening first) and click-free delay changes.
- [ ] **C** Negative audio offset (audio earlier) via dropped frames after seek (spike first)
- [x] **D (approved by owner 2026-12-14: "go with your Recommended build"; merge/release NOT approved)** AI English subtitles. Built, never run on any device or emulator: whisper.cpp v1.9.6 vendored (CPU only, arm64-v8a only, baseline armv8-a because the X1's A57 has no fp16/dotprod) + JNI; English-only `tiny.en` (75 MiB) or `base.en` (142 MiB) fp16 model downloaded once on first use and SHA-1-checked against the values in whisper.cpp `models/README.md`; offered only when the file has no TEXT track, the selected audio is English/undetermined and Settings → AI subtitles is "Offer when none" (default Off); a manual "Generate English subtitles (AI)" button lives in the Subtitles panel. A silent second ExoPlayer (same decoders incl. FFmpeg, no audio focus, fake sink that reports "everything played" so it decodes faster than real time and back-pressures at 60 s of queued audio) feeds 30 s blocks to whisper on a background-priority thread, at most 5 min ahead of the playhead; cues are cached per item in `files/ai_subs/` and loaded instantly next time; seeks restart decoding at the first uncovered time. Speed readout (real-time factor = wall s per audio s) is shown in the HUD status line and `aisubs` diag lines; auto-stop when the RTF is above 1.0 over 3 blocks, or playback overtakes the transcriber by 15 s (subtitles so far stay).
  - Unverified: whether the fast sink really decodes faster than real time; Tegra X1 speed (no number exists; read the on-screen RTF); accuracy; the Hugging Face URL (host blocked in the build container); CI NDK/CMake availability; boundary words cut at the 30 s block edges (no overlap).
  - Costs: second read of the stream (double bandwidth on streams), +~2 MB APK per whisper lib, no 32-bit support.
- [ ] **E** Frame interpolation spike (≤720p, opt-in); recommended **no**
- [ ] **Hold**

Status: **A + B (partial) + D built; C, E awaiting vote.** Not compiled locally (no Android SDK); CI is the first compile. Not device-tested.

## 20. Adaptive stall recovery and forward-seek speed (owner request, 2026-12-14)
Audit: `DefaultLoadControl` resumed after a stall at a fixed 500 ms buffered (SPEC §8), so a source slower than its bitrate flapped between play and buffer. Seeks were EXACT below 15 s, CLOSEST_SYNC above. Forward buffer (user 3–30 min) and byte cap (100–500 MB, ≤ heap/2) already existed.
- [x] **A (requested in the thread, no separate vote card)** — `StallPolicy` (in `DemuxerMemoryGovernor.shouldStartPlayback`): a stall = buffer ran dry in playback (`Parameters.rebuffering`; initial loads and seeks excluded). Resume only when buffered-ahead ≥ 2 → 5 → 10 → 20 → 40 s (stall 1…5+), never above the user buffer setting; resets after 90 s without a stall or on new media. HUD shows "Buffering, resuming at N s · M s ready". Seeks: forward ≥ 5 s → `NEXT_SYNC` (no pre-roll decode, never lands behind the target), backward ≥ 15 s → `CLOSEST_SYNC`, shorter → `EXACT`. Buffer size/byte caps unchanged (heap/2 is the OOM guard).
- Trade-offs: forward hops ≥ 5 s can overshoot by up to one GOP; a stall needs a larger buffer before resuming (intended). Byte-cap full or end of stream resumes immediately (Exo leaves BUFFERING when loading stops), so the target cannot deadlock.
- Not built: disk read-ahead cache (SimpleCache fills only what Exo requests, so it does not extend read-ahead without a prefetcher; adds flash writes on the Shield). Open for a vote if wanted.
- Unverified: not compiled locally (no Android SDK); not run on a Shield; real stall/seek latency unmeasured. Check with Diagnostics on: `buffer stall #n` and `seek latency` lines.

## 21. Windows feature parity with Android 0.4.24 (owner request, 2026-12-15)
Audit (static read; Windows shell cross-compiled only): Windows is Tauri 2 + libmpv, 0.1.11, no CI job and no `win-v*` release. Already at parity: update check (needs a release to find), diagnostics log + export, AFR, speech boost. Missing: buffer-ahead seek bar, adaptive stall recovery, keyframe seeks, clarity chain, themes, Glass Play icon, AI English subtitles. Not applicable on Windows: MediaSession, caller handoff, D-pad/TV UI.
- **Vote:** [ ] Stage 1 (CI, icon, playback) · [ ] Stage 1 + themes · [x] **Everything including AI subtitles (owner choice, 2026-12-15)** · [ ] CI + icon only. Merge/release NOT approved.
- Built (0.1.12, draft PR): `media/stall` (2→5→10→20→40 s via mpv `cache-pause-wait`, reset after 90 s, capped by the tuned read-ahead), `media/seek` (forward ≥ 5 s and backward ≥ 15 s use `keyframes`, else `exact`; applies to hotkeys, ±10 buttons and slider), `media/buffer` (`+m:ss ahead · to h:mm:ss` from `demuxer-cache-time`), `media/clarity` (80 Hz high-pass, 3.2 kHz presence ≤ +4 dB, `deesser`, `acompressor`, one `af` chain with the speech isolator), four themes (CSS tokens, picker with live preview), Glass Play multi-size `icon.ico`, `scripts/ci/windows.yml` (proposed workflow; workflow files are deny-listed), AI subtitles (`subs`, `subs_io`).
- AI subtitles: manual button only (no auto-offer). A second window-less libmpv decodes 120 s blocks to 16 kHz mono WAV (`ao=pcm`), `whisper-cli.exe` transcribes (`-l en`), cues merge into a per-item cache SRT loaded with `sub-add`/`sub-reload`; at most 5 min ahead of the playhead; stops when the speed stays above 1.0x real time over 3 blocks or the playhead overtakes the transcript by 15 s. Models `ggml-tiny.en.bin` / `ggml-base.en.bin` download once from Hugging Face and are SHA-1 checked (values copied from the Android build).
- Not built / differences: `whisper-cli.exe` is NOT bundled or auto-downloaded (the whisper.cpp Windows release asset names could not be verified from here; place it in `whisper\` beside the exe, see `WINDOWS.md`); no look-ahead limiter or dither in the clarity chain; themes style the app panel only (the video plays in mpv's own window, so the seek bar is not drawn over it) and use the bundled Inter/Outfit/JetBrains Mono, not Android's Manrope/Plus Jakarta/Chakra Petch; no 30→60 fps interpolation (SPEC §19 recommendation stands).
- Unverified on Windows (never run): all of the above in the real app: `cache-pause-wait` behaviour on a live stall, `hr-seek` flags, filter names (`deesser`, `acompressor`) in the bundled libmpv's ffmpeg, `ao=pcm` decode speed, `length=` option, `sub-reload`, whisper RTF on this CPU, the icon in Explorer/taskbar, CI itself.

## 22. Windows buffering, seeking, upscaling, diagnostics path (owner request, 2026-12-15)
Audit: Windows set only `demuxer-max-bytes` (100–500 MB), `demuxer-max-back-bytes` (~15 s) and `demuxer-readahead-secs` (60–120 s). The 60 s ceiling, not RAM, limited read-ahead at the 80 Mbps default bitrate, and the 15 s back buffer made backward seeks re-download. Magnet sources reach mpv through the loopback proxy (8 KiB copy buffer) in front of librqbit, whose per-stream look-ahead is a hard-coded 32 MB (`torrent_state/streaming.rs`, not configurable; a fork would be needed). Diagnostics export was a webview download with no path shown.
- [x] **Requested in the thread, no vote card.** Tuner: forward cache = ¼ of free RAM, 100 MB–2 GiB; back = 60 s of bitrate, ≤ half of forward; read-ahead ceiling 300–1800 s (byte cap binds first); `demuxer-seekable-cache=yes`, `stream-buffer-size=2 MiB`. Proxy copy buffer 1 MiB. Seeks inside the cached range are served by mpv from the cache.
- [x] Scalers (no shaders): `scale=spline36`, `cscale=spline36`, `dscale=mitchell`, `correct-downscaling`, `sigmoid-upscaling`. mpv uses `scale` only when it enlarges and `dscale` only when it shrinks, so nothing extra runs at native size. `hwdec` stays `auto-copy`: with `gpu-api=vulkan` zero-copy `d3d11va` interop is not available, so `auto-safe` could fall back to software decode.
- [x] Settings toggles, default off: **Smooth motion** = `video-sync=display-resample`, `interpolation=yes`, `tscale=oversample` (blends neighbouring frames to the display refresh; it does NOT generate frames or detail, so 30→60 fps looks smoother, not sharper; with AFR switching the display to the video rate it does almost nothing). **Disk cache** = `cache-on-disk` in `%TEMP%\nexus-player-cache`, applies from the next file; mpv's byte caps then limit metadata only and the file is append-only with no size cap (deleted on close and at startup), so forward window is time-limited to 600 s. Off by default: magnet data is already on disk.
- [x] Diagnostics: export writes `nexus-diagnostics-<timestamp>.txt` to Downloads (fallback: app diagnostics folder), shows the full path, plus **Open folder** (`explorer.exe`).
- Not done: torrent inbound listener/UPnP stays off (deliberate, SPEC §11); librqbit look-ahead stays 32 MB.
- Unverified on Windows: all of it. Measure with a slow HTTP stream: `demuxer-cache-time` growth, a ±60 s seek inside the buffer (should be near instant), backward seek after 5 min, RAM use at 2 GiB cap, disk cache file growth, smooth motion on a 24/30 fps file at 60 Hz.

## 23. Android/Shield performance audit (owner request, 2026-12-18)
Audit: static read, nothing compiled or run (report: project files `audit-2026-12-18/AUDIT_REPORT.md`). Ten findings F1–F10.
- [x] **Option A [RECOMMENDED]** — F7 session summary + F1 idle UI clock + F6 release build in CI + F3 AFR unknown-fps / restore mode (owner tap, 2026-12-18).
- [ ] F2 baseline profile · [ ] F4 async MediaCodec queueing · [ ] F5 lower Shield cap · [ ] F8 AI-subs thread cap · [ ] F9 disk read-ahead (all wait on F7 measurements or a vote).
Status: **VOTED — F7 + F1 + F6 + F3 (2026-12-18).** Merge/release not approved.

## 24. Phone-to-Shield casting, Option B (owner request, 2026-12-20)
Audit (Phase 1, static): one `app` module (`com.fitzy.nexusplayer`, minSdk 26) serves phone and TV; Room DB v2 (`PlaybackState` only); no Ktor, `NsdManager` or WebSocket code exists; double-tap seek (`DoubleTapZone`), seek bar (`NexusSeekBar`), software volume 0–200 % (P4) and AFR (P7) already exist and are reused, not rebuilt. [ESTABLISHED]
- Roles: TV (Shield / Google TV) = renderer via existing `PlaybackController`; phone = remote. Phone sends commands, never media.
- C1 Discovery: Cast button → bottom sheet → `NsdManager` `_nexusplayer._tcp`. "Remembered devices" from Room `CastDeviceEntity` (`device_id`, `display_name`, `ip_address`, `port`, `last_connected_timestamp`, `is_favorite`) with Online/Offline ping; tap connects without waiting for a scan. DB v2→v3 needs a tested `Migration`.
- C2 Protocol: Ktor WebSocket, port `8942`, JSON. `CAST_PLAY` (`stream_url`, `headers`, `start_position_ms`, `audio_track_id`, `subtitles`), `SEEK` (`position_ms`), `VOLUME`, TV→phone `HEARTBEAT` every 1 s. Details in `.claude/rules/cast-engine.md`.
- C3 Remote HUD: double-tap ∓10 s with haptic, `isScrubbing` seek bar, `mm:ss / mm:ss` heartbeat sync, volume-key interception while connected. Palette bg `#0F1522`, cyan `#00F2FE`, mint `#10B981`.
- C4 Security (added by audit): pairing token required on every socket; `http`/`https` URL allowlist; `headers` redacted in all logs. An open LAN socket that accepts URLs + auth headers would otherwise let any device on the network drive the TV. [PLAUSIBLE: standard LAN-service threat]
- Open items: Ktor version/engine and `resolveService` behaviour on API 34+ [UNCERTAIN — check docs at implementation]. Palette `#0F1522` differs from the app token `#0B0E14` (§4): used for the remote HUD only unless the owner says otherwise. "Volume" = app software gain; Shield has no system volume. Haptic `LongPress` on double-tap is as requested. `permissions.defaultMode: "auto"` in settings unverified against the installed Claude Code version.
- Not done: no app code, nothing compiled (no Android SDK in this container).
- [x] **Option A [RECOMMENDED]** — Phase 2: C1 + C2 (discovery, persistence, `CAST_PLAY`/`SEEK`/heartbeat, pairing token) first, HUD C3 in a second PR.
- [ ] **Option B** — Phase 2: all of C1–C4 in one PR.
Status: **VOTED — Option A (2026-12-20, owner tap).** Phase gate open for C1 + C2 only; C3 HUD needs its own PR.

## 25. Share to Nexus Player on Android phones (owner request, 2026-12-22)
- [x] `ACTION_SEND` of text or a video/audio file (owner asked for it directly).
- Direct media links and shared files play natively. YouTube links play in the official IFrame embed, Facebook video/Reel links in the official video plugin. No stream extraction (both sites' terms).
- Limits: private, friends-only, age-restricted or embed-disabled videos cannot play in an embed. Embeds have no background play, casting, DSP, upscaling or resume.

## 26. Full code audit and release 0.6.0 (owner request, 2026-12-22)
- [x] Owner asked for the audit, all fixes, merge and a new release.
- Fixed: player UI kept the released player after a new VIEW intent; resume loaded from 0 before seeking; network retry un-paused a backgrounded player; behind-live-window ended in an error; AFR fps probe called the player off the main thread; memory-reaper rebuild restarted at the caller's old position; a dropped TV link could crash the phone; screen could dim during playback; constant-bitrate seeking off; diagnostic log timestamp race.
- Not changed (need device measurements): async codec queueing, baseline profile, Shield buffer cap, AI-subtitle thread cap, disk read-ahead.
- Not run on a device.
- [x] Owner request after testing 0.6.1: speeds 1.5×, 1.75×, 2× in the native player; shared videos get autoplay, a speed button, ±10 s, double-tap seek (Facebook) and a fit-to-screen view.

## 27. Audit: faster seeking and buffering fixes (owner request, 2026-12-23)
- [x] Owner asked for a full audit, bug fixes and faster buffering/seeking.
- Faster: backward hops of 5–15 s use `PREVIOUS_SYNC` (was `EXACT`, which decodes from the keyframe to the target). Trade-off: can rewind up to one GOP further than asked. Replaces the §20 rule for that range.
- Fixed: `SeekParameters` stayed on the last user seek, so later internal seeks (speed/passthrough re-prepare, start over) could snap to another keyframe; stall resume target could exceed the 15 s critical-memory loading cap; seek bar fell back to the old position for up to 250 ms after a seek.
- Rest of the app, fixed: TV kept showing the used cast PIN after a pairing; a cancelled seek-bar drag left the scrub preview stuck; restarting AI subtitles reused the old speed verdict.
- Not measured on a device.

## 28. Faster buffer fill: parallel download (owner request, 2026-12-23)
- [x] Owner asked for instant seeking and faster, longer buffering.
- `ParallelDataSource` (Settings → Download → Parallel, default off): first chunk on the normal request, 3 × 4 MB ranges ahead over HTTP/1.1, only for range-capable responses ≥ 32 MB; any chunk failure drops back to one connection.
- Longer buffer is bounded by the heap byte cap. A disk buffer is not built: waiting on Shield Stats and Diagnostics.
- Not measured on a device.

## 29. Full review: bugs, redaction, backup, governance (owner request, 2026-12-23)
- [x] Owner asked for an end-to-end review, fixes, tests and `.claude/` governance.
- Redaction: whole cookie and Digest lists, and prefixed secret parameters (`auth_token`, `client_secret`, …), are removed.
- Backup: `nexus_gh` and `cast` prefs are excluded from cloud backup and device transfer.
- Resume key: `e` / `st` are ignored only on signed URLs.
- Not measured or run on a device.

## 30. UI/UX overhaul: design concept vote (Phase 1 audit, 2026-12-24)
Audit:
- Targets are Compose (phone, Shield TV) and Tauri 2 with plain HTML (Windows). The repo has no React, Next.js or WinUI code; no framework swap is planned.
- Player controls are one `LazyRow` of up to 11 buttons (`ui/PlayerScreen.kt`), which scrolls off screen on narrow displays.
- Four themes exist (§18); none is tied to what the app does. Settings (`SettingsPanel`) is a long list of button rows.
- `.claude/settings.json` already has the requested deny rules, models and Stop hooks; left unchanged.

Vote (mock-ups in `VOTING_CARD.html`):
- [ ] 0 Keep current UI (four themes)
- [ ] 1 [REC] Signal Path · Space Grotesk / Inter / JetBrains Mono · `#0F172A` `#00F2FE` `#10B981` `#F59E0B` · stream-route rail replaces the button row
- [x] 2 Projection Booth · Fraunces / Noto Sans / Space Mono · `#14100D` `#F2A541` `#F1E7D8` `#B4532A` · warm cinema, film-edge seek bar
- [ ] 3 Timetable · Archivo / Inter / JetBrains Mono · `#0A0A0A` `#F5F4F0` `#FF4D4D` · Swiss grid, giant timecode
- [ ] 4 Rack Unit · Barlow Condensed / Inter / JetBrains Mono · `#15181B` `#7CF29A` `#FFB020` `#9AA4AD` · side rack for audio tools
- [ ] 5 Couch · Plus Jakarta Sans / Roboto / Space Mono · `#101426` `#FF8A70` `#E8ECF8` `#5EC8B5` · large sofa-distance controls

Assumption: the pick becomes the new default theme and restyles player, settings, remote and share screens on Android and Windows; existing themes stay selectable.
Acceptance (Phase 2): chosen fonts bundled with licences; 44 dp targets; 8 dp grid; 3 dp focus ring; D-pad reaches every control; 0 ms transitions; no decorative meters or values the engine does not report.

Status: **VOTED: 2 Projection Booth (owner, 2026-12-24).** Phase 2 unlocked.

Built: fifth theme `theme-projection-booth`, now the default (a theme chosen earlier stays). Android: serif title, film-edge seek bar, word controls with Cast/Stats/Settings behind More, ruled settings rows, warm remote, cast and share colours. Windows: same tokens, fonts and film-edge track. Focus ring stays cyan on Android (tv-ui rule). Not run on a device.

## 31. Projection Booth tuning (owner vote, 2026-12-24)
- [x] Focus ring tungsten in Projection Booth (other themes stay cyan).
- [x] Every control in the player row; the More button is removed.
- [x] Small video title.
- [x] Solid seek bar (Android and Windows).

## 32. One serif throughout (owner request, 2026-12-24)
- [x] Projection Booth uses Fraunces for all app text and numbers on Android and Windows (fixed-width digits). System dialogs, toasts and video subtitles keep their own fonts.

## 33. Hold playback until buffered after a seek (owner request, 2026-12-24)
- [x] Start after open or an unbuffered seek needs 3 s buffered (was 0.25 s). In-buffer seeks already have it and stay instant. 3 s over 5 s: shorter wait; a source slower than the bitrate stalls either way and the stall ladder (§20) covers it.
- Not measured on a device.

## 34. Vetted repo skills and review (owner request, 2026-12-25)
- [x] Vendor Apache-2.0 skills into `.claude/skills/` (sources in `SOURCES.md`); review the Android app and fix findings.
- Fixes: speed/passthrough re-prepare no longer un-pauses; a pause during initial load is kept; a late Facebook short-link lookup no longer replaces a newer share; cast state is collected lifecycle-aware.
- Out of scope: Windows (releases set aside). Device behaviour unverified.

## 35. Full review pass (owner request, 2026-12-26)
- [x] Fix: non-numeric cast `VOLUME` is rejected; subtitle sliders use current settings when touched; manual retry cancels a pending automatic retry; cast socket client is closed with the activity; Windows playlist titles ignore the URL query.
- [x] No per-buffer `DspParams` allocation; remote overlay fade reads its value in the draw layer; remote and cast sheet collect state lifecycle-aware; cast sheet on the 8 dp grid.
- [x] `.claude/settings.json` denies `Library/**` and `Temp/**`; `ARCHITECTURE.md` lists state and cast contracts.
- Not run on a device.

## 36. Phase 1 audit and next-step vote (owner request, 2026-12-26)
Scope: static read of the Android player, intent, cast, buffer, download, update and UI code at `f02df5f` (0.7.4), plus the published 0.7.4 APK manifest. Nothing run on a device. `cargo test`: 63 pass. Windows was not audited (releases set aside).

### 36.1 Findings
- **N1 Plain `http://` streams are blocked.** The app targets API 35 and sets neither `usesCleartextTraffic` nor a network security config, in the source and in the 0.7.4 APK. Android disables cleartext by default from API 28 ([docs](https://developer.android.com/training/articles/security-config)), and the bundled OkHttp enforces it. SPEC P5 accepts `http`. [ESTABLISHED: manifest, APK] Failure on a device not reproduced; a caller serving from `http://127.0.0.1` would be hit too. [PLAUSIBLE]
- **N2 Subtitles "Off" is not remembered.** `save()` stores null for Off and for "default", and `start()` prefers English text, so the English track returns when the video is reopened. [ESTABLISHED: `PlaybackController.save`, `restoreTracks`]
- **N3 Pairing PIN locks for good.** After 5 wrong PINs the PIN stays refused until the receiver restarts, while the TV still shows it. [ESTABLISHED: `Pairing.authorize`]
- **N4 Casting a local file opens a dead remote.** The TV rejects `content://` URLs, but the phone switches to the remote once the message is sent. [ESTABLISHED: `CastCodec.decode`, `CastSession.cast`]
- **N5 Cast drops the title** (no field in `CAST_PLAY`). [ESTABLISHED]
- **N6 Rewind memory crowds out read-ahead.** One byte cap covers both (Media3 `DefaultLoadControl` compares total allocated bytes). Example with a 256 MB cap: at 80 Mbps, 26 s fits in total, 15 s of it behind the playhead. [ESTABLISHED: Media3 1.11.1 source; example is arithmetic] The Shield's real cap is not measured. [UNKNOWN]
- **N7 Player row hides controls on phones.** 10 buttons in one `LazyRow`; most are off screen in portrait with no cue. [ESTABLISHED: code; widths PLAUSIBLE]
- **N8 Casting needs Nexus open on the TV.** Android blocks activity starts from the background; a foreground service is not in the list of exceptions, "display over other apps" is ([docs](https://developer.android.com/guide/components/activities/background-starts)). [PLAUSIBLE: not run on a Shield]
- **N9 Pull-request CI** runs neither the Rust tests nor a release build. Snippets exist in `scripts/`; workflow files are deny-listed, so the owner applies them. [ESTABLISHED]
- **N10 Cast link is unencrypted** (`ws://`): token and stream headers are readable on the home network. Recorded as an accepted limit unless the owner says otherwise. [ESTABLISHED]

### 36.2 Token setup
- Already in place before this request: `opusplan`, Haiku subagents, deny rules, Stop build hooks, concise output, path-scoped rules, `CLAUDE.md` far below 200 lines.
- Fixed: stale phase gate and engine rules (libmpv, speed range, buffer cap, "pending vote"); rules that loaded for unrelated paths.
- Reviewed, nothing vendored: BKproduct (`project-instructions-hygiene` is not in the repo; its two skills are marked Proprietary), valorisa `rescue-tokens`, leogallego, KINGSTAR-OMEGA, HermeticOrmus. Their useful advice is already applied here, and their savings figures are the authors' own claims.
- Not set: `MAX_THINKING_TOKENS` (current models always use adaptive reasoning, [docs](https://code.claude.com/docs/en/model-config)) and `CLAUDE_AUTOCOMPACT_PCT_OVERRIDE` (earlier compaction can drop decisions).

### 36.3 Vote (mock-ups in `VOTING_CARD.html`)
Q1 Fixes
- [x] **1A [RECOMMENDED]** N1–N5, each with a failing test first where it can run on the JVM
- [ ] **1B** N1 and N2 only

Q2 Rewind and read-ahead
- [x] **2A** Keep 15 s of rewind
- [ ] **2B [RECOMMENDED]** Rewind up to 60 s, limited to a third of the buffer memory
- [ ] **2C** 2B plus a 2 GB buffer on device storage, off by default (heavy flash writes)

Q3 Player controls
- [x] **3A** Keep one scrolling row
- [ ] **3B [RECOMMENDED]** Two rows: playback on top, tools wrapped below
- [ ] **3C** Touch: playback centred on the picture, tools below. TV as 3B

Q4 Casting when Nexus is closed on the TV
- [ ] **4A [RECOMMENDED]** Keep the limit; the phone says "Open Nexus on the TV"
- [x] **4B** Ask for "display over other apps" on the TV so a cast can open Nexus

Acceptance: 44 dp targets, 8 dp grid, D-pad reaches every control, no control removed (§31), Projection Booth tokens; every seek and buffer claim measured on a Shield before it is stated.

Status: **VOTED: 1A, 2A, 3A, 4B (owner, 2026-12-26).** N6 and N7 stay as they are.

### 36.4 Built (1A + 4B)
- N1 `usesCleartextTraffic="true"`: the player must open any host the caller names. The app's own endpoints (updates, AI models, diagnostics upload) are fixed `https://` addresses.
- N2 Off is stored as `PlaybackState.SUBS_OFF`; no database change. Videos turned off before this version need Off once more.
- N3 The fifth wrong PIN shows a new one and pauses PIN pairing for 30 s. Saved phones still connect.
- N4 Cast refuses phone files and loopback URLs with a message.
- N5 `CAST_PLAY` carries `title` (max 200 characters).
- 4B The TV home screen offers "Display over other apps" until it is allowed. Some Android TVs lack that screen; then it shows the `adb` command. The receiver still starts only after Nexus has been opened once since the TV booted.
- Not run on a device.

## 37. Speed changes (owner request, 2026-12-27)
Owner: "Build 1 2 3 and 5. Not 4." and remove or minimise the backward buffer, since they only seek forward.
- [x] Back-buffer removed (0 s). Any rewind reloads unless the disk buffer still holds it. Replaces the 15 s back-buffer of P-series buffering.
- [x] Asynchronous MediaCodec queueing forced on (default only from Android 12).
- [x] Start after open/unbuffered seek at 1 s when media arrives at 3× playback rate or faster, else 3 s (`StartPolicy`).
- [x] Disk buffer, Settings → Disk buffer: Off (default) / 2 GB / 4 GB. HTTP files of 32 MB or more with range support; downloads ahead from the playhead, serves jumps into downloaded bytes without a request, deletes on exit.
- Not done: scrubbing mode (owner said no). The seek bar still shows only the memory buffer.
- Not run on a device.

## 38. Full audit and three features (owner request, 2026-12-30)
Owner asked for an end-to-end audit, UI pass and the three most useful missing features. Projection Booth and the single serif (§30–§32) stay: the request's palette and fonts would undo the owner's later picks.
- [x] Fix: a video opened while casting played unseen behind the phone remote. It now goes to the TV (a phone-only file ends the cast).
- [x] Fix: a player rebuilt after the background memory reap started playing by itself; it now returns paused.
- [x] Picture button: Fit / Crop / Stretch (TV remotes cannot pinch).
- [x] Sleep timer: off / 15 / 30 / 60 / 90 min, pauses playback, survives the next episode.
- [x] Seek bar shows the clock time the video ends at the current speed.
- [x] Seek bar inset and title padding 10 → 8 dp.
- Acceptance: CI compile, unit tests and lint pass. Nothing run on a device; no screenshots (no Android SDK in cloud sessions).

## 39. Cast videos stored on the phone (owner request, 2026-12-31)
- [x] Cast a `content:`/`file:` video: the phone serves it over HTTP with byte ranges, under a random token path, only for the length of the cast. Replaces the "phone never proxies media" limit of §24 for local files.
- [x] Controls: the existing phone remote; Shield remote media keys now also work while the player controls are showing.
- [x] Portrait time readout wraps instead of squeezing to one character per line.
- Limits: the phone must stay on the same Wi-Fi with Nexus running; swiping the app away ends the cast. Not device-tested.
