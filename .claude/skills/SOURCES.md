# Third-party skills (Apache-2.0 unless noted; skill text unmodified)
| Skill | Source | Commit |
|---|---|---|
| android-intent-security | github.com/android/skills (security/) | c3391a1 |
| anr-audit-and-fix | github.com/android/skills (performance/) | c3391a1 |
| deferring-state-reads | github.com/skydoves/compose-performance-skills (recomposition/) | 1b32f81 |
| collecting-flows-safely | github.com/skydoves/compose-performance-skills (side-effects/) | 1b32f81 |
| diagnosing-bugs (MIT) | github.com/mattpocock/skills (skills/engineering/) | 688f28b |
| tdd (MIT) | github.com/mattpocock/skills (skills/engineering/) | 688f28b |

Project rules (CLAUDE.md, SPEC.md, .claude/rules) override these skills. Links to sibling skills that are not vendored are dead.
Rejected: dchuk/claude-code-tauri-skills (no licence file); sunnat629/android-media-pack (thin, pins Media3 1.10.1; this app uses 1.11.1).

Also reviewed 2026-12-26, nothing taken: vercel-labs/agent-skills (React, Next.js, Vercel), vercel-labs/skills (installs further third-party skills), anthropics/skills (documents, web and API work), vercel-labs/agent-browser (browser automation; this app is native Android). The mattpocock `agents/openai.yaml` files are omitted.

2026-12-30: unslop, 100x-engineer-skill and impeccable are session plugins, not vendored. No spec-kit scaffolding: `SPEC.md` already drives the work. UI rules live in `tv-ui.md`, engine rules in `player-core.md` and `media-engine.md`.
