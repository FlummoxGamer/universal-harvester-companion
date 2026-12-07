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
- **Full-Screen Userscript Settings**: Dedicated full-screen pages for Universal and Per-Script userscript settings with theme-matched dialogs.
- **Upgraded Userscript Engine**: True page-world script execution with neutral browser identity, optional compatibility mode, and strict Private-tab permission enforcement.

### Bug Fixes
- **Synchronized Auto-Hide Toolbar & Website Bottom Strips**: Continuous finger-tracked scroll hiding aligned cleanly with website bottom navigation bars in both top and bottom toolbar layouts, locking the bar visible on short pages.
- **Long-Background Resume Recovery**: Eliminated solid white screens, Home menu mix-ups, and unexpected exits after extended background stays, restoring tabs cleanly with silent auto-reload when needed.
- **Reliable Userscript Navigation**: Fixed script injection race conditions, search-page overlay dragging, and immediate registry cleanup upon uninstall.

### Performance & Stability
- **Background Sleep & Memory Management**: Kept low-RAM tab sleep active while reliably catching and recovering background tab process kills.
