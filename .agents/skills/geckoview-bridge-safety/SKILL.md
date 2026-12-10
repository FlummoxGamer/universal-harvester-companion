---
name: geckoview-bridge-safety
description: Production safety rules for GeckoView, GeckoSession lifecycle, compositor recovery, and WebExtension native messaging bridges. Load when modifying engine code, tabs, bridge delegates, or assets/web_extensions/*.js.
---

# GeckoView & WebExtension Bridge Safety

## 1. GeckoSession & Runtime Lifecycle
- **Single `GeckoRuntime` per process**: Always acquire `GeckoRuntime` lazily via `Components.runtime` using `applicationContext`.
- **Session teardown**: Whenever a tab or preloaded `GeckoSession` is closed/discarded, detach delegates and call `session.close()` cleanly; never hold strong references to closed sessions in static maps or UI state.
- **Background & compositor recovery**: Handle `onSurfaceDestroyed` / activity resume gracefully so tabs never stay blank/white after extended backgrounding or PiP transitions.
- **Content-process crash handling**: Always handle `onCrash` / `onKill` delegates gracefully with clean recovery instead of crashing the host activity.

## 2. Private Mode Isolation
- Always configure private sessions with `usePrivateMode(true)`.
- Never write Private-tab URLs, titles, favicons, search queries, userscript logs, or preview thumbnails to persistent Normal-mode stores or unredacted lock-screen notifications.

## 3. WebExtension & Native Messaging Bridge
- **Keep JavaScript strictly for WebExtensions and content scripts**; keep scripts modular, ES-compatible, and verified with `node --check`.
- **Validate all messages at the Kotlin boundary**: Never trust page-origin or content-script JSON fields blindly—validate types, enforce size limits, check URL schemes (`http`/`https`), and reject `javascript:`/`file://`/`moz-extension://` escalations from untrusted origins.
- **Strict CSP & Trusted Types compatibility**: Avoid inline `eval()` / `new Function()` or unsafe `innerHTML` sinks in injected scripts; guard against frozen/prototype-polluted page globals.
- **Bounded IPC payloads**: Never ship unbounded DOM dumps or huge blobs over native messaging on the main thread; chunk or cap payloads and debounce rapid page telemetry events.
