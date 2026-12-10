// -----------------------------------------------------------------------------
// UH Bridge Content Module 2C: Slim Dynamic Dark Engine Host
// Coordinates zero-flash dynamic CSS registration handoff, 700ms-capped dark
// shell hold until DOM + initial stylesheets transform, and MutationObserver.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss || !C.darkDom || !C.darkDetect || !C.darkSheets || !C.darkLightSync) return;

    const api = C.api;
    const DC = C.darkCss;
    const DD = C.darkDetect;
    const LS = C.darkLightSync;

    const BASE_STYLE_ID = "uh-dyn-dark-base";
    const RULES_STYLE_ID = "uh-dyn-dark-rules";
    const LIGHT_RESET_STYLE_ID = "uh-dark-light-reset";
    const ACTIVE_CLASS = "uh-dark-dyn";
    const CURTAIN_CLASS = "uh-dark-curtain";
    const READY_CLASS = "uh-dark-ready";
    const BYPASS_CLASS = "uh-dark-bypass";
    const PRESERVE_ATTR = "data-uh-dk-media";
    const ISLAND_BG_ATTR = "data-uh-dk-bg";
    const ISLAND_FG_ATTR = "data-uh-dk-fg";
    const ISLAND_BD_ATTR = "data-uh-dk-bd";
    const SVG_ATTR = "data-uh-dk-svg";
    const PROCESSED_SHEET_PROP = "__uhDarkProcessedSig";
    const SHELL_HOLD_MAX_CAP_MS = 320;

    let enabled = false;
    let enhanceDark = false;
    let darkBypassed = false;
    let siteMode = "pending";
    let domReadySeen = document.readyState !== "loading";
    let mutationObserver = null;
    let stylesheetScanTimer = null;
    let domSweepTimer = null;
    let scrollDarkTimer = null;
    let scrollDarkBound = false;
    let darkIntersectionObserver = null;
    let curtainFailSafeTimer = null;
    let verifyTimers = [];
    const pendingSweepRoots = new Set();
    const observedIntersectRoots = new WeakSet();

    const getState = () => ({ enabled, enhanceDark, darkBypassed, siteMode });
    const getThemePalette = () => DC.getThemePalette(enhanceDark);

    const domSweeper = C.darkDom.createDarkDomSweeper({
        getState,
        getThemePalette,
        parseColorToken: (str) => DC.parseColorToken(str),
        perceivedLum: (rgba) => DC.perceivedLum(rgba),
        contrastRatio: (fg, bg) => DC.contrastRatio(fg, bg),
        liftTextToMinContrast: (fg, bg, minRatio) => DC.liftTextToMinContrast(fg, bg, minRatio),
        resolveEffectiveBgRgba: (el) => DC.resolveEffectiveBgRgba(el, getThemePalette().bgHex),
        rgbToHsl: (r, g, b) => DC.rgbToHsl(r, g, b),
        remapRgba: (rgba, role) => DC.remapRgba(rgba, role, enhanceDark, siteMode),
        rewriteColorsInValue: (val, role) => DC.rewriteColorsInValue(val, role, enhanceDark, siteMode),
        processCssRuleList: (rules, outCssParts) => DC.processCssRuleList(rules, outCssParts, enhanceDark, siteMode, ACTIVE_CLASS),
        PRESERVE_ATTR, ISLAND_BG_ATTR, ISLAND_FG_ATTR, ISLAND_BD_ATTR, SVG_ATTR
    });

    const sheetManager = C.darkSheets.createDarkSheetManager({
        BASE_STYLE_ID, RULES_STYLE_ID, LIGHT_RESET_STYLE_ID, ACTIVE_CLASS, CURTAIN_CLASS, READY_CLASS,
        PRESERVE_ATTR, PROCESSED_SHEET_PROP, getState,
        onAllSheetsSettled: () => { if (domReadySeen) revealDarkShellNow(); }
    });

    function revealDarkShellNow() {
        if (curtainFailSafeTimer) {
            clearTimeout(curtainFailSafeTimer);
            curtainFailSafeTimer = null;
        }
        sheetManager.flushRulesNow();
        const html = document.documentElement;
        if (html) {
            html.classList.remove(CURTAIN_CLASS);
            html.classList.add(READY_CLASS);
        }
    }

    function armDarkShellHold() {
        if (!C.isTopFrame) return;
        const html = document.documentElement;
        if (!html || !enabled || darkBypassed) return;
        html.classList.remove(READY_CLASS);
        if (!html.classList.contains(CURTAIN_CLASS)) html.classList.add(CURTAIN_CLASS);
        if (curtainFailSafeTimer) clearTimeout(curtainFailSafeTimer);
        curtainFailSafeTimer = setTimeout(() => {
            curtainFailSafeTimer = null;
            if (enabled && !darkBypassed && document.body) {
                sheetManager.analyzeAllStylesheets();
                domSweeper.sweepVisibleOnly();
            }
            revealDarkShellNow();
        }, SHELL_HOLD_MAX_CAP_MS);
    }

    function scheduleStylesheetScan() {
        if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
        if (stylesheetScanTimer) return;
        stylesheetScanTimer = setTimeout(() => {
            stylesheetScanTimer = null;
            sheetManager.analyzeAllStylesheets();
        }, 12);
    }

    function scheduleDomSweep(target) {
        if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
        if (target && target !== document.body && target.nodeType === 1) pendingSweepRoots.add(target);
        if (domSweepTimer) return;
        domSweepTimer = setTimeout(() => {
            domSweepTimer = null;
            if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) {
                pendingSweepRoots.clear();
                return;
            }
            if (typeof C.isUserScrolling === "function" && C.isUserScrolling()) {
                scheduleDomSweep(null);
                return;
            }
            const run = () => {
                if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
                if (pendingSweepRoots.size > 0 && pendingSweepRoots.size <= 16) {
                    const roots = Array.from(pendingSweepRoots);
                    pendingSweepRoots.clear();
                    for (let i = 0; i < roots.length; i++) {
                        if (roots[i] && roots[i].isConnected) domSweeper.sweepDomLightIslands(roots[i]);
                    }
                } else {
                    pendingSweepRoots.clear();
                    domSweeper.sweepDomLightIslands(document.body);
                }
            };
            if (typeof requestIdleCallback === "function") requestIdleCallback(run, { timeout: 90 });
            else requestAnimationFrame(run);
        }, 60);
    }

    function observeDarkRoot(el) {
        if (!darkIntersectionObserver || !el || el.nodeType !== 1 || observedIntersectRoots.has(el)) return;
        observedIntersectRoots.add(el);
        try { darkIntersectionObserver.observe(el); } catch (_e) {}
    }

    function onDarkScrollSettle() {
        if (!enabled || darkBypassed) return;
        if (scrollDarkTimer) clearTimeout(scrollDarkTimer);
        scrollDarkTimer = setTimeout(() => {
            scrollDarkTimer = null;
            if (!enabled || darkBypassed || !document.body) return;
            const run = () => { if (enabled && !darkBypassed) domSweeper.sweepVisibleOnly(); };
            if (typeof requestIdleCallback === "function") requestIdleCallback(run, { timeout: 200 });
            else requestAnimationFrame(run);
        }, 420);
    }

    function stopObservers() {
        domSweeper.cancelChunkSweep();
        pendingSweepRoots.clear();
        if (mutationObserver) { try { mutationObserver.disconnect(); } catch (_e) {} mutationObserver = null; }
        if (darkIntersectionObserver) { try { darkIntersectionObserver.disconnect(); } catch (_e) {} darkIntersectionObserver = null; }
        if (stylesheetScanTimer) { clearTimeout(stylesheetScanTimer); stylesheetScanTimer = null; }
        if (domSweepTimer) { clearTimeout(domSweepTimer); domSweepTimer = null; }
        if (scrollDarkTimer) { clearTimeout(scrollDarkTimer); scrollDarkTimer = null; }
        if (scrollDarkBound) {
            try { window.removeEventListener("scroll", onDarkScrollSettle, true); } catch (_e) {}
            scrollDarkBound = false;
        }
        if (curtainFailSafeTimer) { clearTimeout(curtainFailSafeTimer); curtainFailSafeTimer = null; }
        LS.cancelLightResetCheck();
        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [];
    }

    function clearAllDarkArtifacts(applyLightReset) {
        stopObservers();
        domSweeper.resetElementDarkCacheAttributes();
        sheetManager.removeStyleElements();
        const html = document.documentElement;
        if (html) {
            html.classList.remove(ACTIVE_CLASS);
            html.classList.remove(CURTAIN_CLASS);
            html.classList.add(READY_CLASS);
            html.classList.add(BYPASS_CLASS);
            if (applyLightReset) {
                html.style.setProperty("color-scheme", "light");
                sheetManager.ensureLightResetStyle();
            }
        }
    }

    function startObservers() {
        stopObservers();
        if (!enabled || darkBypassed || !document.documentElement) return;
        if (siteMode === "native" && !enhanceDark) return;
        try {
            if (typeof IntersectionObserver === "function") {
                darkIntersectionObserver = new IntersectionObserver((entries) => {
                    if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
                    let found = false;
                    for (let i = 0; i < entries.length; i++) {
                        if (!entries[i].isIntersecting) continue;
                        const tgt = entries[i].target;
                        darkIntersectionObserver.unobserve(tgt);
                        if (tgt && tgt.isConnected) { pendingSweepRoots.add(tgt); found = true; }
                    }
                    if (found) scheduleDomSweep(null);
                }, { rootMargin: "220px 0px" });
            }

            mutationObserver = new MutationObserver((mutations) => {
                if (!enabled || darkBypassed || domSweeper.isSelfMutating() || (siteMode === "native" && !enhanceDark)) return;
                let addedStyles = false, addedDom = false;
                for (let i = 0; i < mutations.length; i++) {
                    const added = mutations[i].addedNodes;
                    if (!added || added.length === 0) continue;
                    for (let j = 0; j < added.length; j++) {
                        const n = added[j];
                        if (n.nodeType !== 1 || n.id === BASE_STYLE_ID || n.id === RULES_STYLE_ID || n.id === "uh-reader-overlay-root") continue;
                        const t = n.tagName ? n.tagName.toLowerCase() : "";
                        if (t === "style" || t === "link") addedStyles = true;
                        else if (t !== "script" && t !== "meta" && t !== "noscript" && t !== "img" && t !== "source") {
                            if (darkIntersectionObserver) observeDarkRoot(n);
                            else { addedDom = true; pendingSweepRoots.add(n); }
                        }
                    }
                }
                if (addedStyles) scheduleStylesheetScan();
                if (addedDom) scheduleDomSweep(null);
            });
            mutationObserver.observe(document.documentElement, { childList: true, subtree: true });
            window.addEventListener("scroll", onDarkScrollSettle, { passive: true, capture: true });
            scrollDarkBound = true;
        } catch (_e) {}
    }

    function evaluateAndApply(allowReveal) {
        const html = document.documentElement;
        if (!html) return;

        if (!enabled || darkBypassed) {
            clearAllDarkArtifacts(false);
            return;
        }

        sheetManager.removeLightResetStyle();
        if (html.style.getPropertyValue("color-scheme") === "light") html.style.removeProperty("color-scheme");
        html.classList.remove(BYPASS_CLASS);
        html.classList.add(ACTIVE_CLASS);

        if (!document.body) {
            siteMode = DD.readOriginHint();
            if (siteMode !== "native" || enhanceDark) armDarkShellHold();
            sheetManager.ensureBaseStyle(true);
            return;
        }

        const isNative = DD.detectNativeDarkWithoutFlash(BASE_STYLE_ID, RULES_STYLE_ID, ISLAND_BG_ATTR);
        siteMode = isNative ? "native" : "dynamic";
        DD.saveOriginHint(isNative);
        sheetManager.ensureBaseStyle(false);

        if (isNative && !enhanceDark) {
            const rulesEl = document.getElementById(RULES_STYLE_ID);
            if (rulesEl) rulesEl.textContent = "";
            revealDarkShellNow();
            stopObservers();
            return;
        }

        sheetManager.analyzeAllStylesheets();
        domSweeper.sweepVisibleOnly();

        if (allowReveal && domReadySeen && !sheetManager.hasInFlightSheets() && !sheetManager.hasPendingLinkStylesheets()) {
            revealDarkShellNow();
        }
        domSweeper.sweepDomLightIslands(document.body);
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed) {
        const wasDarkActive = (enabled && !darkBypassed) || bootedFromLocalCache;
        const amoledChanged = enhanceDark !== (isEnhanceDark === true);
        enabled = isEnabled === true;
        enhanceDark = isEnhanceDark === true;
        darkBypassed = isBypassed === true;

        DD.saveBootDarkConfig(enabled, enhanceDark, darkBypassed);

        if (!enabled || darkBypassed) {
            bootedFromLocalCache = false;
            clearAllDarkArtifacts(wasDarkActive);
            if (wasDarkActive) {
                LS.scheduleUniversalLightVerifyAndReload(() => enabled && !darkBypassed, () => DD.hasExplicitDarkMeta());
            }
            return;
        }

        LS.cancelLightResetCheck();
        sheetManager.removeLightResetStyle();
        if (amoledChanged) domSweeper.resetElementDarkCacheAttributes();
        sheetManager.resetChunks();

        if (!domReadySeen && !DD.hasExplicitDarkMeta()) armDarkShellHold();
        evaluateAndApply(domReadySeen);
        startObservers();

        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [
            setTimeout(() => {
                if (enabled && !darkBypassed) {
                    evaluateAndApply(domReadySeen);
                    if (siteMode !== "native" || enhanceDark) sheetManager.analyzeAllStylesheets();
                    domSweeper.sweepVisibleOnly();
                }
            }, 90),
            setTimeout(() => {
                if (enabled && !darkBypassed) {
                    evaluateAndApply(true);
                    if (siteMode !== "native" || enhanceDark) sheetManager.analyzeAllStylesheets();
                    revealDarkShellNow();
                    domSweeper.sweepVisibleOnly();
                }
            }, SHELL_HOLD_MAX_CAP_MS)
        ];
    }

    let bootedFromLocalCache = false;
    try {
        const bootCfg = DD.readBootDarkConfig();
        if (bootCfg && bootCfg.forceDarkWeb === true && bootCfg.darkBypassed !== true) {
            bootedFromLocalCache = true;
            enabled = true;
            enhanceDark = bootCfg.enhanceDark === true;
            darkBypassed = false;
            siteMode = DD.readOriginHint();
            if (document.documentElement) {
                document.documentElement.classList.add(ACTIVE_CLASS);
                if (siteMode !== "native" || enhanceDark) armDarkShellHold();
                else revealDarkShellNow();
                sheetManager.ensureBaseStyle(true);
                startObservers();
            }
        }
    } catch (_e) {}

    if (!bootedFromLocalCache && api && api.storage && api.storage.local && api.storage.local.get) {
        try {
            api.storage.local.get("__uh_dk_ext_cfg").then((res) => {
                if (enabled || darkBypassed) return;
                const cfg = res && res.__uh_dk_ext_cfg;
                if (!cfg || cfg.forceDarkWeb !== true) {
                    if (document.documentElement) document.documentElement.classList.add(READY_CLASS);
                    return;
                }
                if (LS.isHostInBypassList(cfg.darkBypassHosts)) {
                    darkBypassed = true;
                    if (document.documentElement) {
                        document.documentElement.classList.add(BYPASS_CLASS);
                        document.documentElement.classList.add(READY_CLASS);
                    }
                    return;
                }
                if (!document.body) {
                    enabled = true;
                    enhanceDark = cfg.enhanceDark === true;
                    darkBypassed = false;
                    DD.saveBootDarkConfig(true, enhanceDark, false);
                    siteMode = DD.readOriginHint();
                    if (document.documentElement) {
                        document.documentElement.classList.add(ACTIVE_CLASS);
                        if (siteMode !== "native" || enhanceDark) armDarkShellHold();
                    }
                    sheetManager.ensureBaseStyle(true);
                    startObservers();
                    return;
                }
                applySmartDarkMode(true, cfg.enhanceDark === true, false);
            }).catch(() => {});
        } catch (_e) {}
    }

    LS.bindVisibilitySync(getState, applySmartDarkMode);

    document.addEventListener("DOMContentLoaded", () => {
        domReadySeen = true;
        if (enabled && !darkBypassed) {
            evaluateAndApply(true);
            if (!sheetManager.hasInFlightSheets()) revealDarkShellNow();
        } else if (document.documentElement) {
            document.documentElement.classList.add(READY_CLASS);
        }
    });

    window.addEventListener("load", () => {
        domReadySeen = true;
        if (enabled && !darkBypassed) {
            evaluateAndApply(true);
            if (siteMode !== "native" || enhanceDark) sheetManager.analyzeAllStylesheets();
            revealDarkShellNow();
            domSweeper.sweepVisibleOnly();
        } else if (document.documentElement) {
            document.documentElement.classList.add(READY_CLASS);
        }
    });

    window.addEventListener("pageshow", (ev) => {
        domReadySeen = true;
        if (enabled && !darkBypassed) {
            if (ev && ev.persisted) {
                domSweeper.resetElementDarkCacheAttributes();
                startObservers();
            }
            evaluateAndApply(true);
            if (siteMode !== "native" || enhanceDark) sheetManager.analyzeAllStylesheets();
            revealDarkShellNow();
            domSweeper.sweepVisibleOnly();
        }
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
