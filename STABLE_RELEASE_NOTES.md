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
- **Full-Screen Userscript Settings & Editor QOL**: Dedicated full-screen Universal and Per-Script settings pages alongside starter script templates, live syntax validation, SPA navigation auto-matching, and frame match indicators.
- **CSP-Resilient Hybrid Userscript Engine**: True page-world + sandboxed userscript execution with neutral identity, optional compatibility mode, and strict Private-tab permission enforcement.
- **Seamless Update & Wallpaper Continuity**: Aligned in-app update mirrors, post-update installer cleanup, and curated wallpaper sources with the UH-Browser repository while preserving smooth, verified in-place upgrades.

### Bug Fixes
- **Search Display, White Screen & Compositor Recovery**: Fixed Home-screen searches staying stuck behind the Home view, eliminated white screens during website browsing and after extended backgrounding, and added automatic compositor and session wakeup recovery.
- **Engine-Synced Dynamic Toolbar & Flush Bottom Bars**: Rebuilt auto-hide tracking using live engine scroll state for 1:1 finger and fling motion in both top and bottom bar layouts, revealing gently on up-scroll or page bottom and eliminating floating gaps under website bottom navigation bars.
- **Split-Screen In-App Update Stability**: Fixed a foreground crash when completing or resuming an in-app browser update in split-screen mode or while switching app windows.
- **Userscript Page, Startup & Search Link Stability**: Eliminated duplicate built-in extension initialization, startup userscript attachment errors, script uninstall leaks, strict-CSP blank pages, and broken outbound search result links.

### Privacy & Performance
- **Faster Secure DNS (DoH) Failover & Wake Reliability**: Bounded DNS-over-HTTPS timeouts with faster secondary resolver failover alongside low-RAM tab sleep and reliable process wake recovery.
