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
- **Sensitive-Site Userscript Shield & Privacy Guardrails**: Automatically pauses user-added scripts on sensitive sites by default across toggleable categories (Banking, Crypto, Password/SSO, Government/Tax/Healthcare, Checkout) with a custom site & exception manager, one-tap per-site Allow/Re-enable from the Scripts menu, strict `@connect` enforcement, and a password/card input access guard—without affecting built-in browser features.
- **CSP-Resilient Hybrid Userscript Engine**: True page-world + sandboxed userscript execution with neutral identity, optional compatibility mode, and strict Private-tab permission enforcement.
- **Upgraded Search Window, Instant Answers & QR/Voice Search**: Swipe-left-to-delete history with Undo snackbar, long-press history actions (New Tab, Private Tab, Copy Clean Link, Share, Delete), quick Clear controls on history sections, offline calculator and unit converter answers, built-in QR/barcode scanner (camera, flash, gallery) and voice search shortcuts, floating rounded-square clipboard paste button, and Google as the default search engine.
- **Unified Download Prompts & Deduplicated Media Menus**: Enforces "Ask before download" and configured download folder rules across images, videos, audio, fullscreen previews, and userscripts, and cleanly hides duplicate open/copy items on linked images with clearer labels.
- **Seamless Update & Wallpaper Continuity**: Aligned in-app update mirrors, post-update installer cleanup, and curated wallpaper sources with UH-Browser while preserving verified single-key updates.

### Bug Fixes
- **Zero-Flash Transitions & Smooth Browsing**: Eliminated brief flashes during tab switching, search dismissal, and app resume via frozen snapshot crossfades, prevented white screens after extended backgrounding with automatic compositor recovery, kept the search engine icon accurate while loading, and fixed Home searches staying behind the Home screen.
- **True Dynamic Auto-Hide Toolbar & Smooth Image Sheets**: Fixed website bottom navigation bars and search image viewer bottom sheets from floating or clipping when auto-hide is active across both top and bottom bar layouts, and tuned scrolling and rendering smoothness on media-heavy pages.
- **Split-Screen In-App Update Stability**: Fixed a foreground crash when completing or resuming an in-app browser update in split-screen mode or while switching app windows.
- **Userscript Page, Startup & Search Link Stability**: Eliminated duplicate built-in extension initialization, startup userscript attachment errors, script uninstall leaks, strict-CSP blank pages, and broken outbound search result links.

### Privacy & Performance
- **Faster Secure DNS (DoH) Failover & Smoother Rendering**: Bounded DNS-over-HTTPS timeouts with faster secondary resolver failover alongside low-RAM tab sleep, reliable wake recovery, throttled background sweeps during active scrolling, and smoother hardware pan-zoom responsiveness.
