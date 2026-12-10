// -----------------------------------------------------------------------------
// UH Bridge FP Module 2: Unified Hashing, PRNG, Per-Domain Crowd Identity,
// Native Cloak & Anti-Tamper Utils (Page World + CSP-Immune Xray)
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function createPageUtils(targetWin, isXray) {
        const win = targetWin || window;
        const xray = isXray === true;
        const API_KEY = (win.Symbol && typeof win.Symbol.for === "function")
            ? win.Symbol.for("uh.page.internal.api")
            : "__uh_page_internal_api";
        let S = win[API_KEY];
        if (!S) {
            S = xray && typeof cloneInto === "function" ? cloneInto({}, win) : {};
            try { win[API_KEY] = S; } catch (_e) {}
        }

        const toPageVal = (val) => {
            if (!xray || val == null || typeof val !== "object") return val;
            if (typeof cloneInto === "function") {
                try { return cloneInto(val, win, { cloneFunctions: true }); } catch (_e) {}
                try { return cloneInto(val, win); } catch (_e) {}
            }
            return val;
        };

        const getRegistrableBase = (host) => {
            const clean = String(host || "").toLowerCase().replace(/^www\./, "");
            const parts = clean.split(".");
            if (parts.length <= 2) return clean;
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
        };

        const fnv1a = (str) => {
            let h = 0x811c9dc5;
            const s = String(str || "");
            for (let i = 0; i < s.length; i++) {
                h ^= s.charCodeAt(i);
                h = Math.imul(h, 0x01000193);
            }
            return h >>> 0;
        };

        const createPrng = (seed) => {
            let a = seed >>> 0;
            return () => {
                a = (a + 0x6d2b79f5) >>> 0;
                let t = Math.imul(a ^ (a >>> 15), 1 | a);
                t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
                return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
            };
        };

        const shuffleList = (list, seed, tag) => {
            const out = Array.isArray(list) ? list.slice() : [];
            if (out.length <= 1) return out;
            const rand = createPrng(fnv1a(`${seed}:${tag || "shuf"}`));
            for (let i = out.length - 1; i > 0; i--) {
                const j = Math.floor(rand() * (i + 1));
                const tmp = out[i];
                out[i] = out[j];
                out[j] = tmp;
            }
            return out;
        };

        // Must stay bit-for-bit identical to bg_rules.js resolveDomainIdentity for 100% HTTP/JS/Worker parity
        const ANDROID_CROWD_VERSIONS = ["13", "14", "15"];
        const FALLBACK_GECKO_VER = "154.0";

        const extractRealGeckoVersion = (rawUa) => {
            const m = String(rawUa || "").match(/(?:rv:|Firefox\/|Gecko\/)(\d{2,3}\.0)\b/i);
            if (m && m[1]) {
                const major = parseInt(m[1], 10);
                if (major >= 100 && major < 300) return `${major}.0`;
            }
            return FALLBACK_GECKO_VER;
        };

        const resolveDomainIdentity = (sessionSalt, topSiteBase, rawUa) => {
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
        };

        // Preserve [native code] signatures across both direct and Xray exports
        const nativeCloakMap = S._cloakMap || (S._cloakMap = new WeakMap());
        if (!S._toStringCloaked) {
            try { S._toStringCloaked = true; } catch (_e) {}
            try {
                const origFnToString = win.Function.prototype.toString;
                const toStringImpl = function toString() {
                    if (nativeCloakMap.has(this)) {
                        return nativeCloakMap.get(this);
                    }
                    return origFnToString.apply(this, arguments);
                };
                const exportedToString = (xray && typeof exportFunction === "function")
                    ? exportFunction(toStringImpl, win, { defineAs: "toString" })
                    : toStringImpl;
                nativeCloakMap.set(exportedToString, "function toString() { [native code] }");
                Object.defineProperty(win.Function.prototype, "toString", {
                    value: exportedToString,
                    writable: true,
                    enumerable: false,
                    configurable: true
                });
            } catch (_e) {}
        }

        // Strip internal extension/guard frames from Error.prototype.stack
        if (!S._stackScrubbed && win.Error && win.Error.prototype) {
            try { S._stackScrubbed = true; } catch (_e) {}
            try {
                const stackDesc = Object.getOwnPropertyDescriptor(win.Error.prototype, "stack");
                if (stackDesc && typeof stackDesc.get === "function") {
                    const origStackGet = stackDesc.get;
                    const origStackSet = stackDesc.set;
                    const cleanStackGet = function stack() {
                        const raw = origStackGet.call(this);
                        if (typeof raw !== "string" || raw.length === 0) return raw;
                        if (!raw.includes("moz-extension://") && !raw.includes("__uhSyncPageGuard")) {
                            return raw;
                        }
                        return raw
                            .split("\n")
                            .filter((line) => !line.includes("moz-extension://") && !line.includes("__uhSyncPageGuard"))
                            .join("\n");
                    };
                    const exportedStackGet = (xray && typeof exportFunction === "function")
                        ? exportFunction(cleanStackGet, win)
                        : cleanStackGet;
                    nativeCloakMap.set(exportedStackGet, "function get stack() { [native code] }");
                    Object.defineProperty(win.Error.prototype, "stack", {
                        get: exportedStackGet,
                        set: origStackSet,
                        enumerable: stackDesc.enumerable === true,
                        configurable: true
                    });
                }
            } catch (_e) {}
        }

        const cloak = (fn, name, arity) => {
            if (typeof fn !== "function") return fn;
            const label = name !== undefined ? String(name) : (fn.name || "");
            const wrapped = (xray && typeof exportFunction === "function")
                ? exportFunction(fn, win)
                : fn;
            try {
                nativeCloakMap.set(wrapped, `function ${label}() { [native code] }`);
            } catch (_e) {}
            try {
                Object.defineProperty(wrapped, "name", { value: label, configurable: true });
            } catch (_e) {}
            if (typeof arity === "number" && arity >= 0) {
                try {
                    Object.defineProperty(wrapped, "length", { value: arity, configurable: true });
                } catch (_e) {}
            }
            return wrapped;
        };

        const defineProtoGetter = (proto, prop, getter, onlyIfExisting) => {
            if (!proto) return;
            let existing = null;
            try { existing = Object.getOwnPropertyDescriptor(proto, prop); } catch (_e) {}
            if (onlyIfExisting === true && !existing) return;
            if (existing && existing.configurable === false) return;
            const origGet = existing && typeof existing.get === "function" ? existing.get : null;
            // Enforce authentic native WebIDL receiver brand check before returning guarded value
            const brandSafeGetter = origGet
                ? function () {
                    origGet.call(this);
                    return getter.call(this);
                }
                : getter;
            const cloaked = cloak(brandSafeGetter, `get ${prop}`, 0);
            try {
                Object.defineProperty(proto, prop, {
                    get: cloaked,
                    set: existing && typeof existing.set === "function" ? existing.set : undefined,
                    enumerable: existing ? existing.enumerable === true : true,
                    configurable: true
                });
            } catch (_e) {}
        };

        const reportBlockedRedirect = (targetUrl, isPopupTab) => {
            try {
                if (!targetUrl) return;
                const detail = toPageVal({
                    sourceHost: (win.location.hostname || "").toLowerCase().replace(/^www\./, ""),
                    targetUrl: String(targetUrl),
                    isPopupTab: isPopupTab === true
                });
                win.document.dispatchEvent(new win.CustomEvent("UH_SCRIPTLET_BLOCKED_REDIRECT", { detail }));
            } catch (_e) {}
        };

        if (!xray) {
            try {
                S.getRegistrableBase = getRegistrableBase;
                S.reportBlockedRedirect = reportBlockedRedirect;
                S.cloakNative = cloak;
                S.defineCloakedGetter = defineProtoGetter;
            } catch (_e) {}
        }

        return {
            win,
            xray,
            toPageVal,
            getRegistrableBase,
            fnv1a,
            createPrng,
            shuffleList,
            resolveDomainIdentity,
            cloak,
            defineProtoGetter,
            reportBlockedRedirect
        };
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.createPageUtils = createPageUtils;
})(globalThis);
