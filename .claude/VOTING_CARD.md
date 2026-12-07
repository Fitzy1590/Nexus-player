# Visual Voting Card: Next improvements (2026-12-07) — SPEC §16.2

Pick any; Hold is exclusive. Mock-ups in `VOTING_CARD.html` are CSS drawings, not captures.
- [ ] A [REC: BUILD] External subtitles on Android · pro: biggest everyday gap; con: extra keys unverified
- [ ] B [REC: BUILD] Audio delay (DSP delay line) · pro: fits existing chain; con: delay only, Exo clock [UNCERTAIN]
- [ ] C [DEFER] Subtitle delay (Android) · con: no known Media3 API
- [ ] D [DEFER] Windows video path spike · gate: WINDOWS_TEST item 1
- [ ] E [SKIP] Picture-in-Picture · con: breaks foreground-only rule
- [ ] F [DEFER] Remote trick-play · con: few direct URLs ship sprites
- [ ] G [SKIP] Android Up-next queue · con: callers own the queue
- [ ] H [REC: BUILD] Rust tests in CI · con: workflows are deny-listed, you apply it
- [ ] Hold

Recommended bundle: A + B + H, then C. Status: AWAITING VOTE.
