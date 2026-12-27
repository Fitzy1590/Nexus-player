---
paths:
  - "app/src/**/ui/**"
---
# TV / UI Rules
- Compose TV `androidx.tv:tv-material` 1.0.0. Focus: scale 1.05×, 3 dp border `#00F2FE`.
- Transitions: `snap()` (0 ms) for tabs and overlays. Exception: Minimal Cinema fades the controls out over 300 ms (`NexusTokens.fadeOutMs`).
- Themes: `ui/theme/NexusTheme.kt` (tokens, fonts per theme) + `NexusThemeManager` (DataStore, snapshot state). `Hud` getters read the active theme; add new colours/fonts as tokens, not constants. Focus ring stays cyan in the other themes.
- Focus ring is tungsten in Projection Booth only (`Hud.Focus`, SPEC §31).
- Default theme Projection Booth (SPEC §30): ink `#14100D`, tungsten `#F2A541`, paper `#F1E7D8`, oxide `#B4532A`; Fraunces for all text and numbers (`NexusFonts`, SPEC §32).
- Tokens (`Hud.kt`): bg `#0B0E14`, glass `#BF0B0E14` + 12 % white hairline, cyan `#00F2FE` focus, violet `#7C3AED` = selected only, mint `#10B981` / amber `#F59E0B` = metrics. Bundled fonts: Outfit (titles), Inter (UI), JetBrains Mono (timecode/metrics).
- Icons: `HudIcons` vectors via `HudButton(icon=, label=)`; no icon libraries, no emoji.
- 44 dp min touch target, 8 dp grid. No gray boxes, purple-pink gradients, glow blobs, emoji buttons.
- Show only values the engine reports.
- D-pad Up/Down = volume only while controls overlay hidden; otherwise focus navigation.
