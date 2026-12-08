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

### Bug Fixes
- **Engine-Synced Dynamic Toolbar & Flush Bottom Bars**: Rebuilt auto-hide tracking using live engine scroll state for 1:1 finger and fling motion in both top and bottom bar layouts, revealing gently on up-scroll or page bottom and eliminating floating gaps under website bottom navigation bars.
- **Long-Background White Screen & Compositor Recovery**: Eliminated solid white overlays across tabs, Home, and Search after extended backgrounding by isolating viewport layers and automatically resetting stalled compositor surfaces and extension bridges.
- **Userscript Page & Search Link Stability**: Fixed script races, uninstall registry cleanup, strict-CSP blank pages, and broken outbound search result links.

### Performance & Stability
- **Background Sleep & Wake Reliability**: Kept low-RAM tab sleep active while cleanly detecting and recovering prolonged background process kills without jarring redraws.
