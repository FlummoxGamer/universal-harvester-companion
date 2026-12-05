(function () {
    "use strict";
    if (window.__uhScriptletsLoaded) return;
    window.__uhScriptletsLoaded = true;

    const S = window.__uhScriptletApi || {};
    const executedScriptlets = new Set();

    function makeMatcher(needle) {
        if (!needle) return () => true;
        if (needle.length > 2 && needle.startsWith("/") && needle.endsWith("/")) {
            try {
                const re = new RegExp(needle.slice(1, -1), "i");
                return (s) => re.test(String(s || ""));
            } catch (_e) {}
        }
        const lower = String(needle).toLowerCase();
        return (s) => String(s || "").toLowerCase().includes(lower);
    }

    function parseConstantValue(raw) {
        switch (raw) {
            case "undefined": return undefined;
            case "false": return false;
            case "true": return true;
            case "null": return null;
            case "noopFunc": return function () {};
            case "trueFunc": return function () { return true; };
            case "falseFunc": return function () { return false; };
            case "emptyObj": return {};
            case "emptyArr": return [];
            case "''":
            case "\"\"":
            case "emptyStr": return "";
            default: return /^-?\d+$/.test(raw) ? parseInt(raw, 10) : raw;
        }
    }

    function defineChainProperty(chain, descriptorFactory) {
        if (!chain) return;
        const parts = chain.split(".");
        let owner = window;
        for (let i = 0; i < parts.length - 1; i++) {
            const prop = parts[i];
            if (owner == null) return;
            if (typeof owner[prop] !== "object" || owner[prop] === null) {
                try { owner[prop] = {}; } catch (_e) { return; }
            }
            owner = owner[prop];
        }
        const leaf = parts[parts.length - 1];
        if (!leaf || owner == null) return;
        try { Object.defineProperty(owner, leaf, descriptorFactory(owner[leaf])); } catch (_e) {}
    }

    const ABORT_TOKEN = "__uh_abort_" + Math.random().toString(36).slice(2, 10);

    function installAbortErrorFilter() {
        if (window.__uhAbortErrFiltered) return;
        window.__uhAbortErrFiltered = true;
        const origOnError = window.onerror;
        window.onerror = function (msg) {
            if (typeof msg === "string" && msg.includes(ABORT_TOKEN)) return true;
            return typeof origOnError === "function" ? origOnError.apply(this, arguments) : false;
        };
    }

    function runScriptlet(name, args) {
        const key = name + "::" + (args || []).join("|");
        if (executedScriptlets.has(key)) return;
        executedScriptlets.add(key);

        const a0 = (args && args[0]) || "";
        const a1 = (args && args[1]) || "";
        const a2 = (args && args[2]) || "";

        try {
            switch (name) {
                case "abort-on-property-read":
                case "aopr":
                    if (!a0) return;
                    installAbortErrorFilter();
                    defineChainProperty(a0, () => ({ configurable: true, get() { throw new ReferenceError(ABORT_TOKEN); }, set() {} }));
                    break;
                case "abort-on-property-write":
                case "aopw":
                    if (!a0) return;
                    installAbortErrorFilter();
                    defineChainProperty(a0, () => ({ configurable: true, get() { return undefined; }, set() { throw new ReferenceError(ABORT_TOKEN); } }));
                    break;
                case "abort-current-inline-script":
                case "acis": {
                    if (!a0) return;
                    installAbortErrorFilter();
                    const matcher = makeMatcher(a1);
                    defineChainProperty(a0, (initialVal) => {
                        let cur = initialVal;
                        return {
                            configurable: true,
                            get() {
                                const cs = document.currentScript;
                                if (cs && cs.tagName === "SCRIPT" && !cs.src && matcher(cs.textContent || "")) {
                                    throw new ReferenceError(ABORT_TOKEN);
                                }
                                return cur;
                            },
                            set(v) { cur = v; }
                        };
                    });
                    break;
                }
                case "set-constant":
                case "set": {
                    if (!a0) return;
                    const val = parseConstantValue(a1);
                    defineChainProperty(a0, () => ({ configurable: true, get() { return val; }, set() {} }));
                    break;
                }
                case "no-setTimeout-if":
                case "nostif": {
                    const matcher = makeMatcher(a0);
                    const delayMatch = a1 ? parseInt(a1, 10) : NaN;
                    const origSetTimeout = window.setTimeout;
                    window.setTimeout = function (fn, delay) {
                        const fnStr = typeof fn === "function" ? fn.toString() : String(fn || "");
                        if ((isNaN(delayMatch) || Number(delay) === delayMatch) && matcher(fnStr)) return 0;
                        return origSetTimeout.apply(this, arguments);
                    };
                    break;
                }
                case "no-setInterval-if":
                case "nosiif": {
                    const matcher = makeMatcher(a0);
                    const delayMatch = a1 ? parseInt(a1, 10) : NaN;
                    const origSetInterval = window.setInterval;
                    window.setInterval = function (fn, delay) {
                        const fnStr = typeof fn === "function" ? fn.toString() : String(fn || "");
                        if ((isNaN(delayMatch) || Number(delay) === delayMatch) && matcher(fnStr)) return 0;
                        return origSetInterval.apply(this, arguments);
                    };
                    break;
                }
                case "addEventListener-defuser":
                case "aeld": {
                    const typeMatcher = makeMatcher(a0);
                    const fnMatcher = makeMatcher(a1);
                    const origAdd = EventTarget.prototype.addEventListener;
                    EventTarget.prototype.addEventListener = function (type, listener) {
                        if (typeMatcher(String(type || ""))) {
                            const fnStr = typeof listener === "function" ? listener.toString() : String(listener || "");
                            if (fnMatcher(fnStr)) return;
                        }
                        return origAdd.apply(this, arguments);
                    };
                    break;
                }
                case "window.open-defuser":
                case "nowoif": {
                    const matcher = makeMatcher(a0);
                    const origOpen = window.open;
                    window.open = function (url) {
                        if (matcher(String(url || ""))) return null;
                        return origOpen.apply(this, arguments);
                    };
                    break;
                }
                case "json-prune": {
                    if (!a0) return;
                    const paths = a0.split(/\s+/).filter(Boolean);
                    const pruneObj = (obj) => {
                        if (!obj || typeof obj !== "object") return obj;
                        for (let i = 0; i < paths.length; i++) {
                            const segs = paths[i].split(".");
                            let cur = obj;
                            for (let s = 0; s < segs.length - 1; s++) {
                                if (!cur || typeof cur !== "object") { cur = null; break; }
                                cur = cur[segs[s]];
                            }
                            if (cur && typeof cur === "object") delete cur[segs[segs.length - 1]];
                        }
                        return obj;
                    };
                    const origParse = JSON.parse;
                    JSON.parse = function () { return pruneObj(origParse.apply(this, arguments)); };
                    if (typeof Response !== "undefined" && Response.prototype && Response.prototype.json) {
                        const origRespJson = Response.prototype.json;
                        Response.prototype.json = function () { return origRespJson.apply(this, arguments).then(pruneObj); };
                    }
                    break;
                }
                case "noop-fetch":
                case "no-fetch-if": {
                    const matcher = makeMatcher(a0);
                    const origFetch = window.fetch;
                    if (typeof origFetch === "function") {
                        window.fetch = function (input) {
                            const url = typeof input === "string" ? input : (input && input.url) || "";
                            if (matcher(url)) return Promise.resolve(new Response("", { status: 200, statusText: "OK" }));
                            return origFetch.apply(this, arguments);
                        };
                    }
                    break;
                }
                case "remove-attr":
                case "ra": {
                    if (!a0) return;
                    const attrs = a0.split("|").filter(Boolean);
                    const sel = a1 || "*";
                    const clean = () => {
                        try {
                            const nodes = document.querySelectorAll(sel);
                            for (let i = 0; i < nodes.length; i++) {
                                for (let j = 0; j < attrs.length; j++) nodes[i].removeAttribute(attrs[j]);
                            }
                        } catch (_e) {}
                    };
                    clean();
                    document.addEventListener("DOMContentLoaded", clean, { once: true });
                    break;
                }
                case "set-attr": {
                    if (!a0 || !a1) return;
                    const apply = () => {
                        try {
                            const nodes = document.querySelectorAll(a0);
                            for (let i = 0; i < nodes.length; i++) nodes[i].setAttribute(a1, a2);
                        } catch (_e) {}
                    };
                    apply();
                    document.addEventListener("DOMContentLoaded", apply, { once: true });
                    break;
                }
                case "overlay-buster": {
                    const bust = () => {
                        try {
                            if (document.documentElement) document.documentElement.style.setProperty("overflow", "auto", "important");
                            if (document.body) document.body.style.setProperty("overflow", "auto", "important");
                        } catch (_e) {}
                    };
                    setTimeout(bust, 600);
                    setTimeout(bust, 1800);
                    break;
                }
                case "bab-defuser": {
                    const fakeBab = {
                        onDetected() { return fakeBab; },
                        onNotDetected(fn) { try { if (typeof fn === "function") setTimeout(fn, 1); } catch (_e) {} return fakeBab; },
                        on(detected, fn) { if (!detected && typeof fn === "function") setTimeout(fn, 1); return fakeBab; },
                        check() { return false; },
                        setOption() { return fakeBab; },
                        clearEvent() { return fakeBab; }
                    };
                    const fakeCtor = function () { return fakeBab; };
                    try {
                        window.blockAdBlock = fakeBab;
                        window.fuckAdBlock = fakeBab;
                        window.sniffAdBlock = fakeBab;
                        window.BlockAdBlock = fakeCtor;
                        window.FuckAdBlock = fakeCtor;
                        window.canRunAds = true;
                        window.isAdBlockActive = false;
                    } catch (_e) {}
                    break;
                }
            }
        } catch (_e) {}
    }

    function installAntiAdblockCompat() {
        if (window.__uhAntiAdblockInstalled) return;
        window.__uhAntiAdblockInstalled = true;
        runScriptlet("bab-defuser", []);
        try {
            if (typeof window.showAds === "undefined") window.showAds = true;
            if (typeof window.adsBlocked === "undefined") window.adsBlocked = false;
            if (typeof window.adBlockDetected === "undefined") window.adBlockDetected = false;
            if (typeof window.isAdBlock === "undefined") window.isAdBlock = false;
        } catch (_e) {}
    }

    function applyConfig(cfg) {
        if (!cfg || typeof cfg !== "object") return;
        if (S.isCloudflareChallengePage && S.isCloudflareChallengePage()) return;

        if (S.sanitizeCrossSiteWindowName) S.sanitizeCrossSiteWindowName();
        if (cfg.backgroundPlay === true && S.installBackgroundPlay) S.installBackgroundPlay();
        if (cfg.webrtcPolicy === 3 && S.installWebRtcBlock) S.installWebRtcBlock();

        const isCompat = cfg.compat === true;
        const shieldActive = !cfg.paused && !isCompat && (cfg.shieldLevel || 0) > 0;
        const popupDefenseActive = !cfg.paused && cfg.blockPopups === true;

        if (shieldActive) installAntiAdblockCompat();
        if (popupDefenseActive) {
            if (S.installPopunderDefuser) S.installPopunderDefuser();
            if (S.installSpamNotificationGuard) S.installSpamNotificationGuard();
        }
        if (shieldActive && S.installVideoAdPruner) S.installVideoAdPruner();
        if (cfg.antiFingerprint === true && !cfg.paused && !isCompat && S.installFingerprintHardening) {
            S.installFingerprintHardening(cfg.fpSessionSalt || "");
            if (cfg.strictFingerprint === true && S.installStrictFingerprintHardening) {
                S.installStrictFingerprintHardening();
            }
        }
        if (Array.isArray(cfg.scriptlets) && shieldActive) {
            for (let i = 0; i < cfg.scriptlets.length; i++) {
                const s = cfg.scriptlets[i];
                if (s && s.name) runScriptlet(s.name, s.args || []);
            }
        }
    }

    try {
        const root = document.documentElement;
        if (root && root.dataset && root.dataset.uhBoot) {
            const rawBoot = root.dataset.uhBoot;
            delete root.dataset.uhBoot;
            applyConfig(JSON.parse(rawBoot));
        }
    } catch (_e) {}

    document.addEventListener("UH_APPLY_SCRIPTLET_CONFIG", (ev) => {
        if (ev && ev.detail) applyConfig(ev.detail);
    });

    document.dispatchEvent(new CustomEvent("UH_SCRIPTLETS_READY"));
})();
