## v2.4.170 (Build 240)

### Features & Improvements
- **Active-Tab Focus & Quick Jump in Tabs Tray**: Opening the tabs tray now centers cleanly on your active tab across pinned, single, and grouped views, highlights active cards with a crisp static outline and tag, remembers scroll positions per section, and offers a compact quick-jump button when scrolled away.
- **Engine-Synced Dynamic Address Bar**: Rebuilt toolbar auto-hide around native page scroll telemetry so top and bottom toolbars follow finger and fling velocity 1:1, reveal cleanly on gentle upward scrolls or at the bottom of a page, and keep website bottom navigation bars flush against the screen edge.
- **Userscript SPA Matching & Editor Tools**: Added automatic route-change detection for search engines and single-page apps, a top-frame vs. iframe match indicator, a starter template picker, and live syntax validation inside the userscript editor.

### Bug Fixes
- **White Screen Recovery After Backgrounding**: Fixed an issue where returning after 20+ minutes in the background could leave open tabs, Home, or Search covered by a solid white layer; viewport surfaces now hide cleanly behind Home/Search overlays and stalled tabs or extension bridges recover automatically.
- **CSP-Resilient Userscripts & Link Reliability**: Fixed userscripts breaking strict sites, causing blank loads, or interfering with outbound search links via nonce-aware page bridging, safer sandboxing, and automatic search redirect protection.

### Performance & Stability
- **Compositor Wakeup & Scroll Settlement**: Added smooth momentum-settle snapping and extended background recovery checks while preserving low-memory background tab sleep.
