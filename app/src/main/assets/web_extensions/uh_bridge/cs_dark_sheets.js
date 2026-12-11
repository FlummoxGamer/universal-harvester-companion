// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B-2: Dark Engine Base Stylesheet & CSSOM/CORS Manager
// Generates base dark CSS rules, manages dynamic CSSOM/CORS stylesheet transforms,
// and signals completion when external stylesheets finish loading.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const api = C.api;
    const DC = C.darkCss;

    function createDarkSheetManager(opts) {
        const {
            BASE_STYLE_ID,
            RULES_STYLE_ID,
            LIGHT_RESET_STYLE_ID,
            ACTIVE_CLASS,
            CURTAIN_CLASS,
            READY_CLASS,
            PRESERVE_ATTR,
            PROCESSED_SHEET_PROP,
            getState,
            onAllSheetsSettled
        } = opts;
        const lightResetId = LIGHT_RESET_STYLE_ID || "uh-dark-light-reset";

        const fetchedCssCache = new Map();
        const failedCssUrls = new Set();
        const inFlightCssUrls = new Set();
        let dynamicCssChunks = [];
        const dynamicChunkIndex = new Map();
        let rulesUpdateTimer = null;

        function ensureBaseStyle(forcePrepaint) {
            const html = document.documentElement;
            if (!html) return;

            let style = document.getElementById(BASE_STYLE_ID);
            if (!style) {
                style = document.createElement("style");
                style.id = BASE_STYLE_ID;
                (document.head || html).appendChild(style);
            }

            const st = getState();
            const pal = DC.getThemePalette(st.enhanceDark);
            const isNative = st.siteMode === "native";
            const curtainCss = C.isTopFrame ? `
                html.${ACTIVE_CLASS}.${CURTAIN_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) > body {
                    opacity: 0 !important;
                }
                html.${ACTIVE_CLASS}.${READY_CLASS}:not(.uh-reader-active) > body {
                    opacity: 1 !important;
                    animation: none !important;
                    transition: opacity 45ms ease-out !important;
                }
            ` : "";

            // Instant prepaint text & surface rules ensure legible dark-theme typography from frame 1
            // while external CSSOM / DOM contrast sweeps complete; cleared automatically on READY_CLASS.
            const textPrepaintCss = (forcePrepaint || !isNative) ? `
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) body,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) p,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) span,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) div,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) li,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) td,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) th,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) h1,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) h2,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) h3,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) h4,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) h5,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) h6,
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) label {
                    color: ${pal.fgHex} !important;
                }
                html.${ACTIVE_CLASS}:not(.${READY_CLASS}):not(.uh-reader-active) a {
                    color: ${pal.linkHex} !important;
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
                ${textPrepaintCss}
            ` : `
                html.${ACTIVE_CLASS} {
                    color-scheme: dark !important;
                }
                ${textPrepaintCss}
            `;

            if (isNative && !forcePrepaint) {
                if (st.enhanceDark) {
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
            const st = getState();
            if (!st.enabled || st.darkBypassed || (st.siteMode === "native" && !st.enhanceDark)) return;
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
                    if (inFlightCssUrls.size === 0) onAllSheetsSettled();
                    return;
                }
                const st = getState();
                const discoveredNewVarRoles = DC.indexRawCssVarRoles ? DC.indexRawCssVarRoles(resp.css) : false;
                const transformed = DC.transformRawCssText(resp.css, st.enhanceDark, st.siteMode, ACTIVE_CLASS);
                fetchedCssCache.set(href, transformed);
                if (st.enabled && !st.darkBypassed && (st.siteMode !== "native" || st.enhanceDark)) {
                    setChunkOutput(chunkKey, transformed);
                    if (discoveredNewVarRoles) {
                        // Re-emit inline/same-origin sheets once so :root custom vars use newly discovered text roles
                        reprocessAccessibleSheets();
                    }
                }
                if (inFlightCssUrls.size === 0) onAllSheetsSettled();
            }).catch(() => {
                inFlightCssUrls.delete(href);
                failedCssUrls.add(href);
                if (inFlightCssUrls.size === 0) onAllSheetsSettled();
            });
        }

        function reprocessAccessibleSheets() {
            try {
                if (document.styleSheets) {
                    for (let i = 0; i < document.styleSheets.length; i++) {
                        const sh = document.styleSheets[i];
                        if (sh && !sh.href) delete sh[PROCESSED_SHEET_PROP];
                    }
                }
                if (document.adoptedStyleSheets) {
                    for (let i = 0; i < document.adoptedStyleSheets.length; i++) {
                        if (document.adoptedStyleSheets[i]) delete document.adoptedStyleSheets[i][PROCESSED_SHEET_PROP];
                    }
                }
                analyzeAllStylesheets();
            } catch (_e) {}
        }

        function analyzeAllStylesheets() {
            const st = getState();
            if (!st.enabled || st.darkBypassed || (st.siteMode === "native" && !st.enhanceDark)) return;

            const sheets = document.styleSheets;
            const adopted = document.adoptedStyleSheets;

            // Pass 0: Index custom-property usage roles across ALL accessible sheets before rewriting
            let newRolesFound = false;
            if (DC.indexRuleListVarRoles) {
                if (sheets) {
                    for (let i = 0; i < sheets.length; i++) {
                        const sh = sheets[i];
                        if (!sh) continue;
                        const owner = sh.ownerNode;
                        if (owner && (owner.id === BASE_STYLE_ID || owner.id === RULES_STYLE_ID)) continue;
                        try {
                            if (sh.cssRules && DC.indexRuleListVarRoles(sh.cssRules)) newRolesFound = true;
                        } catch (_e) {}
                    }
                }
                if (adopted && adopted.length > 0) {
                    for (let i = 0; i < adopted.length; i++) {
                        try {
                            if (adopted[i] && adopted[i].cssRules && DC.indexRuleListVarRoles(adopted[i].cssRules)) {
                                newRolesFound = true;
                            }
                        } catch (_e) {}
                    }
                }
            }

            // Pass 1: Transform document.styleSheets (re-emitting inline sheets if new var roles were discovered)
            if (sheets) {
                for (let i = 0; i < sheets.length; i++) {
                    const sheet = sheets[i];
                    if (!sheet) continue;
                    const owner = sheet.ownerNode;
                    if (owner && (owner.id === BASE_STYLE_ID || owner.id === RULES_STYLE_ID)) continue;

                    const href = sheet.href || ("inline_" + i);
                    const sig = href + "|" + (owner && owner.textContent ? owner.textContent.length : 0);
                    if (!newRolesFound && sheet[PROCESSED_SHEET_PROP] === sig) continue;

                    try {
                        const rules = sheet.cssRules;
                        sheet[PROCESSED_SHEET_PROP] = sig;
                        const parts = [];
                        DC.processCssRuleList(rules, parts, st.enhanceDark, st.siteMode, ACTIVE_CLASS);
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

            // Pass 2: Transform Constructable Stylesheets (document.adoptedStyleSheets)
            if (adopted && adopted.length > 0) {
                for (let i = 0; i < adopted.length; i++) {
                    const sheet = adopted[i];
                    if (!sheet) continue;
                    try {
                        const rules = sheet.cssRules;
                        const sig = "adopted_" + i + "|" + (rules ? rules.length : 0);
                        if (!newRolesFound && sheet[PROCESSED_SHEET_PROP] === sig) continue;
                        sheet[PROCESSED_SHEET_PROP] = sig;
                        const parts = [];
                        DC.processCssRuleList(rules, parts, st.enhanceDark, st.siteMode, ACTIVE_CLASS);
                        if (parts.length > 0) {
                            setChunkOutput("css_adopted_" + i, parts.join("\n"));
                        }
                    } catch (_e) {}
                }
            }
        }

        function hasInFlightSheets() {
            return inFlightCssUrls.size > 0;
        }

        function hasPendingLinkStylesheets() {
            try {
                const links = document.querySelectorAll("link[rel~='stylesheet'][href]");
                for (let i = 0; i < links.length; i++) {
                    if (!links[i].sheet) return true;
                }
            } catch (_e) {}
            return false;
        }

        function resetChunks() {
            if (rulesUpdateTimer) {
                clearTimeout(rulesUpdateTimer);
                rulesUpdateTimer = null;
            }
            if (DC.resetVarRoleIndex) DC.resetVarRoleIndex();
            try {
                if (document.styleSheets) {
                    for (let i = 0; i < document.styleSheets.length; i++) {
                        delete document.styleSheets[i][PROCESSED_SHEET_PROP];
                    }
                }
                if (document.adoptedStyleSheets) {
                    for (let i = 0; i < document.adoptedStyleSheets.length; i++) {
                        if (document.adoptedStyleSheets[i]) delete document.adoptedStyleSheets[i][PROCESSED_SHEET_PROP];
                    }
                }
            } catch (_e) {}
            dynamicCssChunks = [];
            dynamicChunkIndex.clear();
        }

        function removeStyleElements() {
            resetChunks();
            const s1 = document.getElementById(BASE_STYLE_ID);
            if (s1) s1.remove();
            const s2 = document.getElementById(RULES_STYLE_ID);
            if (s2) s2.remove();
        }

        function ensureLightResetStyle() {
            const html = document.documentElement;
            if (!html) return;
            let style = document.getElementById(lightResetId);
            if (!style) {
                style = document.createElement("style");
                style.id = lightResetId;
                (document.head || html).appendChild(style);
            }
            style.textContent = C.isTopFrame
                ? "html:not(.uh-reader-active), :root:not(.uh-reader-active) { color-scheme: light !important; }"
                : "html:not(.uh-reader-active) { color-scheme: light !important; }";
        }

        function removeLightResetStyle() {
            const s = document.getElementById(lightResetId);
            if (s) s.remove();
        }

        return {
            ensureBaseStyle,
            flushRulesNow,
            analyzeAllStylesheets,
            hasInFlightSheets,
            hasPendingLinkStylesheets,
            resetChunks,
            removeStyleElements,
            ensureLightResetStyle,
            removeLightResetStyle
        };
    }

    C.darkSheets = { createDarkSheetManager };
})(globalThis.__uhCs);
