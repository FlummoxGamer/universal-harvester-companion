## What's New in 2.4.164

### Features & Improvements
- **Native Engine Anti-Fingerprinting Overhaul (Standard & Strict)**: Upgraded both Standard and Strict Anti-Fingerprinting to run directly on native browser-engine fingerprinting protection, delivering deterministic per-site/per-session canvas and WebGL randomization, native system font whitelisting (standard Android fonts only), WebGPU adapter masking, audio micro-perturbation, sensor/battery/network-info/speech-voice blocking, and timer precision clamping—while preserving Widevine DRM and media playback.
- **Supercookie & Cross-Site State Isolation**: Enabled full network-state and service-worker partitioning alongside Total Cookie Protection so HTTP caches, HSTS entries, TLS session tickets, connection pools, DNS caches, and favicon caches stay isolated per top-level site.
- **Opt-In IP Timezone & Language Sync**: Added a new **Match IP Timezone & Language** toggle under Privacy Guard (off by default) that automatically aligns your browser's timezone, locale, and `Accept-Language` header to your active exit IP—ideal for VPN and proxy users, with automatic refresh whenever your network or VPN changes.
- **Automatic WebRTC IP Leak Floor**: Anti-Fingerprinting now automatically enforces a safe WebRTC IP policy floor (**Hide Local IP** in Standard mode and **Relay Only** in Strict mode) while honoring stricter manual choices.

### Bug Fixes
- **Eliminated Search Engine Verification Loops**: Fixed engine-to-header User-Agent version mismatches, platform/OS mismatches, and screen-vs-viewport geometry contradictions that previously caused search engines to trigger "unusual activity" human verification checks.
- **Fixed Strict-CSP Fingerprint Protection Gaps**: Resolved an issue where strict Content Security Policy sites bypassed anti-fingerprinting protections, ensuring consistent coverage across top-level pages, iframes, and background workers.
- **Fixed Live Strict Mode Toggle**: Corrected a bug where switching to Strict Anti-Fingerprinting live did not propagate Strict-level protections to already-open tabs.
