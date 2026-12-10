## v2.4.188 (Build 258)

### Privacy & Browsing
- **Fewer Search Engine Verification Prompts with Full Anti-Fingerprinting**: Eliminated browser-identity, header, screen-dimension, and timezone/locale contradictions that triggered automated bot checks on search engines while keeping strict anti-fingerprinting protections intact.

### Features & Improvements
- **Domain-Grouped Continue Browsing**: Collapsed Continue Browsing on Home to one clean card per website with active open tabs prioritized, filtering out search pages, redirects, and sign-in bounces, and added relative timestamps plus long-press actions (Pin to Shortcuts, Open in New Tab, Dismiss).
- **Near-Instant Wallpaper & Gallery Video Thumbnails**: Accelerated Anime and Motion wallpaper grid thumbnails so previews load almost immediately without waiting for full-file downloads, and upgraded the custom wallpaper picker to load local device video thumbnails near-instantly.
- **Smaller Download, Installed Size & Cleaner Storage**: Reduced APK and installed storage footprint, fixed hardware-accelerated Seamless Fade and Boomerang video loop encoding, removed duplicate storage when applying remote motion wallpapers, and automated stale preview and post-update cache cleanup.

### Bug Fixes
- **No More Web-to-Home Split-Screen Flash**: Fixed brief split-screen and layout flashes when switching between webpages, tabs, and the Home screen.
- **Consistent App-Wide Themes & Faster Dark Webpage Text**: Fixed extension settings sheets, popups, dialogs, and update prompts to follow Light, Dark, and AMOLED themes consistently, and eliminated delayed text color transitions on dark-themed webpages.
- **Improved Network & VPN Monitor Reliability**: Hardened VPN/Private DNS change detection against callback registration failures.
