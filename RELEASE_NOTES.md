## v2.4.182 (Build 252)

### Features & Improvements
- **Seamless Single-Player Motion Wallpapers & Import Loop Options**: Rebuilt live wallpaper playback on Home to use a clean single hardware video loop with instant pause when browsing, and added optional Seamless Fade and Boomerang loop encoding when importing custom videos.
- **Curated Abstract, Cinematic & Liquid Metal Wallpapers**: Replaced and categorized high-resolution static wallpapers cleanly across the Abstract, Cinematic, and Liquid Metal collections.
- **Continue Browsing Upgrades**: Renamed Continue Reading to Continue Browsing with improved resume cards blending active tabs, recent sites, and reading progress controls in Home customization.
- **Theme-Adaptive Zero-Lag Userscript Editor**: Redesigned the userscript editor to follow the app's Light, Dark, and AMOLED themes automatically, with asynchronous highlighting, background search, and windowed paging for lag-free editing of 13k+ line scripts.
- **Enterprise Heavy-Script Runtime & Strict CSP Reliability**: Added Trusted Types script/style compatibility, sandbox DOM/helper parity, abortable promise networking, synchronous on-demand `@require`/`@resource` hydration, background script bundle caching for faster SPA runs, and regex-aware live syntax checking.

### Bug Fixes & Performance
- **Consistent Verification Handling & Anti-Fingerprinting Speed**: Fixed HTTP/frame identity parity, referer origin preservation, and challenge detection so verification prompts behave reliably without lowering anti-fingerprinting strength, alongside smoother hardware video/compositing and lower layout overhead on media-heavy pages.
