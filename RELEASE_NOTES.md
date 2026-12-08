## v2.4.171 (Build 241)

### Bug Fixes
- **Search Navigation & Blank Page Display**: Fixed searches launched from Home staying stuck on the Home screen while loading in the background, and eliminated white screens during active website browsing and session wakeups.
- **Split-Screen In-App Update Stability**: Fixed a foreground notification crash when finishing or resuming an in-app browser update in split-screen mode or switching focus to another window.
- **Userscript Startup Handshake**: Eliminated duplicate built-in extension initialization and startup race errors when attaching userscripts on launch.

### Privacy & Performance
- **Faster Secure DNS (DoH) Failover**: Tightened DNS-over-HTTPS query bounds and secondary resolver failover recovery so blocked or sluggish resolvers recover swiftly without stalling page loads.
