## What's New in 2.4.160

### Features & Improvements
- **Native Userscript Execution Engine**: Rebuilt the userscript runtime using native `tabs.executeScript` injection paired with a modular GM API surface (`bg_userscript_injector.js`, `cs_userscript_gm.js`, `cs_userscript_install.js`) so floating FABs, overlays, and scripts execute reliably across strict-CSP sites with zero `EvalError` failures, full `unsafeWindow`, constructor-safe `window` Proxy, `GM_getTab`/`GM_saveTab`/`GM_getTabs`, and unrestricted public HTTP(S) `GM_xmlhttpRequest` backed by the Android APK security guard.
- **VPN-Safe Default Secure DNS & 1-Tap ISP Recovery**: Set Secure DNS (DoH) to OFF by default to prevent VPN conflicts, added Android VPN/Private DNS detection with **Smart Auto (Recommended)** mode that automatically yields when a VPN is active, and added a 1-tap ISP Unblock recovery banner when ISP DNS-blocked sites fail to load.
- **100% Live-Verified Modern Filter Catalog**: Replaced dead/404 filter feeds and added verified modern core packs (**Pop-Up & Redirect Ads Guard**, **Popups & Overlays Shield**, **Mobile App Banners Shield**, and **Anti-Malware & Scam Guard**) with automatic v6 catalog migration.
- **Video Player Popup & Ad Defense**: Added video-player tap tracking to block unsolicited cross-origin popup tabs and ad-domain hijacks spawned by embedded players, stripped transparent player click-catcher overlays, and expanded VAST/IMA/ad-plugin noop shims so streams start smoothly without hanging.
- **Universal Anti-Fingerprinting Parity**: Combined crowd-blended static traits (standard empty Android `plugins`/`mimeTypes`, normalized `Accept-Language` and frozen Android Mobile User-Agent token, consistent `platform`/`oscpu`/`buildID`/DPR/Worker navigator, local timezone preserved) with deterministic per-origin Canvas, WebGL, AudioContext, Font, and ClientRects farbling.
- **UH Crash Guard Rebrand**: Rebranded native crash tombstones, Safe Mode UI, and crash log exports to **UH Crash Guard** while retaining full native C++ and ANR capture underneath.

### Bug Fixes
- **Dev Build LeakCanary Crash Fix**: Hid the standalone LeakCanary launcher icon in dev builds and initialized `AppWatcher.manualInstall()` early in `Application.onCreate()` before configuring LeakCanary.
- **Userscript Compilation & Runtime Fixes**: Fixed the KDoc nested-comment syntax error in `UserscriptMatcher.kt` and prevented `.bind()` from breaking DOM/JS constructors (`MutationObserver`, `Event`, `URL`, `HTMLElement`) inside userscript sandboxes.

### Performance & Stability
- **Butter-Smooth Heavy Grid Scrolling**: Added passive `scroll`/`touchmove` pause gates and converted ad-collapse, modal scrubbing, cosmetic observers, and dark-mode viewport flushes to time-sliced incremental `addedNodes` queues alongside GeckoView WebRender and async image-decode tuning.
