// -----------------------------------------------------------------------------
// UH Dynamic Web Dark Engine — Module 2: CSS AST Compiler & Filter+ Breaker
// Compiles <style>, <link> (with privileged CORS+credentials proxy), CSS
// Nesting, @layer, @media, @supports, @container, @scope, @starting-style,
// adoptedStyleSheets, live insertRule(), and inline style="" mutations while
// enforcing a strict 100ms parse budget with Filter+ fallback & base shield.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCompiler) return;

    const api = C.api;
    const DC = C.darkCompiler;

    const PARSE_BUDGET_MS = 100.0;
    const MAX_COMPILED_CSS_CHARS = 420000;
    const FILTER_SVG_ID = "uh-dark-filter-svg";
    const FILTER_STYLE_ID = "uh-dark-filter-style";

    const BG_PROPS = new Set(["background", "background-color", "background-image"]);
    const FG_PROPS = new Set([
        "color", "caret-color", "text-decoration-color", "accent-color",
        "-webkit-text-fill-color", "fill", "stroke"
    ]);
    const BORDER_PROPS = new Set([
        "border", "border-color", "border-top", "border-right", "border-bottom", "border-left",
        "border-top-color", "border-right-color", "border-bottom-color", "border-left-color",
        "border-block", "border-block-color", "border-inline", "border-inline-color",
        "outline", "outline-color", "column-rule", "column-rule-color"
    ]);
    const SHADOW_PROPS = new Set(["box-shadow", "text-shadow"]);

    function classifyPropRole(prop) {
        const p = prop.toLowerCase();
        if (p.startsWith("--")) return "var";
        if (BG_PROPS.has(p)) return "bg";
        if (FG_PROPS.has(p)) return "fg";
        if (BORDER_PROPS.has(p)) return "border";
        if (SHADOW_PROPS.has(p)) return "shadow";
        return null;
    }

    function compileDeclaration(prop, val, important, mode) {
        const role = classifyPropRole(prop);
        if (!role) return null;

        if (role === "var") {
            const lines = DC.compileCustomPropDeclarations(prop, val, important, mode);
            return lines ? lines.join(" ") : null;
        }

        // Non-gradient url() background-images are handled carefully by the viewport media guard
        if (prop.toLowerCase() === "background-image" && !/gradient\s*\(/i.test(val) && val.indexOf("var(") === -1) {
            return null;
        }

        const rewritten = DC.rewriteCssValueColors(val, role, mode);
        if (!rewritten) return null;
        return `${prop}: ${rewritten}${important ? " !important" : ""};`;
    }

    function compileCssStyleDecl(styleDecl, mode) {
        if (!styleDecl || !styleDecl.length) return "";
        const out = [];
        for (let i = 0; i < styleDecl.length; i++) {
            const prop = styleDecl[i];
            if (!prop) continue;
            const val = styleDecl.getPropertyValue(prop);
            if (!val) continue;
            const imp = styleDecl.getPropertyPriority(prop) === "important";
            const compiled = compileDeclaration(prop, val, imp, mode);
            if (compiled) out.push(compiled);
        }
        return out.join(" ");
    }

    function compileRuleList(rules, budget, depth, mode) {
        if (!rules || !rules.length || depth > 8) return "";
        const chunks = [];
        const len = rules.length;
        for (let i = 0; i < len; i++) {
            if ((i & 31) === 31 && performance.now() >= budget.deadline) {
                budget.tripped = true;
                return "";
            }
            const r = rules[i];
            if (!r) continue;
            const type = r.type;

            if (type === 1 && r.selectorText && r.style) {
                const decls = compileCssStyleDecl(r.style, mode);
                let nestedCss = "";
                if (r.cssRules && r.cssRules.length > 0) {
                    nestedCss = compileRuleList(r.cssRules, budget, depth + 1, mode);
                    if (budget.tripped) return "";
                }
                if (decls && nestedCss) {
                    chunks.push(`${r.selectorText} { ${decls}\n${nestedCss}\n}`);
                } else if (decls) {
                    chunks.push(`${r.selectorText} { ${decls} }`);
                } else if (nestedCss) {
                    chunks.push(`${r.selectorText} {\n${nestedCss}\n}`);
                }
            } else if (type === 4 && r.cssRules) {
                const cond = (r.conditionText || (r.media && r.media.mediaText) || "").trim();
                if (cond && /\bprint\b/i.test(cond) && !/\bscreen\b/i.test(cond)) continue;
                if (cond && /prefers-color-scheme\s*:\s*light/i.test(cond)) continue;
                const inner = compileRuleList(r.cssRules, budget, depth + 1, mode);
                if (budget.tripped) return "";
                if (inner) {
                    if (/^\(\s*prefers-color-scheme\s*:\s*dark\s*\)$/i.test(cond)) {
                        chunks.push(inner);
                    } else {
                        chunks.push(`@media ${cond} {\n${inner}\n}`);
                    }
                }
            } else if (type === 12 && r.cssRules) {
                const inner = compileRuleList(r.cssRules, budget, depth + 1, mode);
                if (budget.tripped) return "";
                if (inner) chunks.push(`@supports ${r.conditionText} {\n${inner}\n}`);
            } else if (r.cssRules && typeof r.name === "string" && r.constructor && r.constructor.name === "CSSLayerBlockRule") {
                const inner = compileRuleList(r.cssRules, budget, depth + 1, mode);
                if (budget.tripped) return "";
                if (inner) {
                    const layerHead = r.name ? `@layer ${r.name}` : "@layer";
                    chunks.push(`${layerHead} {\n${inner}\n}`);
                }
            } else if (r.cssRules && r.conditionText && r.constructor && r.constructor.name === "CSSContainerRule") {
                const inner = compileRuleList(r.cssRules, budget, depth + 1, mode);
                if (budget.tripped) return "";
                if (inner) chunks.push(`@container ${r.conditionText} {\n${inner}\n}`);
            } else if (r.cssRules && r.cssRules.length > 0 && type !== 7 && type !== 8) {
                const inner = compileRuleList(r.cssRules, budget, depth + 1, mode);
                if (budget.tripped) return "";
                if (inner) {
                    const cname = r.constructor && r.constructor.name;
                    if (cname === "CSSStartingStyleRule") {
                        chunks.push(`@starting-style {\n${inner}\n}`);
                    } else if (cname === "CSSScopeRule" && (r.start || r.end)) {
                        const s = r.start ? `(${r.start})` : "";
                        const e = r.end ? ` to (${r.end})` : "";
                        chunks.push(`@scope ${s}${e} {\n${inner}\n}`);
                    } else {
                        chunks.push(inner);
                    }
                }
            }
        }
        return chunks.join("\n");
    }

    function compileRawCssText(cssText, budget, mode) {
        if (!cssText || typeof cssText !== "string") return "";
        if (performance.now() >= budget.deadline) {
            budget.tripped = true;
            return "";
        }
        try {
            const parserSheet = new CSSStyleSheet();
            parserSheet.replaceSync(cssText);
            return compileRuleList(parserSheet.cssRules, budget, 0, mode);
        } catch (_e) {
            return compileCssTextFallback(cssText, budget, mode);
        }
    }

    function compileCssTextFallback(cssText, budget, mode) {
        const clean = cssText.replace(/\/\*[\s\S]*?\*\//g, "");
        const out = [];
        const ruleRe = /([^{}@;]+)\{([^{}]+)\}/g;
        let m;
        let count = 0;
        while ((m = ruleRe.exec(clean)) !== null) {
            if ((++count & 31) === 0 && performance.now() >= budget.deadline) {
                budget.tripped = true;
                return "";
            }
            const sel = m[1].trim();
            const body = m[2].trim();
            if (!sel || !body) continue;
            const decls = body.split(";");
            const compiled = [];
            for (let i = 0; i < decls.length; i++) {
                const idx = decls[i].indexOf(":");
                if (idx <= 0) continue;
                const prop = decls[i].slice(0, idx).trim();
                let val = decls[i].slice(idx + 1).trim();
                let imp = false;
                if (/!important\s*$/i.test(val)) {
                    imp = true;
                    val = val.replace(/!important\s*$/i, "").trim();
                }
                const c = compileDeclaration(prop, val, imp, mode);
                if (c) compiled.push(c);
            }
            if (compiled.length > 0) {
                out.push(`${sel} { ${compiled.join(" ")} }`);
            }
        }
        return out.join("\n");
    }

    function compileSingleRuleText(ruleText, mode) {
        if (!ruleText || typeof ruleText !== "string") return "";
        const budget = { deadline: performance.now() + 8.0, tripped: false };
        return compileRawCssText(ruleText, budget, mode || "DARK");
    }

    function compileInlineStyleAttr(el, mode) {
        if (!el || el.nodeType !== 1) return false;
        const m = mode || "DARK";
        // Legacy HTML attributes (<body bgcolor>, <table bgcolor>, <font color>)
        try {
            if (el.hasAttribute("bgcolor") && !el.hasAttribute("data-uh-dk-bgc")) {
                el.setAttribute("data-uh-dk-bgc", "1");
                const rawBg = el.getAttribute("bgcolor");
                const cBg = DC.compileColorToken(rawBg, "bg", m);
                if (cBg) el.style.setProperty("background-color", cBg, "important");
            }
            if (el.tagName === "FONT" && el.hasAttribute("color") && !el.hasAttribute("data-uh-dk-fnt")) {
                el.setAttribute("data-uh-dk-fnt", "1");
                const cFg = DC.compileColorToken(el.getAttribute("color"), "fg", m);
                if (cFg) el.style.setProperty("color", cFg, "important");
            }
        } catch (_e) {}

        if (!el.style || !el.style.length) return false;
        const curStyleAttr = el.getAttribute("style") || "";
        if (el.getAttribute("data-uh-dk-inl") === curStyleAttr) return false;

        let mutated = false;
        const st = el.style;
        const propsToCheck = [];
        for (let i = 0; i < st.length; i++) {
            const p = st[i];
            if (classifyPropRole(p)) propsToCheck.push(p);
        }
        for (let i = 0; i < propsToCheck.length; i++) {
            const p = propsToCheck[i];
            const val = st.getPropertyValue(p);
            if (!val) continue;
            const prio = st.getPropertyPriority(p);
            const role = classifyPropRole(p);
            if (role === "var") {
                const baseKey = p.slice(2);
                const triple = /^\s*\d{1,3}\s*[,\s]\s*\d{1,3}\s*[,\s]\s*\d{1,3}\s*$/.test(val);
                if (!p.startsWith("--uh-") && !triple) {
                    const bgV = DC.rewriteCssValueColors(val, "bg", m);
                    const fgV = DC.rewriteCssValueColors(val, "fg", m);
                    const bdV = DC.rewriteCssValueColors(val, "border", m);
                    try {
                        if (bgV) { st.setProperty(`--uh-bg--${baseKey}`, bgV, prio); mutated = true; }
                        if (fgV) { st.setProperty(`--uh-fg--${baseKey}`, fgV, prio); mutated = true; }
                        if (bdV) { st.setProperty(`--uh-border--${baseKey}`, bdV, prio); mutated = true; }
                    } catch (_e) {}
                }
                const semRole = DC.inferCustomPropRole(p, val);
                if (semRole) {
                    const rw = DC.rewriteCssValueColors(val, semRole, m);
                    if (rw && rw !== val) {
                        try { st.setProperty(p, rw, prio); mutated = true; } catch (_e) {}
                    }
                }
                continue;
            }
            if (p === "background-image" && !/gradient\s*\(/i.test(val) && val.indexOf("var(") === -1) continue;
            const rewritten = DC.rewriteCssValueColors(val, role, m);
            if (rewritten && rewritten !== val) {
                try {
                    st.setProperty(p, rewritten, prio);
                    mutated = true;
                } catch (_e) {}
            }
        }
        if (mutated) {
            try { el.setAttribute("data-uh-dk-inl", el.getAttribute("style") || ""); } catch (_e) {}
        }
        return mutated;
    }

    function activateFilterPlusFallback(mode) {
        const html = document.documentElement;
        if (!html) return;
        html.classList.add("uh-dark-filter-fallback");

        if (!document.getElementById(FILTER_SVG_ID)) {
            try {
                const ns = "http://www.w3.org/2000/svg";
                const svg = document.createElementNS(ns, "svg");
                svg.id = FILTER_SVG_ID;
                svg.setAttribute("aria-hidden", "true");
                svg.style.cssText = "position:fixed;width:0;height:0;pointer-events:none;opacity:0;";
                const defs = document.createElementNS(ns, "defs");
                const filter = document.createElementNS(ns, "filter");
                filter.id = "uh-dark-filter-matrix";
                filter.setAttribute("color-interpolation-filters", "sRGB");
                const mat = document.createElementNS(ns, "feColorMatrix");
                mat.setAttribute("type", "matrix");
                mat.setAttribute(
                    "values",
                    "0.333 -0.667 -0.667 0 1 " +
                    "-0.667 0.333 -0.667 0 1 " +
                    "-0.667 -0.667 0.333 0 1 " +
                    "0 0 0 1 0"
                );
                filter.appendChild(mat);
                defs.appendChild(filter);
                svg.appendChild(defs);
                (document.body || html).appendChild(svg);
            } catch (_e) {}
        }

        let st = document.getElementById(FILTER_STYLE_ID);
        if (!st) {
            st = document.createElement("style");
            st.id = FILTER_STYLE_ID;
            (document.head || html).appendChild(st);
        }
        const bright = mode === "AMOLED" ? "0.86" : "0.94";
        const bgHex = mode === "AMOLED" ? "#000000" : "#121316";
        st.textContent = [
            `html.uh-dark-filter-fallback:not(.uh-reader-active) {`,
            `  background-color: ${bgHex} !important;`,
            `  filter: url(#uh-dark-filter-matrix) contrast(0.95) brightness(${bright}) !important;`,
            `}`,
            `html.uh-dark-filter-fallback:not(.uh-reader-active) img,`,
            `html.uh-dark-filter-fallback:not(.uh-reader-active) video,`,
            `html.uh-dark-filter-fallback:not(.uh-reader-active) picture,`,
            `html.uh-dark-filter-fallback:not(.uh-reader-active) canvas,`,
            `html.uh-dark-filter-fallback:not(.uh-reader-active) iframe,`,
            `html.uh-dark-filter-fallback:not(.uh-reader-active) [style*="background-image"] {`,
            `  filter: invert(1) hue-rotate(180deg) brightness(var(--uh-dk-img-bright, 0.90)) !important;`,
            `}`
        ].join("\n");
    }

    function deactivateFilterPlusFallback() {
        const html = document.documentElement;
        if (html) html.classList.remove("uh-dark-filter-fallback");
        const svg = document.getElementById(FILTER_SVG_ID);
        if (svg) svg.remove();
        const st = document.getElementById(FILTER_STYLE_ID);
        if (st) st.remove();
    }

    function createAstPipeline(opts) {
        const OWN_IDS = new Set([
            opts.VARS_STYLE_ID,
            opts.BASE_STYLE_ID,
            opts.RULES_STYLE_ID,
            opts.DYNAMIC_STYLE_ID,
            opts.SITEFIX_STYLE_ID,
            FILTER_STYLE_ID
        ]);

        const compiledByKey = new Map();
        const remoteCssTextByHref = new Map();
        const rawDynamicRules = [];
        const compiledDynamicChunks = [];
        const inFlightHrefs = new Set();
        let blockedExternalCount = 0;
        let lastCompiledMode = "DARK";
        let cumulativeParseMs = 0;
        let circuitTripped = false;
        let flushTimer = 0;

        function reset() {
            compiledByKey.clear();
            remoteCssTextByHref.clear();
            rawDynamicRules.length = 0;
            compiledDynamicChunks.length = 0;
            inFlightHrefs.clear();
            blockedExternalCount = 0;
            cumulativeParseMs = 0;
            circuitTripped = false;
            if (flushTimer) { clearTimeout(flushTimer); flushTimer = 0; }
            deactivateFilterPlusFallback();
            const html = document.documentElement;
            if (html) html.classList.remove("uh-dark-base-shield");
        }

        function getOrCreateStyleEl(id) {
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

        function writeCompiledRulesToDom() {
            if (circuitTripped) return "";
            const parts = [];
            let totalLen = 0;
            compiledByKey.forEach((css) => {
                if (!css) return;
                if (totalLen + css.length <= MAX_COMPILED_CSS_CHARS) {
                    parts.push(css);
                    totalLen += css.length;
                }
            });
            const joined = parts.join("\n");
            const el = getOrCreateStyleEl(opts.RULES_STYLE_ID);
            if (el && el.textContent !== joined) {
                el.textContent = joined;
            }
            return joined;
        }

        function appendDynamicRule(ruleText) {
            if (circuitTripped || !ruleText) return;
            const st = opts.getState();
            const compiled = compileSingleRuleText(ruleText, st.mode);
            if (!compiled) return;
            rawDynamicRules.push(ruleText);
            compiledDynamicChunks.push(compiled);
            if (rawDynamicRules.length > 500) {
                rawDynamicRules.splice(0, 100);
                compiledDynamicChunks.splice(0, 100);
            }
            const el = getOrCreateStyleEl(opts.DYNAMIC_STYLE_ID);
            if (el) el.textContent = compiledDynamicChunks.join("\n");
        }

        function tripCircuitBreaker() {
            if (circuitTripped) return;
            circuitTripped = true;
            const rEl = document.getElementById(opts.RULES_STYLE_ID);
            if (rEl) rEl.textContent = "";
            const dEl = document.getElementById(opts.DYNAMIC_STYLE_ID);
            if (dEl) dEl.textContent = "";
            const st = opts.getState();
            activateFilterPlusFallback(st.mode);
            if (typeof opts.onCircuitTripped === "function") opts.onCircuitTripped();
        }

        function fetchRemoteStylesheet(href) {
            if (circuitTripped || !href || inFlightHrefs.has(href) || compiledByKey.has("href:" + href)) return;
            inFlightHrefs.add(href);
            api.runtime.sendMessage({ type: "UH_FETCH_CSS", url: href }).then((res) => {
                inFlightHrefs.delete(href);
                const st = opts.getState();
                if (!st.enabled || st.bypassed || circuitTripped) return;
                if (!res || !res.ok || !res.css) {
                    blockedExternalCount++;
                    const html = document.documentElement;
                    if (html) html.classList.add("uh-dark-base-shield");
                    if (typeof opts.onSheetSettled === "function") opts.onSheetSettled();
                    return;
                }
                remoteCssTextByHref.set(href, res.css);
                const remaining = Math.max(4, PARSE_BUDGET_MS - cumulativeParseMs);
                const t0 = performance.now();
                const budget = { deadline: t0 + remaining, tripped: false };
                const compiled = compileRawCssText(res.css, budget, st.mode);
                cumulativeParseMs += (performance.now() - t0);
                if (budget.tripped || cumulativeParseMs > PARSE_BUDGET_MS) {
                    tripCircuitBreaker();
                    if (typeof opts.onSheetSettled === "function") opts.onSheetSettled();
                    return;
                }
                compiledByKey.set("href:" + href, compiled);
                const full = writeCompiledRulesToDom();
                if (typeof opts.onCompiledUpdated === "function") opts.onCompiledUpdated(full);
                if (typeof opts.onSheetSettled === "function") opts.onSheetSettled();
            }).catch(() => {
                inFlightHrefs.delete(href);
                blockedExternalCount++;
                const html = document.documentElement;
                if (html) html.classList.add("uh-dark-base-shield");
                if (typeof opts.onSheetSettled === "function") opts.onSheetSettled();
            });
        }

        function scanAllStylesheets() {
            const st = opts.getState();
            if (!st.enabled || st.bypassed || circuitTripped) return "";
            const modeChanged = lastCompiledMode !== st.mode;
            if (modeChanged) {
                lastCompiledMode = st.mode;
                compiledByKey.clear();
                compiledDynamicChunks.length = 0;
                cumulativeParseMs = 0;
            }

            const t0 = performance.now();
            const remaining = Math.max(4, PARSE_BUDGET_MS - cumulativeParseMs);
            const budget = { deadline: t0 + remaining, tripped: false };
            let anyUpdated = modeChanged;

            const sheets = document.styleSheets;
            if (sheets) {
                for (let i = 0; i < sheets.length; i++) {
                    const sheet = sheets[i];
                    if (!sheet || sheet.disabled) continue;
                    const owner = sheet.ownerNode;
                    if (owner && owner.id && OWN_IDS.has(owner.id)) continue;
                    const mediaTxt = (sheet.media && sheet.media.mediaText || "").toLowerCase();
                    if (mediaTxt && mediaTxt.indexOf("print") !== -1 && mediaTxt.indexOf("screen") === -1) continue;

                    const href = sheet.href || "";
                    if (href) {
                        const key = "href:" + href;
                        if (compiledByKey.has(key)) continue;
                        if (remoteCssTextByHref.has(href)) {
                            const compiled = compileRawCssText(remoteCssTextByHref.get(href), budget, st.mode);
                            if (budget.tripped) break;
                            compiledByKey.set(key, compiled);
                            anyUpdated = true;
                            continue;
                        }
                        try {
                            const rules = sheet.cssRules;
                            const compiled = compileRuleList(rules, budget, 0, st.mode);
                            if (budget.tripped) break;
                            compiledByKey.set(key, compiled);
                            anyUpdated = true;
                        } catch (_corsErr) {
                            fetchRemoteStylesheet(href);
                        }
                    } else if (owner) {
                        const rawTxt = owner.textContent || "";
                        const sig = `inline:${i}:${rawTxt.length}:${rawTxt.slice(0, 24)}:${rawTxt.slice(-24)}`;
                        if (compiledByKey.has(sig)) continue;
                        try {
                            const rules = sheet.cssRules;
                            const compiled = compileRuleList(rules, budget, 0, st.mode);
                            if (budget.tripped) break;
                            compiledByKey.set(sig, compiled);
                            anyUpdated = true;
                        } catch (_e) {}
                    }
                }
            }

            try {
                const adopted = document.adoptedStyleSheets;
                if (adopted && adopted.length) {
                    for (let i = 0; i < adopted.length; i++) {
                        const sheet = adopted[i];
                        if (!sheet || sheet.__uhDarkOwn) continue;
                        const key = `adopted:${i}:${sheet.cssRules ? sheet.cssRules.length : 0}`;
                        if (compiledByKey.has(key)) continue;
                        const compiled = compileRuleList(sheet.cssRules, budget, 0, st.mode);
                        if (budget.tripped) break;
                        compiledByKey.set(key, compiled);
                        anyUpdated = true;
                    }
                }
            } catch (_e) {}

            if (modeChanged && !budget.tripped && rawDynamicRules.length > 0) {
                for (let i = 0; i < rawDynamicRules.length; i++) {
                    const c = compileSingleRuleText(rawDynamicRules[i], st.mode);
                    if (c) compiledDynamicChunks.push(c);
                }
                const dEl = getOrCreateStyleEl(opts.DYNAMIC_STYLE_ID);
                if (dEl) dEl.textContent = compiledDynamicChunks.join("\n");
            }

            cumulativeParseMs += (performance.now() - t0);
            if (budget.tripped || cumulativeParseMs > PARSE_BUDGET_MS) {
                tripCircuitBreaker();
                return "";
            }

            const full = writeCompiledRulesToDom();
            if (anyUpdated && typeof opts.onCompiledUpdated === "function") {
                opts.onCompiledUpdated(full);
            }
            return full;
        }

        function scheduleScan(delayMs) {
            if (flushTimer || circuitTripped) return;
            flushTimer = setTimeout(() => {
                flushTimer = 0;
                scanAllStylesheets();
            }, typeof delayMs === "number" ? delayMs : 30);
        }

        return {
            scanAllStylesheets,
            scheduleScan,
            appendDynamicRule,
            compileInlineStyleAttr: (el) => compileInlineStyleAttr(el, opts.getState().mode),
            hasInFlight: () => inFlightHrefs.size > 0,
            hasBlockedExternal: () => blockedExternalCount > 0,
            isCircuitTripped: () => circuitTripped,
            syncFilterFallbackMode: (mode) => {
                if (circuitTripped) activateFilterPlusFallback(mode);
            },
            reset
        };
    }

    C.darkAst = {
        createAstPipeline,
        compileInlineStyleAttr,
        compileSingleRuleText,
        deactivateFilterPlusFallback
    };
})(globalThis.__uhCs);
