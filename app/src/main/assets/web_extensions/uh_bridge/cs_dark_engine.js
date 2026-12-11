// -----------------------------------------------------------------------------
// UH Bridge Content Module 2C: Zero-Filter 120fps Instant Dark & AMOLED Host
// Coordinates unified stylesheet-aware prepaint hold + origin CSS cache,
// CSSOM remapping, and a budgeted (<=3ms/slice) Read->Write batched idle
// sweeper for light islands, Shadow DOM, camouflaged text, and dark wordmarks.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss || !C.darkDetect || !C.darkSheets || !C.darkLightSync) return;

    globalThis.__uhDarkEngineBooted = true;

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
    const TEXT_CONTRAST_SEL = "h1, h2, h3, h4, h5, h6, p, li, td, th, dt, dd, figcaption, blockquote, summary, a, div.ambox, div.mbox-text, table.ombox, table.ambox, table.tmbox, .ext-related-articles-card-detail, .ext-related-articles-card-detail h3, .ext-related-articles-card-detail a";
    const LOGO_SEL = "img[src*='wordmark' i], img[src*='logo' i], img[class*='wordmark' i], img[class*='logo' i], .mw-logo-wordmark, header img[src$='.svg' i], footer img[src$='.svg' i], nav img[src$='.svg' i]";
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
    let visitedContrast = new WeakSet();
    let visitedIslands = new WeakSet();
    const pendingSweepNodes = [];

    const getState = () => ({ enabled, enhanceDark, darkBypassed, siteMode });

    const sheetManager = C.darkSheets.createDarkSheetManager({
        BASE_STYLE_ID,
        RULES_STYLE_ID,
        LIGHT_RESET_STYLE_ID,
        ACTIVE_CLASS,
        READY_CLASS,
        getState,
        onRemoteSheetSettled: () => {
            if (enabled && !darkBypassed && !hasPendingExternalStylesheets()) {
                releasePrepaintHold();
            }
        }
    });

    function notifyThemeColorSettled() {
        if (typeof C.notifyThemeColorRefresh === "function") {
            try { C.notifyThemeColorRefresh(); } catch (_e) {}
        }
    }

    function hasPendingExternalStylesheets() {
        try {
            const links = document.querySelectorAll("link[rel~='stylesheet']");
            for (let i = 0; i < links.length; i++) {
                const lk = links[i];
                if (lk.disabled) continue;
                const media = (lk.media || "").toLowerCase();
                if (media && media.indexOf("print") !== -1 && media.indexOf("screen") === -1) continue;
                if (!lk.sheet) return true;
            }
        } catch (_e) {}
        return sheetManager.hasInFlightSheets();
    }

    function releasePrepaintHold() {
        if (prepaintTimer) { clearTimeout(prepaintTimer); prepaintTimer = 0; }
        const html = document.documentElement;
        if (html) {
            html.classList.remove(PREPAINT_CLASS);
            html.classList.add(READY_CLASS);
        }
        notifyThemeColorSettled();
    }

    function armPrepaintHoldIfLoading(maxHoldMs) {
        const html = document.documentElement;
        if (!html || html.classList.contains(READY_CLASS)) return;
        html.classList.add(PREPAINT_CLASS);
        if (!prepaintTimer) {
            prepaintTimer = setTimeout(releasePrepaintHold, typeof maxHoldMs === "number" ? maxHoldMs : 550);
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

    function resetSweepCaches() {
        sweepEpoch++;
        visitedContrast = new WeakSet();
        visitedIslands = new WeakSet();
    }

    function clearTaggedAttributes() {
        try {
            const tagged = document.querySelectorAll("[data-uh-dk-bg], [data-uh-dk-card], [data-uh-dk-fg], [data-uh-dk-hi], [data-uh-dk-logo]");
            for (let i = 0; i < tagged.length; i++) {
                const el = tagged[i];
                el.removeAttribute("data-uh-dk-bg");
                el.removeAttribute("data-uh-dk-card");
                el.removeAttribute("data-uh-dk-fg");
                el.removeAttribute("data-uh-dk-hi");
                el.removeAttribute("data-uh-dk-logo");
            }
        } catch (_e) {}
        resetSweepCaches();
    }

    function attachLinkLoadListener(node) {
        if (!node || node.nodeType !== 1) return;
        if (node.tagName === "LINK" && String(node.rel || "").toLowerCase().includes("stylesheet") && !node.__uhDkLoadBound) {
            node.__uhDkLoadBound = true;
            const onDone = () => {
                if (!enabled || darkBypassed) return;
                sheetManager.flushRulesNow();
                if (!hasPendingExternalStylesheets()) {
                    releasePrepaintHold();
                }
                scheduleIdleSweep(140, false);
            };
            node.addEventListener("load", onDone, { passive: true, once: true });
            node.addEventListener("error", onDone, { passive: true, once: true });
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

    function resolveEffectiveBgRgba(el, fallbackRgba) {
        let cur = el;
        for (let depth = 0; cur && depth < 8; depth++) {
            try {
                const bg = DC.parseColorToken(getComputedStyle(cur).backgroundColor);
                if (bg && bg[3] >= 0.45) return bg;
            } catch (_e) { break; }
            cur = cur.parentElement;
        }
        return fallbackRgba;
    }

    function hasDirectVisibleText(el) {
        if (!el || !el.childNodes) return false;
        for (let i = 0; i < el.childNodes.length; i++) {
            const cn = el.childNodes[i];
            if (cn.nodeType === 3 && cn.nodeValue && cn.nodeValue.trim().length > 0) return true;
        }
        return false;
    }

    // Read-phase helper: collects attribute writes into `writes` without mutating DOM during reads.
    function inspectHighlightAndContrast(el, palBgRgba, writes) {
        if (!el || el.nodeType !== 1 || visitedContrast.has(el)) return;
        const tag = el.tagName;
        if (tag === "IMG" || tag === "VIDEO" || tag === "CANVAS" || tag === "SVG" || tag === "IFRAME" || tag === "SCRIPT" || tag === "STYLE") return;
        visitedContrast.add(el);
        let cs;
        try { cs = getComputedStyle(el); } catch (_e) { return; }
        if (!cs || cs.display === "none" || cs.visibility === "hidden") return;

        const bg = DC.parseColorToken(cs.backgroundColor);
        const fg = DC.parseColorToken(cs.color);

        // 1. Highlight spans & <mark>: enforce dark high-contrast highlight surface
        if (tag === "MARK" || ((tag === "SPAN" || tag === "EM" || tag === "STRONG" || tag === "B") && bg && bg[3] >= 0.35 && DC.perceivedLum(bg) > 0.50)) {
            if (!el.hasAttribute("data-uh-dk-hi")) {
                writes.push([el, "data-uh-dk-hi", DC.classifyHighlightVariant(bg)]);
            }
            return;
        }

        // 2. AMOLED Search AI / native dark cards & elevated containers
        let taggedCard = false;
        if (enhanceDark && bg && bg[3] >= 0.40) {
            const hsl = DC.rgbToHsl(bg[0], bg[1], bg[2]);
            const lum = DC.perceivedLum(bg);
            const isNeutralLight = lum > 0.52 && !(hsl[1] > 0.52 && hsl[2] < 0.65);
            const isDarkGreyCard = siteMode === "native" && hsl[1] < 0.28 && hsl[2] > 0.08 && hsl[2] <= 0.30;
            if ((isNeutralLight || isDarkGreyCard) && !el.hasAttribute("data-uh-dk-card") && !el.hasAttribute("data-uh-dk-bg")) {
                const nested = el.parentElement && el.parentElement.closest("[data-uh-dk-card='1'], [data-uh-dk-bg='card']");
                writes.push([el, "data-uh-dk-card", nested ? "2" : "1"]);
                taggedCard = true;
            }
        }

        // 3. Camouflaged dark text check on dark/AMOLED surfaces (WCAG >= 4.5:1)
        if (fg && fg[3] >= 0.45 && DC.perceivedLum(fg) < 0.46 && hasDirectVisibleText(el)) {
            const effBg = taggedCard
                ? palBgRgba
                : (bg && bg[3] >= 0.45 ? bg : resolveEffectiveBgRgba(el.parentElement, palBgRgba));
            if (DC.perceivedLum(effBg) < 0.28 && DC.contrastRatio(fg, effBg) < 4.5) {
                writes.push([el, "data-uh-dk-fg", tag === "A" ? "link" : "1"]);
            }
        }
    }

    function inspectDarkLogo(el, palBgRgba, writes) {
        if (!el || el.nodeType !== 1 || visitedContrast.has(el)) return;
        visitedContrast.add(el);
        if (el.hasAttribute("data-uh-dk-logo")) return;
        let cs;
        try { cs = getComputedStyle(el); } catch (_e) { return; }
        if (!cs || cs.display === "none" || cs.visibility === "hidden") return;
        if (cs.filter && cs.filter !== "none") return;

        const w = el.clientWidth || el.naturalWidth || 0;
        const h = el.clientHeight || el.naturalHeight || 0;
        if (w < 24 || h < 10 || w > 340 || h > 96) return;

        const effBg = resolveEffectiveBgRgba(el.parentElement, palBgRgba);
        if (DC.perceivedLum(effBg) >= 0.26) return;

        const src = String(el.getAttribute("src") || "").toLowerCase();
        const cls = typeof el.className === "string" ? el.className.toLowerCase() : "";
        const isWordmarkOrSvgLogo = src.indexOf("wordmark") !== -1 ||
            cls.indexOf("wordmark") !== -1 ||
            (src.indexOf(".svg") !== -1 && (src.indexOf("logo") !== -1 || cls.indexOf("logo") !== -1));
        if (isWordmarkOrSvgLogo && src.indexOf("dark") === -1 && src.indexOf("white") === -1 && src.indexOf("light") === -1) {
            writes.push([el, "data-uh-dk-logo", "1"]);
        }
    }

    function inspectLightIsland(el, vw, palBgRgba, writes) {
        if (!el || el.nodeType !== 1 || visitedIslands.has(el)) return;
        visitedIslands.add(el);
        if (el.id === "uh-reader-overlay-root" || el.hasAttribute("data-uh-dk-hi")) return;
        if (el.shadowRoot) {
            sheetManager.applyToShadowRoot(el.shadowRoot, enhanceDark, siteMode);
        }
        let cs;
        try { cs = getComputedStyle(el); } catch (_e) { return; }
        if (!cs || cs.display === "none" || cs.visibility === "hidden") return;

        let taggedIsland = false;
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
                        writes.push([el, ISLAND_BG_ATTR, "elevated"]);
                    } else if (!isOverlayOrWidget && lum >= 0.92 && hsl[1] < 0.14 &&
                        (el.parentElement === document.body || (el.clientWidth || 0) >= vw * 0.88)) {
                        writes.push([el, ISLAND_BG_ATTR, "canvas"]);
                    } else {
                        writes.push([el, ISLAND_BG_ATTR, "card"]);
                    }
                    taggedIsland = true;
                }
            }
        }

        const fg = DC.parseColorToken(cs.color);
        if (fg && fg[3] >= 0.45 && DC.perceivedLum(fg) < 0.46) {
            const hasForcedDarkBg = taggedIsland || el.hasAttribute(ISLAND_BG_ATTR) ||
                (el.parentElement && el.parentElement.closest("[data-uh-dk-bg], [data-uh-dk-card]"));
            if (hasForcedDarkBg || !bg || bg[3] < 0.35 || DC.perceivedLum(bg) < 0.28) {
                if (DC.contrastRatio(fg, palBgRgba) < 4.5) {
                    writes.push([el, "data-uh-dk-fg", el.tagName === "A" ? "link" : "1"]);
                }
            }
        }
    }

    function commitBatchedWrites(writes) {
        for (let i = 0; i < writes.length; i++) {
            const w = writes[i];
            try { w[0].setAttribute(w[1], w[2]); } catch (_e) {}
        }
    }

    function runIdleVisualSweep(fullScan) {
        idleSweepHandle = 0;
        if (!enabled || darkBypassed || !document.body) return;
        if ((C.isUserInteracting && C.isUserInteracting()) || (C.isUserScrolling && C.isUserScrolling())) {
            scheduleIdleSweep(260, fullScan);
            return;
        }

        const start = performance.now();
        const BUDGET_MS = 3.0;
        const vw = window.innerWidth || 360;
        const pal = DC.getThemePalette(enhanceDark);
        const palBgRgba = DC.parseColorToken(enhanceDark ? pal.cardHex : pal.bgHex) || [18, 20, 24, 1];
        const writes = [];

        // Pass 1: Process queued dynamic container insertions (dropdowns, collapsibles, AI cards)
        while (pendingSweepNodes.length > 0 && (performance.now() - start) < BUDGET_MS) {
            const root = pendingSweepNodes.shift();
            if (!root || !root.isConnected) continue;
            inspectHighlightAndContrast(root, palBgRgba, writes);
            if (siteMode === "cssom") inspectLightIsland(root, vw, palBgRgba, writes);
            try {
                const hiKids = root.querySelectorAll(HIGHLIGHT_AND_AI_SEL);
                for (let i = 0; i < hiKids.length && i < 40; i++) {
                    if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                    inspectHighlightAndContrast(hiKids[i], palBgRgba, writes);
                }
                if ((performance.now() - start) < BUDGET_MS) {
                    const txtKids = root.querySelectorAll(TEXT_CONTRAST_SEL);
                    for (let i = 0; i < txtKids.length && i < 60; i++) {
                        if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                        inspectHighlightAndContrast(txtKids[i], palBgRgba, writes);
                    }
                }
                if (siteMode === "cssom" && (performance.now() - start) < BUDGET_MS) {
                    const kids = root.querySelectorAll(ISLAND_CONTAINER_SEL);
                    for (let i = 0; i < kids.length && i < 60; i++) {
                        if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                        inspectLightIsland(kids[i], vw, palBgRgba, writes);
                    }
                }
            } catch (_e) {}
        }

        // Pass 2: Full document sweep for highlights, dark wordmarks, camouflaged text, and light islands
        if (fullScan && (performance.now() - start) < BUDGET_MS) {
            try {
                const logos = document.querySelectorAll(LOGO_SEL);
                for (let i = 0; i < logos.length && i < 16; i++) {
                    inspectDarkLogo(logos[i], palBgRgba, writes);
                }
            } catch (_e) {}

            try {
                const hiNodes = document.querySelectorAll(HIGHLIGHT_AND_AI_SEL);
                for (let i = 0; i < hiNodes.length && i < 120; i++) {
                    if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                    inspectHighlightAndContrast(hiNodes[i], palBgRgba, writes);
                }
            } catch (_e) {}

            if ((performance.now() - start) < BUDGET_MS) {
                try {
                    const textNodes = document.querySelectorAll(TEXT_CONTRAST_SEL);
                    const limit = Math.min(textNodes.length, 220);
                    for (let i = 0; i < limit; i++) {
                        if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                        inspectHighlightAndContrast(textNodes[i], palBgRgba, writes);
                    }
                } catch (_e) {}
            }

            if (siteMode === "cssom" && (performance.now() - start) < BUDGET_MS) {
                try {
                    const containers = document.querySelectorAll(ISLAND_CONTAINER_SEL);
                    const limit = Math.min(containers.length, 280);
                    for (let i = 0; i < limit; i++) {
                        if ((i & 7) === 7 && (performance.now() - start) >= BUDGET_MS) break;
                        inspectLightIsland(containers[i], vw, palBgRgba, writes);
                    }
                } catch (_e) {}
            }
        }

        if (writes.length > 0) {
            commitBatchedWrites(writes);
        }

        if (pendingSweepNodes.length > 0) {
            scheduleIdleSweep(180, false);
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
        notifyThemeColorSettled();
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
            if (hint === "native" || DD.hasExplicitDarkMeta()) {
                siteMode = "native";
            } else {
                siteMode = "cssom";
            }
            syncHtmlClasses();
            sheetManager.ensureBaseStyle();
            if (siteMode === "cssom" || enhanceDark) {
                const hydrated = sheetManager.hydrateCachedOriginCss(getState());
                const flushed = sheetManager.flushRulesNow();
                if ((hydrated || flushed) && !hasPendingExternalStylesheets()) {
                    releasePrepaintHold();
                } else {
                    armPrepaintHoldIfLoading(550);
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
        if (prevMode !== siteMode) resetSweepCaches();
        DD.saveOriginHint(isNative);
        syncHtmlClasses();
        sheetManager.ensureBaseStyle();

        if (siteMode === "native" && !enhanceDark) {
            if (headObserver) { try { headObserver.disconnect(); } catch (_e) {} headObserver = null; }
            ensureBodyDynamicObserver();
            scheduleIdleSweep(120, true);
            notifyThemeColorSettled();
            return;
        }

        try {
            const links = document.querySelectorAll("link[rel~='stylesheet']");
            for (let i = 0; i < links.length; i++) attachLinkLoadListener(links[i]);
        } catch (_e) {}

        const hydrated = sheetManager.hydrateCachedOriginCss(getState());
        const flushed = sheetManager.flushRulesNow();
        if (document.readyState === "loading" && !hydrated && !flushed && hasPendingExternalStylesheets()) {
            armPrepaintHoldIfLoading(550);
        } else {
            releasePrepaintHold();
        }
        ensureHeadSheetObserver();
        ensureBodyDynamicObserver();
        scheduleIdleSweep(120, true);
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed) {
        const wasDarkActive = (enabled && !darkBypassed) || bootedFromSyncConfig;
        const modeChanged = enabled !== (isEnabled === true) || enhanceDark !== (isEnhanceDark === true);
        enabled = isEnabled === true;
        enhanceDark = isEnhanceDark === true;
        darkBypassed = isBypassed === true;

        if (modeChanged) {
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
            }, 220),
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body) {
                    if (siteMode !== "native" || enhanceDark) sheetManager.flushRulesNow();
                    resetSweepCaches();
                    scheduleIdleSweep(40, true);
                    notifyThemeColorSettled();
                }
            }, 720),
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body) {
                    resetSweepCaches();
                    scheduleIdleSweep(40, true);
                }
            }, 1600)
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
            resetSweepCaches();
            scheduleIdleSweep(100, true);
        } else {
            releasePrepaintHold();
        }
    });

    window.addEventListener("pageshow", () => {
        if (enabled && !darkBypassed) evaluateAndApply();
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
