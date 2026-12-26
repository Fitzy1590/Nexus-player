---
paths:
  - "app/src/**/ui/remote/**"
  - "app/src/**/ui/cast/**"
---
# Smart Remote HUD Rules (SPEC §24)
- Design passes, in order, on every new remote component: `taste` (design-taste-frontend) → `unslop` → `impeccable`. Skills are installed as plugins; invoke with the Skill tool. They target web, so apply their principles to Compose.
- Palette (Tactical Dark Minimal Cinema): bg `#0F1522`, cyan `#00F2FE`, mint `#10B981`. Amber `#F59E0B` for warnings. Phone-remote colours live in `ui/remote/RemotePalette.kt` (the player HUD keeps theme tokens); no other hard-coded colours. Fonts: Inter UI, JetBrains Mono for timecode.
- Double-tap: left half −10 s, right half +10 s; animated overlay; `HapticFeedbackType.LongPress`. Reuse `DoubleTapZone` logic (SPEC iteration 2) instead of a second implementation.
- Seek bar: local `isScrubbing` state; ignore heartbeat positions while dragging; send `SEEK` once on release. Timestamp `mm:ss / mm:ss`, mono font.
- Volume keys: intercept `KEYCODE_VOLUME_UP/DOWN` only while the remote screen is foreground and connected; otherwise pass through.
- 44 dp touch targets, 8 dp grid, vector icons via `HudIcons`; no emoji, glow blobs, gray boxes, purple-pink gradients.

# App-wide overhaul (SPEC §30)
- §30 voted: Projection Booth (default theme). Remote and cast colours follow it via `RemotePalette`; the palette above applies to other themes.
- Refine in order: spacing, colour, icons, copy, type, layout, details, visuals, motion.
- Show only values the engine reports. 44 dp targets, 8 dp grid, `snap()` transitions.
