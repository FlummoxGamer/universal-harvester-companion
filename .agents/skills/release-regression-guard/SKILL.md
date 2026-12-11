---
name: release-regression-guard
description: End-to-end process and release checklist for planning, scoping, verifying, versioning, and shipping clean batches via GitHub Actions. Load at the end of every batch before finishing.
---

# Process & Release Regression Guard

Follow this standard engineering workflow on every feature or fix batch:

## 1. Before Coding
- Read `SKILLS.md` and open (`view_file`) the 1–3 domain skills matching the active workstream before modifying code.
- Reserve an explicit final step (`Run QA, review, and release skill gate`) in `update_steps` so long multi-step executions or context compaction can never skip final QA.
- Check `compact-modular-architecture` before creating any new file (keep features to 1–3 cohesive files, `<= 500` lines, with `// --- Section: ... ---` headers).
- Confirm strict scope: modify only files required by the approved task.

## 2. Before Finishing (Mandatory Automatic Gate — Never Wait To Be Asked)
1. **Full Skill-Based QA & Code Review Audit**: Open and execute `bug-hunting-audit`, `android-testing-qa`, `kotlin-control-flow`, `android-review-checklist`, and `verification-before-completion` on all modified/created files (imports, signatures, nullability, Kotlin LUB `return try` traps, `CancellationException` rethrow, resource/Manifest sync, 8-point edge-case matrix, `node --check` on modified `.js`, XML parse on modified `.xml`).
2. **Out-of-Tree Compile, Brand & Artifact Hygiene**:
   - Run out-of-tree Kotlin compile verification (`:app:compileDevDebugKotlin :app:compileDevDebugJavaWithJavac`) with caches and build outputs redirected strictly to `/tmp/uh-*`. NEVER run `:app:assemble*` or `:app:bundle*` locally.
   - Confirm zero third-party browser/product brand names in UI strings, comments, scripts, skills, or release notes.
   - Confirm zero local build artifacts (`.gradle/`, `.kotlin/`, `build/`, `app/build/`, `debug.keystore`, `package.json`, `.env`, etc.) exist in the workspace.
3. **Versioning & Casual English Dual Release Notes**:
   - Bump `versionCode` (+1) and `versionName` patch version in `app/build.gradle.kts`.
   - Rewrite `RELEASE_NOTES.md` and cumulatively update `STABLE_RELEASE_NOTES.md` in **simple, casual everyday English** so any non-technical user immediately understands what changed (zero developer jargon like CSSOM, APZ, FOUC, WCAG, SHA-256, PackageInstaller, WeakSet, Shadow DOM, WebRender, etc., and zero internal refactor/CI details).
4. **Handoff**: Report concisely what changed and fresh post-edit verification results.
