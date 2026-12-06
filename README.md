<div align="center">

# UH Browser

**A fast, privacy-first Android browser built for speed, strong defense, and power-user control.**

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20%28API%2026%2B%29-3DDC84?style=flat-square&logo=android&logoColor=white)](#download--install)
[![Stack](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#build-from-source)
[![Engine](https://img.shields.io/badge/Engine-GeckoView-0F172A?style=flat-square)](#tech-stack)
[![License](https://img.shields.io/badge/License-Apache%202.0-2563EB?style=flat-square)](LICENSE)

[Highlights](#highlights) · [Download & Install](#download--install) · [Build from Source](#build-from-source) · [License](#license)

</div>

---

## Highlights

UH Browser combines a modern GeckoView engine with a native Kotlin and Jetpack Compose interface—delivering encrypted DNS, anti-fingerprinting, ad and tracker blocking, extensions, userscripts, reader mode, and built-in developer tools in one focused Android browser.

| Privacy & Protection | Power-User Tooling | Reading, Media & Tabs |
| :--- | :--- | :--- |
| **UH Shield** — multi-list network, cosmetic, popup, redirect, and phishing protection with CNAME unmasking and visual element picker | **WebExtensions** — install and manage full browser extensions directly on mobile | **Reader Mode & Neural TTS** — distraction-free reading with word-synced speech and background media controls |
| **Unified Anti-Fingerprinting** — native engine protection, crowd-blended traits, aligned media queries, and per-origin Canvas, WebGL, Audio, Font, and Rects defense | **Native Userscript Runtime** — pre-registered dual-world (`MAIN` and sandboxed `GM_*`) execution, live runtime console, and built-in script editor | **Page Translation** — fast on-device offline language packs alongside multi-provider cloud translation |
| **Strict Secure DNS (DoH)** — encrypted DNS with ECH, automatic secondary failover, VPN yield, and silent instant ISP-block recovery | **Built-in DevTools** — live DOM, Console, Network, Storage, and Timing inspectors plus session capture and diagnostics | **Modern Browsing UX** — tab groups, biometric-locked private mode, custom wallpapers, PiP video, and multi-threaded downloads |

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

## Build from Source

### Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Language & UI** | Kotlin, Jetpack Compose (Material 3) |
| **Rendering Engine** | GeckoView & Android Components |
| **Storage & Media** | Room, Paging 3, Media3 / ExoPlayer, Coil, FFmpegKit |
| **On-Device Intelligence** | On-device OCR, Language Detection, and Offline Translation |
| **Reliability** | UH Crash Guard (native crash & ANR capture), Safe Mode, and leak diagnostics |

### Prerequisites
- JDK 17
- Android SDK (Compile SDK 36, Min SDK 26)
- Gradle 9.x

### Gradle Commands

```bash
# Fast dev build for local testing
gradle assembleDevFastRelease

# Minified dev release build
gradle assembleDevRelease

# Production stable release build
gradle assembleStableRelease
```

---

## License

Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for full copyright and third-party open-source attributions.
