// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B-2: Zero-Filter 120fps CSSOM Dark & AMOLED Engine
// Compiles CSSOM stylesheets, adoptedStyleSheets, Shadow DOM sheets, custom
// properties, and disk-cached CDN sheets with synchronous per-origin caching.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const api = C.api;
    const DC = C.darkCss;

    const MAX_RULES_PER_SHEET = 6500;
    const MAX_TOTAL_CSS_CHARS = 420000;
    const MAX_DEPTH = 4;
    const ORIGIN_CSS_CACHE_KEY = "__uh_dk_origin_css_v1";
    const MAX_ORIGIN_CACHE_CHARS = 64000;

    const COLOR_PROPS = [
        ["background-color", "bg"], ["background", "bg"], ["background-image", "bg"],
        ["color", "text"], ["-webkit-text-fill-color", "text"], ["caret-color", "text"],
        ["border-color", "border"], ["border-top-color", "border"], ["border-right-color", "border"],
        ["border-bottom-color", "border"], ["border-left-color", "border"],
        ["border", "border"], ["border-top", "border"], ["border-right", "border"],
        ["border-bottom", "border"], ["border-left", "border"],
        ["outline-color", "border"], ["column-rule-color", "border"],
        ["text-decoration-color", "text"], ["box-shadow", "shadow"],
        ["fill", "svg"], ["stroke", "svg"]
    ];

    const VAR_BG_RE = /(?:^|[-_])(bg|background|surface|canvas|card|panel|sheet|paper|modal|drawer|dialog|popover|dropdown|collapsible|accordion|header|footer|nav|bar|page|body|container|box|well|fill|tint|backdrop|elevat|layer|popup|menu|tooltip|input|field|table|row|stripe|hover|active|muted-bg|white|neutral|slate|gray|grey|zinc|stone|base)(?:[-_]|$)/i;
    const VAR_TEXT_RE = /(?:^|[-_])(text|fg|foreground|ink|font|heading|title|copy|label|placeholder|link|accent|primary|secondary|subtle|muted|caption|icon|glyph|on-)(?:[-_]|$)/i;
    const VAR_BORDER_RE = /(?:^|[-_])(border|divider|separator|outline|stroke|line|hairline|ring|rule)(?:[-_]|$)/i;
    const VAR_SHADOW_RE = /(?:^|[-_])(shadow|elevation-shadow)(?:[-_]|$)/i;
    const MODERN_COLOR_HINT_RE = /#|rgb|hsl|hwb|oklch|oklab|lch|lab\(|color\(|color-mix|light-dark|\b(?:white|black|snow|ivory|beige|whitesmoke|gainsboro|silver|gray|grey)\b/i;

    function inferCustomVarRole(propName, rawVal, siteMode) {
        if (VAR_SHADOW_RE.test(propName)) return "shadow";
        if (VAR_BORDER_RE.test(propName)) return "border";
        if (VAR_BG_RE.test(propName)) return "bg";
        if (VAR_TEXT_RE.test(propName)) return "text";
        const parsed = DC.parseColorToken(rawVal);
        if (!parsed) return null;
        const hsl = DC.rgbToHsl(parsed[0], parsed[1], parsed[2]);
        const s = hsl[1], l = hsl[2];
        if (siteMode === "native") return (l > 0.005 && l <= 0.28 && s < 0.24) ? "bg" : null;
        if (l >= 0.78 && s < 0.24) return "bg";
        if (l <= 0.28 && s < 0.24) return "text";
        return null;
    }

    function scopeSelector(selectorText, activeClass) {
        if (!activeClass) return selectorText || null;
        const prefix = `html.${activeClass}:not(.uh-reader-active):not(.uh-dark-probe)`;
        const parts = selectorText.split(",");
        const out = [];
        for (let i = 0; i < parts.length; i++) {
            const raw = parts[i].trim();
            if (!raw || raw.startsWith("@") || raw === "from" || raw === "to" || /^\d+%$/.test(raw)) continue;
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

        for (let i = 0; i < COLOR_PROPS.length; i++) {
            const prop = COLOR_PROPS[i][0];
            const role = COLOR_PROPS[i][1];
            if (isNativeAmoled && role !== "bg" && role !== "border") continue;
            const raw = style.getPropertyValue(prop);
            if (!raw) continue;
            const trimmed = raw.trim();
            if (!trimmed || trimmed === "transparent" || trimmed === "none" || trimmed === "inherit" || trimmed === "initial" || trimmed === "unset") continue;
            if (prop === "background-image" && trimmed.indexOf("gradient") === -1) continue;
            if (trimmed.indexOf("var(") !== -1 && !MODERN_COLOR_HINT_RE.test(trimmed)) continue;

            const rewritten = DC.rewriteColorsInValue(trimmed, role, enhanceDark, siteMode);
            if (rewritten) {
                const prio = style.getPropertyPriority(prop);
                decls.push(prop + ":" + rewritten + (prio ? " !important" : ""));
            }
        }

        for (let i = 0; i < style.length; i++) {
            const name = style[i];
            if (!name || name[0] !== "-" || name[1] !== "-") continue;
            const raw = style.getPropertyValue(name);
            if (!raw) continue;
            const trimmed = raw.trim();
            if (!trimmed || trimmed.length > 160) continue;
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
                    if (scoped) chunks.push(scoped + "{" + declCss + "}");
                }
                if (nestedCss) chunks.push(nestedCss);
            } else if (rule.type === 4) {
                const cond = rule.conditionText || (rule.media && rule.media.mediaText) || "";
                if (shouldSkipMediaCondition(cond)) continue;
                const inner = rewriteRuleList(rule.cssRules, activeClass, enhanceDark, siteMode, depth + 1, budget);
                if (inner) chunks.push(cond ? `@media ${cond}{${inner}}` : inner);
            } else if (rule.type === 12) {
                const cond = rule.conditionText || "";
                const inner = rewriteRuleList(rule.cssRules, activeClass, enhanceDark, siteMode, depth + 1, budget);
                if (inner) chunks.push(cond ? `@supports ${cond}{${inner}}` : inner);
            } else if (rule.cssRules && rule.cssRules.length > 0) {
                const inner = rewriteRuleList(rule.cssRules, activeClass, enhanceDark, siteMode, depth + 1, budget);
                if (inner) {
                    const cond = rule.conditionText || "";
                    const ctorName = rule.constructor && rule.constructor.name ? rule.constructor.name : "";
                    if (ctorName === "CSSContainerRule" && cond) chunks.push(`@container ${cond}{${inner}}`);
                    else if (ctorName === "CSSLayerBlockRule" && rule.name) chunks.push(`@layer ${rule.name}{${inner}}`);
                    else chunks.push(inner);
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

    function buildHighlightAndIslandRules(scope, pal, isAmoled) {
        return `
            ${scope} mark,
            ${scope} ::target-text,
            ${scope} [data-uh-dk-hi="amber"] {
                background-color: #3d3108 !important;
                color: #fff6d6 !important;
            }
            ${scope} [data-uh-dk-hi="blue"] {
                background-color: #163354 !important;
                color: #eaf4ff !important;
            }
            ${scope} [data-uh-dk-hi="violet"] {
                background-color: #2f1f4a !important;
                color: #f3ebff !important;
            }
            ${scope} [data-uh-dk-hi="emerald"] {
                background-color: #10382a !important;
                color: #e6fff4 !important;
            }
            ${scope} [data-uh-dk-hi="slate"] {
                background-color: #262c38 !important;
                color: #f2f5fa !important;
            }
            ${scope} [data-uh-dk-hi] *,
            ${scope} mark * {
                color: inherit !important;
            }
            ${scope} [data-uh-dk-bg="canvas"] {
                background-color: ${pal.bgHex} !important;
            }
            ${scope} [data-uh-dk-bg="card"],
            ${scope} [data-uh-dk-card="1"] {
                background-color: ${pal.cardHex} !important;
                border-color: ${pal.borderHex} !important;
            }
            ${scope} [data-uh-dk-bg="elevated"],
            ${scope} [data-uh-dk-card="2"] {
                background-color: ${pal.elevatedHex} !important;
                border-color: ${isAmoled ? "#232834" : "#353c4a"} !important;
            }
            ${scope} [data-uh-dk-fg="1"] {
                color: ${pal.fgHex} !important;
            }
            ${scope} [data-uh-dk-fg="link"] {
                color: ${pal.linkHex} !important;
            }
            ${scope} [data-uh-dk-logo="1"] {
                filter: invert(1) hue-rotate(180deg) brightness(1.08) !important;
            }
        `;
    }

    function createDarkSheetManager(opts) {
        const { BASE_STYLE_ID, RULES_STYLE_ID, LIGHT_RESET_STYLE_ID, ACTIVE_CLASS } = opts;
        const lightResetId = LIGHT_RESET_STYLE_ID || "uh-dark-light-reset";

        let processedCache = new WeakMap();
        let shadowCache = new WeakMap();
        let remoteCssByUrl = new Map();
        let inFlightUrls = new Set();
        let lastModeKey = "";
        let lastEmittedRulesCss = "";
        let flushTimer = 0;
        let cacheSaveTimer = 0;

        function currentModeKey(st) {
            return (st.siteMode || "pending") + "|" + (st.enhanceDark ? "1" : "0");
        }

        function resetCachesIfModeChanged(st) {
            const key = currentModeKey(st);
            if (key !== lastModeKey) {
                lastModeKey = key;
                processedCache = new WeakMap();
                shadowCache = new WeakMap();
                remoteCssByUrl = new Map();
                inFlightUrls.clear();
                lastEmittedRulesCss = "";
            }
        }

        function hydrateCachedOriginCss(st) {
            if (!C.isTopFrame || !st || !st.enabled || st.darkBypassed) return false;
            if (st.siteMode === "native" && !st.enhanceDark) return false;
            try {
                const raw = localStorage.getItem(ORIGIN_CSS_CACHE_KEY);
                if (!raw) return false;
                const parsed = JSON.parse(raw);
                const key = currentModeKey(st);
                if (!parsed || parsed.k !== key || typeof parsed.c !== "string" || !parsed.c) return false;
                const html = document.documentElement;
                if (!html) return false;
                let style = document.getElementById(RULES_STYLE_ID);
                if (!style) {
                    style = document.createElement("style");
                    style.id = RULES_STYLE_ID;
                    (document.head || html).appendChild(style);
                }
                if (!style.textContent) {
                    style.textContent = parsed.c;
                    lastEmittedRulesCss = parsed.c;
                    return true;
                }
            } catch (_e) {}
            return false;
        }

        function saveOriginCssCache(modeKey, css) {
            if (!C.isTopFrame || !css || css.length < 32) return;
            if (cacheSaveTimer) clearTimeout(cacheSaveTimer);
            cacheSaveTimer = setTimeout(() => {
                cacheSaveTimer = 0;
                try {
                    let payloadCss = css;
                    if (payloadCss.length > MAX_ORIGIN_CACHE_CHARS) {
                        const cut = payloadCss.lastIndexOf("}", MAX_ORIGIN_CACHE_CHARS);
                        if (cut < 128) return;
                        payloadCss = payloadCss.slice(0, cut + 1);
                    }
                    localStorage.setItem(ORIGIN_CSS_CACHE_KEY, JSON.stringify({ k: modeKey, c: payloadCss }));
                } catch (_e) {}
            }, 450);
        }

        function ensureBaseStyle() {
            const html = document.documentElement;
            if (!html) return;

            const st = opts.getState();
            const isNative = st.siteMode === "native";
            const isAmoled = st.enhanceDark === true;

            resetCachesIfModeChanged(st);

            let style = document.getElementById(BASE_STYLE_ID);
            if (!style) {
                style = document.createElement("style");
                style.id = BASE_STYLE_ID;
                (document.head || html).appendChild(style);
            }

            const pal = DC.getThemePalette(isAmoled);

            // Normal Dark on native-dark sites (e.g., Search engines): stay hands-off on site theme,
            // ONLY apply WCAG highlight & camouflaged-text safety selectors when triggered.
            if (isNative && !isAmoled) {
                const existingRules = document.getElementById(RULES_STYLE_ID);
                if (existingRules) existingRules.remove();
                lastEmittedRulesCss = "";
                const nativeScope = "html.uh-dark-native-ok:not(.uh-reader-active):not(.uh-dark-probe)";
                style.textContent = buildHighlightAndIslandRules(nativeScope, pal, false);
                return;
            }

            const scope = `html.${ACTIVE_CLASS}:not(.uh-reader-active):not(.uh-dark-probe)`;
            const sharedOverlays = buildHighlightAndIslandRules(scope, pal, isAmoled);

            if (isNative && isAmoled) {
                style.textContent = (C.isTopFrame ? `
                    ${scope} {
                        color-scheme: dark !important;
                        background-color: #000000 !important;
                        scrollbar-color: #3a404d #000000;
                    }
                    ${scope} > body {
                        background-color: #000000 !important;
                    }
                    ${scope} dialog,
                    ${scope} [role="dialog"],
                    ${scope} [role="listbox"],
                    ${scope} [role="menu"] {
                        background-color: #0a0b0e;
                        border-color: #1c2028;
                    }
                ` : `${scope} { color-scheme: dark !important; }`) + sharedOverlays;
                return;
            }

            style.textContent = `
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
                ${scope} ::placeholder { color: ${pal.fgMutedHex}; }
                ${scope} hr { border-color: ${pal.borderHex}; }
                ${scope} ::selection { background-color: #2b4c7e; color: #ffffff; }
                ${scope} [bgcolor="#ffffff" i], ${scope} [bgcolor="#fff" i], ${scope} [bgcolor="white" i],
                ${scope} [style*="background-color:#fff" i], ${scope} [style*="background-color: #fff" i],
                ${scope} [style*="background-color:white" i], ${scope} [style*="background-color: white" i],
                ${scope} [style*="background-color: rgb(255, 255, 255)" i],
                ${scope} [style*="background:#fff" i], ${scope} [style*="background: #fff" i],
                ${scope} [style*="background:white" i], ${scope} [style*="background: white" i] {
                    background-color: ${pal.bgHex} !important;
                }
                ${scope} [style*="background-color:#f" i], ${scope} [style*="background-color: #f" i],
                ${scope} [style*="background-color:#e" i], ${scope} [style*="background-color: #e" i] {
                    background-color: ${pal.cardHex} !important;
                }
                ${scope} [style*="color:#000" i], ${scope} [style*="color: #000" i],
                ${scope} [style*="color:#111" i], ${scope} [style*="color: #111" i],
                ${scope} [style*="color:#222" i], ${scope} [style*="color: #222" i],
                ${scope} [style*="color:#333" i], ${scope} [style*="color: #333" i],
                ${scope} [style*="color:black" i], ${scope} [style*="color: black" i],
                ${scope} [style*="color: rgb(0, 0, 0)" i] {
                    color: ${pal.fgHex} !important;
                }
            ` + sharedOverlays;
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
                } else {
                    const rules = parseCssTextOffDom(res.css);
                    const rewritten = rules
                        ? rewriteRuleList(rules, ACTIVE_CLASS, enhanceDark, siteMode, 0, { remaining: MAX_RULES_PER_SHEET })
                        : "";
                    remoteCssByUrl.set(href, { sig: modeKey, css: rewritten });
                    if (rewritten) {
                        if (inFlightUrls.size === 0) flushRulesNow();
                        else scheduleFlush();
                    }
                }
                if (inFlightUrls.size === 0 && typeof opts.onRemoteSheetSettled === "function") {
                    try { opts.onRemoteSheetSettled(); } catch (_e) {}
                }
            }).catch(() => {
                inFlightUrls.delete(href);
                if (inFlightUrls.size === 0 && typeof opts.onRemoteSheetSettled === "function") {
                    try { opts.onRemoteSheetSettled(); } catch (_e) {}
                }
            });
        }

        function collectRewrittenFromSheet(sheet, modeKey, enhanceDark, siteMode, scopeClass) {
            if (!sheet || sheet.disabled || sheet.__uhOwnSheet) return "";
            const owner = sheet.ownerNode;
            if (owner) {
                const oid = owner.id || "";
                if (oid === BASE_STYLE_ID || oid === RULES_STYLE_ID || oid === lightResetId || oid === "__uh_shield_cosmetic" || oid === "uh-shadow-dark") {
                    return "";
                }
            }
            let rules = null;
            try {
                rules = sheet.cssRules;
            } catch (_secErr) {
                if (sheet.href && scopeClass) {
                    const cached = remoteCssByUrl.get(sheet.href);
                    if (cached && cached.sig === modeKey) return cached.css;
                    fetchRemoteSheet(sheet.href, modeKey, enhanceDark, siteMode);
                }
                return "";
            }
            if (!rules || rules.length === 0) return "";

            const sig = modeKey + "|" + rules.length + "|" + (rules[0] ? (rules[0].cssText || "").length : 0);
            const cached = processedCache.get(sheet);
            if (cached && cached.sig === sig) return cached.css;
            const rewritten = rewriteRuleList(rules, scopeClass, enhanceDark, siteMode, 0, { remaining: MAX_RULES_PER_SHEET });
            processedCache.set(sheet, { sig, css: rewritten });
            return rewritten;
        }

        function applyToShadowRoot(shadowRoot, enhanceDark, siteMode) {
            if (!shadowRoot || siteMode === "native") return;
            const modeKey = (siteMode || "cssom") + "|" + (enhanceDark ? "1" : "0");
            if (shadowCache.get(shadowRoot) === modeKey) return;
            shadowCache.set(shadowRoot, modeKey);
            try {
                const chunks = [];
                const pal = DC.getThemePalette(enhanceDark);
                chunks.push(`:host { color-scheme: dark; color: ${pal.fgHex}; }`);
                if (shadowRoot.styleSheets) {
                    for (let i = 0; i < shadowRoot.styleSheets.length; i++) {
                        const css = collectRewrittenFromSheet(shadowRoot.styleSheets[i], modeKey, enhanceDark, siteMode, "");
                        if (css) chunks.push(css);
                    }
                }
                if (Array.isArray(shadowRoot.adoptedStyleSheets)) {
                    for (let i = 0; i < shadowRoot.adoptedStyleSheets.length; i++) {
                        const css = collectRewrittenFromSheet(shadowRoot.adoptedStyleSheets[i], modeKey, enhanceDark, siteMode, "");
                        if (css) chunks.push(css);
                    }
                }
                const combined = chunks.join("\n");
                let stEl = shadowRoot.getElementById ? shadowRoot.getElementById("uh-shadow-dark") : null;
                if (!stEl) {
                    stEl = document.createElement("style");
                    stEl.id = "uh-shadow-dark";
                    shadowRoot.appendChild(stEl);
                }
                stEl.textContent = combined;
            } catch (_e) {}
        }

        function flushRulesNow() {
            if (flushTimer) {
                clearTimeout(flushTimer);
                flushTimer = 0;
            }
            const html = document.documentElement;
            if (!html) return false;
            const st = opts.getState();
            if (!st.enabled || st.darkBypassed || st.siteMode === "pending") return false;
            if (st.siteMode === "native" && !st.enhanceDark) {
                const existing = document.getElementById(RULES_STYLE_ID);
                if (existing) existing.remove();
                lastEmittedRulesCss = "";
                return true;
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
                    appendChunk(collectRewrittenFromSheet(document.styleSheets[i], modeKey, enhanceDark, siteMode, ACTIVE_CLASS));
                }
            }
            try {
                if (Array.isArray(document.adoptedStyleSheets)) {
                    for (let i = 0; i < document.adoptedStyleSheets.length; i++) {
                        appendChunk(collectRewrittenFromSheet(document.adoptedStyleSheets[i], modeKey, enhanceDark, siteMode, ACTIVE_CLASS));
                    }
                }
            } catch (_e) {}

            const combined = parts.join("\n");
            if (combined === lastEmittedRulesCss && document.getElementById(RULES_STYLE_ID)) {
                return combined.length > 0;
            }
            lastEmittedRulesCss = combined;

            if (!combined) {
                const existing = document.getElementById(RULES_STYLE_ID);
                if (existing) existing.remove();
                return false;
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
            saveOriginCssCache(modeKey, combined);
            return true;
        }

        function scheduleFlush() {
            if (flushTimer) return;
            flushTimer = setTimeout(() => {
                flushTimer = 0;
                if ((C.isUserInteracting && C.isUserInteracting()) || (C.isUserScrolling && C.isUserScrolling())) {
                    scheduleFlush();
                    return;
                }
                flushRulesNow();
            }, 60);
        }

        function removeStyleElements() {
            if (flushTimer) { clearTimeout(flushTimer); flushTimer = 0; }
            if (cacheSaveTimer) { clearTimeout(cacheSaveTimer); cacheSaveTimer = 0; }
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
            hydrateCachedOriginCss,
            flushRulesNow,
            scheduleFlush,
            analyzeAllStylesheets: flushRulesNow,
            applyToShadowRoot,
            hasInFlightSheets: () => inFlightUrls.size > 0,
            resetChunks: () => { lastModeKey = ""; lastEmittedRulesCss = ""; },
            removeStyleElements,
            ensureLightResetStyle,
            removeLightResetStyle
        };
    }

    C.darkSheets = { createDarkSheetManager };
})(globalThis.__uhCs);
