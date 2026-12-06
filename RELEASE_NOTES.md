## What's New in 2.4.161

### Features & Improvements
- **Fast Non-Debuggable Dev CI Pipeline**: Added a dedicated non-debuggable D8 `fastRelease` build type for `dev` CI builds to preserve release-grade runtime speed and unobfuscated diagnostic traces while keeping full R8 minification on `stable` and exposing an on-demand `enable_r8` workflow toggle in GitHub Actions.
- **Flagship UH Browser README**: Rewrote the repository README to accurately showcase UH Shield, Anti-Fingerprinting, Smart DNS, WebExtensions, Native Userscripts, Built-in DevTools Pro, Reader Mode with Neural TTS, and Page Translation.

### Bug Fixes
- **ISP Block Banner Icon Fix**: Added the missing brand-neutral `uh_ic_close_24` vector drawable to fix the `IspBlockBanner` compilation error.
- **Parallel KSP Room Schema Fix**: Serialized multi-variant KSP tasks so parallel Gradle Configuration Cache builds cannot race while writing shared Room schema JSON files.

### Performance & Stability
- **CI Cache Preservation & Build Acceleration**: Removed the aggressive 2-cache branch pruning step that was wiping active Gradle caches between runs, enabled Gradle Configuration Cache with safe warning fallback plus Kotlin/KSP incremental caching, made CI environment detection configuration-cache safe, and tuned GitHub Actions JVM and Kotlin daemon memory allocations.
