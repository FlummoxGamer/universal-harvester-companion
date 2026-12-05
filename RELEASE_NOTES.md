## What's New in 2.4.159

### Features & Improvements
- **Default Secure DNS (DoH) + ECH**: Automatically enables Secure DNS with AdGuard DNS (Recommended) and Encrypted Client Hello (ECH) by default so ISP DNS-blocked sites load reliably out of the box, with a clean tiered DNS selector ranking providers by Privacy & Ad-Blocking, Security, Unfiltered Speed, and Custom.
- **CSP-Proof Userscript Engine**: Rebuilt the userscript runtime inside the privileged WebExtension content-script sandbox so floating FABs, overlays, and scripts execute reliably even on strict-CSP websites and when Shield is paused, with full `unsafeWindow`, 2-arg & 3-arg `GM_addElement`, real `GM_cookie`, binary `GM_xmlhttpRequest`, and spec-compliant `@match`/`@include` regex matching.
- **Enterprise Userscript Management**: Added one-click `.user.js` web installation prompts, automatic `@updateURL`/`@downloadURL` update checks, per-site script enable/disable toggles, a live per-script runtime console & error viewer, and strict APK-side safety guards around network URLs, downloads, and storage quotas.
- **Stronger Anti-Fingerprinting Randomization**: Unified the anti-fingerprinting stack into a single race-free `document_start` pipeline with visible-pixel Canvas farbling, expanded WebGL/WebGPU/Audio/Font defenses, deterministic per-origin `navigator.plugins` & `mimeTypes` randomization, and synchronous child-iframe patching.
- **Minimal Blocked-Redirect Chip**: Replaced the wide redirect toast with a compact icon-first floating chip that expands on tap with Allow Once, Don't show for this site, and Dismiss options.
- **Address Bar Defaults**: Enabled Auto-hide Bar and Swipe for Fullscreen by default for new installs and migrated unconfigured existing installs.

### Bug Fixes
- **Filter List Sync Reliability**: Replaced deprecated empty filter feeds with active modern equivalents, added multi-mirror failover across CDN mirrors, atomic temp-file writes, and cache preservation so transient network errors never wipe existing rule counts to zero.
- **Video Player App-Install Overlay Blocking**: Blocked unclosable Play Store, `market://`, and `intent://` overlay popups and cross-origin redirect hijacks over embedded video players while restoring page scrolling.
- **Userscript Install Stability**: Moved `@require` and `@resource` prefetching to background IO threads so pasting or importing scripts never fails on the main thread.

### Performance & Stability
- **Modular Codebase**: Removed four duplicated legacy fingerprinting files, split oversized Userscript manager, Scripts settings, and fingerprinting sensor modules into focused files hosted cleanly by slim facades.
