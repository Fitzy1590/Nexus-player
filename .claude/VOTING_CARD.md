# Visual Voting Card: Nexus Player Universal Parity (2026-12-02) — SPEC §16.3

Pick one:
- [x] **Option A [RECOMMENDED]** — mpv reconnect (`stream-lavf-o`) + `demuxer-mkv-subtitle-preroll=yes` (Windows + Android libmpv) + Windows de-esser 5–8 kHz + test lines. Keeps Tauri 2, 100–500 MB, current seek.
- [ ] **Option B** — Basic video player view only (hold).

Sub-decisions (any): [ ] S1 1000/250 MiB cache + `cache-pause=no` (Windows) · [ ] S2 WASAPI exclusive toggle · [ ] S3 Windows SMTC · [ ] S4 WinUI 3 rewrite

Already built: subtitle offset, AFR, speech DSP, 0–200 % volume, keymap fallback. Excluded: Stremio/Nuvio broadcasts (no known receiver), MediaSession (removed §14), `hr-seek=yes` (not keyframe snap).
Mockup: `VOTING_CARD.html`. Status: VOTED Option A, no sub-decisions (2026-12-02).
