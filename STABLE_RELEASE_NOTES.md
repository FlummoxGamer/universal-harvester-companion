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
- **Smooth Line-Numbered Userscript Editor, Default Settings & Templates**: Full-screen Default and Per-Script settings alongside a lag-free line-numbered script editor supporting multi-thousand-line scripts, temporary fullscreen mode in the quick composer, expanded starter templates (including Element Hider, Auto-Click / Skip, and Video Speed Controls), SPA auto-matching, and page-reloading Apply actions.
- **CSP-Resilient Hybrid Userscript Engine**: True page-world + sandboxed userscript execution with neutral identity, optional compatibility mode, and strict Private-tab permission enforcement.
- **Unified Download Prompts & Deduplicated Media Menus**: Enforces "Ask before download" and configured download folder rules across images, videos, audio, fullscreen previews, and userscripts, and cleanly hides duplicate open/copy items on linked images with clearer labels.
- **Seamless Update & Wallpaper Continuity**: Aligned in-app update mirrors, post-update installer cleanup, and curated wallpaper sources with UH-Browser while preserving verified single-key updates.

### Bug Fixes
- **Search Engine Toolbar Icon, Home Transition & Compositor Recovery**: Keeps the search engine icon visible until loaded sites settle their security status, fixes Home searches staying behind the Home screen, eliminates white screens during browsing or after extended backgrounding, and adds automatic compositor recovery.
- **Flush Bottom Navigation Bars & Smooth Search Image Viewers**: Synced dynamic toolbar motion accurately for both top and bottom bar layouts, prevented website bottom navbars from floating off the bottom edge with auto-hide enabled, fixed clipped bottom edges inside search image viewers, and smoothed image-sheet scrolling.
- **Split-Screen In-App Update Stability**: Fixed a foreground crash when completing or resuming an in-app browser update in split-screen mode or while switching app windows.
- **Userscript Page, Startup & Search Link Stability**: Eliminated duplicate built-in extension initialization, startup userscript attachment errors, script uninstall leaks, strict-CSP blank pages, and broken outbound search result links.

### Privacy & Performance
- **Faster Secure DNS (DoH) Failover & Image Sheet Responsiveness**: Bounded DNS-over-HTTPS timeouts with faster secondary resolver failover alongside low-RAM tab sleep, reliable wake recovery, and throttled background page sweeps during active scrolling.
