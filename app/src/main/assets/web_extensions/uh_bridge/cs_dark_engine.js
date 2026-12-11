// -----------------------------------------------------------------------------
// UH Dynamic Web Dark Engine — Module 5: Unified Orchestrator
// Coordinates:
// - Zero-IPC static manifest boot with <0.1ms Light-mode early exit
// - Synchronized global extension storage + per-origin hot cache
// - Multi-pass native dark detector at document_idle
// - Budgeted inline style="" & light-island sweeper + Viewport Media Guard
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCompiler || !C.darkAst || !C.darkMedia || !C.darkHooks) return;
    if (globalThis.__uhDarkEngineLoaded) return;
    globalThis.__uhDarkEngineLoaded = true;
    globalThis.__uhDarkEngineBooted = true;

    const api = C.api;
    const DC = C.darkCompiler;
    const DA = C.darkAst;
    const DM = C.darkMedia;
    const DH = C.darkHooks;

    const VARS_STYLE_ID = "uh-dark-vars";
    const BASE_STYLE_ID = "uh-dark-base";
    const RULES_STYLE_ID = "uh-dark-rules";
    const DYNAMIC_STYLE_ID = "uh-dark-dynamic";
    const SITEFIX_STYLE_ID = "uh-dark-sitefix";

    const ACTIVE_CLASS = "uh-dark-dyn";
    const NATIVE_OK_CLASS = "uh-dark-native-ok";
    const AMOLED_CLAMP_CLASS = "uh-dark-amoled-clamp";
    const READY_CLASS = "uh-dark-ready";
    const PREPAINT_CLASS = "uh-dark-prepaint";
    const BYPASS_CLASS = "uh-dark-bypass";

    const GLOBAL_CFG_LS_KEY = "__uh_dk_global_v4";
    const HOT_CACHE_KEY = "__uh_dk_hot_v6";
    const HOT_CACHE_MAX_CHARS = 150000;

    let enabled = false;
    let mode = "LIGHT"; // "LIGHT" | "DARK" | "AMOLED"
    let bypassed = false;
    let siteNativeDark = false;
    let prepaintTimer = 0;
    let headObserver = null;
    let bodyObserver = null;
    let inlineSweepTimer = 0;
    let saveHotCacheTimer = 0;
    const pendingInlineNodes = [];

    const getState = () => ({ enabled, mode, bypassed, siteNativeDark });
    const isActive = () => enabled && !bypassed && (mode === "DARK" || mode === "AMOLED");
    const shouldRunAst = () => isActive() && (!siteNativeDark || mode === "AMOLED");

    function getOrCreateStyle(id) {
        let el = document.getElementById(id);
        if (!el) {
            el = document.createElement("style");
            el.id = id;
            el.setAttribute("data-uh-dark", "1");
            const parent = document.head || document.documentElement;
            if (parent) parent.appendChild(el);
        }
        return el;
    }

    function notifyThemeColorSettled() {
        if (typeof C.notifyThemeColorRefresh === "function") {
            try { C.notifyThemeColorRefresh(); } catch (_e) {}
        }
    }

    // -------------------------------------------------------------------------
    // Per-Origin Hot Cache (150 KB ring buffer keyed by mode & engine version)
    // -------------------------------------------------------------------------
    function readHotCache(activeMode) {
        try {
            const raw = localStorage.getItem(HOT_CACHE_KEY);
            if (!raw) return null;
            const parsed = JSON.parse(raw);
            if (!parsed || parsed.v !== DC.ENGINE_VERSION) return null;
            if (parsed.m && parsed.m !== activeMode) return null;
            return parsed;
        } catch (_e) {
            return null;
        }
    }

    function scheduleHotCacheSave(compiledCss, isNative) {
        if (saveHotCacheTimer) clearTimeout(saveHotCacheTimer);
        saveHotCacheTimer = setTimeout(() => {
            saveHotCacheTimer = 0;
            try {
                let css = typeof compiledCss === "string" ? compiledCss : "";
                if (css.length > HOT_CACHE_MAX_CHARS) {
                    css = css.slice(0, HOT_CACHE_MAX_CHARS);
                }
                const payload = JSON.stringify({
                    v: DC.ENGINE_VERSION,
                    m: mode,
                    n: isNative === true,
                    c: css,
                    t: Date.now()
                });
                if (payload.length <= HOT_CACHE_MAX_CHARS + 1024) {
                    localStorage.setItem(HOT_CACHE_KEY, payload);
                }
            } catch (_e) {}
        }, 550);
    }

    function hydrateHotCacheSynchronously() {
        const hit = readHotCache(mode);
        if (!hit) return false;
        if (hit.n === true) {
            siteNativeDark = true;
            if (mode === "DARK") {
                applyDocumentClasses();
                releasePrepaintShield();
                return true;
            }
        }
        if (hit.c && hit.c.length > 0) {
            const el = getOrCreateStyle(RULES_STYLE_ID);
            if (el) el.textContent = hit.c;
            releasePrepaintShield();
            return true;
        }
        return false;
    }

    function releasePrepaintShield() {
        if (prepaintTimer) { clearTimeout(prepaintTimer); prepaintTimer = 0; }
        const html = document.documentElement;
        if (html) {
            html.classList.remove(PREPAINT_CLASS);
            html.classList.add(READY_CLASS);
        }
        notifyThemeColorSettled();
    }

    function armPrepaintShield(maxMs) {
        const html = document.documentElement;
        if (!html || html.classList.contains(READY_CLASS)) return;
        html.classList.add(PREPAINT_CLASS);
        if (!prepaintTimer) {
            prepaintTimer = setTimeout(releasePrepaintShield, typeof maxMs === "number" ? maxMs : 260);
        }
    }

    function hasExplicitDarkMeta() {
        try {
            const m = document.querySelector("meta[name='color-scheme' i]");
            if (m) {
                const content = String(m.getAttribute("content") || "").toLowerCase();
                if (content.includes("dark") && !content.includes("light")) return true;
            }
            const html = document.documentElement;
            if (html) {
                const dt = (html.getAttribute("data-theme") || html.getAttribute("data-color-mode") || "").toLowerCase();
                if (dt === "dark" || dt === "night" || dt === "black") return true;
            }
        } catch (_e) {}
        return false;
    }

    function sampleNodeNativeLuminance(el) {
        try {
            const cs = getComputedStyle(el);
            const bg = DC.parseColorToken(cs.backgroundColor);
            if (!bg || bg[3] < 0.45) return null;
            const fg = DC.parseColorToken(cs.color);
            const [bgL] = DC.rgbToOklch(bg[0], bg[1], bg[2]);
            const fgL = fg ? DC.rgbToOklch(fg[0], fg[1], fg[2])[0] : 0.9;
            return { bgL, fgL };
        } catch (_e) {
            return null;
        }
    }

    function detectNativeDarkAtIdle() {
        const html = document.documentElement;
        const body = document.body;
        if (!html || !body) return false;
        if (hasExplicitDarkMeta()) return true;

        const ownIds = [VARS_STYLE_ID, BASE_STYLE_ID, RULES_STYLE_ID, DYNAMIC_STYLE_ID, SITEFIX_STYLE_ID];
        const prevDisabled = [];
        for (let i = 0; i < ownIds.length; i++) {
            const el = document.getElementById(ownIds[i]);
            if (el && el.sheet) {
                prevDisabled.push([el.sheet, el.sheet.disabled]);
                el.sheet.disabled = true;
            }
        }
        const hadDyn = html.classList.contains(ACTIVE_CLASS);
        const hadClamp = html.classList.contains(AMOLED_CLAMP_CLASS);
        html.classList.remove(ACTIVE_CLASS, AMOLED_CLAMP_CLASS);

        let isDarkSite = false;
        try {
            const bSample = sampleNodeNativeLuminance(body) || sampleNodeNativeLuminance(html);
            if (bSample) {
                isDarkSite = bSample.bgL < 0.27 && bSample.fgL > 0.52;
            } else {
                // Body transparent: sample main/root shell landmarks
                const shells = document.querySelectorAll("main, #app, #root, #__next, ytd-app, ytm-app, shreddit-app, body > div:first-child");
                let darkHits = 0;
                let lightHits = 0;
                for (let i = 0; i < shells.length && i < 4; i++) {
                    const s = sampleNodeNativeLuminance(shells[i]);
                    if (!s) continue;
                    if (s.bgL < 0.27 && s.fgL > 0.52) darkHits++;
                    else if (s.bgL > 0.60) lightHits++;
                }
                isDarkSite = darkHits > 0 && lightHits === 0;
            }
        } catch (_e) {}

        if (hadDyn) html.classList.add(ACTIVE_CLASS);
        if (hadClamp) html.classList.add(AMOLED_CLAMP_CLASS);
        for (let i = 0; i < prevDisabled.length; i++) {
            try { prevDisabled[i][0].disabled = prevDisabled[i][1]; } catch (_e) {}
        }
        return isDarkSite;
    }

    const mediaGuard = DM.createViewportMediaGuard(() => shouldRunAst());

    const astPipeline = DA.createAstPipeline({
        VARS_STYLE_ID,
        BASE_STYLE_ID,
        RULES_STYLE_ID,
        DYNAMIC_STYLE_ID,
        SITEFIX_STYLE_ID,
        getState,
        onCompiledUpdated: (fullCss) => {
            if (isActive()) scheduleHotCacheSave(fullCss, siteNativeDark);
        },
        onSheetSettled: () => {
            if (!astPipeline.hasInFlight()) releasePrepaintShield();
        },
        onCircuitTripped: () => {
            releasePrepaintShield();
        }
    });

    function updateRootVariablesInstant() {
        if (!isActive()) return;
        const varsEl = getOrCreateStyle(VARS_STYLE_ID);
        if (varsEl) varsEl.textContent = DC.buildRootVariablesCss(mode);
        const baseEl = getOrCreateStyle(BASE_STYLE_ID);
        if (baseEl) baseEl.textContent = DC.buildBaseSurfaceCss(siteNativeDark && mode === "AMOLED");
        const fixEl = getOrCreateStyle(SITEFIX_STYLE_ID);
        if (fixEl) fixEl.textContent = DM.buildPerSiteFixCss(location.hostname);
        DH.updateAllShadowRootsMode(mode);
        astPipeline.syncFilterFallbackMode(mode);
        applyDocumentClasses();
        notifyThemeColorSettled();
    }

    function applyDocumentClasses() {
        const html = document.documentElement;
        if (!html) return;
        if (!isActive()) {
            html.classList.remove(ACTIVE_CLASS, NATIVE_OK_CLASS, AMOLED_CLAMP_CLASS, PREPAINT_CLASS);
            html.classList.add(READY_CLASS, BYPASS_CLASS);
            return;
        }
        html.classList.remove(BYPASS_CLASS);
        if (siteNativeDark && mode === "DARK") {
            html.classList.remove(ACTIVE_CLASS, AMOLED_CLAMP_CLASS);
            html.classList.add(NATIVE_OK_CLASS);
            return;
        }
        html.classList.remove(NATIVE_OK_CLASS);
        html.classList.add(ACTIVE_CLASS);
        if (siteNativeDark && mode === "AMOLED") {
            html.classList.add(AMOLED_CLAMP_CLASS);
        } else {
            html.classList.remove(AMOLED_CLAMP_CLASS);
        }
    }

    function runInlineAndSurfaceSweep() {
        inlineSweepTimer = 0;
        if (!shouldRunAst() || !document.body || astPipeline.isCircuitTripped()) return;
        if ((C.isUserScrolling && C.isUserScrolling()) || (C.isUserInteracting && C.isUserInteracting())) {
            scheduleInlineSweep(220);
            return;
        }
        const t0 = performance.now();
        const BUDGET_MS = 3.5;

        while (pendingInlineNodes.length > 0 && (performance.now() - t0) < BUDGET_MS) {
            const node = pendingInlineNodes.shift();
            if (!node || !node.isConnected) continue;
            if (node.hasAttribute && (node.hasAttribute("style") || node.hasAttribute("bgcolor"))) {
                astPipeline.compileInlineStyleAttr(node);
            }
            if (node.shadowRoot) {
                DH.attachSheetToShadowRoot(node.shadowRoot, mode);
            }
            mediaGuard.scanSubtree(node);
        }

        if ((performance.now() - t0) < BUDGET_MS) {
            try {
                const styled = document.querySelectorAll("[style], [bgcolor], font[color]");
                const lim = Math.min(styled.length, 320);
                for (let i = 0; i < lim; i++) {
                    if ((i & 15) === 15 && (performance.now() - t0) >= BUDGET_MS) break;
                    astPipeline.compileInlineStyleAttr(styled[i]);
                }
            } catch (_e) {}
        }

        if (siteNativeDark && mode === "AMOLED" && (performance.now() - t0) < BUDGET_MS) {
            try {
                const blocks = document.querySelectorAll("header, nav, main, aside, footer, article, section, [role='dialog'], [role='menu'], div");
                const lim = Math.min(blocks.length, 180);
                for (let i = 0; i < lim; i++) {
                    if ((i & 15) === 15 && (performance.now() - t0) >= BUDGET_MS) break;
                    const el = blocks[i];
                    if (el.hasAttribute("data-uh-dk-surface")) continue;
                    const cs = getComputedStyle(el);
                    const bg = DC.parseColorToken(cs.backgroundColor);
                    if (!bg || bg[3] < 0.7) continue;
                    const [L, Cval] = DC.rgbToOklch(bg[0], bg[1], bg[2]);
                    if (Cval < 0.04 && L > 0.02 && L < 0.24) {
                        const isMainShell = el.parentElement === document.body || (el.clientWidth || 0) >= (window.innerWidth || 360) * 0.92;
                        el.setAttribute("data-uh-dk-surface", isMainShell ? "base" : "card");
                    }
                }
            } catch (_e) {}
        }

        if ((performance.now() - t0) < BUDGET_MS) {
            try {
                const marks = document.querySelectorAll("mark, span[style*='background'], em[style*='background']");
                const lim = Math.min(marks.length, 80);
                for (let i = 0; i < lim; i++) {
                    const el = marks[i];
                    if (el.hasAttribute("data-uh-dk-hi")) continue;
                    const bg = DC.parseColorToken(getComputedStyle(el).backgroundColor);
                    if (bg && bg[3] >= 0.35 && DC.rgbToOklch(bg[0], bg[1], bg[2])[0] > 0.65) {
                        el.setAttribute("data-uh-dk-hi", DC.classifyHighlightVariant(bg));
                    }
                }
            } catch (_e) {}
        }

        if (pendingInlineNodes.length > 0) {
            scheduleInlineSweep(160);
        }
    }

    function scheduleInlineSweep(delayMs) {
        if (inlineSweepTimer || !shouldRunAst()) return;
        inlineSweepTimer = setTimeout(() => {
            if (typeof requestIdleCallback === "function") {
                requestIdleCallback(() => runInlineAndSurfaceSweep(), { timeout: 450 });
            } else {
                runInlineAndSurfaceSweep();
            }
        }, typeof delayMs === "number" ? delayMs : 90);
    }

    function ensureObservers() {
        if (!headObserver && typeof MutationObserver === "function") {
            const headTarget = document.head || document.documentElement;
            if (headTarget) {
                headObserver = new MutationObserver((muts) => {
                    if (!shouldRunAst()) return;
                    let sawSheet = false;
                    for (let i = 0; i < muts.length; i++) {
                        const m = muts[i];
                        if (m.type === "characterData" && m.target && m.target.parentElement) {
                            const pe = m.target.parentElement;
                            if (pe.tagName === "STYLE" && pe.getAttribute("data-uh-dark") !== "1") {
                                sawSheet = true;
                            }
                            continue;
                        }
                        const added = m.addedNodes;
                        if (!added) continue;
                        for (let j = 0; j < added.length; j++) {
                            const n = added[j];
                            if (!n || n.nodeType !== 1) continue;
                            if (n.getAttribute && n.getAttribute("data-uh-dark") === "1") continue;
                            if (n.tagName === "STYLE" || (n.tagName === "LINK" && String(n.rel || "").toLowerCase().includes("stylesheet"))) {
                                sawSheet = true;
                                if (n.tagName === "LINK") {
                                    n.addEventListener("load", () => astPipeline.scheduleScan(15), { passive: true, once: true });
                                }
                            }
                        }
                    }
                    if (sawSheet) astPipeline.scheduleScan(20);
                });
                try { headObserver.observe(headTarget, { childList: true, subtree: true, characterData: true }); } catch (_e) {}
            }
        }

        if (!bodyObserver && document.body && typeof MutationObserver === "function") {
            bodyObserver = new MutationObserver((muts) => {
                if (!shouldRunAst()) return;
                let queued = false;
                for (let i = 0; i < muts.length; i++) {
                    const m = muts[i];
                    if (m.type === "attributes" && m.target && m.target.nodeType === 1) {
                        if (pendingInlineNodes.length < 180) {
                            pendingInlineNodes.push(m.target);
                            queued = true;
                        }
                        continue;
                    }
                    const added = m.addedNodes;
                    if (!added) continue;
                    for (let j = 0; j < added.length; j++) {
                        const n = added[j];
                        if (!n || n.nodeType !== 1) continue;
                        const t = n.tagName;
                        if (t === "SCRIPT" || t === "META" || t === "NOSCRIPT") continue;
                        if (t === "STYLE" || t === "LINK") {
                            if (n.getAttribute("data-uh-dark") !== "1") astPipeline.scheduleScan(20);
                            continue;
                        }
                        if (pendingInlineNodes.length < 180) {
                            pendingInlineNodes.push(n);
                            queued = true;
                        }
                    }
                }
                if (queued) scheduleInlineSweep(90);
            });
            try {
                bodyObserver.observe(document.body, {
                    childList: true,
                    subtree: true,
                    attributes: true,
                    attributeFilter: ["style"]
                });
            } catch (_e) {}
        }
    }

    function stopObservers() {
        if (headObserver) { try { headObserver.disconnect(); } catch (_e) {} headObserver = null; }
        if (bodyObserver) { try { bodyObserver.disconnect(); } catch (_e) {} bodyObserver = null; }
        if (inlineSweepTimer) { clearTimeout(inlineSweepTimer); inlineSweepTimer = 0; }
        pendingInlineNodes.length = 0;
        mediaGuard.disconnect();
    }

    function teardownAllDark() {
        stopObservers();
        astPipeline.reset();
        DH.detachAllShadowRoots();
        const ids = [VARS_STYLE_ID, BASE_STYLE_ID, RULES_STYLE_ID, DYNAMIC_STYLE_ID, SITEFIX_STYLE_ID];
        for (let i = 0; i < ids.length; i++) {
            const el = document.getElementById(ids[i]);
            if (el) el.remove();
        }
        try {
            const tagged = document.querySelectorAll("[data-uh-dk-img], [data-uh-dk-bg-icon], [data-uh-dk-svg], [data-uh-dk-2d], [data-uh-dk-hi], [data-uh-dk-fg], [data-uh-dk-surface], [data-uh-dk-inl], [data-uh-dk-bgc], [data-uh-dk-fnt]");
            for (let i = 0; i < tagged.length; i++) {
                const el = tagged[i];
                el.removeAttribute("data-uh-dk-img");
                el.removeAttribute("data-uh-dk-bg-icon");
                el.removeAttribute("data-uh-dk-svg");
                el.removeAttribute("data-uh-dk-2d");
                el.removeAttribute("data-uh-dk-hi");
                el.removeAttribute("data-uh-dk-fg");
                el.removeAttribute("data-uh-dk-surface");
                el.removeAttribute("data-uh-dk-inl");
                el.removeAttribute("data-uh-dk-bgc");
                el.removeAttribute("data-uh-dk-fnt");
            }
        } catch (_e) {}
        applyDocumentClasses();
        releasePrepaintShield();
    }

    function runFullEvaluation(isIdlePass) {
        if (!isActive()) {
            teardownAllDark();
            return;
        }

        if (isIdlePass && document.body) {
            const prevNative = siteNativeDark;
            siteNativeDark = detectNativeDarkAtIdle();
            if (siteNativeDark && mode === "DARK") {
                stopObservers();
                astPipeline.reset();
                const rEl = document.getElementById(RULES_STYLE_ID);
                if (rEl) rEl.textContent = "";
                const dEl = document.getElementById(DYNAMIC_STYLE_ID);
                if (dEl) dEl.textContent = "";
                applyDocumentClasses();
                releasePrepaintShield();
                scheduleHotCacheSave("", true);
                return;
            }
            if (prevNative !== siteNativeDark) {
                updateRootVariablesInstant();
            }
        }

        updateRootVariablesInstant();
        if (!document.body) {
            const hydrated = hydrateHotCacheSynchronously();
            astPipeline.scanAllStylesheets();
            if (!hydrated && document.readyState === "loading") {
                armPrepaintShield(260);
            } else {
                releasePrepaintShield();
            }
            ensureObservers();
            return;
        }

        astPipeline.scanAllStylesheets();
        if (!astPipeline.hasInFlight()) releasePrepaintShield();
        ensureObservers();
        mediaGuard.scanSubtree(document.body);
        scheduleInlineSweep(40);
    }

    function resolveMode(isEnabled, isEnhanceDark, explicitThemeMode) {
        if (!isEnabled) return "LIGHT";
        if (explicitThemeMode === "AMOLED" || explicitThemeMode === "DARK" || explicitThemeMode === "LIGHT") {
            return explicitThemeMode;
        }
        return isEnhanceDark ? "AMOLED" : "DARK";
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed, explicitThemeMode) {
        const nextEnabled = isEnabled === true;
        const nextBypassed = isBypassed === true;
        const nextMode = nextBypassed ? "LIGHT" : resolveMode(nextEnabled, isEnhanceDark === true, explicitThemeMode);

        const wasActive = isActive();
        const prevMode = mode;

        enabled = nextEnabled;
        bypassed = nextBypassed;
        mode = nextMode;

        if (!isActive()) {
            if (wasActive || document.getElementById(VARS_STYLE_ID)) {
                teardownAllDark();
            } else {
                applyDocumentClasses();
                releasePrepaintShield();
            }
            return;
        }

        DH.installPageWorldHooks({
            isActive: () => shouldRunAst(),
            onDynamicCssRule: (ruleText) => astPipeline.appendDynamicRule(ruleText),
            onShadowAttached: (sr) => {
                if (sr) mediaGuard.scanSubtree(sr);
            },
            onSpaRouteChange: () => {
                if (!isActive()) return;
                updateRootVariablesInstant();
                astPipeline.scheduleScan(30);
                if (document.body) mediaGuard.scanSubtree(document.body);
                scheduleInlineSweep(110);
                notifyThemeColorSettled();
            }
        });

        if (wasActive && prevMode !== mode) {
            // Re-evaluate variables and mode-parameterized sheets seamlessly (<4ms)
            runFullEvaluation(false);
            return;
        }

        runFullEvaluation(false);
    }

    function readSyncBootConfig() {
        if (globalThis.__uhDarkBoot && typeof globalThis.__uhDarkBoot === "object") {
            return globalThis.__uhDarkBoot;
        }
        try {
            const raw = localStorage.getItem(GLOBAL_CFG_LS_KEY);
            if (!raw) return null;
            const p = JSON.parse(raw);
            if (p && typeof p === "object") {
                return {
                    forceDarkWeb: p.forceDarkWeb === true,
                    enhanceDark: p.enhanceDark === true,
                    darkBypassed: p.darkBypassed === true,
                    themeMode: p.themeMode
                };
            }
        } catch (_e) {}
        return null;
    }

    function isHostInBypassList(list) {
        if (!Array.isArray(list) || list.length === 0) return false;
        const h = (location.hostname || "").toLowerCase().replace(/^www\./, "");
        if (!h) return false;
        for (let i = 0; i < list.length; i++) {
            const bh = String(list[i] || "").toLowerCase().replace(/^www\./, "");
            if (bh && (h === bh || h.endsWith("." + bh))) return true;
        }
        return false;
    }

    // Dynamic boot hook called synchronously by bg_privacy_sync.js bootstrap if injected
    globalThis.__uhDarkOnDynamicBoot = function (cfg) {
        if (!cfg || typeof cfg !== "object") return;
        applySmartDarkMode(cfg.forceDarkWeb === true, cfg.enhanceDark === true, cfg.darkBypassed === true, cfg.themeMode);
    };

    // Synchronous static-manifest boot gate (< 0.1ms Light-mode exit; instant Dark/AMOLED paint!)
    const syncBoot = readSyncBootConfig();
    if (syncBoot && syncBoot.forceDarkWeb === true && syncBoot.darkBypassed !== true) {
        applySmartDarkMode(true, syncBoot.enhanceDark === true, false, syncBoot.themeMode);
    }

    // Sub-millisecond global extension storage fallback (eliminates cold first-tab light flash)
    try {
        if (!C.pageProtectState && api.storage && api.storage.local && api.storage.local.get) {
            api.storage.local.get("__uh_dk_ext_cfg").then((res) => {
                if (C.pageProtectState) return; // Authoritative Kotlin state already arrived
                const ext = res && res.__uh_dk_ext_cfg;
                if (!ext || typeof ext !== "object") return;
                const force = ext.forceDarkWeb === true;
                const enhance = ext.enhanceDark === true;
                const isByp = isHostInBypassList(ext.darkBypassHosts);
                try {
                    localStorage.setItem(GLOBAL_CFG_LS_KEY, JSON.stringify({
                        forceDarkWeb: force,
                        enhanceDark: enhance,
                        darkBypassed: isByp,
                        themeMode: ext.themeMode
                    }));
                } catch (_e) {}
                applySmartDarkMode(force, enhance, isByp, ext.themeMode);
            }).catch(() => {});
        }
    } catch (_e) {}

    document.addEventListener("DOMContentLoaded", () => {
        if (isActive()) {
            runFullEvaluation(false);
        } else {
            releasePrepaintShield();
        }
    });

    window.addEventListener("load", () => {
        if (!isActive()) {
            releasePrepaintShield();
            return;
        }
        const idleRun = () => {
            if (isActive()) runFullEvaluation(true);
        };
        if (typeof requestIdleCallback === "function") {
            requestIdleCallback(idleRun, { timeout: 600 });
        } else {
            setTimeout(idleRun, 100);
        }
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
