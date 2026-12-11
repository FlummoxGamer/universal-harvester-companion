## v2.4.191 (Build 261)

### Features & Improvements
- **Zero-Filter 120fps Instant Dark Mode & True AMOLED**: Rebuilt web Dark Mode on an instant Frame-0 CSSOM color-remapping engine with zero full-page CSS filters—eliminating scroll choppiness and first-visit light delays across websites. Normal Dark leaves native-dark websites 100% untouched, while AMOLED delivers a true `#000000` black canvas and `#0A0B0E` OLED cards on both native-dark and light-only websites, complete with background-cached external stylesheet support.
- **Smart Delta In-App Updates**: Added byte-exact binary delta updates that download only the small difference between builds with a **Smart Delta** badge showing exact download size and MB saved, backed by automatic full-package fallback and SHA-256 verification.
- **Pure Native Auto-Install & Launch Update Controls**: Upgraded in-app updates to use Android's native PackageInstaller session directly with zero installer-chooser popups, added **Auto-install updates** (on by default, supporting zero-tap silent updates on Android 12+ and clean direct system prompts on Android 8–11) and **Check for updates on launch** toggles in System Update settings, plus a clean post-update notification to jump right back into the browser.

### Bug Fixes
- **Back Navigation Chain Fix**: Fixed pressing Back on a webpage unexpectedly jumping straight to the Home screen instead of stepping backward through tab history, properly closing child tabs back to their parent tab, and returning to Home only when no history remains while keeping the tab open.
- **In-App Updater Sheet & State Reliability**: Fixed launch update checks ignoring the auto-check preference, eliminated repeated update prompts during the same session, prevented background refreshes from clearing a ready-to-install update, guarded mismatched version states in the update sheet, and hardened download resume and staging handoffs.
