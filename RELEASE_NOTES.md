## v2.4.190 (Build 260)

### Features & Improvements
- **Instant Two-Tier Web Dark Mode**: Upgraded Dark Mode to leave search engines and native-dark websites 100% untouched in Normal Dark (preserving native dark icons, cards, and zero-delay load while reserving pure black `#000000` canvas enhancement for AMOLED), and automatically apply instant Frame-0 GPU-composited darkening with natural photo and video colors on light-only legacy websites.
- **Native Paint Holding & Single Smooth Progress Bar**: Replaced fake loading skeleton overlays with authentic native Paint Holding—keeping the previous page cleanly visible when following links and using theme-matched native covers for brand-new tabs—paired with a single smoothly animated progress indicator along the address bar.
- **Pull to Refresh Setting**: Added a **Pull to Refresh** toggle under **Settings → Customize Address Bar → Behavior** so you can turn pull-to-refresh on or off anytime.

### Performance & Bug Fixes
- **Zero-Flicker Web-to-Home & Zero-Dimorph Resume**: Frame-synchronized Home screen reveals before hiding the hardware browser surface to eliminate Web-to-Home flicker, replaced aspect-stretching `CENTER_CROP` resume snapshots with exact pixel-aligned viewport matching, and kept native pre-paint covers active on background resume so pages no longer flash black or briefly morph shape.
- **120fps Interactive Page Smoothness**: Eliminated forced cookie-scanner layout reflows, removed hot-path style/rect script wrappers in favor of native engine protections, dropped main-thread touchmove interception so scrolling stays on the GPU compositor thread, deferred non-critical page helpers until idle, and aligned high-refresh timer precision for 90Hz/120Hz displays.
