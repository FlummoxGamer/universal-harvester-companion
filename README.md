<div align="center">

# UH Browser

**A fast, privacy-first Android browser built for speed, defense, and power-user control.**

[![Platform](https://img.shields.io/badge/Android-10%2B%20%28API%2029%2B%29-3DDC84?style=flat-square&logo=android&logoColor=white)](#download--install)
[![Stack](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#build-from-source)
[![Engine](https://img.shields.io/badge/Engine-GeckoView-0F172A?style=flat-square)](#tech-stack)
[![License](https://img.shields.io/badge/License-Apache%202.0-2563EB?style=flat-square)](LICENSE)

[Features](#highlights) · [Screenshots](#screenshots) · [Download & Install](#download--install) · [Build from Source](#build-from-source)

</div>

---

## Highlights

UH Browser pairs a modern GeckoView rendering engine with a native Kotlin and Jetpack Compose interface—delivering built-in ad and tracker defense, desktop-grade extensibility, and on-device reading and translation tools in a single compact Android browser.

| Privacy & Protection | Power-User Tooling | Reading, Media & Tabs |
| :--- | :--- | :--- |
| **UH Shield** — multi-pack network, cosmetic, popup, redirect, and malware blocking with CNAME unmasking and visual element picker | **WebExtensions** — install and manage full browser add-ons directly on mobile | **Reader Mode & Neural TTS** — distraction-free article view with natural neural speech and background playback controls |
| **Anti-Fingerprinting** — crowd-blended static traits plus deterministic per-origin Canvas, WebGL, Audio, Font, and ClientRects farbling | **Native Userscript Engine** — CSP-safe injection, full `GM_*` API surface, built-in editor, and per-page menu commands | **Page Translation** — fast on-device offline language packs paired with multi-provider cloud translation |
| **VPN-Safe Smart DNS** — encrypted DNS-over-HTTPS with automatic VPN detection and 1-tap ISP block recovery | **Built-in DevTools Pro** — live DOM, Console, Network, Storage, Timing inspectors, plus session capture & diagnostics | **Modern Browsing UX** — tab groups, isolated biometric-locked private mode, custom wallpapers, PiP video, and multi-threaded downloads |

### Core Capabilities

- **Privacy Shield, Anti-Fingerprinting & Smart DNS**: Automatic filter list syncing, video-player popup and click-catcher defense, homograph/IDN phishing warnings, HTTPS upgrade fallback, isolated private sessions, and VPN-aware encrypted DNS with instant ISP block recovery.
- **Extensions, Userscripts & Built-in DevTools**: Full add-on discovery and permission controls, native userscript runtime with zero `EvalError` failures on strict-CSP pages, and an integrated developer console for inspecting live DOM trees, network payloads, storage, and performance timings.
- **Reader Mode, Neural TTS & Page Translation**: Clean typography controls, word-tracked read-aloud with lock-screen media controls, offline and online full-page translation, custom search engines, and **UH Crash Guard** with Safe Mode recovery.

---

## Screenshots

> *Visual previews coming soon — drop screenshots into `docs/screenshots/` and link them below.*

| Home & Wallpapers | Browsing & UH Shield | Tab Groups | Reader & DevTools |
| :---: | :---: | :---: | :---: |
| *Home preview* | *Shield preview* | *Tabs preview* | *Tools preview* |

---

## Download & Install

### Requirements
- **Android 10 (API 29) or newer**
- Architecture: `arm64-v8a` (most modern devices) or `armeabi-v7a`

### Channels
- **Stable (`UH`)** — Full R8-optimized production releases from the latest GitHub Release.
- **Dev (`UH Dev`)** — Pre-release testing builds that install side-by-side (`app.harvester.companion.dev`) with extra diagnostics enabled.

### Installing & Updating
1. Download the matching APK (`arm64-v8a` or `armeabi-v7a`) from **GitHub Releases**.
2. Open the APK on your device (allow installs from your browser or file manager if prompted).
3. To update later, open **Settings → About → System Update** to download and verify signed in-place updates automatically without losing your tabs, scripts, or settings.

---

## Build from Source

### Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Language & UI** | Kotlin, Jetpack Compose (Material 3) |
| **Rendering Engine** | GeckoView & Android Components |
| **Storage & Media** | Room (KSP), Paging 3, Media3 / ExoPlayer, Coil, FFmpegKit |
| **On-Device Intelligence** | On-device OCR, Language ID, and Offline Translation |
| **Reliability** | UH Crash Guard (native crash & ANR capture) + Safe Mode |

### Prerequisites
- JDK 17
- Android SDK (Compile SDK 36, Min SDK 29)
- Gradle 9.x

### Gradle Commands

```bash
# Fast non-debuggable D8 build for rapid dev testing
gradle assembleDevFastRelease

# Full R8-minified dev build
gradle assembleDevRelease

# Production R8-minified stable build
gradle assembleStableRelease
```

---

## License

Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) for details.
