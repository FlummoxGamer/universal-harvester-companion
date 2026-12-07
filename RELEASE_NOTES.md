## What's New in 2.4.164

### Features & Improvements
- **Upgraded Engine-Level Anti-Fingerprinting (`Standard` & `Strict`)**: Rebuilt Anti-Fingerprinting around native browser-engine protections so both Standard and Strict modes deliver real, consistent fingerprint defense across canvas, WebGL, WebGPU, audio, system fonts, sensors, battery, network info, speech voices, and cross-site storage partitioning without breaking Widevine media playback.
- **Opt-In IP Timezone & Language Matching**: Added a global **Match IP Timezone & Language** toggle in Privacy Guard for VPN and proxy users, automatically syncing browser timezone, date formatting, and language preferences to your current connection in memory only (never saved to disk) and refreshing automatically when your network or VPN changes.
- **Stronger Automatic WebRTC IP Protection**: Anti-Fingerprinting now automatically enforces stricter WebRTC IP leak protection — hiding local network IPs in Standard mode and restricting WebRTC to relayed traffic in Strict mode — with clear status indicators in Advanced settings.

### Bug Fixes
- **Reduced False Search Engine & CAPTCHA Verification Loops**: Fixed version, platform, and timezone mismatches that previously triggered "unusual activity" or human-verification prompts at the start of browsing sessions.
- **Fixed Strict Mode & Protected-Site Consistency**: Resolved issues where Strict Anti-Fingerprinting settings did not propagate reliably to strict security-policy websites and subframes, and aligned reported screen dimensions with the live viewport to eliminate layout and geometry contradictions.
