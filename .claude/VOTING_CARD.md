# Visual Voting Card: libmpv source (2026-11-29)

- [x] **1️⃣ Option A [RECOMMENDED] Prebuilt AAR (`dev.jdtech.mpv:libmpv:1.1.0`, GPLv3+)** — Pros: fastest, maintained ABIs, matches public-repo plan. Cons: +tens of MB, app must be GPLv3+, Vulkan/DV unknown.
- [ ] **2️⃣ Option B Self-built LGPL libmpv + FFmpeg** — Pros: licence flexibility, exact flags. Cons: large NDK/meson/CI effort, maintenance.
- [ ] **3️⃣ Option C Defer libmpv; Exo-side items** — Pros: no licence risk, testable now. Cons: AV1 10-bit/VC-1/DTS-HD MA/TrueHD stay device-dependent; no Vulkan HDR.

Mockup: `VOTING_CARD.html`. Status: VOTED — Option A (2026-11-29).
