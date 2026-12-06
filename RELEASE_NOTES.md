## What's New in 2.4.163

### Features & Improvements
- **Upgraded Userscript Engine & Compatibility**: Expanded script compatibility with inline `data:` library support, subresource integrity (`#sha256` / `#sha512`) verification, isolated sandbox scoping that preserves built-in constructors, `window.onurlchange`, batch storage (`GM_getValues` / `GM_setValues` / `GM_deleteValues`), enhanced background network requests, and per-script `@grant` and `@connect` enforcement.
- **Userscript Security Guard & Install Consent**: Added automatic static risk scanning when installing scripts and update-diff scanning when scripts update, highlighting suspicious behaviors or sudden permission escalations with an explicit risk report and confirmation step, alongside a clean plain-language permission summary on install.
- **Universal & Per-Script Userscript Settings**: Added Universal Userscript Settings (auto-update cadence, default injection mode, compatibility identity, security guard strictness, storage cleanup, and `.zip` backup/restore) and dedicated Per-Script Settings (custom match/exclude rules, run timing, frame scope, injection mode, capability toggles, compatibility alias, and storage stats).
- **Modernized Userscript UI & Compact Commands Modal**: Moved per-script menu commands and stateful toggles into a dedicated compact Commands popup so the Userscripts sheet stays clean, switched the sheet script toggle to global enable/disable, streamlined the script info dialog, and upgraded script cards and update icons.
- **3-Mode Anti-Fingerprinting (`Off` / `Standard` / `Strict`)**: Replaced the single Anti-Fingerprinting toggle with a 3-mode selector in Privacy Guard, adding per-visit fingerprint randomization, CSP-safe fallbacks, and aligned mainstream browser identity.
- **Smooth Floating Auto-Hide Toolbar & Swipe-for-Fullscreen**: Rebuilt Auto-Hide Bar as a smooth floating GPU-animated toolbar, refined directional Swipe-for-Fullscreen gestures (swipe up on top bar, swipe down on bottom bar), and added a compact floating corner fullscreen exit button with a gentle fading hint.

### Bug Fixes
- **White Screen on Scroll & Foreground Resume Fix**: Eliminated solid white screens during scrolling and after returning from background by preventing mid-scroll viewport resizing and coalescing compositor surface recovery.

### Performance & Stability
- **Heavy-Page Scroll & Render Speedups**: Removed layout-thrashing measurements from content hooks, deferred cosmetic ad-collapse and annoyance sweeps during active scrolling, and tuned image decoding and layer caching for smoother scrolling on media-heavy pages.
