## v2.4.194 (Build 264)

### What's New
- **Brand-new Webpage Dark & AMOLED Engine**: Rebuilt webpage Dark Mode and Pure Black AMOLED Mode from scratch for much cleaner colors, instant switching between Dark and Pure Black without reloading, smarter handling of photos and dark site logos, and automatic respect for websites that already have a built-in dark theme (while still turning dark-gray backgrounds pure black in AMOLED Mode).
- **Cleaner GitHub download pages**: Every release now lists only the clean app installers so picking the right download is effortless, while the in-app updater silently fetches smaller patch updates behind the scenes.
- **Optional blur reducer for smoother scrolling**: Added a new "Reduce Heavy Blur Effects" switch under Advanced settings if you want even smoother scrolling on heavy frosted-glass websites.

### Improvements & Fixes
- **Faster page loading & smoother scrolling on heavy websites**: Pages skip loading unused background scripts when Dark Mode or custom scripts are off, decode images faster, scroll more smoothly with less touch interference when scrolled down, and avoid sudden text-size jumps on complex sites—all with zero loss in privacy or ad-blocking.
- **True Pure Black startup in AMOLED Mode**: Fixed brief dark-gray flashes on cold starts and page loads when Pure Black AMOLED Mode is turned on.
- **Better stability on Android 12–16**: Fixed rare background crashes during updates, media playback, and Read Aloud, and prevented memory leaks when canceling image text scanning or closing screens mid-load.
