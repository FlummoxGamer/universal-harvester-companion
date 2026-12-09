# UH Browser Agent Skills Index

## Mandatory Agent Operating Rules
1. **Read `SKILLS.md` first** before planning, debugging, or modifying any code in this repository.
2. **Stay token-efficient**: ONLY open and apply the **2–3 specific `SKILL.md` files** under `.agents/skills/` that directly match the current task. Load sibling `references/*.md` files or extra skills ONLY if a complex task strictly requires them.
3. **Never delete or break existing working features**: make surgical, verified changes and preserve all existing browser functionality.
4. **Project Overrides** (always take precedence over generic upstream skill commands):
   - **Build Environment**: NEVER run local `./gradlew` or APK builds inside the editor sandbox; leave all compilation/packaging to GitHub Actions (`.github/workflows/build.yml`) and rely on static, syntax (`node --check`), XML, and import/signature verification instead.
   - **Modular Architecture**: Keep files focused (`<= 350` lines target); never create god files—wire features cleanly through slim host files.
   - **Brand Neutrality**: Never mention third-party browser or product brand names in UI copy, code comments, scripts, or release notes.
   - **Release Hygiene**: On every shipped batch, bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`, rewrite `RELEASE_NOTES.md`, and cumulatively update `STABLE_RELEASE_NOTES.md` in place.

---

## Installed Open-Source Skills (`.agents/skills/`)

All skills below are sourced directly from maintained open-source GitHub repositories and tailored for this **Kotlin + Jetpack Compose + GeckoView + Legacy XML + Room** Android browser.

| Skill | Path | Upstream Source | Load When |
| :--- | :--- | :--- | :--- |
| **Systematic Debugging** | `.agents/skills/systematic-debugging/SKILL.md` | `obra/superpowers` | Investigating any bug, crash, regression, or unexpected runtime behavior (root-cause first, no guessing). |
| **Verification Before Completion** | `.agents/skills/verification-before-completion/SKILL.md` | `obra/superpowers` | Before claiming any fix, feature, or refactor is complete (evidence-first verification gate). |
| **Writing Plans** | `.agents/skills/writing-plans/SKILL.md` | `obra/superpowers` | Designing multi-step features or architectural changes before writing implementation code. |
| **Compose State & Effects** | `.agents/skills/compose-state-and-effects/SKILL.md` | `chrisbanes/skills` | Building/refactoring Compose UI, state hoisting, `LaunchedEffect`/`DisposableEffect`, and preventing memory leaks. |
| **Edge-to-Edge & Viewport** | `.agents/skills/edge-to-edge/SKILL.md` | `android/skills` (Official) | Working on status/navigation bars, `WindowInsets`, IME/soft-keyboard ergonomics, toolbars, or fullscreen layouts. |
| **Android Platform Compliance** | `.agents/skills/android-platform-compliance/SKILL.md` | `revanthkumarJ/android-skills` | Handling back navigation, Android permissions, lifecycle, foreground services, downloads, or OS version compliance. |
| **Android Intent Security** | `.agents/skills/android-intent-security/SKILL.md` | `android/skills` (Official) | Handling deep links, external intents, URI parsing, `FileProvider`, or blocking `javascript:`/`file://` injection. |
| **Android Security & Privacy Audit** | `.agents/skills/android-security-audit/SKILL.md` | `liuyi0808/android-review` | Auditing OWASP MASVS security, Private/Incognito isolation, network/TLS safety, storage encryption, or WebView/bridge guards. |
| **Room Offline Cache & Migrations** | `.agents/skills/android-room-offline-cache/SKILL.md` | `revanthkumarJ/android-skills` | Editing Room entities, DAOs, database versions, or offline stores so updates never wipe bookmarks, history, or user data. |
| **Android Accessibility** | `.agents/skills/android-accessibility/SKILL.md` | `new-silvermoon/awesome-android-agent-skills` | Building or polishing UI components: 48dp touch targets, TalkBack `contentDescription`, contrast, semantics, and RTL. |
| **Jetpack Compose Performance** | `.agents/skills/jetpack-compose-performance/SKILL.md` | `android/skills` (Official) | Optimizing Compose recompositions, `LazyColumn`/`LazyGrid` smoothness, stability, and frame jank. |
| **ANR Audit & Fix** | `.agents/skills/anr-audit-and-fix/SKILL.md` | `android/skills` (Official) | Diagnosing main-thread blocks, low-RAM jank, background tab wakeups, or ANR risks. |
| **XML to Compose Migration** | `.agents/skills/migrate-xml-views-to-jetpack-compose/SKILL.md` | `android/skills` (Official) | Safely migrating remaining legacy XML views/fragments to Jetpack Compose without breaking interop. |
| **Mobile Security Coder** | `.agents/skills/mobile-security-coder/SKILL.md` | `sickn33/antigravity-awesome-skills` | Writing secure mobile code: input validation, safe WebView/bridge handling, secrets, and auth hardening. |
| **R8 Analyzer** | `.agents/skills/r8-analyzer/SKILL.md` | `android/skills` (Official) | Reviewing `proguard-rules.pro`, reflection/serialization keep rules, and release-mode R8 minification safety. |
| **Android Profiler** | `.agents/skills/android-profiler/SKILL.md` | `android/skills` (Official) | Investigating CPU hotspots, memory allocations, leaks, startup latency, and jank traces. |
| **Android Working Discipline** | `.agents/skills/android-working-discipline/SKILL.md` | `revanthkumarJ/android-skills` | Enforcing clean, surgical Android refactors without breaking existing screens or architecture boundaries. |
| **Android Coroutines & Flow** | `.agents/skills/android-coroutines-flow/SKILL.md` | `revanthkumarJ/android-skills` | Writing lifecycle-safe `StateFlow`/`SharedFlow` collectors, structured concurrency, and cancellation-safe background work. |
| **Android Gotchas** | `.agents/skills/android-gotchas/SKILL.md` | `revanthkumarJ/android-skills` | Avoiding subtle Android/Compose/Fragment lifecycle, configuration-change, and state-restoration pitfalls. |

---

## Quick Task Routing Examples
- **Bug fix / build error**: `systematic-debugging` + `verification-before-completion` + `android-gotchas`
- **New Compose screen or toolbar UI**: `compose-state-and-effects` + `edge-to-edge` + `android-accessibility`
- **Smoothness / lag / low-RAM / R8 release fix**: `jetpack-compose-performance` + `anr-audit-and-fix` + `android-profiler` / `r8-analyzer`
- **Security / privacy / intents / userscript guard**: `mobile-security-coder` + `android-intent-security` + `android-security-audit`
- **Async state / observers / downloads / storage**: `android-coroutines-flow` + `android-room-offline-cache` + `android-working-discipline`
