// -----------------------------------------------------------------------------
// UH Next-Gen Web Dark Engine — Module 5: Unified Orchestrator
// Coordinates:
// - Zero-IPC <0.5ms per-origin localStorage hot cache (150KB ring buffer)
// - Instant DARK <-> AMOLED :root OKLCH variable switching (zero re-parse)
// - Native dark detector at document_idle (auto-skip in DARK, #000000 clamp in AMOLED)
// - Bounded inline style="" & light-island sweeper + Viewport Media Guard
// - Clean Light-mode restoration and theme-color status bar synchronization
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCompiler || !C.darkAst || !C.darkMedia || !C.darkHooks) return;
    if (globalThis.__uhDarkEngineLoaded) return;
    globalThis.__uhDarkEngineLoaded = true;
    globalThis.__uhDarkEngineBooted = true;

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

    const HOT_CACHE_KEY = "__uh_dk_hot_v5";
    const HOT_CACHE_MAX_CHARS = 150000; // 150 KB ring buffer per origin

    let enabled = false;
    let mode = "LIGHT"; // "LIGHT" | "DARK" | "AMOLED"
    let bypassed = false;
    let siteNativeDark = false;
    let nativeDetected = false;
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
    // Zero-IPC <0.5ms Per-Origin Hot Cache (150 KB ring buffer in localStorage)
    // -------------------------------------------------------------------------
    function readHotCache() {
        try {
            const raw = localStorage.getItem(HOT_CACHE_KEY);
            if (!raw) return null;
            const parsed = JSON.parse(raw);
            if (!parsed || parsed.v !== DC.ENGINE_VERSION) return null;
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
                    n: isNative === true,
                    c: css,
                    t: Date.now()
                });
                if (payload.length <= HOT_CACHE_MAX_CHARS + 1024) {
                    localStorage.setItem(HOT_CACHE_KEY, payload);
                }
            } catch (_e) {}
        }, 650);
    }

    function hydrateHotCacheSynchronously() {
        const hit = readHotCache();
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

    // -------------------------------------------------------------------------
    // Prepaint Flash Shield Control
    // -------------------------------------------------------------------------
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
            prepaintTimer = setTimeout(releasePrepaintShield, typeof maxMs === "number" ? maxMs : 380);
        }
    }

    // -------------------------------------------------------------------------
    // Native Dark Detector (<meta name="color-scheme"> + OKLCH root luminance)
    // -------------------------------------------------------------------------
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

    function detectNativeDarkAtIdle() {
        const html = document.documentElement;
        const body = document.body;
        if (!html || !body) return false;
        if (hasExplicitDarkMeta()) return true;

        // Temporarily disable our own style elements in the same synchronous frame
        // (zero paint happens between disable & restore) to measure true site colors.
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
            const bBg = DC.parseColorToken(getComputedStyle(body).backgroundColor);
            const hBg = DC.parseColorToken(getComputedStyle(html).backgroundColor);
            const chosenBg = (bBg && bBg[3] >= 0.45) ? bBg : ((hBg && hBg[3] >= 0.45) ? hBg : null);
            const bFg = DC.parseColorToken(getComputedStyle(body).color);

            if (chosenBg) {
                const [bgL] = DC.rgbToOklch(chosenBg[0], chosenBg[1], chosenBg[2]);
                const fgL = bFg ? DC.rgbToOklch(bFg[0], bFg[1], bFg[2])[0] : 0.9;
                if (bgL < 0.25 && fgL > 0.55) {
                    isDarkSite = true;
                }
            }
        } catch (_e) {}

        if (hadDyn) html.classList.add(ACTIVE_CLASS);
        if (hadClamp) html.classList.add(AMOLED_CLAMP_CLASS);
        for (let i = 0; i < prevDisabled.length; i++) {
            try { prevDisabled[i][0].disabled = prevDisabled[i][1]; } catch (_e) {}
        }
        return isDarkSite;
    }

    // -------------------------------------------------------------------------
    // Styles, Variables, Pipeline & Viewport Guard Wiring
    // -------------------------------------------------------------------------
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

    // Budgeted (<=3ms/slice) sweeper for inline style="" colors, light cards, and camouflaged text
    function runInlineAndSurfaceSweep() {
        inlineSweepTimer = 0;
        if (!shouldRunAst() || !document.body || astPipeline.isCircuitTripped()) return;
        if ((C.isUserScrolling && C.isUserScrolling()) || (C.isUserInteracting && C.isUserInteracting())) {
            scheduleInlineSweep(240);
            return;
        }
        const t0 = performance.now();
        const BUDGET_MS = 3.0;

        // 1. Drain newly mutated / inserted nodes
        while (pendingInlineNodes.length > 0 && (performance.now() - t0) < BUDGET_MS) {
            const node = pendingInlineNodes.shift();
            if (!node || !node.isConnected) continue;
            if (node.hasAttribute && node.hasAttribute("style")) {
                astPipeline.compileInlineStyleAttr(node);
            }
            if (node.shadowRoot) {
                DH.attachSheetToShadowRoot(node.shadowRoot, mode);
            }
            mediaGuard.scanSubtree(node);
        }

        // 2. Sweep inline style="" attributes in the document
        if ((performance.now() - t0) < BUDGET_MS) {
            try {
                const styled = document.querySelectorAll("[style]");
                const lim = Math.min(styled.length, 320);
                for (let i = 0; i < lim; i++) {
                    if ((i & 15) === 15 && (performance.now() - t0) >= BUDGET_MS) break;
                    astPipeline.compileInlineStyleAttr(styled[i]);
                }
            } catch (_e) {}
        }

        // 3. In AMOLED mode on native-dark sites, clamp dark-gray containers (#0d1117/#0f0f0f) to #000000/card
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

        // 4. Catch highlight spans & <mark> with bright backgrounds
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
            scheduleInlineSweep(180);
        }
    }

    function scheduleInlineSweep(delayMs) {
        if (inlineSweepTimer || !shouldRunAst()) return;
        inlineSweepTimer = setTimeout(() => {
            if (typeof requestIdleCallback === "function") {
                requestIdleCallback(() => runInlineAndSurfaceSweep(), { timeout: 500 });
            } else {
                runInlineAndSurfaceSweep();
            }
        }, typeof delayMs === "number" ? delayMs : 120);
    }

    function ensureObservers() {
        if (!headObserver && typeof MutationObserver === "function") {
            const headTarget = document.head || document.documentElement;
            if (headTarget) {
                headObserver = new MutationObserver((muts) => {
                    if (!shouldRunAst()) return;
                    let sawSheet = false;
                    for (let i = 0; i < muts.length; i++) {
                        const added = muts[i].addedNodes;
                        if (!added) continue;
                        for (let j = 0; j < added.length; j++) {
                            const n = added[j];
                            if (!n || n.nodeType !== 1) continue;
                            if (n.getAttribute && n.getAttribute("data-uh-dark") === "1") continue;
                            if (n.tagName === "STYLE" || (n.tagName === "LINK" && String(n.rel || "").toLowerCase().includes("stylesheet"))) {
                                sawSheet = true;
                                if (n.tagName === "LINK") {
                                    n.addEventListener("load", () => astPipeline.scheduleScan(20), { passive: true, once: true });
                                }
                            }
                        }
                    }
                    if (sawSheet) astPipeline.scheduleScan(25);
                });
                try { headObserver.observe(headTarget, { childList: true }); } catch (_e) {}
            }
        }

        if (!bodyObserver && document.body && typeof MutationObserver === "function") {
            bodyObserver = new MutationObserver((muts) => {
                if (!shouldRunAst()) return;
                let queued = false;
                for (let i = 0; i < muts.length; i++) {
                    const m = muts[i];
                    if (m.type === "attributes" && m.target && m.target.nodeType === 1) {
                        if (pendingInlineNodes.length < 160) {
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
                            if (n.getAttribute("data-uh-dark") !== "1") astPipeline.scheduleScan(30);
                            continue;
                        }
                        if (pendingInlineNodes.length < 160) {
                            pendingInlineNodes.push(n);
                            queued = true;
                        }
                    }
                }
                if (queued) scheduleInlineSweep(110);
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
            const tagged = document.querySelectorAll("[data-uh-dk-img], [data-uh-dk-bg-icon], [data-uh-dk-svg], [data-uh-dk-2d], [data-uh-dk-hi], [data-uh-dk-fg], [data-uh-dk-surface], [data-uh-dk-inl]");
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
            nativeDetected = true;
            const prevNative = siteNativeDark;
            siteNativeDark = detectNativeDarkAtIdle();
            if (siteNativeDark && mode === "DARK") {
                // Auto-skip native dark sites in Standard DARK mode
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
                armPrepaintShield(380);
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
        scheduleInlineSweep(60);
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

        // Fast Path: DARK <-> AMOLED instant :root OKLCH variable switch (zero stylesheet re-parse!)
        if (wasActive && prevMode !== mode && !siteNativeDark) {
            updateRootVariablesInstant();
            return;
        }

        // Switching native-dark site between DARK (auto-skipped) and AMOLED (#000000 clamp)
        if (wasActive && prevMode !== mode && siteNativeDark) {
            runFullEvaluation(false);
            return;
        }

        // Fresh activation (document_start or live toggle LIGHT -> DARK/AMOLED)
        DH.installPageWorldHooks({
            isActive: () => shouldRunAst(),
            onDynamicCssRule: (ruleText) => astPipeline.appendDynamicRule(ruleText),
            onShadowAttached: (sr) => {
                if (sr) mediaGuard.scanSubtree(sr);
            },
            onSpaRouteChange: () => {
                if (!isActive()) return;
                updateRootVariablesInstant();
                astPipeline.scheduleScan(40);
                if (document.body) mediaGuard.scanSubtree(document.body);
                scheduleInlineSweep(140);
                notifyThemeColorSettled();
            }
        });

        runFullEvaluation(false);
    }

    // Boot hook called synchronously by bg_privacy_sync.js dynamic document_start bootstrap
    globalThis.__uhDarkOnDynamicBoot = function (cfg) {
        if (!cfg || typeof cfg !== "object") return;
        applySmartDarkMode(cfg.forceDarkWeb === true, cfg.enhanceDark === true, cfg.darkBypassed === true, cfg.themeMode);
    };

    // If dynamic boot payload already ran just before this file executed, apply immediately (<0.5ms!)
    if (globalThis.__uhDarkBoot && typeof globalThis.__uhDarkBoot === "object") {
        const b = globalThis.__uhDarkBoot;
        applySmartDarkMode(b.forceDarkWeb === true, b.enhanceDark === true, b.darkBypassed === true, b.themeMode);
    }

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
            requestIdleCallback(idleRun, { timeout: 700 });
        } else {
            setTimeout(idleRun, 120);
        }
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
