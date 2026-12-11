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

## 4. WebExtension & Content-Script 60/120fps Performance Budget
- **Zero forced synchronous reflows in hot hooks**: NEVER mutate `element.style.*` and synchronously read layout geometry (`offsetWidth`, `offsetHeight`, `getBoundingClientRect()`, `getClientRects()`) inside prototype wrappers, scroll listeners, or DOM sweep loops. Rely on Gecko C++ prefs (`layout.css.font-visibility.*`) for font isolation instead of JS style write-read-restore reflows.
- **O(1) fast paths on wrapped DOM APIs**: In `getComputedStyle`, `getBoundingClientRect`, and `getClientRects` wrappers, check cheap guards first (e.g., `el.hasAttribute("style")` before scanning inline font/surface rules, cached UA/mode flags, cached `DOMRect` constructor) so 95%+ of calls bypass allocations.
- **Frame-isolated script scoping & lazy page-world injection**: Keep anti-FP, shield, dark-mode, and userscript runtime in `all_frames: true`, but place top-frame-only features (install prompts, page chrome) in `all_frames: false`. Inject page-world scripts (`inject.js`) lazily on demand rather than eagerly in every document and subframe.
- **Zero idle polling & passive scroll listeners**: Never run unconditional `setInterval` timers on idle pages—start media/playback monitors only while `<video>`/`<audio>` is actively playing and stop immediately on pause/ended. Keep scroll handlers strictly O(1) passive with zero layout reads.
- **Instant modern Dark Mode CSS/DOM pipeline**: Recurse through `@layer`, `@container`, `@scope`, `@starting-style`, CSS Nesting (`CSSStyleRule.cssRules`), and `document.adoptedStyleSheets`; resolve obfuscated CSS custom properties by usage role across stylesheets; recognize `<meta name="color-scheme" content="light dark">` native dark pages; and pre-buffer below-the-fold DOM fallbacks (`rootMargin: "160% 0px 160% 0px"`) without stalling during scroll or calling `getBoundingClientRect()`.

