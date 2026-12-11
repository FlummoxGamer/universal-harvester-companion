// -----------------------------------------------------------------------------
// UH Bridge Content Module 2C: Zero-Filter 120fps Instant Dark & AMOLED Host
// Coordinates synchronous Frame-0 prepaint hold + origin CSS cache hydration,
// CSSOM remapping, and a budgeted (<=3ms/slice) interaction-paused idle sweeper
// for light islands, Shadow DOM roots, Search AI cards, and WCAG highlights.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss || !C.darkDetect || !C.darkSheets || !C.darkLightSync) return;

    const api = C.api;
    const DC = C.darkCss;
    const DD = C.darkDetect;
    const LS = C.darkLightSync;

    const BASE_STYLE_ID = "uh-dyn-dark-base";
    const RULES_STYLE_ID = "uh-dyn-dark-rules";
    const LIGHT_RESET_STYLE_ID = "uh-dark-light-reset";
    const ACTIVE_CLASS = "uh-dark-dyn";
    const NATIVE_OK_CLASS = "uh-dark-native-ok";
    const READY_CLASS = "uh-dark-ready";
    const PREPAINT_CLASS = "uh-dark-prepaint";
    const BYPASS_CLASS = "uh-dark-bypass";
    const ISLAND_BG_ATTR = "data-uh-dk-bg";

    const HIGHLIGHT_AND_AI_SEL = "mark, [data-attrid], [data-hveid], [role='region'], [role='complementary'], [role='dialog'], [role='listbox'], [role='menu'], details, summary, span[style*='background'], div[style*='background']";
    const ISLAND_CONTAINER_SEL = "div, section, article, main, aside, header, footer, nav, form, ul, li, table, thead, tbody, tr, td, th, details, summary, button, [role='dialog'], [role='listbox'], [role='menu'], [role='tabpanel']";

    let enabled = false;
    let enhanceDark = false;
    let darkBypassed = false;
    let siteMode = "pending";
    let bootedFromSyncConfig = false;
    let verifyTimers = [];
    let prepaintTimer = 0;
    let headObserver = null;
    let bodyObserver = null;
    let idleSweepHandle = 0;
    let idleSweepTimer = 0;
    let sweepEpoch = 0;
    const pendingSweepNodes = [];

    const getState = () => ({ enabled, enhanceDark, darkBypassed, siteMode });

    const sheetManager = C.darkSheets.createDarkSheetManager({
        BASE_STYLE_ID, RULES_STYLE_ID, LIGHT_RESET_STYLE_ID, ACTIVE_CLASS, READY_CLASS, getState
    });

    function releasePrepaintHold() {
        if (prepaintTimer) { clearTimeout(prepaintTimer); prepaintTimer = 0; }
        const html = document.documentElement;
        if (html) {
            html.classList.remove(PREPAINT_CLASS);
            html.classList.add(READY_CLASS);
        }
    }

    function armPrepaintHoldIfLoading() {
        const html = document.documentElement;
        if (!html || document.readyState !== "loading" || html.classList.contains(READY_CLASS)) return;
        html.classList.add(PREPAINT_CLASS);
        if (!prepaintTimer) {
            prepaintTimer = setTimeout(releasePrepaintHold, 165);
        }
    }

    function clearVerifyTimers() {
        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [];
    }

    function stopObserversAndSweeps() {
        if (headObserver) { try { headObserver.disconnect(); } catch (_e) {} headObserver = null; }
        if (bodyObserver) { try { bodyObserver.disconnect(); } catch (_e) {} bodyObserver = null; }
        if (idleSweepTimer) { clearTimeout(idleSweepTimer); idleSweepTimer = 0; }
        if (idleSweepHandle) {
            try {
                if (typeof cancelIdleCallback === "function") cancelIdleCallback(idleSweepHandle);
                else clearTimeout(idleSweepHandle);
            } catch (_e) {}
            idleSweepHandle = 0;
        }
        pendingSweepNodes.length = 0;
    }

    function clearTaggedAttributes() {
        try {
            const tagged = document.querySelectorAll("[data-uh-dk-bg], [data-uh-dk-card], [data-uh-dk-fg], [data-uh-dk-hi]");
            for (let i = 0; i < tagged.length; i++) {
                const el = tagged[i];
                el.removeAttribute("data-uh-dk-bg");
                el.removeAttribute("data-uh-dk-card");
                el.removeAttribute("data-uh-dk-fg");
                el.removeAttribute("data-uh-dk-hi");
                delete el.__uhDkSweepEpoch;
            }
        } catch (_e) {}
    }

    function attachLinkLoadListener(node) {
        if (!node || node.nodeType !== 1) return;
        if (node.tagName === "LINK" && String(node.rel || "").toLowerCase().includes("stylesheet") && !node.__uhDkLoadBound) {
            node.__uhDkLoadBound = true;
            node.addEventListener("load", () => {
                if (enabled && !darkBypassed) {
                    sheetManager.scheduleFlush();
                    scheduleIdleSweep(180);
                }
            }, { passive: true, once: true });
        }
    }

    function ensureHeadSheetObserver() {
        if (headObserver || !enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
        const target = document.head || document.documentElement;
        if (!target || typeof MutationObserver !== "function") return;
        headObserver = new MutationObserver((mutations) => {
            if (!enabled || darkBypassed) return;
            let sawSheet = false;
            for (let i = 0; i < mutations.length; i++) {
                const added = mutations[i].addedNodes;
                if (!added) continue;
                for (let j = 0; j < added.length; j++) {
                    const n = added[j];
                    if (!n || n.nodeType !== 1) continue;
                    const id = n.id || "";
                    if (id === BASE_STYLE_ID || id === RULES_STYLE_ID || id === LIGHT_RESET_STYLE_ID) continue;
                    if (n.tagName === "STYLE") sawSheet = true;
                    else if (n.tagName === "LINK" && String(n.rel || "").toLowerCase().includes("stylesheet")) {
                        sawSheet = true;
                        attachLinkLoadListener(n);
                    }
                }
            }
            if (sawSheet) sheetManager.scheduleFlush();
        });
        try { headObserver.observe(target, { childList: true }); } catch (_e) {}
    }

    function inspectHighlightAndContrast(el, palBgRgba) {
        if (!el || el.nodeType !== 1) return;
        const tag = el.tagName;
        if (tag === "IMG" || tag === "VIDEO" || tag === "CANVAS" || tag === "SVG" || tag === "IFRAME" || tag === "SCRIPT" || tag === "STYLE") return;
        let cs;
        try { cs = getComputedStyle(el); } catch (_e) { return; }
        if (!cs || cs.display === "none" || cs.visibility === "hidden") return;

        const bg = DC.parseColorToken(cs.backgroundColor);
        const fg = DC.parseColorToken(cs.color);

        // 1. Highlight spans & <mark>: enforce dark high-contrast highlight surface
        if (tag === "MARK" || ((tag === "SPAN" || tag === "EM" || tag === "STRONG" || tag === "B") && bg && bg[3] >= 0.35 && DC.perceivedLum(bg) > 0.50)) {
            if (!el.hasAttribute("data-uh-dk-hi")) {
                el.setAttribute("data-uh-dk-hi", DC.classifyHighlightVariant(bg));
            }
            return;
        }

        // 2. AMOLED Search AI / native dark cards & elevated containers
        if (enhanceDark && bg && bg[3] >= 0.40) {
            const hsl = DC.rgbToHsl(bg[0], bg[1], bg[2]);
            const lum = DC.perceivedLum(bg);
            const isNeutralLight = lum > 0.52 && !(hsl[1] > 0.52 && hsl[2] < 0.65);
            const isDarkGreyCard = siteMode === "native" && hsl[1] < 0.28 && hsl[2] > 0.08 && hsl[2] <= 0.30;
            if ((isNeutralLight || isDarkGreyCard) && !el.hasAttribute("data-uh-dk-card") && !el.hasAttribute("data-uh-dk-bg")) {
                const nested = el.parentElement && el.parentElement.closest("[data-uh-dk-card='1'], [data-uh-dk-bg='card']");
                el.setAttribute("data-uh-dk-card", nested ? "2" : "1");
            }
        }

        // 3. Camouflaged dark text check on dark/AMOLED surfaces (WCAG >= 4.5:1)
        if (fg && fg[3] >= 0.45 && DC.perceivedLum(fg) < 0.45) {
            const effBg = (bg && bg[3] >= 0.50 && !el.hasAttribute("data-uh-dk-card") && !el.hasAttribute("data-uh-dk-bg"))
                ? bg : palBgRgba;
            if (DC.perceivedLum(effBg) < 0.25 && DC.contrastRatio(fg, effBg) < 4.5) {
                el.setAttribute("data-uh-dk-fg", "1");
            }
        }
    }

    function inspectLightIsland(el, vw, palBgRgba) {
        if (!el || el.nodeType !== 1 || el.__uhDkSweepEpoch === sweepEpoch) return;
        el.__uhDkSweepEpoch = sweepEpoch;
        if (el.id === "uh-reader-overlay-root" || el.hasAttribute("data-uh-dk-hi")) return;
        if (el.shadowRoot) {
            sheetManager.applyToShadowRoot(el.shadowRoot, enhanceDark, siteMode);
        }
        let cs;
        try { cs = getComputedStyle(el); } catch (_e) { return; }
        if (!cs || cs.display === "none" || cs.visibility === "hidden") return;

        const bg = DC.parseColorToken(cs.backgroundColor);
        if (bg && bg[3] >= 0.35) {
            const lum = DC.perceivedLum(bg);
            if (lum > 0.54) {
                const hsl = DC.rgbToHsl(bg[0], bg[1], bg[2]);
                const isVividBrand = hsl[1] > 0.52 && hsl[2] >= 0.22 && hsl[2] <= 0.65;
                if (!isVividBrand) {
                    const tag = el.tagName;
                    const role = el.getAttribute("role") || "";
                    const isOverlayOrWidget = role === "dialog" || role === "listbox" || role === "menu" ||
                        tag === "DETAILS" || tag === "SUMMARY" || tag === "FORM" || tag === "BUTTON" ||
                        tag === "TABLE" || tag === "LI" || tag === "ARTICLE";
                    const nestedCard = el.parentElement && el.parentElement.closest("[data-uh-dk-bg='card'], [data-uh-dk-card='1']");
                    if (nestedCard) {
                        el.setAttribute(ISLAND_BG_ATTR, "elevated");
                    } else if (!isOverlayOrWidget && lum >= 0.92 && hsl[1] < 0.14 &&
                        (el.parentElement === document.body || (el.clientWidth || 0) >= vw * 0.88)) {
                        el.setAttribute(ISLAND_BG_ATTR, "canvas");
                    } else {
                        el.setAttribute(ISLAND_BG_ATTR, "card");
                    }
                }
            }
        }

        const fg = DC.parseColorToken(cs.color);
        if (fg && fg[3] >= 0.45 && DC.perceivedLum(fg) < 0.46) {
            const hasForcedDarkBg = el.hasAttribute(ISLAND_BG_ATTR) ||
                (el.parentElement && el.parentElement.closest("[data-uh-dk-bg], [data-uh-dk-card]"));
            if (hasForcedDarkBg || !bg || bg[3] < 0.35 || DC.perceivedLum(bg) < 0.28) {
                if (DC.contrastRatio(fg, palBgRgba) < 4.5) {
                    el.setAttribute("data-uh-dk-fg", "1");
                }
            }
        }
    }

    function runIdleVisualSweep(fullScan) {
        idleSweepHandle = 0;
        if (!enabled || darkBypassed || !document.body) return;
        if ((C.isUserInteracting && C.isUserInteracting()) || (C.isUserScrolling && C.isUserScrolling())) {
            scheduleIdleSweep(260);
            return;
        }

        const start = performance.now();
        const BUDGET_MS = 3.0;
        const vw = window.innerWidth || 360;
        const pal = DC.getThemePalette(enhanceDark);
        const palBgRgba = DC.parseColorToken(enhanceDark ? pal.cardHex : pal.bgHex) || [18, 20, 24, 1];

        // Pass 1: Process queued dynamic container insertions (dropdowns, collapsibles, AI cards)
        while (pendingSweepNodes.length > 0 && (performance.now() - start) < BUDGET_MS) {
            const root = pendingSweepNodes.shift();
            if (!root || !root.isConnected) continue;
            inspectHighlightAndContrast(root, palBgRgba);
            if (siteMode === "cssom") inspectLightIsland(root, vw, palBgRgba);
            try {
                const hiKids = root.querySelectorAll(HIGHLIGHT_AND_AI_SEL);
                for (let i = 0; i < hiKids.length && i < 40; i++) {
                    if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                    inspectHighlightAndContrast(hiKids[i], palBgRgba);
                }
                if (siteMode === "cssom" && (performance.now() - start) < BUDGET_MS) {
                    const kids = root.querySelectorAll(ISLAND_CONTAINER_SEL);
                    for (let i = 0; i < kids.length && i < 60; i++) {
                        if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                        inspectLightIsland(kids[i], vw, palBgRgba);
                    }
                }
            } catch (_e) {}
        }

        // Pass 2: Full document sweep for highlights, AMOLED AI cards, and cssom light islands
        if (fullScan && (performance.now() - start) < BUDGET_MS) {
            try {
                const hiNodes = document.querySelectorAll(HIGHLIGHT_AND_AI_SEL);
                for (let i = 0; i < hiNodes.length && i < 160; i++) {
                    if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                    inspectHighlightAndContrast(hiNodes[i], palBgRgba);
                }
            } catch (_e) {}

            if (siteMode === "cssom" && (performance.now() - start) < BUDGET_MS) {
                try {
                    const containers = document.querySelectorAll(ISLAND_CONTAINER_SEL);
                    const limit = Math.min(containers.length, 320);
                    for (let i = 0; i < limit; i++) {
                        if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                        inspectLightIsland(containers[i], vw, palBgRgba);
                    }
                } catch (_e) {}
            }
        }

        if (pendingSweepNodes.length > 0) {
            scheduleIdleSweep(180);
        }
    }

    function scheduleIdleSweep(delayMs, fullScan) {
        if (!enabled || darkBypassed || idleSweepTimer || idleSweepHandle) return;
        idleSweepTimer = setTimeout(() => {
            idleSweepTimer = 0;
            if (!enabled || darkBypassed) return;
            if (typeof requestIdleCallback === "function") {
                idleSweepHandle = requestIdleCallback(() => runIdleVisualSweep(fullScan === true), { timeout: 650 });
            } else {
                idleSweepHandle = setTimeout(() => runIdleVisualSweep(fullScan === true), 16);
            }
        }, typeof delayMs === "number" ? delayMs : 200);
    }

    function ensureBodyDynamicObserver() {
        if (bodyObserver || !enabled || darkBypassed || !document.body || typeof MutationObserver !== "function") return;
        bodyObserver = new MutationObserver((mutations) => {
            if (!enabled || darkBypassed) return;
            let queued = false;
            for (let i = 0; i < mutations.length; i++) {
                const added = mutations[i].addedNodes;
                if (!added) continue;
                for (let j = 0; j < added.length; j++) {
                    const n = added[j];
                    if (!n || n.nodeType !== 1) continue;
                    const t = n.tagName;
                    if (t === "SCRIPT" || t === "STYLE" || t === "LINK" || t === "META" || t === "NOSCRIPT") continue;
                    if (pendingSweepNodes.length < 120) {
                        pendingSweepNodes.push(n);
                        queued = true;
                    }
                }
            }
            if (queued) scheduleIdleSweep(220, false);
        });
        try { bodyObserver.observe(document.body, { childList: true, subtree: true }); } catch (_e) {}
    }

    function clearAllDarkArtifacts(applyLightReset) {
        clearVerifyTimers();
        stopObserversAndSweeps();
        releasePrepaintHold();
        LS.cancelLightResetCheck();
        sheetManager.removeStyleElements();
        clearTaggedAttributes();
        const html = document.documentElement;
        if (html) {
            html.classList.remove(ACTIVE_CLASS, NATIVE_OK_CLASS, PREPAINT_CLASS);
            html.classList.add(READY_CLASS, BYPASS_CLASS);
            if (applyLightReset) {
                html.style.setProperty("color-scheme", "light");
                sheetManager.ensureLightResetStyle();
            }
        }
    }

    function syncHtmlClasses() {
        const html = document.documentElement;
        if (!html) return;
        html.classList.remove(BYPASS_CLASS);
        if (siteMode === "native" && !enhanceDark) {
            html.classList.remove(ACTIVE_CLASS);
            html.classList.add(NATIVE_OK_CLASS);
            releasePrepaintHold();
            return;
        }
        html.classList.remove(NATIVE_OK_CLASS);
        html.classList.add(ACTIVE_CLASS);
    }

    function evaluateAndApply() {
        const html = document.documentElement;
        if (!html) return;

        if (!enabled || darkBypassed) {
            clearAllDarkArtifacts(false);
            return;
        }

        sheetManager.removeLightResetStyle();
        if (html.style.getPropertyValue("color-scheme") === "light") {
            html.style.removeProperty("color-scheme");
        }

        if (!document.body) {
            const hint = DD.readOriginHint();
            if (hint === "native" || DD.hasExplicitDarkMeta() || DD.hasDualColorSchemeMeta()) {
                siteMode = "native";
            } else {
                siteMode = "cssom";
            }
            syncHtmlClasses();
            sheetManager.ensureBaseStyle();
            if (siteMode === "cssom" || enhanceDark) {
                const hydrated = sheetManager.hydrateCachedOriginCss(getState());
                const flushed = sheetManager.flushRulesNow();
                if (hydrated || flushed) {
                    releasePrepaintHold();
                } else {
                    armPrepaintHoldIfLoading();
                }
                ensureHeadSheetObserver();
            } else {
                releasePrepaintHold();
            }
            return;
        }

        const isNative = DD.detectNativeDarkWithoutFlash(BASE_STYLE_ID, RULES_STYLE_ID, ISLAND_BG_ATTR);
        const prevMode = siteMode;
        siteMode = isNative ? "native" : "cssom";
        if (prevMode !== siteMode) sweepEpoch++;
        DD.saveOriginHint(isNative);
        syncHtmlClasses();
        sheetManager.ensureBaseStyle();

        if (siteMode === "native" && !enhanceDark) {
            if (headObserver) { try { headObserver.disconnect(); } catch (_e) {} headObserver = null; }
            ensureBodyDynamicObserver();
            scheduleIdleSweep(140, true);
            return;
        }

        try {
            const links = document.querySelectorAll("link[rel~='stylesheet']");
            for (let i = 0; i < links.length; i++) attachLinkLoadListener(links[i]);
        } catch (_e) {}

        sheetManager.hydrateCachedOriginCss(getState());
        sheetManager.flushRulesNow();
        releasePrepaintHold();
        ensureHeadSheetObserver();
        ensureBodyDynamicObserver();
        scheduleIdleSweep(140, true);
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed) {
        const wasDarkActive = (enabled && !darkBypassed) || bootedFromSyncConfig;
        const modeChanged = enabled !== (isEnabled === true) || enhanceDark !== (isEnhanceDark === true);
        enabled = isEnabled === true;
        enhanceDark = isEnhanceDark === true;
        darkBypassed = isBypassed === true;

        if (modeChanged) {
            sweepEpoch++;
            clearTaggedAttributes();
        }
        DD.saveBootDarkConfig(enabled, enhanceDark, darkBypassed);

        if (!enabled || darkBypassed) {
            bootedFromSyncConfig = false;
            clearAllDarkArtifacts(wasDarkActive);
            if (wasDarkActive) {
                LS.scheduleUniversalLightVerifyAndReload(() => enabled && !darkBypassed, () => DD.hasExplicitDarkMeta());
            }
            return;
        }

        LS.cancelLightResetCheck();
        sheetManager.removeLightResetStyle();
        evaluateAndApply();

        clearVerifyTimers();
        verifyTimers = [
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body) {
                    evaluateAndApply();
                    scheduleIdleSweep(60, true);
                }
            }, 180),
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body) {
                    if (siteMode !== "native" || enhanceDark) sheetManager.flushRulesNow();
                    sweepEpoch++;
                    scheduleIdleSweep(40, true);
                }
            }, 650),
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body) {
                    sweepEpoch++;
                    scheduleIdleSweep(40, true);
                }
            }, 1500)
        ];
    }

    globalThis.__uhDarkOnDynamicBoot = function (cfg) {
        if (!cfg || typeof cfg !== "object") return;
        const wantEnabled = cfg.forceDarkWeb === true;
        const wantEnhance = cfg.enhanceDark === true;
        const wantBypassed = cfg.darkBypassed === true;
        if (!bootedFromSyncConfig || enabled !== wantEnabled || enhanceDark !== wantEnhance || darkBypassed !== wantBypassed) {
            bootedFromSyncConfig = wantEnabled && !wantBypassed;
            applySmartDarkMode(wantEnabled, wantEnhance, wantBypassed);
        }
    };

    try {
        const bootCfg = DD.readBootDarkConfig();
        if (bootCfg && bootCfg.forceDarkWeb === true && bootCfg.darkBypassed !== true) {
            bootedFromSyncConfig = true;
            enabled = true;
            enhanceDark = bootCfg.enhanceDark === true;
            darkBypassed = false;
            evaluateAndApply();
        } else if (bootCfg && bootCfg.darkBypassed === true) {
            darkBypassed = true;
            releasePrepaintHold();
            if (document.documentElement) document.documentElement.classList.add(BYPASS_CLASS);
        }
    } catch (_e) {}

    if (!bootedFromSyncConfig && !darkBypassed && api && api.storage && api.storage.local && api.storage.local.get) {
        try {
            api.storage.local.get("__uh_dk_ext_cfg").then((res) => {
                if (enabled || darkBypassed) return;
                const cfg = res && res.__uh_dk_ext_cfg;
                if (!cfg || cfg.forceDarkWeb !== true) {
                    releasePrepaintHold();
                    return;
                }
                if (LS.isHostInBypassList(cfg.darkBypassHosts)) {
                    darkBypassed = true;
                    releasePrepaintHold();
                    if (document.documentElement) document.documentElement.classList.add(BYPASS_CLASS);
                    return;
                }
                applySmartDarkMode(true, cfg.enhanceDark === true, false);
            }).catch(() => { releasePrepaintHold(); });
        } catch (_e) {}
    }

    LS.bindVisibilitySync(getState, applySmartDarkMode);

    document.addEventListener("DOMContentLoaded", () => {
        if (enabled && !darkBypassed) evaluateAndApply();
        else releasePrepaintHold();
    });

    window.addEventListener("load", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
            sweepEpoch++;
            scheduleIdleSweep(120, true);
        } else {
            releasePrepaintHold();
        }
    });

    window.addEventListener("pageshow", () => {
        if (enabled && !darkBypassed) evaluateAndApply();
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
