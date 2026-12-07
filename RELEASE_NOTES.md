## v2.4.170 (Build 240)

### Features & Improvements
- **Full-Screen Userscript Settings**: Converted both Universal Userscript Settings and Per-Script Settings into dedicated full-screen pages with consistent app surface dialogs and subtle outlines.
- **Enhanced Page-World Userscript Compatibility**: Upgraded the userscript runtime with an isolated page-world bridge, neutral browser handler identity with optional per-script compatibility mode, and smoother support for draggable overlays across search and web pages.
- **Strict Private Tab Gating**: Enforced the per-script "Allow in Private tabs" setting (defaulting off for Private tabs) across both page injection and menu commands.

### Bug Fixes
- **Smooth Finger-Tracked Toolbar & Bottom Strip Sync**: Synchronized toolbar auto-hide scrolling 1:1 with finger movement and viewport clipping in both top and bottom bar modes, preventing floating or jittering website bottom navigation bars and keeping the toolbar visible on short non-scrollable pages.
- **Background Resume & Tab Recovery**: Fixed blank white screens, misrouted Home menus, and accidental back-navigation exits after long background stays, silently reloading killed background tabs cleanly with normal address bar progress.
- **Userscript Loading & Uninstall Sync**: Resolved script storage race conditions and ensured uninstalled scripts clear immediately without blocking page navigation.

### Performance & Stability
- **Low-Memory Background Sleep**: Preserved low-RAM sleep for backgrounded tabs while detecting background engine kills and modernizing memory-pressure cleanup.
