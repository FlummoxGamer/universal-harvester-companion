## v2.4.175 (Build 245)

### Security & Privacy
- **Hardened Userscript Isolation & Network Protections**: Restricted script cookie access to the active site and explicitly allowed `@connect` domains with full Private-tab cookie isolation, strengthened password and payment input protections, enforced redirect and local-network DNS checks with a 50 MB response limit on cross-origin script requests, and tightened the bridge between web pages and browser actions.
- **Stronger Private Tab Privacy**: Hidden Private tab article titles and site names from the lock screen and media notification during Read Aloud, kept tabs opened by scripts inside Private browsing when triggered from a Private tab, and stopped recording Private tab URLs or script console logs.
- **Stricter App & Update Verification**: Locked standalone Web App launches to installed HTTPS web apps only, blocked external apps from opening internal browser extension URLs, and enforced strict SHA-256 checksum, package identity, and signing certificate checks on all in-app browser updates across both 64-bit and 32-bit builds.
