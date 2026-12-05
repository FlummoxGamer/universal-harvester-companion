// -----------------------------------------------------------------------------
// UH Bridge Page-World FP Module 1: Core PRNG, Stealth Cloak & Orchestrator
// Shares state exclusively via Symbol.for("uh.page.internal.api") with zero
// enumerable or string-keyed globals on window.
// -----------------------------------------------------------------------------
(function () {
    "use strict";
    const API_KEY = Symbol.for("uh.page.internal.api");
    const S = window[API_KEY] || (window[API_KEY] = {});
    if (S.fpCoreReady) return;
    S.fpCoreReady = true;

    function isVerificationChallengePage() {
        try {
            const host = (window.location.hostname || "").toLowerCase().replace(/^www\./, "");
            const path = (window.location.pathname || "").toLowerCase();
            const search = (window.location.search || "").toLowerCase();
            if (search.includes("__cf_chl") || path.includes("/cdn-cgi/challenge-platform")) return true;
            if (path.startsWith("/cdn-cgi/") && !path.startsWith("/cdn-cgi/rum")) return true;
            if (
                host === "challenges.cloudflare.com" ||
                host === "hcaptcha.com" || host.endsWith(".hcaptcha.com") ||
                host === "recaptcha.net" || host.endsWith(".recaptcha.net") ||
                host === "arkoselabs.com" || host.endsWith(".arkoselabs.com") ||
                host === "funcaptcha.com" || host.endsWith(".funcaptcha.com") ||
                host === "geetest.com" || host.endsWith(".geetest.com") ||
                host === "friendlycaptcha.com" || host.endsWith(".friendlycaptcha.com") ||
                host === "frcapi.com" || host.endsWith(".frcapi.com") ||
                host === "captcha-delivery.com" || host.endsWith(".captcha-delivery.com")
            ) {
                return true;
            }
            if ((host === "google.com" || host.endsWith(".google.com") || host === "gstatic.com" || host.endsWith(".gstatic.com")) &&
                path.includes("/recaptcha/")) {
                return true;
            }
            const title = (document.title || "").toLowerCase();
            if (title.includes("just a moment") || title.includes("attention required") || title.includes("checking your browser")) {
                return true;
            }
            if (document.getElementById("challenge-running") || document.getElementById("cf-challenge-running") ||
                document.querySelector(".cf-turnstile, .h-captcha, .g-recaptcha")) {
                return true;
            }
        } catch (_e) {}
        return false;
    }

    function getRegistrableBase(host) {
        const clean = String(host || "").toLowerCase().replace(/^www\./, "");
        const parts = clean.split(".");
        if (parts.length <= 2) return clean;
        const last2 = parts.slice(-2).join(".");
        if (last2.length <= 6 && (last2.startsWith("co.") || last2.startsWith("com.") ||
            last2.startsWith("org.") || last2.startsWith("net.") || last2.startsWith("gov."))) {
            return parts.slice(-3).join(".");
        }
        return last2;
    }

    function fnv1aHash(str) {
        let h = 0x811c9dc5;
        for (let i = 0; i < str.length; i++) {
            h ^= str.charCodeAt(i);
            h = Math.imul(h, 0x01000193);
        }
        return h >>> 0;
    }

    function createPrng(seed) {
        let a = seed >>> 0;
        return function nextFloat() {
            a = (a + 0x6d2b79f5) >>> 0;
            let t = Math.imul(a ^ (a >>> 15), 1 | a);
            t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
            return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
        };
    }

    const nativeCloakMap = S._cloakMap || (S._cloakMap = new WeakMap());
    function ensureNativeCloakInstalled() {
        if (S._toStringCloaked) return;
        S._toStringCloaked = true;
        try {
            const origToString = Function.prototype.toString;
            const cloakedToString = function toString() {
                if (nativeCloakMap.has(this)) return nativeCloakMap.get(this);
                return origToString.apply(this, arguments);
            };
            nativeCloakMap.set(cloakedToString, "function toString() { [native code] }");
            Object.defineProperty(Function.prototype, "toString", {
                value: cloakedToString,
                writable: true,
                enumerable: false,
                configurable: true
            });
        } catch (_e) {}
    }

    function cloakNative(fn, name) {
        if (typeof fn !== "function") return fn;
        ensureNativeCloakInstalled();
        const label = name ? String(name) : (fn.name || "");
        nativeCloakMap.set(fn, "function " + label + "() { [native code] }");
        try { Object.defineProperty(fn, "name", { value: label, configurable: true }); } catch (_e) {}
        return fn;
    }

    function defineCloakedGetter(target, prop, getter) {
        if (!target) return;
        const cloaked = cloakNative(getter, "get " + prop);
        try {
            Object.defineProperty(target, prop, {
                get: cloaked,
                enumerable: true,
                configurable: true
            });
        } catch (_e) {}
    }

    function reportBlockedRedirect(targetUrl, isPopupTab) {
        try {
            if (!targetUrl) return;
            document.dispatchEvent(new CustomEvent("UH_SCRIPTLET_BLOCKED_REDIRECT", {
                detail: {
                    sourceHost: (window.location.hostname || "").toLowerCase().replace(/^www\./, ""),
                    targetUrl: String(targetUrl),
                    isPopupTab: isPopupTab === true
                }
            }));
        } catch (_e) {}
    }

    function resolveSessionSeed(sessionSalt) {
        const baseOrigin = getRegistrableBase(window.location.hostname || "local");
        let salt = sessionSalt || "";
        if (!salt) {
            try {
                salt = sessionStorage.getItem("__uh_fp_rand") || "";
                if (!salt) {
                    if (typeof crypto !== "undefined" && crypto.getRandomValues) {
                        const buf = new Uint32Array(2);
                        crypto.getRandomValues(buf);
                        salt = buf[0].toString(16) + buf[1].toString(16);
                    } else {
                        salt = String(Math.random()).slice(2) + String(Date.now());
                    }
                    sessionStorage.setItem("__uh_fp_rand", salt);
                }
            } catch (_e) {
                salt = String(Math.random()).slice(2) + "_" + Math.floor(performance.timeOrigin || 1);
            }
        }
        return fnv1aHash(salt + "|" + baseOrigin);
    }

    function installFingerprintHardening(sessionSalt) {
        if (S.fpHardened) return;
        if (isVerificationChallengePage()) return;
        S.fpHardened = true;

        const fpSeed = resolveSessionSeed(sessionSalt);
        const ctx = {
            seed: fpSeed,
            hash: (tag) => fnv1aHash(fpSeed + ":" + tag),
            sign: (idx) => ((fnv1aHash(fpSeed + ":s:" + idx) & 1) === 0 ? 1 : -1),
            prng: (tag) => createPrng(fnv1aHash(fpSeed + ":p:" + tag))
        };

        if (typeof S.installFpGraphics === "function") S.installFpGraphics(ctx);
        if (typeof S.installFpAudioFonts === "function") S.installFpAudioFonts(ctx);
        if (typeof S.installFpSurfaces === "function") S.installFpSurfaces(ctx);
    }

    S.isVerificationChallengePage = isVerificationChallengePage;
    S.getRegistrableBase = getRegistrableBase;
    S.fnv1aHash = fnv1aHash;
    S.createPrng = createPrng;
    S.cloakNative = cloakNative;
    S.defineCloakedGetter = defineCloakedGetter;
    S.reportBlockedRedirect = reportBlockedRedirect;
    S.installFingerprintHardening = installFingerprintHardening;
})();
