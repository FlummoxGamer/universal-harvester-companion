## What's New in 2.4.165

### Features & Improvements
- **Always-Full Anti-Fingerprinting Toggle**: Simplified Privacy Guard to a single **Anti-Fingerprinting** switch (enabled by default at maximum strength), combining crowd-blended device traits with per-site rendering farbling and automatic WebRTC Relay Only protection.
- **Zero-Leak Mobile WebGL Profile Rotation**: Replaced exposed GPU hardware parameters, extensions, and shader precision tables with internally consistent, session-rotated mobile GPU profiles while keeping per-site WebGL and Canvas pixel randomization active.
- **Four-Channel System Font Hardening**: Restricted local font probing to the 4 core Android system fonts alongside per-site metric farbling across DOM layout, text measurement, and SVG text APIs, keeping web fonts and smooth scrolling intact.
- **UTC Timezone Lock with Opt-In Exit-IP Override**: Enforced UTC timezone protection by default when Anti-Fingerprinting is enabled, with seamless live switching when **Match IP Timezone & Language** is turned on for VPN or proxy connections.
- **Stronger Cross-Site Referer Stripping**: Removed cross-site `Referer` headers completely while Anti-Fingerprinting is enabled, while preserving same-site navigation, verification challenges, and video embeds.

### Bug Fixes
- **Major Fingerprint Uniqueness Reduction**: Eliminated high-entropy leaks caused by bleeding-edge User-Agent versions, toolbar-subtracted screen heights, a malformed mobile platform string, synthetic unsupported permission entries, pre-permission media device counts, and uncommon audio/video codec probes—all while keeping Widevine DRM playback and camera/mic calls working normally.
