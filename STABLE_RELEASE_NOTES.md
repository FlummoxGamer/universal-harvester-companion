<!-- since_stable_code: 238 -->
<!--
CUMULATIVE STABLE RELEASE NOTES GUARDRAIL:
- Maintain this file cumulatively on `dev` as features evolve across batches since `since_stable_code`.
- Edit, merge, and deduplicate topics IN PLACE so only the final shipped user-facing behavior appears (never append duplicate or superseded notes for the same feature).
- Write in simple, casual everyday English so any regular user can immediately understand what changed.
- NEVER include developer jargon (no CSSOM, APZ, FOUC, WCAG, SHA-256, WeakSet, Shadow DOM, WebRender, PackageInstaller, etc.), internal refactors, file paths, CI details, or third-party browser/product brand names.
- After merging a PR from `dev` into `main`, reset these entries on the next batch and update `since_stable_code` to the released stable `versionCode`.
-->

## Stable Release Notes

### What's New & Improved
- **All-New Website Dark Mode & Pure Black AMOLED**: Replaced webpage dark mode with a smarter built-in dark engine that adapts page colors naturally without breaking photos, videos, or buttons, applies true pitch-black backgrounds from first load when AMOLED Dark Mode is on, and stays synced automatically when returning from the background. The new **Web Dark Mode** screen in Appearance settings lets you pick Dynamic, Filter, Filter+, or Static styles, choose from 23 dark color presets or set custom background and text colors, fine-tune Brightness, Contrast, Sepia, and Grayscale, boost text weight or override website fonts for easier reading, customize text highlight and scrollbar colors, darken PDFs, pre-darken background tabs, keep warm eye-comfort filters active in Light theme, or choose whether to skip dark sites or run dark mode globally on every site.
- **Status bar matches every webpage**: The top status bar automatically matches the webpage you are viewing, and the clock, Wi-Fi, and battery icons switch between light and dark automatically so they are never hard to read.
- **Smoother, faster browsing & natural swipe scrolling**: Restored smooth, responsive swipe scrolling momentum, faster page loading by skipping unused scripts when Dark Mode or custom scripts are off, faster image decoding, and an optional "Reduce Heavy Blur Effects" switch in Advanced settings—all without turning off any ad-blocking or privacy features.
- **Cleaner 3-dot menu & easier tapping**: Moved the browser navigation and zoom bar to the bottom of the 3-dot menu for easier one-handed reach, placed Settings right under the top four quick icons on both Home and Browser menus, added a clearer star-plus Bookmark icon, and made small buttons easier to tap across the app.
- **Faster, single-prompt in-app updates**: Startup update checks automatically fall back if the primary server lags, downloads begin right away using the fastest mirror, only a single install prompt appears per update, and short smaller patch files now sit neatly below the main installers inside each release. Background installs show a live progress notification until complete, followed by a tap-to-open "Updated" alert, plus optional auto-install and launch update checks.
- **Smarter tabs & cleaner Back navigation**: Opening the tabs view automatically centers your active tab, remembers your scroll spot, and puts closed tabs and groups back in their exact spot when you tap Undo. Pressing Back on a webpage always steps cleanly through your page history and closes the tab automatically when backing out to Home with no pages left.
- **Upgraded search, Home & wallpapers**: Added a refreshed rounded-square search bar with quick voice and QR scanner actions, offline calculator and unit converter answers, long-press actions on search history, cleaner domain-grouped Continue Browsing cards, new curated wallpapers, smoother video looping on Home, and faster video thumbnails.
- **Upgraded Extensions & Userscripts**: Tapping an extension now opens its popup right away while its gear button opens settings. The built-in userscript editor now adapts to Light, Dark, and AMOLED themes, handles huge scripts smoothly without lag, and includes Find & Replace, Undo/Redo, templates, and a live console.
- **Sensitive-site script safety**: User-added scripts now pause automatically on banking, checkout, password, government, and healthcare sites by default, with a one-tap option to allow any site whenever you want.
- **Private Tab Lock & stronger privacy**: Lock Private tabs with your fingerprint, face, or device PIN/pattern, keep Private tab titles hidden on the lock screen during Read Aloud, and keep Private browsing history, tabs, and scripts completely separate from normal tabs.
- **Pull-to-Refresh toggle**: You can now turn Pull to Refresh on or off under Customize Address Bar settings.

### Bug Fixes
- **No more black flash on first search**: Searching from a fresh tab now keeps the Home screen visible with a top loading bar until the webpage is ready to show.
- **Smoother first open after updating**: Fixed an issue where opening the app right after installing an update could briefly flash and close once.
- **Working notifications across Android 8 to 16**: Fixed missing notifications for system updates, file downloads, media controls, Read Aloud, and Private tabs on all supported Android versions, and added a one-time notification permission prompt when updating on Android 13+.
- **More reliable toolbar & keyboard behavior**: Fixed the auto-hide toolbar bouncing mid-scroll, stopped popup sheets from messing up status bar icon colors, and fixed text fields and messages overlapping the keyboard.
- **Better stability across Android 8 to 16**: Fixed split-screen glitches, rapid media and Read Aloud playback toggle issues, rare background service crashes during updates and media playback, image text scanning cleanup when canceled mid-scan, white screens after leaving the app in the background, and broken links on search result pages.
- **Protected download history**: Saved download history is safely kept across app updates, and old temporary files are cleaned up automatically to save storage space.
