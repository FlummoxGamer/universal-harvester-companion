---
name: android-testing-qa
description: Structured Android, Kotlin, Jetpack Compose, and offline/edge-case testing and QA methodology. Load when designing tests, validating new features, or running pre-release QA passes.
---

# Android Testing & QA Playbook

Apply rigorous, evidence-based testing and QA automatically to EVERY feature and fix batch without waiting to be asked. Pair pure testable code design with comprehensive static QA checks, out-of-tree `/tmp/uh-*` Kotlin compile verification (never local `:app:assemble*` APK packaging), and clear on-device smoke-test flows.

## 1. Testable Architecture Rules (TDD-Friendly)
- **Keep logic pure and decoupled from Android Views/Context**: Extract URL parsing, rule matching, reducers, formatters, and state transitions into pure Kotlin functions/classes so they are trivial to unit-test with JVM JUnit + `kotlinx.coroutines.test.runTest`.
- **Deterministic Coroutines**: Inject `CoroutineDispatcher` (defaulting to `Dispatchers.IO`/`Dispatchers.Default`) rather than hardcoding `GlobalScope` or unmanaged `Thread {}`.
- **Testable Compose UI**: Hoist state (`state` in, lambdas out), provide stable `key`s in `LazyColumn`/`LazyGrid`, and include meaningful `contentDescription` / semantics for TalkBack and Compose UI test matchers.

## 2. Mandatory QA Edge-Case Matrix (Check Every Feature)
Before calling any feature complete, trace code paths against all 8 real-world conditions:
1. **Offline & flaky network**: Zero-network startup, DNS timeout, HTTP 4xx/5xx, truncated stream, airplane mode toggle mid-download/update.
2. **Configuration changes & split-screen**: Rotation, fold/unfold, multi-window resize, font scaling (1.3x–2.0x), IME open/close without double bottom padding.
3. **Themes & contrast**: Light, Dark, and AMOLED themes; status/navigation bar icon contrast; custom wallpapers (bright & dark luminance).
4. **Private / Incognito isolation**: Zero history, zero search history, zero cookie/storage/log bleed into Normal mode; Private Lock auth + lock-screen redaction.
5. **Process death & low RAM**: Tab restoration, `rememberSaveable` / `SavedStateHandle`, bounded bitmap/preview caches, background tab sleep recovery.
6. **Rapid user input & cancellation**: Double-tapping actions, dismissing dialogs/sheets mid-async work, switching tabs mid-load, predictive back gestures.
7. **Permissions & Android 8–16 (API 26–36)**: Denied / permanently-denied permissions, foreground service types & timeouts on Android 14–16, scoped storage / SAF URIs.
8. **RTL & accessibility**: `autoMirror = true` on directional icons, `Start`/`End` padding (never `Left`/`Right`), 48dp minimum touch targets.

## 3. Sandbox Verification Protocol (Automatic on Every Batch)
1. Trace every caller and state branch from UI tap → ViewModel/Store → IO/Engine → UI update.
2. Run static checks on every modified Kotlin, XML, and JS (`node --check`) file.
3. Run out-of-tree Kotlin compile verification (`:app:compileDevDebugKotlin :app:compileDevDebugJavaWithJavac`) with all caches and build directories redirected strictly to `/tmp/uh-*` (NEVER run `:app:assemble*` or `:app:bundle*`, and verify zero build artifacts remain in the workspace).
4. Fix every confirmed issue before finishing and report fresh post-fix verification results concisely.
