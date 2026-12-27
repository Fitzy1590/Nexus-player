# Visual Voting Card: next steps (2026-12-26), SPEC §36.3

Mock-ups: `VOTING_CARD.html`. Pick one per question.
- [x] 1A [REC] All five fixes · [ ] 1B http and subtitles only
- [x] 2A Keep 15 s rewind · [ ] 2B [REC] Up to 60 s, a third of buffer memory · [ ] 2C 2B plus 2 GB on storage
- [x] 3A One scrolling row · [ ] 3B [REC] Two rows · [ ] 3C Playback centred on the picture
- [ ] 4A [REC] Phone says "Open Nexus on the TV" · [x] 4B "Display over other apps" permission

Status: VOTED 1A, 2A, 3A, 4B (2026-12-26).

---

# Visual Voting Card: UI/UX concept (2026-12-24), SPEC §30

Mock-ups: `VOTING_CARD.html` at commit f02df5f. Pick one number or a mix.
- [ ] 0 Keep current UI (four themes)
- [ ] 1 [REC] Signal Path · Space Grotesk / Inter / JetBrains Mono · `#0F172A` `#00F2FE` `#10B981` `#F59E0B` · stream-route rail replaces the button row
- [x] 2 Projection Booth · Fraunces / Noto Sans / Space Mono · `#14100D` `#F2A541` `#F1E7D8` `#B4532A` · warm cinema, film-edge seek bar
- [ ] 3 Timetable · Archivo / Inter / JetBrains Mono · `#0A0A0A` `#F5F4F0` `#FF4D4D` · Swiss grid, giant timecode
- [ ] 4 Rack Unit · Barlow Condensed / Inter / JetBrains Mono · `#15181B` `#7CF29A` `#FFB020` `#9AA4AD` · side rack for audio tools
- [ ] 5 Couch · Plus Jakarta Sans / Roboto / Space Mono · `#101426` `#FF8A70` `#E8ECF8` `#5EC8B5` · large sofa-distance controls

Status: VOTED 2 (2026-12-24).

---

# Visual Voting Card: Next improvements (2026-12-07) — SPEC §16.2

Pick any; Hold is exclusive. Mock-ups in `VOTING_CARD.html` at commit c0101c2 are CSS drawings, not captures.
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
