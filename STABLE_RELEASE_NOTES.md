<!-- since_stable_code: 238 -->
<!--
CUMULATIVE STABLE RELEASE NOTES GUARDRAIL:
- Maintain this file cumulatively on `dev` as features evolve across batches since `since_stable_code`.
- Edit, merge, and deduplicate topics IN PLACE so only the final shipped user-facing behavior appears (never append duplicate or superseded notes for the same feature).
- NEVER include internal engineering tasks, file paths, CI details, or third-party browser/product brand names.
- After merging a PR from `dev` into `main`, reset these entries on the next batch and update `since_stable_code` to the released stable `versionCode`.
-->

## Stable Release Notes

### Features & Improvements
- **Active-Tab Focus & Refined Tabs Tray**: Automatically centers the active tab when opening the tabs tray in Grid or List mode, remembers scroll positions per section, upgrades active card highlights cleanly, and displays an unobtrusive quick-jump pill when the active tab scrolls out of view.
- **Unified Sci-Fi Userscript IDE, Default Settings & Templates**: Rebuilt the popup and full-screen userscript editors into a unified obsidian-and-cyan IDE with full-screen expansion, live JavaScript and metadata syntax highlighting, quick coding symbol bar, Find & Replace with Jump-to-Line, Undo/Redo with smart bracket auto-indent, word wrap, font zoom, collapsible live console drawer, expanded starter templates, SPA auto-matching, and page-reloading Apply actions.
- **Sensitive-Site Userscript Shield & Privacy Guardrails**: Automatically pauses user-added scripts on sensitive sites by default across toggleable categories (Banking, Crypto, Password/SSO, Government/Tax/Healthcare, Checkout) with a custom site & exception manager, one-tap per-site Allow/Re-enable from the Scripts menu, strict `@connect`, cookie, redirect, and local-network DNS enforcement with a 50 MB response cap, and an expanded password/card input access guard—without affecting built-in browser features.
- **CSP-Resilient Hybrid Userscript Engine**: True page-world + sandboxed userscript execution with neutral identity, hardened page-to-browser isolation, optional compatibility mode, and strict Private-tab permission and log isolation.
- **Upgraded Search Window, Instant Answers & QR/Voice Search**: Swipe-left-to-delete history with Undo snackbar, long-press history actions (New Tab, Private Tab, Copy Clean Link, Share, Delete), quick Clear controls on history sections, offline calculator and unit converter answers, built-in edge-to-edge QR/barcode scanner (camera, flash, gallery) and voice search shortcuts, floating rounded-square clipboard paste button, and Google as the default search engine.
- **Unified Download Prompts & Deduplicated Media Menus**: Enforces "Ask before download" and configured download folder rules across images, videos, audio, fullscreen previews, and userscripts, keeps download prompts and wide modal sheets clear of the keyboard and system bars, and cleanly hides duplicate open/copy items on linked images with clearer labels.
- **Verified In-App Updates & Wallpaper Continuity**: Aligned in-app update mirrors, post-update installer cleanup, and curated wallpaper sources while enforcing strict SHA-256 checksums, package identity, and signing certificate checks across both 64-bit and 32-bit builds.
- **More Reliable Compact Touch Targets**: Expanded tap hitboxes across address bar controls, Find-in-Page, tab cards, bookmarks, extensions, userscripts, wallpaper picker, video trimmer, and Settings screens while preserving compact visual chrome.

### Bug Fixes
- **Zero-Flash Transitions & Smooth Browsing**: Eliminated brief flashes during tab switching, search dismissal, and app resume via frozen snapshot crossfades, prevented white screens after extended backgrounding with automatic compositor recovery, kept the search engine icon accurate while loading, and fixed Home searches staying behind the Home screen.
- **System Bar Contrast & Keyboard Insets**: Prevented modal sheets and overlays from overriding the active screen's status or navigation bar contrast, kept QR scanner system bar icons legible in Light Mode, and fixed Settings text fields and bottom snackbars shifting cleanly above the keyboard without double bottom padding.
- **True Dynamic Auto-Hide Toolbar & Smooth Image Sheets**: Fixed website bottom navigation bars and search image viewer bottom sheets from floating or clipping when auto-hide is active across both top and bottom bar layouts, and tuned scrolling and rendering smoothness on media-heavy pages.
- **Split-Screen & Android 15/16 Background Service Stability**: Fixed foreground crashes during split-screen updates, rapid media or Read Aloud playback toggles, and long-running background downloads, updates, or Private sessions under Android 15 and 16 time limits.
- **Site Trust Panel & View Lifecycle Reliability**: Fixed rotation, dismissal, and background permission-loading issues in the site Trust Panel and improved browser view cleanup when switching or recreating screens.
- **Userscript Page, Startup & Search Link Stability**: Eliminated duplicate built-in extension initialization, startup userscript attachment errors, script uninstall leaks, strict-CSP blank pages, and broken outbound search result links.

### Privacy & Performance
- **Hardware-Backed Private Tab Lock & Browsing Hardening**: Upgraded Private Tab Lock with AndroidX Biometric and hardware-backed Keystore cryptographic unlock plus smooth PIN/pattern/password fallback across Android 8–16, redacted Private tab titles and hosts from the lock screen during Read Aloud, isolated Private-tab script cookies, opened tabs, and logs, restricted standalone Web App launches to installed HTTPS web apps, blocked external apps from opening internal extension URLs, and scoped file sharing strictly to explicit app subdirectories.
- **Download History Preservation & Cleaner Diagnostics**: Protected saved download history across future updates with explicit non-destructive database migrations and silenced verbose system debug logging in production builds while preserving early startup diagnostics.
- **Bounded Tab Preview Memory & Smoother Responsiveness**: Added memory-capped caching and automatic low-memory trimming for Normal and Private tab previews, removed redundant preference and window updates during page loads, moved update checks off the main thread, and paired faster DNS-over-HTTPS failover with low-RAM tab sleep and smoother hardware pan-zoom responsiveness.
