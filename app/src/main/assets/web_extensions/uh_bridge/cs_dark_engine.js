// -----------------------------------------------------------------------------
// UH Bridge Content Module 2C: Dynamic Dark Engine Lifecycle & Stylesheet Host
// Zero-flash document_start pre-paint curtain, native dark detection, CSSOM/CORS
// orchestration, and MutationObserver lifecycle.
// Delegates color/CSS parsing to C.darkCss and DOM sweeping to C.darkDom.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss || !C.darkDom) return;

    const api = C.api;
    const DC = C.darkCss;
    const BASE_STYLE_ID = "uh-dyn-dark-base";
    const RULES_STYLE_ID = "uh-dyn-dark-rules";
    const ACTIVE_CLASS = "uh-dark-dyn";
    const CURTAIN_CLASS = "uh-dark-curtain";
    const PRESERVE_ATTR = "data-uh-dk-media";
    const ISLAND_BG_ATTR = "data-uh-dk-bg";
    const ISLAND_FG_ATTR = "data-uh-dk-fg";
    const ISLAND_BD_ATTR = "data-uh-dk-bd";
    const SVG_ATTR = "data-uh-dk-svg";
    const PROCESSED_SHEET_PROP = "__uhDarkProcessedSig";
    const GLOBAL_CFG_KEY = "__uh_dk_global_v2";
    const ORIGIN_HINT_KEY = "__uh_dk_origin_hint_v2";

    let enabled = false;
    let enhanceDark = false;
    let darkBypassed = false;
    let siteMode = "pending"; // "native" | "dynamic" | "pending"
    let mutationObserver = null;
    let stylesheetScanTimer = null;
    let domSweepTimer = null;
    let scrollDarkTimer = null;
    let scrollDarkBound = false;
    let darkIntersectionObserver = null;
    let curtainFailSafeTimer = null;
    let verifyTimers = [];
    let fetchedCssCache = new Map();
    let failedCssUrls = new Set();
    let inFlightCssUrls = new Set();
    let dynamicCssChunks = [];
    let dynamicChunkIndex = new Map();
    let rulesUpdateTimer = null;
    const pendingSweepRoots = new Set();
    const observedIntersectRoots = new WeakSet();

    const getThemePalette = () => DC.getThemePalette(enhanceDark);
    const parseColorToken = (str) => DC.parseColorToken(str);
    const perceivedLum = (rgba) => DC.perceivedLum(rgba);
    const rgbToHsl = (r, g, b) => DC.rgbToHsl(r, g, b);
    const remapRgba = (rgba, role) => DC.remapRgba(rgba, role, enhanceDark, siteMode);
    const rewriteColorsInValue = (val, role) => DC.rewriteColorsInValue(val, role, enhanceDark, siteMode);
    const processCssRuleList = (rules, outCssParts) => DC.processCssRuleList(rules, outCssParts, enhanceDark, siteMode, ACTIVE_CLASS);
    const transformRawCssText = (rawCss) => DC.transformRawCssText(rawCss, enhanceDark, siteMode, ACTIVE_CLASS);

    const domSweeper = C.darkDom.createDarkDomSweeper({
        getState: () => ({ enabled, enhanceDark, darkBypassed, siteMode }),
        getThemePalette,
        parseColorToken,
        perceivedLum,
        rgbToHsl,
        remapRgba,
        rewriteColorsInValue,
        processCssRuleList,
        PRESERVE_ATTR,
        ISLAND_BG_ATTR,
        ISLAND_FG_ATTR,
        ISLAND_BD_ATTR,
        SVG_ATTR
    });

    // -------------------------------------------------------------------------
    // Pre-paint & Base CSS Architecture (Zero White Flash)
    // -------------------------------------------------------------------------
    function readBootDarkConfig() {
        let g = null;
        try {
            const raw = localStorage.getItem(GLOBAL_CFG_KEY);
            if (raw) g = JSON.parse(raw);
        } catch (_e) {}
        if (!g) {
            try {
                const boot = sessionStorage.getItem("__uh_boot_cfg");
                if (boot) g = JSON.parse(boot);
            } catch (_e) {}
        }
        return g;
    }

    function saveOriginHint(isNative) {
        try {
            localStorage.setItem(ORIGIN_HINT_KEY, isNative ? "native" : "dynamic");
        } catch (_e) {}
    }

    function readOriginHint() {
        try {
            return localStorage.getItem(ORIGIN_HINT_KEY) || "dynamic";
        } catch (_e) {
            return "dynamic";
        }
    }

    function ensureBaseStyle(forcePrepaint) {
        const html = document.documentElement;
        if (!html) return;

        let style = document.getElementById(BASE_STYLE_ID);
        if (!style) {
            style = document.createElement("style");
            style.id = BASE_STYLE_ID;
            (document.head || html).appendChild(style);
        }

        const pal = getThemePalette();
        const isNative = siteMode === "native";
        const curtainCss = C.isTopFrame ? `
            html.${ACTIVE_CLASS}.${CURTAIN_CLASS}:not(.uh-reader-active) body {
                opacity: 0 !important;
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) body {
                transition: opacity 75ms ease-out;
            }
        ` : "";
        const surfacePrepaintCss = (C.isTopFrame && (forcePrepaint || !isNative)) ? `
            html.${ACTIVE_CLASS}:not(.uh-reader-active) main,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) [role='main'],
            html.${ACTIVE_CLASS}:not(.uh-reader-active) article,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) #main,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) #content,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) .content,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) #app,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) #root,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) #__next {
                background-color: ${pal.bgHex};
            }
        ` : "";
        const rootCss = C.isTopFrame ? `
            html.${ACTIVE_CLASS} {
                color-scheme: dark !important;
                background-color: ${pal.bgHex} !important;
            }
            html.${ACTIVE_CLASS}.uh-reader-active {
                background-color: transparent !important;
            }
            ${curtainCss}
            ${surfacePrepaintCss}
        ` : `
            html.${ACTIVE_CLASS} {
                color-scheme: dark !important;
            }
        `;

        if (isNative && !forcePrepaint) {
            if (enhanceDark) {
                style.textContent = `
                    ${rootCss}
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) {
                        scrollbar-color: #3f4654 #000000;
                    }
                    ${C.isTopFrame ? `
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) body,
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) main,
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) [role='main'],
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) #app,
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) #root,
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) #__next {
                        background-color: #000000 !important;
                    }` : ""}
                `;
            } else {
                style.textContent = `
                    ${rootCss}
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) {
                        scrollbar-color: #3f4654 ${pal.bgHex};
                    }
                `;
            }
            return;
        }

        const topBodyRule = C.isTopFrame ? `
            html.${ACTIVE_CLASS}:not(.uh-reader-active) body {
                background-color: ${pal.bgHex} !important;
                color: ${pal.fgHex};
                scrollbar-color: #3f4654 ${pal.bgHex};
            }` : `
            html.${ACTIVE_CLASS}:not(.uh-reader-active) body {
                color: ${pal.fgHex};
                scrollbar-color: #3f4654 ${pal.bgHex};
            }`;

        style.textContent = `
            ${rootCss}
            ${topBodyRule}
            html.${ACTIVE_CLASS}:not(.uh-reader-active) a {
                color: ${pal.linkHex};
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) a:visited {
                color: ${pal.linkVisitedHex};
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) input,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) textarea,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) select {
                background-color: ${pal.inputHex};
                color: ${pal.fgHex};
                border-color: ${pal.borderHex};
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) input::placeholder,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) textarea::placeholder {
                color: ${pal.fgMutedHex};
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) hr {
                border-color: ${pal.borderHex};
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) img,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) picture,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) video,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) canvas,
            html.${ACTIVE_CLASS}:not(.uh-reader-active) [${PRESERVE_ATTR}="1"] {
                filter: none !important;
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) [data-uh-dk-pseudo-b="1"]::before {
                background-color: ${pal.cardHex} !important;
                background-image: none !important;
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) [data-uh-dk-pseudo-a="1"]::after {
                background-color: ${pal.cardHex} !important;
                background-image: none !important;
            }
        `;
    }

    function ensureRulesStyleElement() {
        const html = document.documentElement;
        if (!html) return null;
        let style = document.getElementById(RULES_STYLE_ID);
        if (!style) {
            style = document.createElement("style");
            style.id = RULES_STYLE_ID;
            (document.head || html).appendChild(style);
        } else if (document.head && style.parentNode === document.head && document.head.lastElementChild !== style) {
            document.head.appendChild(style);
        }
        return style;
    }

    function flushRulesNow() {
        if (rulesUpdateTimer) {
            clearTimeout(rulesUpdateTimer);
            rulesUpdateTimer = null;
        }
        if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
        const el = ensureRulesStyleElement();
        if (!el) return;
        const joined = dynamicCssChunks.join("\n");
        if (el.textContent !== joined) {
            el.textContent = joined;
        }
    }

    function scheduleRulesFlush() {
        if (rulesUpdateTimer) return;
        rulesUpdateTimer = setTimeout(() => {
            rulesUpdateTimer = null;
            flushRulesNow();
        }, 8);
    }

    function liftDarkCurtain() {
        if (curtainFailSafeTimer) {
            clearTimeout(curtainFailSafeTimer);
            curtainFailSafeTimer = null;
        }
        flushRulesNow();
        const html = document.documentElement;
        if (html && html.classList.contains(CURTAIN_CLASS)) {
            html.classList.remove(CURTAIN_CLASS);
        }
    }

    function armDarkCurtain() {
        if (!C.isTopFrame) return;
        const html = document.documentElement;
        if (!html || !enabled || darkBypassed) return;
        if (!html.classList.contains(CURTAIN_CLASS)) {
            html.classList.add(CURTAIN_CLASS);
        }
        if (curtainFailSafeTimer) clearTimeout(curtainFailSafeTimer);
        curtainFailSafeTimer = setTimeout(() => {
            curtainFailSafeTimer = null;
            liftDarkCurtain();
        }, 160);
    }

    // Apply zero-race synchronous pre-paint dark backdrop & observers BEFORE first frame paints
    let bootedFromLocalCache = false;
    try {
        const bootCfg = readBootDarkConfig();
        if (bootCfg && bootCfg.forceDarkWeb === true && bootCfg.darkBypassed !== true) {
            bootedFromLocalCache = true;
            enabled = true;
            enhanceDark = bootCfg.enhanceDark === true;
            darkBypassed = false;
            siteMode = readOriginHint();
            if (document.documentElement) {
                document.documentElement.classList.add(ACTIVE_CLASS);
                if (siteMode !== "native" || enhanceDark) {
                    armDarkCurtain();
                }
                ensureBaseStyle(true);
                startObservers();
            }
        }
    } catch (_e) {}

    // Zero-delay first-visit fallback via extension-wide browser.storage.local (~2ms, no Kotlin IPC wait)
    if (!bootedFromLocalCache && api && api.storage && api.storage.local && api.storage.local.get) {
        try {
            api.storage.local.get("__uh_dk_ext_cfg").then((res) => {
                if (enabled || darkBypassed) return;
                const cfg = res && res.__uh_dk_ext_cfg;
                if (!cfg || cfg.forceDarkWeb !== true) return;
                const curHost = (location.hostname || "").toLowerCase().replace(/^www\./, "");
                const bypassList = Array.isArray(cfg.darkBypassHosts) ? cfg.darkBypassHosts : [];
                const isBypassed = bypassList.some((h) => {
                    const norm = String(h || "").toLowerCase().replace(/^www\./, "");
                    return norm && (curHost === norm || curHost.endsWith("." + norm));
                });
                if (isBypassed) {
                    if (document.documentElement) document.documentElement.classList.add("uh-dark-bypass");
                    return;
                }
                if (!document.body) {
                    enabled = true;
                    enhanceDark = cfg.enhanceDark === true;
                    darkBypassed = false;
                    siteMode = readOriginHint();
                    if (document.documentElement) {
                        document.documentElement.classList.add(ACTIVE_CLASS);
                        if (siteMode !== "native" || enhanceDark) armDarkCurtain();
                    }
                    ensureBaseStyle(true);
                    startObservers();
                    return;
                }
                applySmartDarkMode(true, cfg.enhanceDark === true, false);
            }).catch(() => {});
        } catch (_e) {}
    }

    // -------------------------------------------------------------------------
    // Native Dark Detection (NEVER flashes by temporarily removing dark style)
    // -------------------------------------------------------------------------
    function detectNativeDarkWithoutFlash() {
        try {
            const metas = document.querySelectorAll("meta[name='color-scheme'], meta[name='supported-color-schemes']");
            let hasExplicitDarkOnlyMeta = false;
            for (let i = 0; i < metas.length; i++) {
                const c = (metas[i].getAttribute("content") || "").toLowerCase().trim();
                if (c === "dark" || c === "only dark") {
                    hasExplicitDarkOnlyMeta = true;
                    break;
                }
            }

            let nativeDarkBgScore = 0;
            let nativeLightBgScore = 0;
            let nativeLightText = false;

            const html = document.documentElement;
            const body = document.body;
            const mainEl = document.querySelector("main, [role='main'], #app, #root, #__next");

            const rootTargets = [body, html, mainEl].filter(Boolean);
            for (let i = 0; i < rootTargets.length; i++) {
                const el = rootTargets[i];
                const rawBg = el.getAttribute("data-uh-orig-bg");
                if (rawBg) {
                    const p = parseColorToken(rawBg);
                    if (p && p[3] >= 0.35) {
                        const lum = perceivedLum(p);
                        if (lum < 0.24) nativeDarkBgScore++;
                        else if (lum > 0.55) nativeLightBgScore++;
                    }
                }
            }

            const middleContainers = document.querySelectorAll(
                "main, [role='main'], article, #main, #content, .content, .main-content, #page, .page, #app, #root, #__next, [class*='container'], [class*='wrapper'], [class*='content'], [class*='card'], body > *"
            );
            const maxMid = Math.min(middleContainers.length, 60);
            for (let i = 0; i < maxMid; i++) {
                const mid = middleContainers[i];
                if (!mid || mid.id === "uh-reader-overlay-root" || mid.hasAttribute(ISLAND_BG_ATTR)) continue;
                try {
                    const mRect = mid.getBoundingClientRect();
                    if (mRect.width < 90 || mRect.height < 36) continue;
                    const mBg = parseColorToken(getComputedStyle(mid).backgroundColor);
                    if (mBg && mBg[3] >= 0.35 && perceivedLum(mBg) >= 0.45) {
                        nativeLightBgScore += 3;
                        break;
                    }
                } catch (_e) {}
            }

            if (document.styleSheets) {
                const maxSheets = Math.min(document.styleSheets.length, 24);
                for (let sIdx = 0; sIdx < maxSheets; sIdx++) {
                    const sheet = document.styleSheets[sIdx];
                    if (!sheet || !sheet.ownerNode) continue;
                    const id = sheet.ownerNode.id || "";
                    if (id === BASE_STYLE_ID || id === RULES_STYLE_ID) continue;
                    try {
                        const rules = sheet.cssRules;
                        if (!rules) continue;
                        const maxR = Math.min(rules.length, 300);
                        for (let rIdx = 0; rIdx < maxR; rIdx++) {
                            const r = rules[rIdx];
                            if (r.type === 1 && r.selectorText) {
                                const sel = r.selectorText.trim();
                                const isRootSel = /^(html|body|:root)(\s*,\s*(html|body|:root))*$/i.test(sel);
                                const isMidSel = /^(main|article|#main|#content|\.content|\.main-content|\.page|#page|#app|#root|#__next)$/i.test(sel);
                                if (isRootSel || isMidSel) {
                                    const bgc = r.style && (r.style.backgroundColor || r.style.background);
                                    const p = parseColorToken(bgc);
                                    if (p && p[3] >= 0.35) {
                                        const lum = perceivedLum(p);
                                        if (isRootSel && lum < 0.24) nativeDarkBgScore += 2;
                                        else if (lum > 0.52) nativeLightBgScore += (isMidSel ? 3 : 2);
                                    }
                                    if (isRootSel) {
                                        const col = r.style && r.style.color;
                                        const pc = parseColorToken(col);
                                        if (pc && pc[3] >= 0.4 && perceivedLum(pc) > 0.65) {
                                            nativeLightText = true;
                                        }
                                    }
                                }
                            } else if (r.type === 4 && r.conditionText && /prefers-color-scheme\s*:\s*dark/i.test(r.conditionText)) {
                                const inner = r.cssRules;
                                if (inner) {
                                    for (let j = 0; j < Math.min(inner.length, 40); j++) {
                                        const ir = inner[j];
                                        if (ir.type === 1 && ir.selectorText && /\b(html|body|:root)\b/i.test(ir.selectorText)) {
                                            nativeDarkBgScore += 2;
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                    } catch (_e) {}
                }
            }

            if (html) {
                const dataTheme = (html.getAttribute("data-theme") || html.getAttribute("data-color-mode") || html.getAttribute("data-bs-theme") || "").toLowerCase();
                if (dataTheme === "dark" || html.hasAttribute("dark")) {
                    nativeDarkBgScore += 1;
                }
            }

            if (nativeLightBgScore > 0) return false;
            if (hasExplicitDarkOnlyMeta) return true;
            if (nativeDarkBgScore >= 2 && (nativeLightBgScore === 0 || nativeLightText)) return true;
            return false;
        } catch (_e) {
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Stylesheet Orchestration (CSSOM + CORS proxy)
    // -------------------------------------------------------------------------
    function setChunkOutput(chunkKey, cssText) {
        if (!cssText) return;
        if (dynamicChunkIndex.has(chunkKey)) {
            dynamicCssChunks[dynamicChunkIndex.get(chunkKey)] = cssText;
        } else {
            dynamicChunkIndex.set(chunkKey, dynamicCssChunks.length);
            dynamicCssChunks.push(cssText);
        }
        scheduleRulesFlush();
    }

    function fetchExternalStylesheet(href, chunkKey) {
        if (!href || failedCssUrls.has(href) || inFlightCssUrls.has(href)) return;
        if (fetchedCssCache.has(href)) {
            setChunkOutput(chunkKey, fetchedCssCache.get(href));
            return;
        }
        inFlightCssUrls.add(href);
        api.runtime.sendMessage({ type: "UH_FETCH_CSS", url: href }).then((resp) => {
            inFlightCssUrls.delete(href);
            if (!resp || !resp.ok || !resp.css) {
                failedCssUrls.add(href);
                if (inFlightCssUrls.size === 0) liftDarkCurtain();
                return;
            }
            const transformed = transformRawCssText(resp.css);
            fetchedCssCache.set(href, transformed);
            if (enabled && !darkBypassed && (siteMode !== "native" || enhanceDark)) {
                setChunkOutput(chunkKey, transformed);
            }
            if (inFlightCssUrls.size === 0) liftDarkCurtain();
        }).catch(() => {
            inFlightCssUrls.delete(href);
            failedCssUrls.add(href);
            if (inFlightCssUrls.size === 0) liftDarkCurtain();
        });
    }

    function analyzeAllStylesheets() {
        if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
        const sheets = document.styleSheets;
        if (!sheets) return;

        for (let i = 0; i < sheets.length; i++) {
            const sheet = sheets[i];
            if (!sheet) continue;
            const owner = sheet.ownerNode;
            if (owner && (owner.id === BASE_STYLE_ID || owner.id === RULES_STYLE_ID)) continue;

            const href = sheet.href || ("inline_" + i);
            const sig = href + "|" + (owner && owner.textContent ? owner.textContent.length : 0);
            if (sheet[PROCESSED_SHEET_PROP] === sig) continue;

            try {
                const rules = sheet.cssRules;
                sheet[PROCESSED_SHEET_PROP] = sig;
                const parts = [];
                processCssRuleList(rules, parts);
                if (parts.length > 0) {
                    setChunkOutput("css_" + i + "_" + href, parts.join("\n"));
                }
            } catch (_corsErr) {
                if (sheet.href && (sheet.href.startsWith("http://") || sheet.href.startsWith("https://"))) {
                    sheet[PROCESSED_SHEET_PROP] = sig;
                    fetchExternalStylesheet(sheet.href, "css_cors_" + sheet.href);
                }
            }
        }
    }

    function scheduleStylesheetScan() {
        if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
        if (stylesheetScanTimer) return;
        stylesheetScanTimer = setTimeout(() => {
            stylesheetScanTimer = null;
            analyzeAllStylesheets();
        }, 12);
    }

    function scheduleDomSweep(target) {
        if (!enabled || darkBypassed) return;
        if (target && target !== document.body && target.nodeType === 1) {
            pendingSweepRoots.add(target);
        }
        if (domSweepTimer) return;
        domSweepTimer = setTimeout(() => {
            domSweepTimer = null;
            const run = () => {
                if (!enabled || darkBypassed) return;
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
            if (typeof requestIdleCallback === "function") {
                requestIdleCallback(run, { timeout: 120 });
            } else {
                requestAnimationFrame(run);
            }
        }, 48);
    }

    function observeDarkRoot(el) {
        if (!darkIntersectionObserver || !el || el.nodeType !== 1 || observedIntersectRoots.has(el)) return;
        observedIntersectRoots.add(el);
        try { darkIntersectionObserver.observe(el); } catch (_e) {}
    }

    function onDarkScrollSettle() {
        if (!enabled || darkBypassed) return;
        if (scrollDarkTimer) clearTimeout(scrollDarkTimer);
        // Debounced post-scroll settle only: never read layout styles mid-scroll
        scrollDarkTimer = setTimeout(() => {
            scrollDarkTimer = null;
            if (!enabled || darkBypassed || !document.body) return;
            const run = () => {
                if (enabled && !darkBypassed) domSweeper.sweepVisibleOnly();
            };
            if (typeof requestIdleCallback === "function") {
                requestIdleCallback(run, { timeout: 200 });
            } else {
                requestAnimationFrame(run);
            }
        }, 420);
    }

    function clearAllDarkArtifacts() {
        liftDarkCurtain();
        stopObservers();
        domSweeper.resetElementDarkCacheAttributes();
        const html = document.documentElement;
        if (html) {
            html.classList.remove(ACTIVE_CLASS);
            html.classList.remove(CURTAIN_CLASS);
        }
        const s1 = document.getElementById(BASE_STYLE_ID);
        if (s1) s1.remove();
        const s2 = document.getElementById(RULES_STYLE_ID);
        if (s2) s2.remove();
        dynamicCssChunks = [];
        dynamicChunkIndex.clear();
    }

    function stopObservers() {
        domSweeper.cancelChunkSweep();
        pendingSweepRoots.clear();
        if (mutationObserver) {
            try { mutationObserver.disconnect(); } catch (_e) {}
            mutationObserver = null;
        }
        if (darkIntersectionObserver) {
            try { darkIntersectionObserver.disconnect(); } catch (_e) {}
            darkIntersectionObserver = null;
        }
        if (stylesheetScanTimer) {
            clearTimeout(stylesheetScanTimer);
            stylesheetScanTimer = null;
        }
        if (domSweepTimer) {
            clearTimeout(domSweepTimer);
            domSweepTimer = null;
        }
        if (scrollDarkTimer) {
            clearTimeout(scrollDarkTimer);
            scrollDarkTimer = null;
        }
        if (scrollDarkBound) {
            try { window.removeEventListener("scroll", onDarkScrollSettle, true); } catch (_e) {}
            scrollDarkBound = false;
        }
        if (rulesUpdateTimer) {
            clearTimeout(rulesUpdateTimer);
            rulesUpdateTimer = null;
        }
        if (curtainFailSafeTimer) {
            clearTimeout(curtainFailSafeTimer);
            curtainFailSafeTimer = null;
        }
        for (let i = 0; i < verifyTimers.length; i++) {
            clearTimeout(verifyTimers[i]);
        }
        verifyTimers = [];
    }

    function startObservers() {
        stopObservers();
        if (!enabled || darkBypassed || !document.documentElement) return;
        try {
            if (typeof IntersectionObserver === "function") {
                darkIntersectionObserver = new IntersectionObserver((entries) => {
                    if (!enabled || darkBypassed) return;
                    let found = false;
                    for (let i = 0; i < entries.length; i++) {
                        const entry = entries[i];
                        if (!entry.isIntersecting) continue;
                        const tgt = entry.target;
                        darkIntersectionObserver.unobserve(tgt);
                        if (tgt && tgt.isConnected) {
                            pendingSweepRoots.add(tgt);
                            found = true;
                        }
                    }
                    if (found) scheduleDomSweep(null);
                }, { rootMargin: "220px 0px" });
            }

            mutationObserver = new MutationObserver((mutations) => {
                if (!enabled || darkBypassed || domSweeper.isSelfMutating()) return;
                let addedStyles = false;
                let addedDom = false;
                for (let i = 0; i < mutations.length; i++) {
                    const m = mutations[i];
                    if (m.addedNodes && m.addedNodes.length > 0) {
                        for (let j = 0; j < m.addedNodes.length; j++) {
                            const n = m.addedNodes[j];
                            if (n.nodeType !== 1) continue;
                            if (n.id === BASE_STYLE_ID || n.id === RULES_STYLE_ID || n.id === "uh-reader-overlay-root") continue;
                            const t = n.tagName ? n.tagName.toLowerCase() : "";
                            if (t === "style" || t === "link") addedStyles = true;
                            else if (t !== "script" && t !== "meta" && t !== "noscript") {
                                if (darkIntersectionObserver) {
                                    observeDarkRoot(n);
                                } else {
                                    addedDom = true;
                                    pendingSweepRoots.add(n);
                                }
                            }
                        }
                    }
                }
                if (addedStyles) scheduleStylesheetScan();
                if (addedDom) scheduleDomSweep(null);
            });
            // Observe childList only to avoid attribute-mutation layout storms on heavy dynamic pages
            mutationObserver.observe(document.documentElement, {
                childList: true,
                subtree: true
            });
            window.addEventListener("scroll", onDarkScrollSettle, { passive: true, capture: true });
            scrollDarkBound = true;
        } catch (_e) {}
    }

    function evaluateAndApply() {
        const html = document.documentElement;
        if (!html) return;

        if (!enabled || darkBypassed) {
            clearAllDarkArtifacts();
            return;
        }

        html.classList.add(ACTIVE_CLASS);

        if (!document.body) {
            siteMode = readOriginHint();
            if (siteMode !== "native" || enhanceDark) {
                armDarkCurtain();
            }
            ensureBaseStyle(true);
            return;
        }

        const isNative = detectNativeDarkWithoutFlash();
        siteMode = isNative ? "native" : "dynamic";
        saveOriginHint(isNative);
        ensureBaseStyle(false);

        if (isNative && !enhanceDark) {
            const rulesEl = document.getElementById(RULES_STYLE_ID);
            if (rulesEl) rulesEl.textContent = "";
            liftDarkCurtain();
            domSweeper.sweepVisibleOnly();
        } else {
            analyzeAllStylesheets();
            if (inFlightCssUrls.size === 0) {
                liftDarkCurtain();
            }
            domSweeper.sweepDomLightIslands(document.body);
        }
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed) {
        const amoledChanged = enhanceDark !== (isEnhanceDark === true);
        enabled = isEnabled === true;
        enhanceDark = isEnhanceDark === true;
        darkBypassed = isBypassed === true;

        try {
            localStorage.setItem(GLOBAL_CFG_KEY, JSON.stringify({
                forceDarkWeb: enabled,
                enhanceDark: enhanceDark,
                darkBypassed: darkBypassed
            }));
        } catch (_e) {}

        if (!enabled || darkBypassed) {
            clearAllDarkArtifacts();
            return;
        }

        if (amoledChanged) {
            domSweeper.resetElementDarkCacheAttributes();
        }

        try {
            if (document.styleSheets) {
                for (let i = 0; i < document.styleSheets.length; i++) {
                    delete document.styleSheets[i][PROCESSED_SHEET_PROP];
                }
            }
        } catch (_e) {}
        dynamicCssChunks = [];
        dynamicChunkIndex.clear();

        evaluateAndApply();
        startObservers();

        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [
            setTimeout(() => {
                if (enabled && !darkBypassed) {
                    evaluateAndApply();
                    if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
                    domSweeper.sweepVisibleOnly();
                }
            }, 160),
            setTimeout(() => {
                if (enabled && !darkBypassed) {
                    evaluateAndApply();
                    if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
                    domSweeper.sweepVisibleOnly();
                }
            }, 650)
        ];
    }

    document.addEventListener("DOMContentLoaded", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
        }
    });

    window.addEventListener("load", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
            if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
            liftDarkCurtain();
            domSweeper.sweepVisibleOnly();
        }
    });

    // Zero-flash bfcache restore on Back/Forward navigation
    window.addEventListener("pageshow", (ev) => {
        if (enabled && !darkBypassed) {
            if (ev && ev.persisted) {
                domSweeper.resetElementDarkCacheAttributes();
                startObservers();
            }
            evaluateAndApply();
            if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
            domSweeper.sweepVisibleOnly();
        }
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
