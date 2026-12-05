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
        "captcha-delivery.com"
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
            lowerUrl.includes("/recaptcha/")
        ) {
            return true;
        }
        return false;
    }

    function sanitizeGeckoUserAgent(rawUa) {
        if (!rawUa || typeof rawUa !== "string") return rawUa;
        return rawUa.replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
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
            removeParamRules: []
        };
    }

    const compatTabIds = new Map();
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
        strictFingerprint: false,
        fpSessionSalt: "",
        refererTrim: true,
        lanGuard: true,
        annoyances: true,
        cnameUnmask: true,
        dnt: false,
        gpc: true,
        webrtcPolicy: 1,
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

    function isTabInCompat(tabId) {
        return typeof tabId === "number" && tabId >= 0 && compatTabIds.has(tabId);
    }

    function isTabCompatOrPaused(tabId, host) {
        if (shieldState.shieldLevel === 0) return true;
        if (isTabInCompat(tabId)) return true;
        return isHostPaused(host);
    }

    function setTabCompatEntry(tabId, host, url, enabled) {
        if (typeof tabId !== "number" || tabId < 0) return;
        const cleanHost = (host || normalizeHost(url) || "").toLowerCase().replace(/^www\./, "");
        if (enabled) {
            const existing = compatTabIds.get(tabId);
            const hosts = existing && existing.hosts ? existing.hosts : new Set();
            if (cleanHost) hosts.add(cleanHost);
            compatTabIds.set(tabId, {
                host: cleanHost || (existing ? existing.host : ""),
                hosts,
                url: url || (existing ? existing.url : ""),
                enabledAt: Date.now()
            });
            if (cleanHost) shieldState.pausedHosts.add(cleanHost);
        } else {
            const existing = compatTabIds.get(tabId);
            compatTabIds.delete(tabId);
            if (cleanHost) shieldState.pausedHosts.delete(cleanHost);
            if (existing && existing.hosts) {
                for (const h of existing.hosts) {
                    shieldState.pausedHosts.delete(h);
                }
            }
        }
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
        compatTabIds,
        tabUrlMap: new Map(),
        tabJsBlockedMap: new Map(),
        recentPopupCandidates: new Map(),
        createEmptyRuleEngine,
        normalizeHost,
        getRegistrableBase,
        extractBrandToken,
        matchesDomainSet,
        matchesDomainList,
        isCaptchaOrChallengeUrl,
        sanitizeGeckoUserAgent,
        isHostPaused,
        isTabInCompat,
        isTabCompatOrPaused,
        setTabCompatEntry
    };
})();
