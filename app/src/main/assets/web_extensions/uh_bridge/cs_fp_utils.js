// -----------------------------------------------------------------------------
// UH Bridge FP Module 2: Unified Hashing, PRNG, Native Cloak & Anti-Tamper Utils
// Supports both direct page-world execution and CSP-immune Xray execution.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function createPageUtils(targetWin, isXray) {
        var win = targetWin || window;
        var xray = isXray === true;
        var API_KEY = (win.Symbol && typeof win.Symbol.for === "function")
            ? win.Symbol.for("uh.page.internal.api")
            : "__uh_page_internal_api";
        var S = win[API_KEY];
        if (!S) {
            S = xray && typeof cloneInto === "function" ? cloneInto({}, win) : {};
            try { win[API_KEY] = S; } catch (_e) {}
        }

        function toPageVal(val) {
            if (!xray || val == null || typeof val !== "object") return val;
            if (typeof cloneInto === "function") {
                try { return cloneInto(val, win, { cloneFunctions: true }); } catch (_e) {}
                try { return cloneInto(val, win); } catch (_e) {}
            }
            return val;
        }

        function getRegistrableBase(host) {
            var clean = String(host || "").toLowerCase().replace(/^www\./, "");
            var parts = clean.split(".");
            if (parts.length <= 2) return clean;
            var last2 = parts.slice(-2).join(".");
            if (
                last2.length <= 6 &&
                (last2.indexOf("co.") === 0 ||
                    last2.indexOf("com.") === 0 ||
                    last2.indexOf("org.") === 0 ||
                    last2.indexOf("net.") === 0 ||
                    last2.indexOf("gov.") === 0)
            ) {
                return parts.slice(-3).join(".");
            }
            return last2;
        }

        function fnv1a(str) {
            var h = 0x811c9dc5;
            for (var i = 0; i < str.length; i++) {
                h ^= str.charCodeAt(i);
                h = Math.imul(h, 0x01000193);
            }
            return h >>> 0;
        }

        function createPrng(seed) {
            var a = seed >>> 0;
            return function () {
                a = (a + 0x6d2b79f5) >>> 0;
                var t = Math.imul(a ^ (a >>> 15), 1 | a);
                t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
                return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
            };
        }

        function sanitizeLiveUa(rawUa) {
            var cleaned = String(rawUa || "").replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
            var rvMatch = cleaned.match(/rv:(\d+(?:\.\d+)?)/i) || cleaned.match(/Firefox\/(\d+(?:\.\d+)?)/i);
            var rawVer = rvMatch ? rvMatch[1] : "154.0";
            var ver = rawVer.indexOf(".") >= 0 ? rawVer : (rawVer + ".0");
            var isDesktop = cleaned && /X11;\s*Linux|Windows\s+NT|Macintosh/i.test(cleaned) && !/Android|Mobile/i.test(cleaned);
            if (isDesktop) {
                return "Mozilla/5.0 (X11; Linux x86_64; rv:" + ver + ") Gecko/20100101 Firefox/" + ver;
            }
            return "Mozilla/5.0 (Android 10; Mobile; rv:" + ver + ") Gecko/" + ver + " Firefox/" + ver;
        }

        // Preserve [native code] signatures across both direct and Xray exports
        var nativeCloakMap = S._cloakMap || (S._cloakMap = new WeakMap());
        if (!S._toStringCloaked) {
            try { S._toStringCloaked = true; } catch (_e) {}
            try {
                var origFnToString = win.Function.prototype.toString;
                var toStringImpl = function toString() {
                    if (nativeCloakMap.has(this)) {
                        return nativeCloakMap.get(this);
                    }
                    return origFnToString.apply(this, arguments);
                };
                var exportedToString = (xray && typeof exportFunction === "function")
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
                var stackDesc = Object.getOwnPropertyDescriptor(win.Error.prototype, "stack");
                if (stackDesc && typeof stackDesc.get === "function") {
                    var origStackGet = stackDesc.get;
                    var origStackSet = stackDesc.set;
                    var cleanStackGet = function stack() {
                        var raw = origStackGet.call(this);
                        if (typeof raw !== "string" || raw.length === 0) return raw;
                        if (raw.indexOf("moz-extension://") === -1 && raw.indexOf("__uhSyncPageGuard") === -1) {
                            return raw;
                        }
                        var lines = raw.split("\n");
                        var kept = [];
                        for (var i = 0; i < lines.length; i++) {
                            var line = lines[i];
                            if (line.indexOf("moz-extension://") !== -1 || line.indexOf("__uhSyncPageGuard") !== -1) {
                                continue;
                            }
                            kept.push(line);
                        }
                        return kept.join("\n");
                    };
                    var exportedStackGet = (xray && typeof exportFunction === "function")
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

        function cloak(fn, name) {
            if (typeof fn !== "function") return fn;
            var label = name ? String(name) : (fn.name || "");
            var wrapped = (xray && typeof exportFunction === "function")
                ? exportFunction(fn, win)
                : fn;
            try {
                nativeCloakMap.set(wrapped, "function " + label + "() { [native code] }");
            } catch (_e) {}
            try {
                Object.defineProperty(wrapped, "name", { value: label, configurable: true });
            } catch (_e) {}
            return wrapped;
        }

        function defineProtoGetter(proto, prop, getter) {
            if (!proto) return;
            var existing = null;
            try { existing = Object.getOwnPropertyDescriptor(proto, prop); } catch (_e) {}
            if (existing && existing.configurable === false) return;
            var cloaked = cloak(getter, "get " + prop);
            try {
                Object.defineProperty(proto, prop, {
                    get: cloaked,
                    set: existing && typeof existing.set === "function" ? existing.set : undefined,
                    enumerable: existing ? existing.enumerable === true : true,
                    configurable: true
                });
            } catch (_e) {}
        }

        function reportBlockedRedirect(targetUrl, isPopupTab) {
            try {
                if (!targetUrl) return;
                var detail = toPageVal({
                    sourceHost: (win.location.hostname || "").toLowerCase().replace(/^www\./, ""),
                    targetUrl: String(targetUrl),
                    isPopupTab: isPopupTab === true
                });
                win.document.dispatchEvent(new win.CustomEvent("UH_SCRIPTLET_BLOCKED_REDIRECT", { detail: detail }));
            } catch (_e) {}
        }

        if (!xray) {
            try {
                S.getRegistrableBase = getRegistrableBase;
                S.reportBlockedRedirect = reportBlockedRedirect;
                S.cloakNative = cloak;
                S.defineCloakedGetter = defineProtoGetter;
            } catch (_e) {}
        }

        return {
            win: win,
            xray: xray,
            toPageVal: toPageVal,
            getRegistrableBase: getRegistrableBase,
            fnv1a: fnv1a,
            createPrng: createPrng,
            sanitizeLiveUa: sanitizeLiveUa,
            cloak: cloak,
            defineProtoGetter: defineProtoGetter,
            reportBlockedRedirect: reportBlockedRedirect
        };
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.createPageUtils = createPageUtils;
})(globalThis);
