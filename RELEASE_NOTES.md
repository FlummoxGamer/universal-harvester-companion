## v2.4.189 (Build 259)

### Performance & Browsing
- **Buttery 120fps Scrolling on Button-Heavy & Interactive Webpages**: Eliminated forced synchronous layout reflows during scrolling and dense UI rendering, added fast-path style and geometry guards while keeping full anti-fingerprinting and iframe protections intact, moved idle media polling to on-demand playback monitoring, and enabled GPU-accelerated canvas and compositor smoothness tuning.
- **Instant Modern Dark Mode on Search Results & Complex Sites**: Upgraded webpage dark styling to rewrite modern CSS layers, container/scope rules, CSS nesting, adopted stylesheets, and obfuscated design-system variables on first paint, pre-buffer below-the-fold elements ahead of scrolling without scroll pauses, and preserve native dark search layouts with optional AMOLED contrast boost.

### Bug Fixes
- **Zero-Flash Web-to-Home Transitions**: Rebuilt Home and Browser into a persistent, zero-teardown Compose host that switches cleanly in a single frame without screen flashes, surface distortion, or layout flicker while keeping hardware-accelerated scrolling at peak smoothness.
