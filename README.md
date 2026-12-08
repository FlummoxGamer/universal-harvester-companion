<div align="center">

<img src="./docs/assets/uh-banner.png" alt="UH Browser" width="100%" />

<br />

**A fast, privacy-hardened Android browser built for strong tracker defense, on-device tools, and power-user control.**

[![Android](https://img.shields.io/badge/Android-8.0%2B%20%28API%2026%2B%29-3DDC84?style=flat-square&logo=android&logoColor=white)](#download--install)
[![Engine](https://img.shields.io/badge/Engine-GeckoView-0F172A?style=flat-square)](#privacy--protection)
[![Stack](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#power-features--workflow)
[![License](https://img.shields.io/badge/License-Apache%202.0-2563EB?style=flat-square)](LICENSE)

[Privacy & Protection](#privacy--protection) · [Power Features](#power-features--workflow) · [Reader, Translate & DevTools](#reader-translate--devtools) · [Download & Install](#download--install) · [License](#license)

</div>

---

## Privacy & Protection

UH Browser pairs a sandboxed **GeckoView** rendering engine with layered network, fingerprint, and transport defenses turned on cleanly out of the box:

- **UH Shield** — Multi-list network, cosmetic, popup, redirect, crypto-miner, and phishing protection backed by CNAME unmasking, tracking-parameter stripping, and an interactive visual element picker.
- **Anti-Fingerprinting Defense** — Standardized browser/media surface paired with per-origin hardening across Canvas, WebGL, AudioContext, Font metrics, and ClientRects probes.
- **Strict Encrypted DNS (DoH + ECH)** — DNS-over-HTTPS with Encrypted Client Hello, automatic secondary resolver failover, active VPN detection to avoid routing conflicts, and one-tap recovery controls.
- **Locked Private Browsing** — Isolated session storage protected with optional biometric/device authentication (`Private Lock`) and hardware screenshot blocking (`FLAG_SECURE`).

---

## Power Features & Workflow

Designed for speed, ergonomics, and desktop-class control directly on Android:

- **Extensions & Hybrid Userscripts** — Install WebExtensions alongside a full userscript engine featuring CSP-resilient hybrid execution (`MAIN` page world + sandboxed `GM_*` APIs), automatic SPA route matching, per-script frame indicators, starter templates, and live syntax checks.
- **Organized Tabs Tray** — Switch between grid and list views, group tabs by color or domain, pin and mute tabs, undo multi-tab closes, and keep your workspace centered on the active tab.
- **Adaptive Interface & Wallpapers** — Flexible top or bottom address bar placement, edge-to-edge theming, custom static wallpapers, and trimmed looping video home wallpapers processed losslessly on-device.
- **Media, PiP & Smart Downloads** — Unified background media controls, automatic Picture-in-Picture video support, and a multi-threaded download manager with pause/resume and storage checks.

---

## Reader, Translate & DevTools

Built-in tools that keep sensitive page processing on your own device:

- **Reader Mode & Neural TTS** — Strip web clutter into a customizable typography view with word-highlighted text-to-speech playback.
- **Offline & Multi-Provider Translation** — Downloadable on-device neural language packs for private offline page translation, plus instant cloud translation and local OCR image text extraction.
- **On-Device Web Inspector** — Built-in **DevTools** sheet with live DOM, Console, Network, Storage, and Timing panels, request inspection, and local session capture without needing a PC.

---

## Download & Install

| Build Channel | Purpose | Package Behavior |
| :--- | :--- | :--- |
| **UH (Stable)** | Production releases for daily browsing | Clean, verified release builds |
| **UH Dev** | Early preview builds & diagnostics | Installs side-by-side (`app.harvester.companion.dev`) |

1. Download the APK matching your device architecture (**`arm64-v8a`** for most modern Android phones, or **`armeabi-v7a`** for older 32-bit devices) from **GitHub Releases** (`Android 8.0+ / API 26+`).
2. Open the APK on your device to install.
3. Update anytime inside the app via **Settings → About → System Update** for SHA-256 verified in-place upgrades.

---

## License

Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for copyright details and open-source attributions.
