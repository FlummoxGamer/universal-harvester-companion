<div align="center">

# UH Browser

**A fast, privacy-first Android browser built for speed, strong defense, and power-user control.**

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20%28API%2026%2B%29-3DDC84?style=flat-square&logo=android&logoColor=white)](#download--install)
[![Stack](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#privacy-architecture)
[![Engine](https://img.shields.io/badge/Engine-GeckoView-0F172A?style=flat-square)](#privacy-architecture)
[![License](https://img.shields.io/badge/License-Apache%202.0-2563EB?style=flat-square)](LICENSE)

[Highlights](#highlights) · [Feature Deep-Dive](#feature-deep-dive) · [Privacy Architecture](#privacy-architecture) · [Download & Install](#download--install) · [License](#license)

</div>

---

## Highlights

UH Browser pairs a GeckoView web engine with a native Kotlin and Jetpack Compose Material 3 interface—bringing encrypted DNS, anti-fingerprinting, tracker and ad blocking, extensions, userscripts, smart tab organization, reader mode, and built-in developer tools together in one Android browser.

| Privacy & Protection | Power-User Tooling | Reading, Media & Tabs |
| :--- | :--- | :--- |
| **UH Shield** — multi-list network, cosmetic, popup, redirect, and phishing defense with CNAME unmasking and a visual element picker | **WebExtensions & Userscripts** — install browser extensions alongside a hybrid `MAIN` + sandboxed userscript runtime with templates and live syntax checking | **Reader Mode & Neural TTS** — distraction-free reading with word-synced speech playback and background media controls |
| **Unified Anti-Fingerprinting** — native engine protection, normalized traits, aligned media queries, and per-origin Canvas, WebGL, Audio, Font, and Rects defense | **SPA-Aware Script Matching** — automatic route-change detection and clean frame indicators for modern single-page apps and search engines | **Page Translation** — fast on-device offline language packs alongside multi-provider cloud translation |
| **Strict Secure DNS (DoH)** — encrypted DNS with ECH support, automatic secondary failover, VPN yield, and resilient connection recovery | **Built-in DevTools** — live DOM, Console, Network, Storage, and Timing inspectors plus session capture and diagnostics | **Refined Tabs Tray** — drag-and-drop groups, pinned tabs, active-tab centering, biometric private mode lock, custom wallpapers, and PiP video |

---

## Feature Deep-Dive

### Organized Tabs & Smooth Navigation
- **Smart Tabs Tray**: Switch seamlessly between Grid and List layouts, organize pages into color-coded tab groups, pin essential tabs, and auto-center on your active tab with a compact quick-jump button whenever you scroll away.
- **Scroll-Synchronized Address Bar**: Engine scroll telemetry keeps dynamic toolbar hiding in 1:1 sync with finger and fling motion across both top and bottom bar layouts, preventing website bottom navigation bars from floating and smoothly revealing on gentle upward scrolls or reaching page bottom.
- **Background Resilience**: Low-memory background sleep preserves battery while automatically recovering rendering surfaces and inactive sessions seamlessly when returning to the app.

### Userscripts & Extensions
- **Hybrid Userscript Runtime**: Runs userscripts cleanly across `MAIN` page world and sandboxed `GM_*` contexts with CSP-resilient execution, private-tab permission gating, and frame-aware badges.
- **Search & SPA Compatibility**: Automatically detects History API and hash navigation transitions on search engines and modern web apps so userscripts attach without needing full page reloads.
- **Integrated Script Editor**: Write and inspect scripts comfortably with starter `@UserScript` templates (`@match`, `@grant`, `@run-at`) and live syntax validation.

### Media, Translation & Developer Workflow
- **Media & Downloads**: Multi-threaded file downloads, Picture-in-Picture playback controls, and sleeping/muted tab indicators right inside tab cards.
- **On-Device Intelligence**: Offline OCR, language detection, and downloadable translation models keep page data on your device.
- **Built-in Web Inspector**: Inspect DOM structure, runtime console output, network requests, storage keys, and page timing without connecting a desktop machine.

---

## Privacy Architecture

UH Browser enforces privacy by default across the network stack, rendering engine, and UI surface:

| Layer | Design & Protection |
| :--- | :--- |
| **Rendering & Process Isolation** | Powered by GeckoView with sandboxed content processes, isolated extension execution, and separate state storage for Private Browsing tabs. |
| **Network & Content Shield** | Multi-list request filtering blocks ads, trackers, crypto-miners, abusive popups, tracking query parameters, and suspicious redirects before connections complete, backed by CNAME unmasking and cosmetic hiding. |
| **Anti-Fingerprinting Surface** | Standardizes viewport/media signals and randomizes or hardens per-origin Canvas, WebGL, AudioContext, Font metrics, and ClientRects probes. |
| **Encrypted Transport** | Strict DNS-over-HTTPS (DoH) with Encrypted Client Hello (ECH), automatic resolver failover, active VPN detection to avoid conflicts, and instant recovery controls. |
| **Interface & Storage Privacy** | Native Kotlin + Jetpack Compose UI with optional biometric Private Tab locking, screenshot blocking (`FLAG_SECURE`) in Private mode, Room/local persistence, and local crash diagnostics. |

---

## Download & Install

### Requirements
- **Android 8.0 (API 26) or newer**
- Architecture: `arm64-v8a` or `armeabi-v7a`

### Release Channels
- **Stable (`UH`)** — Production releases built for daily browsing.
- **Dev (`UH Dev`)** — Pre-release builds that install side-by-side (`app.harvester.companion.dev`) with background diagnostics enabled.

### Installing & Updating
1. Download the matching APK (`arm64-v8a` or `armeabi-v7a`) from **GitHub Releases**.
2. Open the APK on your device to install.
3. To update later, open **Settings → About → System Update** for verified in-place updates without losing tabs, scripts, or preferences.

---

## License

Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for full copyright and third-party open-source attributions.
