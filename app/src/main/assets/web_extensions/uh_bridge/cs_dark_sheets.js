// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B-2: Zero-Filter 120fps CSSOM Dark & AMOLED Engine
// Remaps colors purely via CSSOM stylesheets, adoptedStyleSheets, CSS custom
// properties, and cached cross-origin CDN sheets. Zero CSS filter: invert(),
// zero DOM-walking scroll hooks, and full WebRender tiled picture-cache speed.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const api = C.api;
    const DC = C.darkCss;

    const MAX_RULES_PER_SHEET = 3600;
    const MAX_TOTAL_CSS_CHARS = 240000;
    const MAX_DEPTH = 4;

    const COLOR_PROPS = [
        ["background-color", "bg"],
        ["background", "bg"],
        ["background-image", "bg"],
        ["color", "text"],
        ["-webkit-text-fill-color", "text"],
        ["caret-color", "text"],
        ["border-color", "border"],
        ["border-top-color", "border"],
        ["border-right-color", "border"],
        ["border-bottom-color", "border"],
        ["border-left-color", "border"],
        ["border", "border"],
        ["border-top", "border"],
        ["border-right", "border"],
        ["border-bottom", "border"],
        ["border-left", "border"],
        ["outline-color", "border"],
        ["column-rule-color", "border"],
        ["text-decoration-color", "text"],
        ["box-shadow", "shadow"],
        ["fill", "svg"],
        ["stroke", "svg"]
    ];

    const VAR_BG_RE = /(?:^|[-_])(bg|background|surface|canvas|card|panel|sheet|modal|drawer|header|footer|nav|bar|page|body|container|box|well|fill|tint|backdrop|elevat|layer|popup|menu|tooltip|input|field|table|row|stripe|hover|active|muted-bg)(?:[-_]|$)/i;
    const VAR_TEXT_RE = /(?:^|[-_])(text|fg|foreground|ink|font|heading|title|copy|label|placeholder|link|accent|primary|secondary|subtle|muted|caption|icon|glyph|on-)(?:[-_]|$)/i;
    const VAR_BORDER_RE = /(?:^|[-_])(border|divider|separator|outline|stroke|line|hairline|ring|rule)(?:[-_]|$)/i;
    const VAR_SHADOW_RE = /(?:^|[-_])(shadow|elevation-shadow)(?:[-_]|$)/i;

    function inferCustomVarRole(propName, rawVal, siteMode) {
        if (VAR_SHADOW_RE.test(propName)) return "shadow";
        if (VAR_BORDER_RE.test(propName)) return "border";
        if (VAR_BG_RE.test(propName)) return "bg";
        if (VAR_TEXT_RE.test(propName)) return "text";
        // For unnamed generic color vars (e.g. --c-1), inspect luminance conservatively.
        const parsed = DC.parseColorToken(rawVal);
        if (!parsed) return null;
        const hsl = DC.rgbToHsl(parsed[0], parsed[1], parsed[2]);
        const s = hsl[1], l = hsl[2];
        if (siteMode === "native") {
            return (l > 0.005 && l <= 0.26 && s < 0.24) ? "bg" : null;
        }
        if (l >= 0.78 && s < 0.24) return "bg";
        if (l <= 0.28 && s < 0.24) return "text";
        return null;
    }

    function scopeSelector(selectorText, activeClass) {
        const prefix = `html.${activeClass}:not(.uh-reader-active):not(.uh-dark-probe)`;
        const parts = selectorText.split(",");
        const out = [];
        for (let i = 0; i < parts.length; i++) {
            const raw = parts[i].trim();
            if (!raw) continue;
            // Skip keyframes/invalid tokens
            if (raw.startsWith("@") || raw === "from" || raw === "to" || /^\d+%$/.test(raw)) continue;
            if (/^(?::root|html)\b/i.test(raw)) {
                out.push(raw.replace(/^(?::root|html)/i, prefix));
            } else {
                out.push(prefix + " " + raw);
            }
        }
        return out.length > 0 ? out.join(", ") : null;
    }

    function rewriteStyleDeclaration(style, enhanceDark, siteMode) {
        if (!style || !style.length) return "";
        const decls = [];
        const isNativeAmoled = siteMode === "native" && enhanceDark;

        // 1. Standard color declarations
        for (let i = 0; i < COLOR_PROPS.length; i++) {
            const prop = COLOR_PROPS[i][0];
            const role = COLOR_PROPS[i][1];
            if (isNativeAmoled && role !== "bg" && role !== "border") continue;
            const raw = style.getPropertyValue(prop);
            if (!raw) continue;
            const trimmed = raw.trim();
            if (!trimmed || trimmed === "transparent" || trimmed === "none" || trimmed === "inherit" || trimmed === "initial" || trimmed === "unset") continue;
            if (prop === "background-image" && trimmed.indexOf("gradient") === -1) continue;
            if (trimmed.indexOf("var(") !== -1 && trimmed.indexOf("#") === -1 && trimmed.indexOf("rgb") === -1 && trimmed.indexOf("hsl") === -1) continue;

            const rewritten = DC.rewriteColorsInValue(trimmed, role, enhanceDark, siteMode);
            if (rewritten) {
                const prio = style.getPropertyPriority(prop);
                decls.push(prop + ":" + rewritten + (prio ? " !important" : ""));
            }
        }

        // 2. CSS custom properties (--*)
        for (let i = 0; i < style.length; i++) {
            const name = style[i];
            if (!name || name[0] !== "-" || name[1] !== "-") continue;
            const raw = style.getPropertyValue(name);
            if (!raw) continue;
            const trimmed = raw.trim();
            if (!trimmed || trimmed.length > 140) continue;
            const role = inferCustomVarRole(name, trimmed, siteMode);
            if (!role) continue;
            if (isNativeAmoled && role !== "bg" && role !== "border") continue;

            let rewritten = DC.rewriteColorsInValue(trimmed, role, enhanceDark, siteMode);
            if (!rewritten && (role === "bg" || role === "text" || role === "border")) {
                rewritten = DC.remapBareRgbTriplet(trimmed, role, enhanceDark, siteMode);
            }
            if (rewritten && rewritten !== trimmed) {
                decls.push(name + ":" + rewritten);
            }
        }

        return decls.join(";");
    }

    function shouldSkipMediaCondition(cond) {
        if (!cond) return false;
        const c = cond.toLowerCase();
        if (/\bprint\b/.test(c) && !/\bscreen\b/.test(c)) return true;
        if (/prefers-color-scheme\s*:\s*light/.test(c)) return true;
        return false;
    }

    function rewriteRuleList(rules, activeClass, enhanceDark, siteMode, depth, budget) {
        if (!rules || depth > MAX_DEPTH || budget.remaining <= 0) return "";
        const chunks = [];
        const len = Math.min(rules.length, MAX_RULES_PER_SHEET);
        for (let i = 0; i < len && budget.remaining > 0; i++) {
            const rule = rules[i];
            if (!rule) continue;
            budget.remaining--;

            if (rule.type === 1) {
                const declCss = rewriteStyleDeclaration(rule.style, enhanceDark, siteMode);
                let nestedCss = "";
                if (rule.cssRules && rule.cssRules.length > 0 && depth < MAX_DEPTH) {
                    nestedCss = rewriteRuleList(rule.cssRules, activeClass, enhanceDark, siteMode, depth + 1, budget);
                }
                if (declCss) {
                    const scoped = scopeSelector(rule.selectorText || "", activeClass);
                    if (scoped) {
                        chunks.push(scoped + "{" + declCss + "}");
                    }
                }
                if (nestedCss) {
                    chunks.push(nestedCss);
                }
            } else if (rule.type === 4) {
                const cond = rule.conditionText || (rule.media && rule.media.mediaText) || "";
                if (shouldSkipMediaCondition(cond)) continue;
                const inner = rewriteRuleList(rule.cssRules, activeClass, enhanceDark, siteMode, depth + 1, budget);
                if (inner) {
                    chunks.push(cond ? `@media ${cond}{${inner}}` : inner);
                }
            } else if (rule.type === 12) {
                const cond = rule.conditionText || "";
                const inner = rewriteRuleList(rule.cssRules, activeClass, enhanceDark, siteMode, depth + 1, budget);
                if (inner) {
                    chunks.push(cond ? `@supports ${cond}{${inner}}` : inner);
                }
            } else if (rule.cssRules && rule.cssRules.length > 0) {
                // Covers @layer, @container, @scope, and future CSS grouping rules
                const inner = rewriteRuleList(rule.cssRules, activeClass, enhanceDark, siteMode, depth + 1, budget);
                if (inner) {
                    const cond = rule.conditionText || "";
                    const ctorName = rule.constructor && rule.constructor.name ? rule.constructor.name : "";
                    if (ctorName === "CSSContainerRule" && cond) {
                        chunks.push(`@container ${cond}{${inner}}`);
                    } else if (ctorName === "CSSLayerBlockRule" && rule.name) {
                        chunks.push(`@layer ${rule.name}{${inner}}`);
                    } else {
                        chunks.push(inner);
                    }
                }
            }
        }
        return chunks.join("\n");
    }

    function parseCssTextOffDom(cssText) {
        if (!cssText) return null;
        try {
            if (typeof CSSStyleSheet === "function" && CSSStyleSheet.prototype.replaceSync) {
                const s = new CSSStyleSheet();
                s.replaceSync(cssText);
                return s.cssRules;
            }
        } catch (_e) {}
        return null;
    }

    function createDarkSheetManager(opts) {
        const {
            BASE_STYLE_ID,
            RULES_STYLE_ID,
            LIGHT_RESET_STYLE_ID,
            ACTIVE_CLASS
        } = opts;
        const lightResetId = LIGHT_RESET_STYLE_ID || "uh-dark-light-reset";

        let processedCache = new WeakMap(); // CSSStyleSheet -> { sig, css }
        let remoteCssByUrl = new Map();     // href -> { sig, css }
        let inFlightUrls = new Set();
        let lastModeKey = "";
        let lastEmittedRulesCss = "";
        let flushTimer = 0;

        function currentModeKey(st) {
            return (st.siteMode || "pending") + "|" + (st.enhanceDark ? "1" : "0");
        }

        function resetCachesIfModeChanged(st) {
            const key = currentModeKey(st);
            if (key !== lastModeKey) {
                lastModeKey = key;
                processedCache = new WeakMap();
                remoteCssByUrl = new Map();
                inFlightUrls.clear();
                lastEmittedRulesCss = "";
            }
        }

        function ensureBaseStyle() {
            const html = document.documentElement;
            if (!html) return;

            const st = opts.getState();
            const isNative = st.siteMode === "native";
            const isAmoled = st.enhanceDark === true;

            resetCachesIfModeChanged(st);

            // Normal Dark on a native-dark site or search engine: 100% hands-off!
            if (isNative && !isAmoled) {
                removeStyleElements();
                return;
            }

            let style = document.getElementById(BASE_STYLE_ID);
            if (!style) {
                style = document.createElement("style");
                style.id = BASE_STYLE_ID;
                (document.head || html).appendChild(style);
            }

            const pal = DC.getThemePalette(isAmoled);
            const scope = `html.${ACTIVE_CLASS}:not(.uh-reader-active):not(.uh-dark-probe)`;

            // AMOLED on a native-dark site: true pure #000000 canvas + dark OLED card defaults
            // paired with CSSOM dark-grey surface remapping (icons, images, text untouched).
            if (isNative && isAmoled) {
                style.textContent = C.isTopFrame ? `
                    ${scope} {
                        color-scheme: dark !important;
                        background-color: #000000 !important;
                        scrollbar-color: #3a404d #000000;
                    }
                    ${scope} > body {
                        background-color: #000000 !important;
                    }
                    ${scope} dialog {
                        background-color: #0a0b0e;
                        border-color: #1a1d24;
                    }
                ` : `
                    ${scope} {
                        color-scheme: dark !important;
                    }
                `;
                return;
            }

            // Light-only site (or pending before body exists): zero-filter CSSOM base palette +
            // pure-CSS legacy inline light attribute fallbacks (zero DOM walking, zero scroll cost).
            const baseRules = `
                ${scope} {
                    color-scheme: dark !important;
                    background-color: ${pal.bgHex} !important;
                    color: ${pal.fgHex};
                    scrollbar-color: ${pal.borderHex} ${pal.bgHex};
                }
                ${scope} > body {
                    background-color: ${pal.bgHex};
                    color: ${pal.fgHex};
                }
                ${scope} a:link { color: ${pal.linkHex}; }
                ${scope} a:visited { color: ${pal.linkVisitedHex}; }
                ${scope} input:not([type="checkbox"]):not([type="radio"]):not([type="range"]):not([type="color"]),
                ${scope} textarea,
                ${scope} select {
                    background-color: ${pal.inputHex};
                    color: ${pal.fgHex};
                    border-color: ${pal.borderHex};
                }
                ${scope} ::placeholder {
                    color: ${pal.fgMutedHex};
                }
                ${scope} hr {
                    border-color: ${pal.borderHex};
                }
                ${scope} ::selection {
                    background-color: #2b4c7e;
                    color: #ffffff;
                }
                ${scope} [bgcolor="#ffffff" i],
                ${scope} [bgcolor="#fff" i],
                ${scope} [bgcolor="white" i],
                ${scope} [style*="background-color:#fff" i],
                ${scope} [style*="background-color: #fff" i],
                ${scope} [style*="background-color:white" i],
                ${scope} [style*="background-color: white" i],
                ${scope} [style*="background-color: rgb(255, 255, 255)" i],
                ${scope} [style*="background:#fff" i],
                ${scope} [style*="background: #fff" i],
                ${scope} [style*="background:white" i],
                ${scope} [style*="background: white" i] {
                    background-color: ${pal.bgHex} !important;
                }
                ${scope} [style*="background-color:#f" i],
                ${scope} [style*="background-color: #f" i],
                ${scope} [style*="background-color:#e" i],
                ${scope} [style*="background-color: #e" i] {
                    background-color: ${pal.cardHex} !important;
                }
                ${scope} [style*="color:#000" i],
                ${scope} [style*="color: #000" i],
                ${scope} [style*="color:#111" i],
                ${scope} [style*="color: #111" i],
                ${scope} [style*="color:#222" i],
                ${scope} [style*="color: #222" i],
                ${scope} [style*="color:#333" i],
                ${scope} [style*="color: #333" i],
                ${scope} [style*="color:black" i],
                ${scope} [style*="color: black" i],
                ${scope} [style*="color: rgb(0, 0, 0)" i] {
                    color: ${pal.fgHex} !important;
                }
            `;
            style.textContent = baseRules;
        }

        function fetchRemoteSheet(href, modeKey, enhanceDark, siteMode) {
            if (!href || inFlightUrls.has(href) || remoteCssByUrl.has(href)) return;
            if (!api || !api.runtime || !api.runtime.sendMessage) return;
            if (!href.startsWith("http://") && !href.startsWith("https://")) return;

            inFlightUrls.add(href);
            api.runtime.sendMessage({ type: "UH_FETCH_CSS", url: href }).then((res) => {
                inFlightUrls.delete(href);
                if (modeKey !== lastModeKey) return;
                if (!res || !res.ok || !res.css) {
                    remoteCssByUrl.set(href, { sig: modeKey, css: "" });
                    return;
                }
                const rules = parseCssTextOffDom(res.css);
                const rewritten = rules
                    ? rewriteRuleList(rules, ACTIVE_CLASS, enhanceDark, siteMode, 0, { remaining: MAX_RULES_PER_SHEET })
                    : "";
                remoteCssByUrl.set(href, { sig: modeKey, css: rewritten });
                if (rewritten) {
                    scheduleFlush();
                }
            }).catch(() => {
                inFlightUrls.delete(href);
            });
        }

        function collectRewrittenFromSheet(sheet, modeKey, enhanceDark, siteMode) {
            if (!sheet || sheet.disabled) return "";
            const owner = sheet.ownerNode;
            if (owner) {
                const oid = owner.id || "";
                if (oid === BASE_STYLE_ID || oid === RULES_STYLE_ID || oid === lightResetId || oid === "__uh_shield_cosmetic") {
                    return "";
                }
            }
            let rules = null;
            try {
                rules = sheet.cssRules;
            } catch (_secErr) {
                if (sheet.href) {
                    const cached = remoteCssByUrl.get(sheet.href);
                    if (cached && cached.sig === modeKey) {
                        return cached.css;
                    }
                    fetchRemoteSheet(sheet.href, modeKey, enhanceDark, siteMode);
                }
                return "";
            }
            if (!rules || rules.length === 0) return "";

            const sig = modeKey + "|" + rules.length + "|" + (rules[0] ? (rules[0].cssText || "").length : 0);
            const cached = processedCache.get(sheet);
            if (cached && cached.sig === sig) {
                return cached.css;
            }
            const rewritten = rewriteRuleList(rules, ACTIVE_CLASS, enhanceDark, siteMode, 0, { remaining: MAX_RULES_PER_SHEET });
            processedCache.set(sheet, { sig, css: rewritten });
            return rewritten;
        }

        function flushRulesNow() {
            if (flushTimer) {
                clearTimeout(flushTimer);
                flushTimer = 0;
            }
            const html = document.documentElement;
            if (!html) return;
            const st = opts.getState();
            if (!st.enabled || st.darkBypassed) return;
            if (st.siteMode === "pending") return;
            if (st.siteMode === "native" && !st.enhanceDark) {
                const existing = document.getElementById(RULES_STYLE_ID);
                if (existing) existing.remove();
                lastEmittedRulesCss = "";
                return;
            }

            resetCachesIfModeChanged(st);
            const modeKey = lastModeKey;
            const enhanceDark = st.enhanceDark === true;
            const siteMode = st.siteMode;

            const parts = [];
            let totalChars = 0;

            const appendChunk = (css) => {
                if (!css || totalChars >= MAX_TOTAL_CSS_CHARS) return;
                const remaining = MAX_TOTAL_CSS_CHARS - totalChars;
                const slice = css.length > remaining ? css.slice(0, remaining) : css;
                parts.push(slice);
                totalChars += slice.length;
            };

            if (document.styleSheets) {
                for (let i = 0; i < document.styleSheets.length; i++) {
                    appendChunk(collectRewrittenFromSheet(document.styleSheets[i], modeKey, enhanceDark, siteMode));
                }
            }
            try {
                if (Array.isArray(document.adoptedStyleSheets)) {
                    for (let i = 0; i < document.adoptedStyleSheets.length; i++) {
                        appendChunk(collectRewrittenFromSheet(document.adoptedStyleSheets[i], modeKey, enhanceDark, siteMode));
                    }
                }
            } catch (_e) {}

            const combined = parts.join("\n");
            if (combined === lastEmittedRulesCss && document.getElementById(RULES_STYLE_ID)) {
                return;
            }
            lastEmittedRulesCss = combined;

            if (!combined) {
                const existing = document.getElementById(RULES_STYLE_ID);
                if (existing) existing.remove();
                return;
            }

            let style = document.getElementById(RULES_STYLE_ID);
            if (!style) {
                style = document.createElement("style");
                style.id = RULES_STYLE_ID;
                (document.head || html).appendChild(style);
            }
            if (style.textContent !== combined) {
                style.textContent = combined;
            }
        }

        function scheduleFlush() {
            if (flushTimer) return;
            flushTimer = setTimeout(() => {
                flushTimer = 0;
                if (C.isUserScrolling && C.isUserScrolling()) {
                    scheduleFlush();
                    return;
                }
                flushRulesNow();
            }, 60);
        }

        function analyzeAllStylesheets() {
            flushRulesNow();
        }

        function removeStyleElements() {
            if (flushTimer) {
                clearTimeout(flushTimer);
                flushTimer = 0;
            }
            lastEmittedRulesCss = "";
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
            scheduleFlush,
            analyzeAllStylesheets,
            hasInFlightSheets: () => inFlightUrls.size > 0,
            resetChunks: () => {
                lastModeKey = "";
                lastEmittedRulesCss = "";
            },
            removeStyleElements,
            ensureLightResetStyle,
            removeLightResetStyle
        };
    }

    C.darkSheets = { createDarkSheetManager };
})(globalThis.__uhCs);
