---
paths:
  - "src-tauri/src/input/**"
---
# Hotkey Engine Rules (`src-tauri/src/input/hotkeys.rs`)
- Action enum → mpv command table is data, not code branches. Binding = key + modifiers → `Action`; stored as JSON in the app config dir; schema versioned.
- Actions: seek ±30/±10/±2 s, frame step `,`/`.` (`frame-back-step`/`frame-step`), speed ±0.1 / reset 1.0 / 1.5× / 2.0×, sub-pos 0–250 px, sub-delay ±50 ms, volume 0–200 % (`volume-max=200`), aspect cycle 16:9 → 21:9 → native → stretch, video-zoom, screenshot, speech-DSP toggle.
- Presets: mpv, PotPlayer, VLC, Custom. Preset tables must come from each app's documented defaults, cited in `SPEC.md`; unverified keys stay unbound.
- Conflicts: reject a rebind that collides inside the active profile; show which action owns the key. Presets are read-only; editing one forks it to Custom.
- Hot path: lookup in a `HashMap<(Key, Mods), Action>` built at load; no allocation, no logging per key press (diag logging off by default).
- Text inputs in the WebView swallow keys first; the engine runs only when no input is focused.
- Tests: binding round-trip, conflict detection, preset load, unknown-action tolerance.
