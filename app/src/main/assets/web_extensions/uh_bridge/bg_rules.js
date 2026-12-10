// -----------------------------------------------------------------------------
// UH Bridge Background Module 1: Shared State, Captcha Exemption & Domain Matching
// Rule compilation and matching helpers live in bg_rule_matcher.js.
// -----------------------------------------------------------------------------
(function () {
    const api = typeof browser !== "undefined" ? browser : chrome;

    const TYPE_SCRIPT = 1 << 0;
    const TYPE_IMAGE = 1 << 1;
    const TYPE_STYLESHEET = 1 << 2;
    const TYPE_SUBDOCUMENT = 1 << 3;
    const TYPE_XHR = 1 << 4;
    const TYPE_MEDIA = 1 << 5;
    const TYPE_FONT = 1 << 6;
    const TYPE_PING = 1 << 7;
    const TYPE_OBJECT = 1 << 8;
    const TYPE_OTHER = 1 << 9;
    const TYPE_DOCUMENT = 1 << 10;
    const TYPE_POPUP = 1 << 11;

    const FLAG_REGEX = 1;
    const FLAG_EXCEPTION = 2;
    const FLAG_TRACKER = 4;
    const FLAG_THIRD_PARTY = 8;
    const FLAG_FIRST_PARTY = 16;
    const FLAG_POPUP = 32;
    const FLAG_IMPORTANT = 64;

    const CAPTCHA_VERIFICATION_DOMAINS = new Set([
        "challenges.cloudflare.com",
        "hcaptcha.com",
        "recaptcha.net",
        "arkoselabs.com",
        "funcaptcha.com",
        "geetest.com",
        "friendlycaptcha.com",
        "frcapi.com",
        "captcha-delivery.com",
        "sorry.google.com",
        "ipv4.google.com"
    ]);

    function normalizeHost(urlStr) {
        if (!urlStr) return "";
        try {
            return new URL(urlStr).hostname.toLowerCase().replace(/^www\./, "");
        } catch (_e) {
            return "";
        }
    }

    function getRegistrableBase(host) {
        const parts = host.split(".");
        if (parts.length <= 2) return host;
        const last2 = parts.slice(-2).join(".");
        if (
            last2.length <= 6 &&
            (last2.startsWith("co.") ||
                last2.startsWith("com.") ||
                last2.startsWith("org.") ||
                last2.startsWith("net.") ||
                last2.startsWith("gov."))
        ) {
            return parts.slice(-3).join(".");
        }
        return last2;
    }

    function extractBrandToken(host) {
        const base = getRegistrableBase(host);
        if (!base) return "";
        const label = base.split(".")[0] || "";
        return label.replace(/[^a-z0-9]/g, "");
    }

    function matchesDomainSet(host, set) {
        if (!host || !set || set.size === 0) return false;
        let cur = host;
        while (cur) {
            if (set.has(cur)) return true;
            const dot = cur.indexOf(".");
            if (dot < 0) break;
            cur = cur.slice(dot + 1);
        }
        return false;
    }

    function matchesDomainList(host, list) {
        if (!host || !list || list.length === 0) return false;
        for (let i = 0; i < list.length; i++) {
            const d = list[i];
            if (host === d || host.endsWith("." + d)) return true;
        }
        return false;
    }

    function isCaptchaOrChallengeUrl(urlStr, reqHost) {
        const lowerUrl = String(urlStr || "").toLowerCase();
        const host = reqHost ? String(reqHost).toLowerCase().replace(/^www\./, "") : normalizeHost(urlStr);
        if (lowerUrl.includes("__cf_chl") || lowerUrl.includes("/cdn-cgi/challenge-platform")) return true;
        if (lowerUrl.includes("/cdn-cgi/") && !lowerUrl.includes("/cdn-cgi/rum")) return true;
        if (lowerUrl.includes("friendly-challenge")) return true;
        if (!host) return false;
        if (matchesDomainSet(host, CAPTCHA_VERIFICATION_DOMAINS)) return true;
        if (
            (host === "google.com" || host.endsWith(".google.com") || host === "gstatic.com" || host.endsWith(".gstatic.com")) &&
            (lowerUrl.includes("/recaptcha/") || lowerUrl.includes("/sorry"))
        ) {
            return true;
        }
        return false;
    }

    // Modern Android versions rotated per domain + real engine Gecko version (prevents TLS/JS mismatch)
    const ANDROID_CROWD_VERSIONS = ["13", "14", "15"];
    const FALLBACK_GECKO_VER = "154.0";

    function extractRealGeckoVersion(rawUa) {
        const m = String(rawUa || "").match(/(?:rv:|Firefox\/|Gecko\/)(\d{2,3}\.0)\b/i);
        if (m && m[1]) {
            const major = parseInt(m[1], 10);
            if (major >= 100 && major < 300) return `${major}.0`;
        }
        return FALLBACK_GECKO_VER;
    }

    function fnv1a(str) {
        let h = 0x811c9dc5;
        const s = String(str || "");
        for (let i = 0; i < s.length; i++) {
            h ^= s.charCodeAt(i);
            h = Math.imul(h, 0x01000193);
        }
        return h >>> 0;
    }

    function generateFallbackSalt() {
        try {
            if (typeof crypto !== "undefined" && crypto.getRandomValues) {
                const buf = new Uint32Array(2);
                crypto.getRandomValues(buf);
                return buf[0].toString(16).padStart(8, "0") + buf[1].toString(16).padStart(8, "0");
            }
        } catch (_e) {}
        return String(Date.now().toString(16)) + Math.random().toString(16).slice(2, 10);
    }

    function resolveDomainIdentity(sessionSalt, topSiteBase, rawUa) {
        const cleaned = String(rawUa || "").replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
        const isDesktop = Boolean(
            cleaned && /X11;\s*Linux|Windows\s+NT|Macintosh/i.test(cleaned) && !/Android|Mobile/i.test(cleaned)
        );
        const domainKey = `${String(sessionSalt || "uh_session")}|${String(topSiteBase || "local")}`;
        const geckoVer = extractRealGeckoVersion(cleaned);
        const androidVer = ANDROID_CROWD_VERSIONS[fnv1a(`android_ver:${domainKey}`) % ANDROID_CROWD_VERSIONS.length];
        if (isDesktop) {
            return {
                isDesktop: true,
                androidVer,
                geckoVer,
                ua: `Mozilla/5.0 (X11; Linux x86_64; rv:${geckoVer}) Gecko/20100101 Firefox/${geckoVer}`,
                appVersion: "5.0 (X11)"
            };
        }
        return {
            isDesktop: false,
            androidVer,
            geckoVer,
            ua: `Mozilla/5.0 (Android ${androidVer}; Mobile; rv:${geckoVer}) Gecko/${geckoVer} Firefox/${geckoVer}`,
            appVersion: `5.0 (Android ${androidVer})`
        };
    }

    function sanitizeGeckoUserAgent(rawUa, topSiteBase, sessionSalt) {
        if (!rawUa || typeof rawUa !== "string") return rawUa;
        const cleaned = rawUa.replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
        if (!/Gecko\//i.test(cleaned) && !/Firefox\//i.test(cleaned)) {
            return cleaned;
        }
        return resolveDomainIdentity(sessionSalt || shieldState.fpSessionSalt, topSiteBase, cleaned).ua;
    }

    function createEmptyRuleEngine() {
        return {
            adDomains: new Set(),
            trackerDomains: new Set(),
            thirdPartyAdDomains: new Set(),
            thirdPartyTrackerDomains: new Set(),
            popupDomains: new Set(),
            exceptionDomains: new Set(),
            thirdPartyExceptionDomains: new Set(),
            blockByDomain: new Map(),
            blockByToken: new Map(),
            blockGeneric: [],
            importantRules: [],
            excByDomain: new Map(),
            excByToken: new Map(),
            excGeneric: [],
            popupRules: [],
            removeParamRules: [],
            cspRules: []
        };
    }

    const shieldState = {
        shieldLevel: 2,
        pausedHosts: new Set(),
        redirectAllowOnceHosts: new Set(),
        smartBlockJs: false,
        jsAllowOnceHosts: new Set(),
        jsAllowAlwaysHosts: new Set(),
        cookieBanners: true,
        clearUrls: true,
        deAmp: true,
        blockPopups: true,
        antiFingerprint: true,
        fpSessionSalt: generateFallbackSalt(),
        refererTrim: true,
        lanGuard: true,
        annoyances: true,
        cnameUnmask: true,
        dnt: false,
        gpc: true,
        webrtcPolicy: 2,
        backgroundPlay: true,
        forceDarkWeb: false,
        enhanceDark: false,
        darkBypassHosts: new Set()
    };

    function isHostPaused(host) {
        if (!host) return false;
        if (matchesDomainSet(host, shieldState.pausedHosts)) return true;
        const base = getRegistrableBase(host);
        return Boolean(base && shieldState.pausedHosts.has(base));
    }

    function isTabPaused(_tabId, host) {
        if (shieldState.shieldLevel === 0) return true;
        return isHostPaused(host);
    }

    globalThis.__uhBg = {
        api,
        TYPE_SCRIPT,
        TYPE_IMAGE,
        TYPE_STYLESHEET,
        TYPE_SUBDOCUMENT,
        TYPE_XHR,
        TYPE_MEDIA,
        TYPE_FONT,
        TYPE_PING,
        TYPE_OBJECT,
        TYPE_OTHER,
        TYPE_DOCUMENT,
        TYPE_POPUP,
        FLAG_REGEX,
        FLAG_EXCEPTION,
        FLAG_TRACKER,
        FLAG_THIRD_PARTY,
        FLAG_FIRST_PARTY,
        FLAG_POPUP,
        FLAG_IMPORTANT,
        activeRules: createEmptyRuleEngine(),
        activeMainHost: "",
        cnameBlockedHosts: new Map(),
        shieldState,
        tabUrlMap: new Map(),
        tabJsBlockedMap: new Map(),
        recentPopupCandidates: new Map(),
        createEmptyRuleEngine,
        fnv1a,
        normalizeHost,
        getRegistrableBase,
        extractBrandToken,
        matchesDomainSet,
        matchesDomainList,
        isCaptchaOrChallengeUrl,
        resolveDomainIdentity,
        sanitizeUserAgent: sanitizeGeckoUserAgent,
        isHostPaused,
        isTabPaused
    };
})();
