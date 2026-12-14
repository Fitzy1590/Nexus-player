---
paths:
  - "src-tauri/src/system/**"
---
# Hardware Profiler & Auto-Tuner Rules (`src-tauri/src/system/{profiler,auto_tuner}.rs`)
- Profiler is read-only and returns a plain struct; tuner is a pure fn `Profile → MpvOptions` (unit-testable without hardware). Apply is a separate step.
- Probes: CPU cores/threads + efficiency classes (`GetLogicalProcessorInformationEx`); X3D/CCD by L3 size per cache group (heuristic, flagged `inferred`); RAM (`GlobalMemoryStatusEx`); GPU + dedicated VRAM (DXGI); refresh rate (`EnumDisplaySettings`); decoders via D3D11 video device profile queries.
- mpv mapping (names are distinct options): `vo=gpu-next`; `gpu-api=vulkan|d3d11`; `hwdec=d3d11va|nvdec|auto-copy`. `d3d11va` is a hwdec value, not a gpu-api.
- Cache: `demuxer-max-bytes` 100–500 MB from available RAM (system RAM, not VRAM); `demuxer-max-back-bytes` sized for ~15 s at the stream bitrate; `demuxer-readahead-secs` 60–120.
- Timer lock: see `windows-player.md`. Per-process, restored on exit.
- Every auto choice is shown in a diagnostics panel with a manual override; user override wins and persists. Profile cached, re-run on GPU/monitor change.
- Never claim a speedup without a logged before/after measurement.
