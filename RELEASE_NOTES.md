# UH Browser v2.4.166

## Privacy & Anti-Fingerprinting Upgrades
- **Per-Site Crowd-Blended Identity**: Rotates Android OS version and stable browser version together per website across HTTP headers, JavaScript, and background Workers so your real Android version never leaks and cross-site trackers see a different mainstream profile on every domain.
- **Per-Site Graphics & WebGL Randomization**: Expands mobile GPU masking to a full pool of realistic Adreno and Mali profiles selected per website with shuffled safe extensions, plus per-site farbling across WebGL pixel readbacks, OffscreenCanvas, Canvas exports, and WebAudio.
- **Per-Site Hardware, Plugin & Font Protection**: Randomizes reported CPU core counts, shuffles PDF plugins, varies exposed standard Android font subsets per website, and shuffles generic pre-permission microphone/camera/speaker placeholders to stop cross-site linking while blending into real Android crowds.
- **Third-Party Iframe & Worker Isolation**: Partitions embedded third-party frames by the top-level website and mirrors spoofed identity, CPU cores, GPU metadata, and OffscreenCanvas protection inside Web Workers and SharedWorkers.
- **Screen & Media Query Parity**: Aligns CSS `device-width`, `device-height`, and `resolution` media queries with the standardized `360x800` screen profile so real display dimensions never contradict spoofed screen values.
- **Network-Layer Supercookie Hardening**: Adds OCSP cache and Blob URL partitioning and disables TLS and HTTP/3 0-RTT session correlation when Anti-Fingerprinting is enabled.

## Fixes & UI Polish
- **Streamlined Privacy Guard UI**: Removed the extra timezone/language sync sub-toggle so Anti-Fingerprinting is controlled by one clean switch with automatic UTC protection.
- **Restored Crowd Platform & Native Media Codecs**: Fixed platform reporting (`Linux armv81`) and removed artificial audio/video codec filtering for higher crowd similarity and smooth DRM playback.
