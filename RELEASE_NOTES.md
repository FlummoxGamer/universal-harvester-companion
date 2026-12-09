## v2.4.176 (Build 246)

### Stability & Performance
- **Lower Memory Usage with Many Open Tabs**: Added strict memory caps and automatic low-memory trimming for both Normal and Private tab previews so heavy multi-tab sessions stay smooth without running out of memory.
- **Smoother Browsing & Faster UI Response**: Eliminated redundant background preference and window updates during page loads, moved update verification work off the main thread to prevent freezes, and improved background retry responsiveness.
- **Android 15 & 16 Background Service Reliability**: Hardened download, Private session, in-app update, media playback, and Read Aloud background services to handle system time limits and rapid start/stop transitions cleanly without crashes.
- **Reliable Site Trust Panel & Tab Lifecycle Cleanup**: Fixed screen rotation and dismissal crashes in the site Trust Panel and improved cleanup when closing or recreating browser views.
