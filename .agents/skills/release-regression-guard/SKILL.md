---
name: release-regression-guard
description: End-to-end process and release checklist for planning, scoping, verifying, versioning, and shipping clean batches via GitHub Actions. Load at the end of every batch before finishing.
---

# Process & Release Regression Guard

Follow this standard engineering workflow on every feature or fix batch:

## 1. Before Coding
- Read `SKILLS.md` and load only the 2–3 skills matching the task.
- Check `compact-modular-architecture` before creating any new file (keep features to 1–3 cohesive files, `<= 500` lines, with `// --- Section: ... ---` headers).
- Confirm strict scope: modify only files required by the approved task.

## 2. Before Finishing (Mandatory Gate)
1. **Static Compile & Safety Audit**: Run `bug-hunting-audit` checks on all modified/created files (imports, signatures, nullability, Kotlin LUB `return try` traps, `CancellationException` rethrow, resource/Manifest sync, `node --check` on modified `.js`, XML parse on modified `.xml`).
2. **Brand & Artifact Hygiene**:
   - Confirm zero third-party browser/product brand names in UI strings, comments, scripts, or release notes.
   - Confirm no local build artifacts (`debug.keystore`, `package.json`, `.env`, etc.) were created.
   - Never run local `./gradlew` builds in the sandbox.
3. **Versioning & Dual Release Notes**:
   - Bump `versionCode` (+1) and `versionName` patch version in `app/build.gradle.kts`.
   - Rewrite `RELEASE_NOTES.md` with concise, user-facing entries only (no internal refactor/CI jargon).
   - Update `STABLE_RELEASE_NOTES.md` cumulatively in place whenever user-facing behavior changes.
4. **Handoff**: Report what changed, fresh verification results, and the exact user flows to test once GitHub Actions finishes the APK build.
