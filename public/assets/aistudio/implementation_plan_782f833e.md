# Browser Startup, Core Engine Performance, Reader, Translation, Accessibility & Download Architecture Overhaul

A comprehensive architectural and user-experience upgrade that eliminates the multi-second launch white screen via an isolated crash gate and staged lazy startup, stabilizes online translation with true end-to-end cancellation, repairs Reader Mode online voices and translation synchronization, removes heavy-page layout thrashing across dark mode and content filtering, enables real Firefox-style text scaling with a live preview, and upgrades downloads for seamless network-drop recovery and cross-browser partial resume.

---

### User Review & Critical Decisions

> [!IMPORTANT] All key design and behavioral directions have been confirmed and govern this plan cleanly without compromise.

- **Confirmed Decision 1 — Launch Speed & Adaptive Splash Screen**: Eliminate the white startup flash by synchronizing window launch themes to light/dark user preferences, rendering the custom animated splash immediately, and staging heavy engine and extension initialization asynchronously off the first UI frame for a ~1–2 second interactive launch.
- **Confirmed Decision 2 — Crash Checker Always Runs First & Isolated Safe Mode**: Separate the launch crash gate and Safe Mode recovery surface into dedicated lightweight processes so crash inspection always executes first before any browser engine initializes, guaranteeing Safe Mode never crashes from main-process state.
- **Confirmed Decision 3 — Reliable Online Translation & Cancellation (Offline Untouched)**: Replace broken public mirrors and rate-limited fallback calls with multi-host official-source Google batching, Bing Web session translation, and healthy open-source proxies backed by end-to-end coroutine, HTTP call, and script cancellation. **Offline on-device translation packs and coordinators remain strictly untouched.**
- **Confirmed Decision 4 — Multi-Voice Online Reader TTS**: Repair the HTTP 403 handshake on Bing ReadAloud WebSockets using updated V2 cryptographic tokens and aligned browser headers, and upgrade the online HTTP fallback so every selectable online voice uses a distinct voice profile instead of collapsing into one voice.
- **Confirmed Decision 5 — Reader Images & Default Clutter Filter**: Enable Reader Mode Content Filter on by default, and ensure the Show Images toggle cleanly displays/hides valid article illustrations and lazy-loaded media without permanent broken hiding.
- **Confirmed Decision 6 — Instant Reader Translation Sync (TTS Auto-Scroll Preserved)**: Eliminate the infinite page-scrolling loop and stale "translating" lock inside Reader Mode by reusing already-translated page text cleanly without synthetic scroll sweeps, while **strictly preserving Read Aloud sentence and word auto-scroll**.
- **Confirmed Decision 7 — Instant Dark Mode & Heavy-Page Smoothness**: Stop first-visit light-mode flashes at pre-paint and eliminate browser-wide heavy-page choppiness by scoping content scripts by frame necessity, removing synchronous scroll/mutation layout-thrashing loops across both dark mode and cosmetic ad-collapsing, and tuning compositor scroll handling.
- **Confirmed Decision 8 — Functional Text Scaling & Live Article Preview**: Replace broken CSS page zoom with genuine engine-level text scaling (`50%–200%` in `5%` steps) plus an **Automatic font sizing** toggle paired with a clean, modern live article preview card.
- **Confirmed Decision 9 — Network Drop Handling & Auto-Resume**: Preserve download progress and pending storage locks across disconnects, display clear **Waiting for network** status in both notifications and the download manager, and automatically resume from the exact saved byte offset once validated connectivity returns.
- **Confirmed Decision 10 — Partial & Cross-Browser Resume + Adoption**: Inspect every new download start for matching partial files across both the user's download directory and system Downloads, prompt the user to **Resume** or **Start New**, and transfer adopted partial files into the configured download location immediately on start.
- **Confirmed Decision 11 — Clean Diagnostic Logs**: Prevent normal coroutine scope cancellations in wallpaper thumbnail extraction and search suggestions from logging false error/warning traces.
- **Confirmed Decision 12 — Strict Modularity**: Break every oversized host component touched by these upgrades into clean, focused single-responsibility modules without creating monolithic files or breaking existing behavior.

---

## 1. Overview & Core Concept

- **What It Does**: Transforms the browser from a slow cold-start shell with fragile online subsystems into a responsive, fluid mobile browsing companion with near-instant launch readiness, resilient networking, distraction-free reading with true neural voice variety, accessible typography controls, and zero-jank scrolling even on heavy modern sites.
- **Target Audience / Persona**: Everyday mobile power users reading long-form articles, browsing across variable mobile data connections, downloading large files, and expecting mainstream-browser polish and reliability.
- **Key Value**: Fast perceived startup, predictable online translation with working abort controls, realistic multi-voice narration, uninterrupted file downloads over flaky cellular connections, and buttery scroll responsiveness on resource-heavy pages.

---

## 2. User Experience & Visual Design

All native Android interfaces follow a high-craft mobile-touch aesthetic with generous thumb-friendly targets (`>= 48dp`), `16dp` horizontal breathing room, subtle hairline elevation boundaries (`1dp` outline borders), and crisp responsive motion.

- **Key User Flows**:
  1. **Instant Cold Launch & Crash Gate**:
     - App icon tap enters the invisible/adaptive Crash Gate first. If a prior crash or system abnormal exit is detected, the user immediately lands in a lightweight, self-contained Safe Mode diagnostic screen (copy logs, export report, clear state, or relaunch cleanly) with zero engine overhead.
     - On normal launch, the adaptive themed window transitions seamlessly into the animated Companion Splash while the Home view shell renders immediately and engine subsystems warm asynchronously behind the scenes (~1–2s to interactive Home).
  2. **Online Translation & Instant Cancel**:
     - Selecting **Translate** opens the active progress bar/pill showing live monotonically advancing completion percentage and a prominent **Cancel** action (`48dp` minimum hit area).
     - Tapping **Cancel** halts all network calls and DOM updates immediately, clearing any busy lock and returning cleanly to the pre-translation state (or restoring original text in one tap).
  3. **Reader Mode & Multi-Voice Read Aloud**:
     - Opening Reader Mode on a cluttered page automatically filters sidebars, nav links, and promos (`contentFilter = true` default) while displaying crisp hero/inline images when **Show Images** is active.
     - Opening Reader Mode on an already-translated webpage reflects translated text immediately with zero erratic scrolling or spinner lock.
     - Picking any online voice in Reader Controls plays distinct male/female neural voices smoothly, scrolling gently along with active spoken sentences and words.
  4. **Accessibility Text Scaling**:
     - Opening Accessibility displays an interactive **Live Article Preview Card** anchored cleanly at the top, followed by an **Automatic font sizing** toggle (syncing to Android OS display scaling) and a custom discrete **50%–200% (`5%` step)** slider when manual control is active. Adjusting the slider scales the preview card headline, body copy, and metadata in real time (`100%` baseline pill indicator + Reset action).
  5. **Resilient Downloads**:
     - When internet connectivity drops mid-download, the active download card and persistent notification smoothly transition from speed/ETA to **Waiting for network** while locking progress at the exact saved byte offset. Once validated connectivity returns, downloads resume seamlessly without restarting.
     - Starting any new download when a matching incomplete file (`.part`, `.crdownload`, `.partial`, `.tmp`, or matching incomplete target) exists prompts a clean modal sheet: **Resume existing progress (X MB)** or **Start fresh**, automatically adopting and migrating the file into the user's configured download folder on start.

- **Visual Identity & Theme**:
  - *Aesthetic Direction*: Refined modern utility — crisp surfaces, high-contrast legible typography, calm translucent overlays, and disciplined accent usage strictly respecting `--background`, `--surface`, `--on-surface`, `--primary`, and `--outline` light/dark/AMOLED theme tokens.
  - *Typography & Hierarchy*: Display titles (`20sp–22sp` Medium/SemiBold), clear section headings (`14sp–15sp` SemiBold), body preview copy scaled proportionally (`14sp` base in Accessibility preview), and tabular numeric readouts (`fontFeatureSettings = "tnum"`) for download percentages, speeds, ETAs, and text scale readouts.
  - *Interactive Feedback & Motion*:
    - **Splash Reveal**: Geometric companion mark scales softly (`0.92f -> 1.0f` spring) paired with a refined thin orbital progress arc and smooth alpha crossfade into the ready Home surface (zero hard white flash).
    - **Control Transitions**: Expressive spring micro-feedback on sliders, toggles, and active status badges (**Waiting for network** amber-tinted status chip, **Translating** progress capsule with active Cancel button).

---

## 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Isolated Multi-Process Crash Gate vs. Single-Process Startup Check**:
  - *Chosen Approach*: Place Crash Gate verification (`LauncherActivity`) and Safe Mode recovery (`SafeModeActivity`) in separate lightweight OS processes where the Application class skips heavy logging/WorkManager/engine object graphs.
  - *Why*: Guarantees CrashChecker executes in milliseconds as step 1 before any browser static initializer can crash again, completely shielding Safe Mode from corrupt caches or native Gecko faults.
  - *Trade-Off*: Requires IPC flag/file verification between processes cleanly, which is lightweight and instantaneous via local app storage + Android ExitInfo APIs.

- **Decision 2 — Asynchronous Staged Startup vs. Blocking Until Core Ready**:
  - *Chosen Approach*: Render Home UI chrome and adaptive background immediately while warming GeckoRuntime, built-in extensions, and filter databases asynchronously on background/idle dispatchers without holding the Splash screen hostage past critical UI readiness.
  - *Why*: Eliminates the ~6–8 second launch stall while ensuring GeckoView is ready by the moment the user taps a URL or opens a tab.
  - *Trade-Off*: Requires safe deferred queuing if a user launches directly from an external HTTP intent before engine readiness completes (handled gracefully via pending-intent handoff once engine initialization finishes).

- **Decision 3 — Engine `fontSizeFactor` + `automaticFontSizeAdjustment` vs. CSS `html { zoom }`**:
  - *Chosen Approach*: Route Accessibility Text Scaling through GeckoView's native `fontSizeFactor` (and OS-synced `automaticFontSizeAdjustment`) instead of injecting global CSS `zoom` rules.
  - *Why*: Matches Firefox Android's authentic, layout-preserving text scaling (`50%–200%`), prevents broken fixed headers/horizontal overflow, and updates typography cleanly across tabs.
  - *Trade-Off*: Native `fontSizeFactor` and `automaticFontSizeAdjustment` are mutually exclusive in GeckoView settings; toggling one must cleanly disable the other to prevent runtime state exceptions.

- **Decision 4 — Hedged OkHttp Byte-Range Downloader vs. Engine Fetch Stream**:
  - *Chosen Approach*: Execute active file transfers over dedicated resumable OkHttp byte-range connections (`Range: bytes=offset-` + `If-Range`) while preserving download state, notifications, storage database, and metadata integration.
  - *Why*: Engine fetch streams tear down abruptly with generic `Unknown error` exceptions on network switches and cannot reliably inspect/adopt external partial files from third-party browsers. Direct byte-range streaming gives full control over partial detection, cross-folder migration, Android 10 `IS_PENDING` visibility, and seamless resume across unlimited network drops.
  - *Trade-Off*: Must forward active session cookies, User-Agent, and Referer headers explicitly on request initiation so authenticated site downloads succeed reliably.

- **Decision 5 — Frame-Scoped Content Scripts & Batched DOM Reads vs. Global `all_frames` Polling**:
  - *Chosen Approach*: Restrict top-window-only modules (Reader, Translate, Element Picker, Media Controls, Cookie Banners) to the top document frame only, deduplicate layout queries, and replace synchronous scroll/mutation `getComputedStyle` loops in both dark mode and cosmetic collapsing with IntersectionObserver and throttled idle-budget sweeps.
  - *Why*: Heavy sites embed dozens of nested iframes and trigger hundreds of DOM attribute mutations per second; removing redundant script parsing in subframes and breaking synchronous read/write layout thrashing restores 60fps compositor scrolling across the entire browser, independent of whether dark mode is enabled.

---

## 4. Technical Architecture & Data Strategy *(Technical Reference)*

### System Architecture & Modular Decomposition

```
┌────────────────────────────────────────────────────────────────────────────┐
│                        LAUNCH & RECOVERY BOUNDARY                          │
│  (:gate Process)                     (:safemode Process)                   │
│  ┌──────────────────────┐  crash?    ┌──────────────────────────────────┐  │
│  │ Crash Gate Launcher  │───Yes─────▶│ Isolated Safe Mode Diagnostic UI │  │
│  └──────────┬───────────┘            └──────────────────────────────────┘  │
│             │ Clean                                                        │
│             ▼                                                              │
│  (Main Browser Process)                                                    │
│  ┌──────────────────────┐   async    ┌──────────────────────────────────┐  │
│  │ Home Host & Splash   │───────────▶│ Staged Engine & Extension Warmup │  │
│  │ (Adaptive Theme + UI)│            │ (GeckoRuntime, Shield, Translate)│  │
│  └──────────┬───────────┘            └──────────────────┬───────────────┘  │
└─────────────┼───────────────────────────────────────────┼──────────────────┘
              │                                           │
              ▼                                           ▼
┌──────────────────────────────────┐   ┌─────────────────────────────────────┐
│       BROWSER CAPABILITIES       │   │        EXTENSION BRIDGE HOST        │
│                                  │   │                                     │
│  ┌────────────────────────────┐  │   │  Top-Frame Only vs All-Frames Split │
│  │ Online Translation Engine  │◀─┼───┼─▶ [Translate Worker + AbortRegistry]│
│  │ (Session Job + Call Cancel)│  │   │  [Reader Extract / Style / Sync]    │
│  │ *Offline Coordinator Locked│  │   │  [Optimized Dark Engine & Cosmetics]│
│  └────────────────────────────┘  │   └─────────────────────────────────────┘
│                                  │
│  ┌────────────────────────────┐  │   ┌─────────────────────────────────────┐
│  │ Reader & Neural TTS Engine │◀─┼──▶│ Accessibility Scaling Controller    │
│  │ (Edge V2 Token + Multi-HTTP│  │   │ (Auto OS Sync OR 50-200% Factor +  │
│  │  Voices + Zero-Loop Sync)  │  │   │  Live Compose Article Preview)      │
│  └────────────────────────────┘  │   └─────────────────────────────────────┘
│                                  │
│  ┌────────────────────────────┐  │   ┌─────────────────────────────────────┐
│  │ Resumable Download Pipeline│◀─┼──▶│ Partial Scanner & Transfer Utility  │
│  │ (Byte-Range OkHttp + Valid │  │   │ (App Dir + System Downloads Adopt & │
│  │  Network Callback + Q Fix) │  │   │  Resume-or-New User Prompt)         │
│  └────────────────────────────┘  │   └─────────────────────────────────────┘
└──────────────────────────────────┘
```

### God-File Modularization Plan

To maintain crisp maintainability across every subsystem touched by this upgrade, large multi-concern components are split cleanly into a thin coordinator host and focused helper modules:

- **Native Bridge Host Split**: Separate message routing, privacy/shield chunk sync, userscript/download callbacks, translation session RPC dispatch (with cancellation routing), and reader state forwarding into dedicated delegates wired by the slim bridge host.
- **Reader Mode Host & Sheet Split**: Separate Reader TTS playback controller, translation state adapter, preferences coordinator, voice picker sheet, typography/layout controls sheet, and display/filter toggles into focused UI & domain modules.
- **Home Activity Host Split**: Separate splash presentation & staged core warmup orchestration, picture-in-picture controller, gesture/auto-hide bar tracker, and external intent routing from the slim activity host.
- **Online Translation Provider Split**: Separate HTTP transport pooling & session-scoped call cancellation registry, Google multi-endpoint hedger, Bing Web session translator, and open-source mirror pool (Mozhi/SimplyTranslate/LibreTranslate) from the batching orchestrator.
- **Download Service Host Split**: Separate byte-range OkHttp streaming worker, Android 10+ MediaStore/SAF partial scanner & file-adoption migrator, and reactive ConnectivityManager network-waiting state coordinator from the foreground service host.
- **Extension Script Splits**: Modularize oversized browser scripts (translation DOM walker/cache, reader extraction/image resolver/DOM renderer, dark mode CSS transform/DOM observer, cosmetic collapsing/annoyance filtering) into focused sub-modules respecting strict top-frame vs all-frame boundaries.

### Key Component & State Lifecycle Flows

1. **Startup & Crash Guard Sequence**:
   - Process starts -> Crash Gate runs native/JVM crash & `ApplicationExitInfo` inspection synchronously in isolated `:gate` process -> routes immediately to `:safemode` on fault, or launches Main Activity with theme-matched launch background -> Compose Splash animates smoothly while staged coroutines initialize Preferences/Store first, then GeckoRuntime/Extensions asynchronously without blocking UI layout.

2. **Online Translation Session & Cancellation**:
   - Translation starts with a unique monotonic `sessionId` stored across both native coordinator and page content script.
   - Each network batch registers its active OkHttp `Call` under `sessionId` and sends a content-script `AbortController` signal.
   - Failures trigger automatic chunk-splitting + provider failover (Google Multi-Q -> Google Single Post -> Bing Web -> Healthy Open-Source Mirror) instead of hanging indefinitely.
   - Pressing **Cancel** clears active translation state, cancels the Kotlin session `Job` + every active OkHttp `Call` in `sessionId`, aborts pending JS fetches, disconnects DOM observers immediately, and cleanly restores or halts without stale UI locks.

3. **Reader Mode TTS, Images & Sync**:
   - *Online Neural TTS*: Edge WebSocket handshake calculates V2 `Sec-MS-GEC` hash with updated Chromium version & aligned headers. Any HTTP 403/socket failure routes into a true multi-voice HTTP fallback (Bing Web ReadAloud/translator TTS & voice-mapped StreamElements Polly neural/standard voices matched by language + selected gender/voice ID), rejecting 0-byte audio buffers cleanly.
   - *Show Images & Clutter Filter*: Default `contentFilter = true`. Image extraction resolves `data-src`, `data-srcset`, `<picture><source>`, and `<noscript>` fallbacks up front; `showImages` toggle controls container visibility cleanly without falsely hiding valid illustrations, recalculating paged layout smoothly on image load.
   - *Translation Sync*: When opening Reader Mode on a translated tab, Reader populates directly from the active translated text/memory cache and relies strictly on passive `IntersectionObserver` for unvisited paragraphs — zero synthetic scroll sweeps, zero `READER_CONTENT_REFRESHED` feedback loops, while keeping Read Aloud sentence & word auto-scroll fully active.

4. **Dark Mode Pre-Paint & Browser-Wide Lag Elimination**:
   - *Dark Mode*: Cache compact dark theme signature in extension `storage.local` + synchronous `document_start` base sheet so first visits paint dark immediately. Replace scroll-loop DOM sweeps and attribute-storm `MutationObserver` scans with batched `IntersectionObserver` discovery and computed-style caching.
   - *Heavy-Page Lag*: Separate `manifest.json` scripts so top-frame-only features never initialize in third-party iframes; debounce procedural cosmetic & annoyance sweeps into staggered `requestAnimationFrame` + idle time slices (`<= 4ms` frame budget) avoiding interleaved `getComputedStyle`/`getBoundingClientRect` layout thrashing; synchronize GeckoRuntime scroll/compositor settings cleanly with swipe-to-refresh touch thresholds.

5. **Accessibility Text Scaling**:
   - `SettingsPrefs` tracks `automaticFontSizing` (Boolean) and `textScalePercent` (`50..200`, step `5`).
   - Applying scaling updates GeckoView `EngineSettings` cleanly (`automaticFontSizeAdjustment` toggled first before writing `fontSizeFactor = textScalePercent / 100f` to obey mutual exclusivity), removing legacy CSS `html { zoom }` overrides that distort layouts, while live-updating the Accessibility preview card.

6. **Downloads Network Recovery & Partial Adoption**:
   - Remove the dead `download.response == null` guard so every new browser download runs the **Partial Scanner** across the configured SAF/Download directory and system `Downloads` (checking `.part`, `.partial`, `.crdownload`, `.tmp`, and size/name metadata).
   - If a partial match is found, present a **Resume / Start New** decision sheet; confirming **Resume** migrates/adopts the partial bytes into the configured target `.part` location on start, computes exact saved byte offset, and initiates `Range: bytes=<offset>-` with `If-Range` validation.
   - On any network loss (`UnknownHostException`, `SocketTimeoutException`, `IOException`, or lost `NET_CAPABILITY_VALIDATED`), keep `IS_PENDING = 1` on Android 10+ MediaStore (fixing SDK 29 pending visibility queries), flush output buffers cleanly, move state to **Paused (Waiting for network)**, update service notification & UI card, and listen to `ConnectivityManager.NetworkCallback` until `NET_CAPABILITY_VALIDATED` confirms true internet access before resuming cleanly from the saved offset.
