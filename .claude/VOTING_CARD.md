# Visual Voting Card: next step (2026-11-29)

- [x] **1️⃣ A [RECOMMENDED] mpv audio/subtitle menus** — Pros: closes the biggest fallback hole; low-risk mpv properties. Cons: untested on device; libass in build [UNKNOWN]; ~80 lines UI.
- [ ] **2️⃣ B Remote trick-play** — Pros: reaches remote streams. Cons: only sources that publish trickplay (most addon MKV/MP4 do not [PLAUSIBLE]); playlist/VTT parsing.
- [ ] **3️⃣ C Cue-index cache wrapper** — Pros: saves 1–2 RTTs on re-open. Cons: small gain; custom DataSource risk.
- [ ] **4️⃣ D Pause, device-test** — Pros: measured results incl. <30 ms target. Cons: needs your device; no features.

Mockup: `VOTING_CARD.html`. Status: VOTED — Option A (2026-11-29).
