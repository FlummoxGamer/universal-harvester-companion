// -----------------------------------------------------------------------------
// UH Bridge Content Module 1A: Shared State, Scriptlets & Procedural Cosmetics
// Deep placeholder collapsing lives in cs_ad_collapse.js.
// -----------------------------------------------------------------------------
(function () {
    const api = typeof browser !== "undefined" ? browser : chrome;

    const isTopFrame = (function () {
        try { return window.self === window.top; } catch (_e) { return true; }
    })();

    function sendNativeCall(payload) {
        return api.runtime.sendMessage({
            type: "UH_NATIVE_CALL",
            pageUrl: window.location.href,
            payload: payload
        }).catch(() => null);
    }

    function currentNormalizedHost() {
        try {
            return window.location.hostname.toLowerCase().replace(/^www\./, "");
        } catch (_e) {
            return "";
        }
    }

    const C = (globalThis.__uhCs = {
        api,
        isTopFrame,
        pageProtectState: null,
        scriptletsReady: false,
        blockedUrls: new Set(),
        blockedPathHints: new Set(),
        sendNativeCall,
        currentNormalizedHost
    });

    function isUserPaused() {
        const st = C.pageProtectState;
        return Boolean(st && st.paused === true);
    }

    function isCompatOrPaused() {
        const st = C.pageProtectState;
        return Boolean(st && (st.paused === true || st.compat === true || (st.shieldLevel || 0) === 0));
    }

    let proceduralObserver = null;
    let proceduralRaf = 0;
    let cosmeticSheet = null;
    let activeRemoveSelectors = [];

    function dispatchScriptletConfig(cfg) {
        if (!cfg) return;
        const userPaused = cfg.paused === true;
        const isCompat = cfg.compat === true;
        try {
            document.dispatchEvent(new CustomEvent("UH_APPLY_SCRIPTLET_CONFIG", {
                detail: {
                    shieldLevel: isCompat ? 0 : (cfg.shieldLevel || 0),
                    paused: userPaused,
                    compat: isCompat,
                    blockPopups: userPaused ? false : (cfg.blockPopups === true),
                    backgroundPlay: cfg.backgroundPlay === true,
                    webrtcPolicy: isCompat ? 0 : (cfg.webrtcPolicy || 0),
                    antiFingerprint: isCompat ? false : cfg.antiFingerprint === true,
                    strictFingerprint: false,
                    fpSessionSalt: cfg.fpSessionSalt || "",
                    scriptlets: (userPaused || isCompat)
                        ? []
                        : (Array.isArray(cfg.scriptlets) ? cfg.scriptlets : [])
                }
            }));
        } catch (_e) {}
    }

    document.addEventListener("UH_SCRIPTLETS_READY", () => {
        C.scriptletsReady = true;
        if (C.pageProtectState) dispatchScriptletConfig(C.pageProtectState);
    });

    document.addEventListener("UH_SCRIPTLET_BLOCKED_REDIRECT", (ev) => {
        try {
            if (isUserPaused()) return;
            const d = ev && ev.detail;
            if (!d || !d.targetUrl) return;
            api.runtime.sendMessage({
                type: "UH_BLOCKED_REDIRECT",
                sourceHost: d.sourceHost || currentNormalizedHost(),
                targetUrl: d.targetUrl,
                isPopupTab: d.isPopupTab === true
            }).catch(() => {});
        } catch (_e) {}
    });

    let scriptletsInjected = false;

    function shouldLoadScriptlets(cfg) {
        if (!cfg || typeof cfg !== "object") return false;
        if (cfg.paused === true) return false;
        if (cfg.compat === true) {
            return cfg.blockPopups === true || cfg.backgroundPlay === true;
        }
        const shieldOn = (cfg.shieldLevel || 0) > 0;
        const fpOn = cfg.antiFingerprint === true;
        const webrtcBlock = cfg.webrtcPolicy === 3;
        const hasScriptlets = Array.isArray(cfg.scriptlets) && cfg.scriptlets.length > 0 && shieldOn;
        return shieldOn || fpOn || webrtcBlock || hasScriptlets || cfg.blockPopups === true;
    }

    function ensureScriptletsLoaded(cfg) {
        if (scriptletsInjected || !shouldLoadScriptlets(cfg)) return;
        scriptletsInjected = true;
        const isCompat = cfg.compat === true;
        try {
            if (document.documentElement) {
                document.documentElement.dataset.uhBoot = JSON.stringify({
                    shieldLevel: isCompat ? 0 : (cfg.shieldLevel || 0),
                    paused: false,
                    compat: isCompat,
                    blockPopups: cfg.blockPopups === true,
                    backgroundPlay: cfg.backgroundPlay === true,
                    webrtcPolicy: isCompat ? 0 : (cfg.webrtcPolicy || 0),
                    antiFingerprint: isCompat ? false : (cfg.antiFingerprint === true),
                    strictFingerprint: isCompat ? false : (cfg.strictFingerprint === true),
                    annoyances: !isCompat && cfg.annoyances !== false,
                    dnt: !isCompat && cfg.dnt === true,
                    fpSessionSalt: cfg.fpSessionSalt || "",
                    scriptlets: isCompat ? [] : (Array.isArray(cfg.scriptlets) ? cfg.scriptlets : [])
                });
            }
            const parent = document.head || document.documentElement;
            if (!parent) return;
            const files = ["scriptlets_fp.js", "scriptlets_pruner.js", "scriptlets.js"];
            for (let i = 0; i < files.length; i++) {
                const s = document.createElement("script");
                s.async = false;
                s.src = api.runtime.getURL(files[i]);
                s.onload = () => s.remove();
                s.onerror = () => s.remove();
                parent.appendChild(s);
            }
        } catch (_e) {}
    }

    (function bootScriptletsIfCachedActive() {
        try {
            const cached = sessionStorage.getItem("__uh_boot_cfg") || localStorage.getItem("__uh_boot_cfg_v2");
            if (!cached) return;
            const parsed = JSON.parse(cached);
            if (parsed && typeof parsed === "object") {
                ensureScriptletsLoaded(parsed);
            }
        } catch (_e) {}
    })();

    function applyCosmeticStyle(selectors, enabled) {
        const id = "__uh_shield_cosmetic";
        const existing = document.getElementById(id);
        if (!enabled || !Array.isArray(selectors) || selectors.length === 0) {
            if (existing) existing.remove();
            if (cosmeticSheet && document.adoptedStyleSheets) {
                try {
                    document.adoptedStyleSheets = document.adoptedStyleSheets.filter((s) => s !== cosmeticSheet);
                } catch (_e) {}
                cosmeticSheet = null;
            }
            return;
        }

        const chunks = [];
        const batch = 50;
        for (let i = 0; i < selectors.length; i += batch) {
            const part = selectors.slice(i, i + batch).join(", ");
            chunks.push(part + " { display: none !important; visibility: hidden !important; height: 0 !important; min-height: 0 !important; max-height: 0 !important; margin: 0 !important; padding: 0 !important; border: 0 !important; overflow: hidden !important; }");
        }
        const cssText = chunks.join("\n");

        if (typeof CSSStyleSheet !== "undefined" && document.adoptedStyleSheets) {
            try {
                if (!cosmeticSheet) {
                    cosmeticSheet = new CSSStyleSheet();
                    document.adoptedStyleSheets = [...document.adoptedStyleSheets, cosmeticSheet];
                }
                cosmeticSheet.replaceSync(cssText);
                if (existing) existing.remove();
                return;
            } catch (_e) {}
        }

        const styleEl = existing || document.createElement("style");
        styleEl.id = id;
        styleEl.textContent = cssText;
        (document.head || document.documentElement).appendChild(styleEl);
    }

    function applyCustomStyleRules(styleRules, enabled) {
        const id = "__uh_shield_style_rules";
        const existing = document.getElementById(id);
        if (!enabled || !Array.isArray(styleRules) || styleRules.length === 0) {
            if (existing) existing.remove();
            return;
        }
        const lines = [];
        for (let i = 0; i < styleRules.length; i++) {
            const r = styleRules[i];
            if (r && r.sel && r.css) lines.push(r.sel + " { " + r.css + " }");
        }
        if (lines.length === 0) {
            if (existing) existing.remove();
            return;
        }
        const styleEl = existing || document.createElement("style");
        styleEl.id = id;
        styleEl.textContent = lines.join("\n");
        (document.head || document.documentElement).appendChild(styleEl);
    }

    function applyRemoveSelectors(selectors, enabled) {
        activeRemoveSelectors = (enabled && Array.isArray(selectors)) ? selectors : [];
        if (activeRemoveSelectors.length === 0) return;
        runRemoveSelectors();
    }

    function runRemoveSelectors() {
        if (!activeRemoveSelectors.length || isCompatOrPaused()) return;
        for (let i = 0; i < activeRemoveSelectors.length; i++) {
            try {
                const nodes = document.querySelectorAll(activeRemoveSelectors[i]);
                for (let j = 0; j < nodes.length; j++) {
                    if (nodes[j] && nodes[j] !== document.body && nodes[j] !== document.documentElement) {
                        nodes[j].remove();
                    }
                }
            } catch (_e) {}
        }
    }

    function runProceduralCosmetics(rules) {
        if (!Array.isArray(rules) || rules.length === 0 || isCompatOrPaused()) return;
        const targetsToHide = [];
        const budgetStart = performance.now();
        for (let i = 0; i < rules.length; i++) {
            if ((performance.now() - budgetStart) > 4.0) break;
            const r = rules[i];
            if (!r || !r.sel || !r.text) continue;
            let nodes;
            try {
                nodes = document.querySelectorAll(r.sel);
            } catch (_e) {
                continue;
            }
            let re = null;
            if (r.re) {
                try { re = new RegExp(r.text, "i"); } catch (_e) { continue; }
            }
            const needle = r.re ? "" : r.text.toLowerCase();
            for (let j = 0; j < nodes.length; j++) {
                if ((j & 15) === 15 && (performance.now() - budgetStart) > 4.0) break;
                const el = nodes[j];
                if (el.dataset && el.dataset.uhProcHidden === "1") continue;
                const txt = (el.textContent || "").trim();
                const matched = re ? re.test(txt) : txt.toLowerCase().includes(needle);
                if (!matched) continue;
                let target = el;
                let up = r.up || 0;
                while (up > 0 && target.parentElement && target.parentElement !== document.body) {
                    target = target.parentElement;
                    up--;
                }
                targetsToHide.push(target);
            }
        }
        for (let i = 0; i < targetsToHide.length; i++) {
            const target = targetsToHide[i];
            target.dataset.uhProcHidden = "1";
            target.style.setProperty("display", "none", "important");
        }
    }

    function setupProceduralCosmetics(rules, enabled) {
        if (proceduralObserver) {
            try { proceduralObserver.disconnect(); } catch (_e) {}
            proceduralObserver = null;
        }
        if (proceduralRaf) {
            clearTimeout(proceduralRaf);
            proceduralRaf = 0;
        }
        if (!enabled || isCompatOrPaused()) return;

        let lastRun = 0;
        let pendingSignificantOverlay = false;
        const runSweep = () => {
            proceduralRaf = 0;
            if (isCompatOrPaused()) return;
            const now = performance.now();
            if (C.getLastUserScrollAt && (now - C.getLastUserScrollAt()) < 180) {
                trigger(pendingSignificantOverlay);
                return;
            }
            if (now - lastRun < 600) return;
            lastRun = now;
            if (Array.isArray(rules) && rules.length > 0) runProceduralCosmetics(rules);
            runRemoveSelectors();
            if (C.scanAndCollapseAdBanners) C.scanAndCollapseAdBanners(document);
            if (isTopFrame && pendingSignificantOverlay) {
                pendingSignificantOverlay = false;
                if (C.bustInterstitialAdWalls) C.bustInterstitialAdWalls();
                if (C.runAnnoyanceKillers) C.runAnnoyanceKillers();
            }
        };

        const trigger = (significantOverlay) => {
            if (significantOverlay) pendingSignificantOverlay = true;
            if (proceduralRaf) return;
            proceduralRaf = setTimeout(() => {
                if (typeof requestIdleCallback === "function") {
                    requestIdleCallback(() => requestAnimationFrame(runSweep), { timeout: 300 });
                } else {
                    requestAnimationFrame(runSweep);
                }
            }, 220);
        };

        if (document.body) trigger(true);
        else document.addEventListener("DOMContentLoaded", () => trigger(true), { once: true });

        proceduralObserver = new MutationObserver((mutations) => {
            let sawElement = false;
            let sawContainer = false;
            for (let i = 0; i < mutations.length; i++) {
                const added = mutations[i].addedNodes;
                if (!added || added.length === 0) continue;
                for (let j = 0; j < added.length; j++) {
                    const n = added[j];
                    if (n.nodeType !== 1) continue;
                    sawElement = true;
                    const t = n.tagName;
                    if (t === "DIV" || t === "SECTION" || t === "ASIDE" || t === "DIALOG" || t === "IFRAME" || t === "SHREDDIT-AD-POST") {
                        sawContainer = true;
                        break;
                    }
                }
                if (sawContainer) break;
            }
            if (sawElement) trigger(sawContainer);
        });
        proceduralObserver.observe(document.documentElement || document, { childList: true, subtree: true });
    }

    C.isCompatOrPaused = isCompatOrPaused;
    C.dispatchScriptletConfig = dispatchScriptletConfig;
    C.ensureScriptletsLoaded = ensureScriptletsLoaded;
    C.applyCosmeticStyle = applyCosmeticStyle;
    C.applyCustomStyleRules = applyCustomStyleRules;
    C.applyRemoveSelectors = applyRemoveSelectors;
    C.runRemoveSelectors = runRemoveSelectors;
    C.setupProceduralCosmetics = setupProceduralCosmetics;
})();
