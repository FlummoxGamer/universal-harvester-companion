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

    function isShieldPaused() {
        const st = C.pageProtectState;
        return Boolean(st && (st.paused === true || (st.shieldLevel || 0) === 0));
    }

    let proceduralObserver = null;
    let proceduralRaf = 0;
    let cosmeticSheet = null;
    let activeRemoveSelectors = [];

    function dispatchScriptletConfig(cfg) {
        if (!cfg) return;
        const userPaused = cfg.paused === true;
        const antiFp = !userPaused && cfg.antiFingerprint === true;
        try {
            const payload = {
                shieldLevel: userPaused ? 0 : (cfg.shieldLevel || 0),
                paused: userPaused,
                blockPopups: userPaused ? false : (cfg.blockPopups === true),
                backgroundPlay: cfg.backgroundPlay === true,
                webrtcPolicy: userPaused ? 0 : (cfg.webrtcPolicy || 0),
                antiFingerprint: antiFp,
                fpSessionSalt: cfg.fpSessionSalt || "",
                topHost: cfg.topHost || "",
                topOriginBase: cfg.topOriginBase || "",
                scriptlets: userPaused ? [] : (Array.isArray(cfg.scriptlets) ? cfg.scriptlets : [])
            };
            const detail = typeof cloneInto === "function" ? cloneInto(payload, window) : payload;
            document.dispatchEvent(new CustomEvent("UH_APPLY_SCRIPTLET_CONFIG", { detail }));
            document.dispatchEvent(new CustomEvent("UH_FP_LIVE_UPDATE", { detail }));
            if (typeof globalThis.__uhFpOnDynamicBoot === "function") {
                globalThis.__uhFpOnDynamicBoot(payload);
            }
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

    document.addEventListener("UH_PLAYER_INTERACTION", () => {
        try {
            if (isUserPaused()) return;
            api.runtime.sendMessage({ type: "UH_PLAYER_INTERACTION" }).catch(() => {});
        } catch (_e) {}
    });

    let scriptletsInjected = false;

    function shouldLoadScriptlets(cfg) {
        if (!cfg || typeof cfg !== "object") return false;
        if (cfg.paused === true) return false;
        const shieldOn = (cfg.shieldLevel || 0) > 0;
        const fpOn = cfg.antiFingerprint === true;
        const webrtcBlock = cfg.webrtcPolicy === 3;
        const hasScriptlets = Array.isArray(cfg.scriptlets) && cfg.scriptlets.length > 0 && shieldOn;
        return shieldOn || fpOn || webrtcBlock || hasScriptlets || cfg.blockPopups === true;
    }

    function isBlankOrHiddenSubframe() {
        if (isTopFrame) return false;
        try {
            const href = window.location.href || "";
            if (href === "about:blank" || href === "about:srcdoc") return true;
            if (document.readyState !== "loading" && (window.innerWidth || 0) === 0 && (window.innerHeight || 0) === 0) return true;
        } catch (_e) {}
        return false;
    }

    function ensureScriptletsLoaded(cfg) {
        if (scriptletsInjected || !shouldLoadScriptlets(cfg) || isBlankOrHiddenSubframe()) return;
        scriptletsInjected = true;
        try {
            const hasActiveScriptlets = Array.isArray(cfg.scriptlets) && cfg.scriptlets.length > 0 && (cfg.shieldLevel || 0) > 0;
            if (document.documentElement) {
                document.documentElement.dataset.uhBoot = JSON.stringify({
                    shieldLevel: cfg.shieldLevel || 0,
                    paused: false,
                    blockPopups: cfg.blockPopups === true,
                    backgroundPlay: cfg.backgroundPlay === true,
                    webrtcPolicy: cfg.webrtcPolicy || 0,
                    antiFingerprint: cfg.antiFingerprint === true,
                    annoyances: cfg.annoyances !== false,
                    dnt: cfg.dnt === true,
                    fpSessionSalt: cfg.fpSessionSalt || "",
                    scriptlets: hasActiveScriptlets ? cfg.scriptlets : []
                });
            }
            const parent = document.head || document.documentElement;
            if (!parent) return;
            // Non-blocking ordered loader: never stalls HTML parser or external CSS downloads.
            const files = hasActiveScriptlets
                ? ["scriptlets_pruner.js", "scriptlets_extra.js", "scriptlets.js"]
                : ["scriptlets.js"];
            const loadNext = (idx) => {
                if (idx >= files.length) return;
                const s = document.createElement("script");
                s.async = true;
                s.src = api.runtime.getURL(files[idx]);
                s.onload = () => { s.remove(); loadNext(idx + 1); };
                s.onerror = () => { s.remove(); loadNext(idx + 1); };
                parent.appendChild(s);
            };
            loadNext(0);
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
                    cosmeticSheet.__uhOwnSheet = true;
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
        if (!activeRemoveSelectors.length || isShieldPaused()) return;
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
        if (!Array.isArray(rules) || rules.length === 0 || isShieldPaused()) return;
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
        if (!enabled || isShieldPaused() || isBlankOrHiddenSubframe()) return;

        let lastRun = 0;
        let initialDone = false;
        let pendingSignificantOverlay = false;
        const pendingAddedNodes = [];

        const runSweep = () => {
            proceduralRaf = 0;
            if (isShieldPaused()) return;
            const now = performance.now();
            if ((C.isUserInteracting && C.isUserInteracting()) || (C.isUserScrolling && C.isUserScrolling()) || (C.getLastUserScrollAt && (now - C.getLastUserScrollAt()) < 240)) {
                trigger(pendingSignificantOverlay);
                return;
            }
            if (now - lastRun < 600) {
                if (pendingAddedNodes.length > 0) trigger(pendingSignificantOverlay);
                return;
            }
            lastRun = now;
            if (Array.isArray(rules) && rules.length > 0) runProceduralCosmetics(rules);
            runRemoveSelectors();

            if (!initialDone) {
                initialDone = true;
                pendingAddedNodes.length = 0;
                if (C.scanAndCollapseAdBanners) C.scanAndCollapseAdBanners(document);
            } else if (pendingAddedNodes.length > 0 && C.scanAndCollapseAdBanners) {
                const batch = pendingAddedNodes.splice(0, 24);
                const sliceStart = performance.now();
                for (let i = 0; i < batch.length; i++) {
                    if ((performance.now() - sliceStart) > 3.5) break;
                    const node = batch[i];
                    if (node && node.isConnected) {
                        C.scanAndCollapseAdBanners(node);
                    }
                }
                if (pendingAddedNodes.length > 0) trigger(false);
            }

            if (isTopFrame && pendingSignificantOverlay) {
                pendingSignificantOverlay = false;
                if (C.bustInterstitialAdWalls) C.bustInterstitialAdWalls();
                if (C.runAnnoyanceKillers) C.runAnnoyanceKillers();
            }
        };

        const trigger = (significantOverlay) => {
            if (significantOverlay) pendingSignificantOverlay = true;
            if (proceduralRaf) return;
            const runDeferred = () => {
                if ((C.isUserInteracting && C.isUserInteracting()) || (C.lastScrollTs && (Date.now() - C.lastScrollTs) < 220)) {
                    proceduralRaf = setTimeout(runDeferred, 240);
                    return;
                }
                if (typeof requestIdleCallback === "function") {
                    requestIdleCallback(() => requestAnimationFrame(runSweep), { timeout: 350 });
                } else {
                    requestAnimationFrame(runSweep);
                }
            };
            proceduralRaf = setTimeout(runDeferred, 240);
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
                    if (pendingAddedNodes.length < 96) {
                        pendingAddedNodes.push(n);
                    }
                    const t = n.tagName;
                    if (t === "DIV" || t === "SECTION" || t === "ASIDE" || t === "DIALOG" || t === "IFRAME" || t === "SHREDDIT-AD-POST") {
                        sawContainer = true;
                    }
                }
            }
            if (sawElement) trigger(sawContainer);
        });
        proceduralObserver.observe(document.documentElement || document, { childList: true, subtree: true });
    }

    C.isShieldPaused = isShieldPaused;
    C.isCompatOrPaused = isShieldPaused;
    C.isBlankOrHiddenSubframe = isBlankOrHiddenSubframe;
    C.dispatchScriptletConfig = dispatchScriptletConfig;
    C.ensureScriptletsLoaded = ensureScriptletsLoaded;
    C.applyCosmeticStyle = applyCosmeticStyle;
    C.applyCustomStyleRules = applyCustomStyleRules;
    C.applyRemoveSelectors = applyRemoveSelectors;
    C.runRemoveSelectors = runRemoveSelectors;
    C.setupProceduralCosmetics = setupProceduralCosmetics;
})();
