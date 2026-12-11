---
name: web-rendering-perf
description: Engineering rules for 120fps GeckoView APZ scrolling, WebRender GPU compositing, zero-reflow content scripts, Paint Holding, frame-synced SurfaceView transitions, and GPU dark mode. Load whenever tuning webpage smoothness, dark mode, or Web <-> Home transitions.
---

# Web Rendering, APZ Smoothness & Transition Performance

## 1. GeckoView APZ & 120Hz Compositor Fast Path
- **Never attach `window` capture-phase `touchmove` listeners** in content scripts: even passive `touchmove` capture hooks can cause main-thread touch IPC overhead on interactive top-of-page widgets. Use passive `scroll` tracking only.
- **Zero forced synchronous reflows in content scripts**: NEVER read `offsetParent`, `offsetWidth`, `offsetHeight`, or `getBoundingClientRect()` inside `MutationObserver` callbacks, cookie-banner scanners, or dark-mode loops. Use non-reflowing DOM attribute/style checks and `requestIdleCallback` scheduling paused during active scrolling.
- **Offload hot layout/style anti-fingerprinting to native C++ FPP**: Prefer Gecko C++ `layout.css.font-visibility.* = 1` and `privacy.fingerprintingProtection` (`+AllTargets`) over wrapping `Element.prototype.getBoundingClientRect`, `getClientRects`, or `window.getComputedStyle` in JS—those APIs run dozens of times per frame on modern reactive UI widgets.
- **120Hz frame-aligned timer precision**: Keep `privacy.resistFingerprinting.reduceTimerPrecision.microseconds` at `200` (blocking sub-millisecond side channels without quantizing 90Hz/120Hz `requestAnimationFrame` frames into 1ms stutters).
- **Lean WebExtension scheduling**: Keep only critical early shields and Frame-0 dark boot in `document_start`; defer non-critical top-frame utilities (annoyances, reader, translation, element picker, media PiP) to `document_idle` to minimize startup parse cost per frame.

## 2. Two-Tier Zero-Jank Web Dark Mode
- **Tier 1 (Native-Dark Sites & Search Engines)**: Classify native dark mode via `<meta name="color-scheme">`, computed `body` luminance, and majority structural landmark sampling—NEVER single-element veto (a single light thumbnail/card must never force dynamic dark overrides onto an already-dark search page).
  - **Normal Dark**: 100% hands-off on native-dark sites so native themes and native dark UI icons render at 0ms.
  - **AMOLED**: Pure-CSS `#000000` root/body canvas boost only—no DOM sweeping or accent rewriting.
- **Tier 2 (Light-Only Legacy Sites)**: Apply Frame-0 GPU-composited filter inversion on the top frame (`invert(0.92) hue-rotate(180deg)` for Normal Dark, `invert(1) hue-rotate(180deg)` for AMOLED) with smart media un-inversion (`img, picture, video, canvas, embed, object, svg image, [style*="background-image"]`, media iframes) and nested un-invert guards (`picture img`, `[style*="background-image"] img`). Never double-invert subframes.

## 3. Native Paint Holding & Single Smooth Progress Indicator
- **No fake skeleton overlays over webpages**: Never cover the browser viewport with animated placeholder cards during navigation.
- **In-tab link navigation**: Rely on GeckoView native Paint Holding so the previous page remains visible until `FirstContentfulPaint` of the incoming document.
- **Brand-new blank tabs & Home-to-Web launches**: Arm GeckoView native `coverUntilFirstPaint(themeBgColor)` matching the active theme (Normal Dark / AMOLED / Light); let GeckoView drop the cover atomically on first paint.
- **Single progress indicator**: Keep strictly one smooth eased progress indicator on screen inside the active address bar—never duplicate progress bars across overlays and toolbars.

## 4. Zero-Flicker `SurfaceView` Transitions & Zero-Dimorph Resume
- **VSYNC-synchronized Web -> Home handoff**: Because `SurfaceView` renders in a separate SurfaceFlinger hardware layer, always reveal the opaque persistent Home container FIRST and defer hiding `SurfaceView` (`View.INVISIBLE`) until after a `postOnAnimation` + `post` frame commit (canceling any pending hide immediately if navigating back to Web).
- **Zero aspect-ratio dimorph on resume**: Never use `ImageView.ScaleType.CENTER_CROP` on `tabPreviewOverlay`. Prefer 1:1 `SurfaceView` `PixelCopy` captures and apply top-aligned width-locked `ScaleType.MATRIX` scaling (`scale = viewWidth / bitmapWidth`) with instant release once WebRender draws Frame 1.
- **Never clear `coverUntilFirstPaint` before first paint**: Keep native theme cover armed during background-to-foreground surface recreation so raw black `SurfaceView` buffers never flash.
