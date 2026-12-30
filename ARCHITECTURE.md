# Nexus Player — Architecture

## Android / Shield (`app/src/main/java/com/nexus/player`)
| Package | Owns | State | Contract |
|---|---|---|---|
| `MainActivity` | one `PlaybackController` per request, caller result | `controller`, `reapedRequest` | `play()` replaces both |
| `intent`, `share` | VIEW / SEND parsing | none | `StreamRequest`; http, https, content, file only |
| `player` | ExoPlayer, seek, speed, prefs, picture mode, sleep timer | `Prefs` (SharedPreferences `nexus`) | `IntentParser.resultIntent` (MX + VLC extras) |
| `media` | buffers, retry, stall, parallel download, reaper | in memory | pure policy classes, unit-tested |
| `audio`, `afr` | DSP processor, refresh matching | `DspParams` | `.claude/rules/audio-dsp.md` |
| `cast`, `service` | TV server, phone client, pairing | prefs `cast`, Room `cast_device` | WebSocket :8942, JSON `action` |
| `data` | resume and cast devices | Room `nexus.db` v3 | `NexusDb.keyFor` |
| `subs` | on-device subtitles | per-item cache file | `AiSubtitleStore` text format |
| `ui` | Compose HUD, themes | DataStore `nexus_theme` | reads controller state |
| `diag`, `update` | logs, export, upload, self-update | prefs `nexus_gh` | all output redacted |

### Playback path
`VIEW`/`SEND`/cast command → `IntentParser` (scheme allowlist, header checks) → `PlaybackController` → `PlayerFactory`.
- Network: OkHttp (pooled, HTTP/2) or `ParallelDataSource` (opt-in, HTTP/1.1 ranges) → Media3 extractors → `DemuxerMemoryGovernor` buffer → MediaCodec → Surface. There is no GL layer.
- Audio: MediaCodec or FFmpeg → `NexusAudioProcessor` (PCM only) → sink. Passthrough and tunneled playback skip the DSP.
- Seek: input → `SeekAccumulator` (80 ms settle) → `seekParams` (keyframe choice by hop size) → player. Inside the buffer there is no request.
- There is no back-buffer: the whole byte cap is read-ahead (SPEC §37). Longer read-ahead comes from the optional disk buffer.

### Trust boundaries
- `MainActivity` and `ShareActivity` are exported: every URI, header and subtitle extra is untrusted.
- Plain HTTP is allowed for streams; the app's own endpoints are fixed HTTPS addresses.
- Cast socket: LAN, token or PIN required, plain `ws://`. Stream headers and the token are readable on the local network.
- Updates: HTTPS from this repository; Android refuses an APK with another signing key.

## Windows

Source of truth: `SPEC.md` (§10 suite, §11 playlist/torrent). Rules: `.claude/rules/`.

```
src/                      WebView UI (plain JS modules, 0 ms, transparent over the video)
  components/playlist/    right drawer: badges, filter, loop/shuffle, M3U, drag-drop
  components/settings/    left drawer: volume, subtitle offset, speech DSP, AFR, hotkeys, tuner readout
src-tauri/src/
  main.rs                 Tauri shell (Windows only): commands, startup (tuner → libmpv, timer lock)
  lib.rs → nexus_core     platform-neutral logic, unit-tested on Linux
    input/hotkeys.rs      chords → Action → mpv commands; mpv/PotPlayer/VLC/Custom; JSON persistence
    system/{profiler,auto_tuner}.rs   probe → pure tuner → mpv options (cache 100–500 MB RAM, 15 s back)
    media/mpv_engine.rs   libmpv FFI via libloading; `wid` child window
    media/{speech_dsp,subtitle}.rs    af chain (+6.5–12 dB, 1–4 kHz), sub-margin-y 0–250 px
    playlist.rs           allowlist, magnet check, loop/shuffle, M3U
    torrent/{engine,stream_proxy}.rs  librqbit session + 127.0.0.1 Range proxy (token, Host check)
    win32/{timer,display,video_window}.rs   NtSetTimerResolution + timeBeginPeriod, AFR, child HWND
```

Flow: UI → `invoke` → async Tauri command → `nexus_core` → libmpv (never on the WebView thread).
Magnet: `pl_play` → `Engine::add_magnet` → `http://127.0.0.1:<port>/<token>/<id>/<file>/<name>` → `loadfile`.

Diagnostics: `diag.rs` (toggle, redaction, export, diagnosis rules) + `main.rs` recovery loop (ladder rebuild of libmpv).

Untested on Windows: video embedding under WebView2, timer lock, AFR switch, probes, real swarm streaming (see FEATURE_PROGRESS Phases 8–10).

## State and API contracts (keep these stable)
- UI reads player state from `PlaybackController` Compose state and cast state from `CastSession` flows (`collectAsStateWithLifecycle`). Gesture and `pointerInput` blocks read callbacks through `rememberUpdatedState`.
- Cast actions on :8942: `CAST_PLAY`, `SEEK`, `VOLUME` (`delta`, finite, -1..1), `PAUSE`, `RESUME`; unknown or invalid messages are dropped (`CastCodec.decode` returns null).
- `MainActivity.onDestroy` releases the controller and, if casting was used, `CastSession.release()`.
