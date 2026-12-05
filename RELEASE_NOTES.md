## What's New in 2.4.158

### Features & Improvements
- **System Update Redesign**: Unified the System Update screen and update prompt bottom sheet with the app's neutral dark navy, gray, black, and white palette, removed developer-only technical bloat, added scrollable release notes, and displayed a Verified badge alongside the short signing fingerprint.
- **Guaranteed Stable Releases**: Updated release pagination so Recent Builds reliably discovers and displays Stable builds even when many Dev builds have been published since the last Stable release.
- **Modern Secure DNS**: Set Secure DNS to Off by default with a refreshed provider lineup and a cleaner scrollable selector without raw endpoint URLs under provider names.
- **Per-Origin Session Anti-Fingerprinting**: Overhauled fingerprinting protection with zero-race `document_start` activation, stealth native-code cloaking, and deterministic per-origin session farbling across Canvas 2D, WebGL/WebGL2, WebGPU, AudioContext, Font metrics, ClientRects, Navigator/Screen hardware surfaces, MediaDevices, and Workers.
- **Enhanced Adblock & Filter Packs**: Expanded rule support for `$csp`, `$badfilter`, `$denyallow`, `$generichide`, `$elemhide`, extended `#%#//scriptlet(...)` syntax, and 13 additional streaming and anti-adblock scriptlets, with a balanced default filter pack and optional heavy DNS threat pack.

### Bug Fixes
- **Silent Load & Video Recovery**: Removed Compatibility Mode overlays and banners; blocked ad SDK and media requests now return smart no-op shims (including video ad SDK error callbacks and silent media placeholders) so embedded HTML5 video players start immediately instead of buffering infinitely.
- **Update Engine Reliability**: Fixed five update pipeline issues covering stale channel cache reuse, signature verification checks, mirror fallback failover, stalled download cleanup, and foreground service lifecycle handling.
- **Zero Window Leaks**: Eliminated string-keyed global properties on `window` across page-world privacy and scriptlet modules.

### Performance & Stability
- **Modular Architecture**: Split oversized Privacy Shield, Filter Lists, System Update, and page-world anti-fingerprinting modules into focused, maintainable host and feature files.
- **Faster Filter Engine**: Moved heavy DNS-scale blocklists out of default Core into an optional Extra pack to lower memory footprint and speed up rule matching while improving ad coverage.
