## v2.4.177 (Build 247)

### Security, Privacy & Compatibility
- **Hardware-Backed Private Tab Lock (Android 8–16)**: Upgraded Private Tab Lock to AndroidX Biometric with hardware-backed Android Keystore cryptographic verification for strong biometric unlock and smooth device PIN, pattern, or password fallback across Android 8 through Android 16.
- **Protected Download History Across Updates**: Enforced explicit database migrations without destructive table resets so your saved download history is preserved safely across future browser updates.
- **Tighter File Sharing & Cleaner Production Logs**: Scoped app file sharing strictly to dedicated media, download, log, and update subdirectories, disabled verbose system debug logging in production builds, and captured early startup diagnostics reliably without adding launch delay.
