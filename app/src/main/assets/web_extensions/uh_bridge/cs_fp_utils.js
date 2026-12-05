// -----------------------------------------------------------------------------
// UH Bridge FP Module 2: Pure Page-World Hashing, PRNG, Seed State & Native Cloak
// Self-contained factory safe for Function.prototype.toString() serialization.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function createPageUtils(targetWin) {
        var win = targetWin || window;
        var API_KEY = Symbol.for("uh.page.internal.api");
        var S = win[API_KEY] || (win[API_KEY] = {});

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

        var nativeCloakMap = S._cloakMap || (S._cloakMap = new WeakMap());
        if (!S._toStringCloaked) {
            S._toStringCloaked = true;
            var origFnToString = win.Function.prototype.toString;
            try {
                var cloakedToString = function toString() {
                    if (nativeCloakMap.has(this)) {
                        return nativeCloakMap.get(this);
                    }
                    return origFnToString.apply(this, arguments);
                };
                nativeCloakMap.set(cloakedToString, "function toString() { [native code] }");
                Object.defineProperty(win.Function.prototype, "toString", {
                    value: cloakedToString,
                    writable: true,
                    enumerable: false,
                    configurable: true
                });
            } catch (_e) {}
        }

        function cloak(fn, name) {
            if (typeof fn !== "function") return fn;
            var label = name ? String(name) : (fn.name || "");
            nativeCloakMap.set(fn, "function " + label + "() { [native code] }");
            try {
                Object.defineProperty(fn, "name", { value: label, configurable: true });
            } catch (_e) {}
            return fn;
        }

        function defineProtoGetter(proto, prop, getter) {
            if (!proto) return;
            var cloaked = cloak(getter, "get " + prop);
            try {
                Object.defineProperty(proto, prop, {
                    get: cloaked,
                    enumerable: true,
                    configurable: true
                });
            } catch (_e) {}
        }

        function reportBlockedRedirect(targetUrl, isPopupTab) {
            try {
                if (!targetUrl) return;
                win.document.dispatchEvent(new CustomEvent("UH_SCRIPTLET_BLOCKED_REDIRECT", {
                    detail: {
                        sourceHost: (win.location.hostname || "").toLowerCase().replace(/^www\./, ""),
                        targetUrl: String(targetUrl),
                        isPopupTab: isPopupTab === true
                    }
                }));
            } catch (_e) {}
        }

        // Expose shared helpers on internal symbol for scriptlets_pruner & scriptlets
        S.getRegistrableBase = getRegistrableBase;
        S.reportBlockedRedirect = reportBlockedRedirect;
        S.cloakNative = cloak;
        S.defineCloakedGetter = defineProtoGetter;

        return {
            win: win,
            getRegistrableBase: getRegistrableBase,
            fnv1a: fnv1a,
            createPrng: createPrng,
            cloak: cloak,
            defineProtoGetter: defineProtoGetter,
            reportBlockedRedirect: reportBlockedRedirect
        };
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.createPageUtils = createPageUtils;
})(globalThis);
