# UH Browser v2.4.167

## Privacy & Anti-Fingerprinting Refinements
- **High-Crowd User-Agent Tightening**: Standardizes the mobile OS token to Android 10 and focuses per-site browser version rotation on current mainstream releases across HTTP headers, JavaScript, and Workers, slashing User-Agent uniqueness while preventing cross-site tracking.
- **Stealth Plugin Randomization**: Removes synthetic placeholder plugin names and shuffles only the five standard built-in PDF viewer entries per website, preserving cross-site randomization without triggering anti-bot flags.
- **Mainstream Android Font & GPU Crowd Blending**: Aligns exposed system fonts to the canonical standard Android font set (blocking OEM and custom font leaks while keeping per-site metric randomization) and concentrates mobile WebGL GPU masking on the most common Adreno and Mali profiles.
- **Canonical Media Devices & Engine Parity**: Restores standard pre-permission microphone, speaker, and camera ordering, aligns `doNotTrack` reporting with native engine behavior, and prevents adding non-native Navigator properties.
- **ETag Cache-Tracking Protection**: Strips conditional cache-tracking headers (`If-None-Match` and `If-Modified-Since`) on documents, frames, scripts, and API probes when Anti-Fingerprinting is enabled while keeping image, stylesheet, font, and media caching fast.
