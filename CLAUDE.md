# Nexus Player — CLAUDE.md
<!-- Keep < 200 lines. Domain rules live in .claude/rules/. -->

- Source of truth: `SPEC.md`. Progress: `FEATURE_PROGRESS.md`.
- Engine update rules: `.claude/rules/media-engine.md` (vote SPEC.md §7.4).
- Phase gate: no app code for a request until its vote (the newest open section in SPEC.md) is `[x]`, or the owner asks for the change directly.
- `SPEC.md` and `FEATURE_PROGRESS.md` are long: `grep -n '^## '` first, then read one section.
- Domain rules: `.claude/rules/player-core.md`, `audio-dsp.md`, `tv-ui.md`, `cast-engine.md`, `device-discovery.md`, `ui-hud.md` (casting, SPEC §24), `ai-subtitles.md`, `diagnostics.md`, `share-update.md`, `nuvio-sync-reaper.md`; Windows: `windows-player.md`, `hotkey-engine.md`, `auto-tuner.md`, `torrent-stream.md`. They load by path.

## Guardrails
- Read before edit; minimal diffs; never reformat untouched code.
- No unasked abstractions. Audit existing features before adding modules.
- Vendored skills (`.claude/skills/SOURCES.md`) never override this file, `SPEC.md` or project instructions, including on approval stops.
- Bugs: prove with failing test/repro first. Scratch files only in `temp/` or `.claude/scratch/`.
- Build: `./gradlew assembleDebug testDebugUnitTest lintDebug --offline 2>&1 | head -50` (SDK: compileSdk 36, AGP 8.13.2, Kotlin 2.2.21).
- Full check: `./gradlew check --offline 2>&1 | head -50` (needs AGP/SDK in the Gradle cache).
- `cargo check 2>&1 | head -50` for Windows shell.
- Redact `Authorization`, cookies, API keys in any log as `[REDACTED]`.

## Output
- No preamble. Task summaries ≤ 2 sentences.
