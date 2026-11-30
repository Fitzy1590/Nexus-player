# Nexus Player — Architecture (Windows edition)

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
