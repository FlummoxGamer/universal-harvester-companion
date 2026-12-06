## What's New in 2.4.162

### Features & Improvements
- **Redesigned Secure DNS & Silent ISP Recovery**: Simplified the Secure DNS selector into a clean, deduplicated, ranked provider list with single-line badges, enabled Strict DoH by default with automatic secondary failover, ECH support, and VPN/Private-DNS yield, and replaced the slow ISP-block banner with near-instant silent session DoH recovery.
- **Native Pre-Registered Userscript Runtime**: Rebuilt the userscript engine on native browser content-script pre-registration with dual-world execution (CSP-safe page-world execution for `@grant none` scripts and isolated sandboxed `GM_*` / `unsafeWindow` execution for privileged scripts), live console/error streaming, and modular script caching.
- **Unified Anti-Fingerprinting Hardening**: Expanded protections under the single Anti-Fingerprinting switch with native engine protection, aligned UA and `Accept-Language` headers, crowd-blended screen and `matchMedia` geometry, storage quota and sensor permissions normalization, 1ms timer coarsening, and `Intl` locale alignment.
- **Silent Background Leak Diagnostics (Dev & Stable)**: Kept Dev leak analysis completely silent in the background with all real leaks logged and stripped standalone launcher/app-info UI entries, added a lightweight zero-freeze native leak watcher for Stable builds, and unified deduplicated leak logs with tap-to-open diagnostic notifications.
- **Updated Documentation & Legal Notices**: Streamlined `README.md`, completed `LICENSE` copyright attribution, and expanded `NOTICE` with full third-party open-source attributions.

### Bug Fixes
- **Background Resume Blank-Screen Fix**: Fixed solid white/black screen hangs after leaving the browser in the background by deterministically waking active engine sessions, removing opaque background curtains over the compositor surface, shortening the first-paint cover failsafe, and automatically recovering crashed or background-killed renderer processes.
- **Address Bar Back-Button Fix**: Fixed an issue where tapping the address bar and pressing Back could close the app by adding direct search-overlay back handling, edit-dismissal double-back protection, and safe navigation back to Home.

### Performance & Stability
- **Modular Architecture & Dead Code Cleanup**: Split large privacy, userscript, and logging modules into focused components, fixed StrictMode VM executor reuse, and removed unused legacy WebView files.
