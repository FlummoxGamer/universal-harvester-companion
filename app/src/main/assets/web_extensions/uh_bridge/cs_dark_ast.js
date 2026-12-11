// -----------------------------------------------------------------------------
// UH Next-Gen Web Dark Engine — Module 2: CSS AST Engine & Filter+ Circuit Breaker
// Parses <style>, <link> (with privileged CORS @import fetch), inline style=""
// mutations, and live CSS-in-JS insertRule() injections while preserving @layer,
// @media, @supports, and @container specificity blocks intact. Enforces a strict
// <100ms parse time budget with seamless SVG <feColorMatrix> Filter+ fallback.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCompiler) return;

    const api = C.api;
    const DC = C.darkCompiler;

    const PARSE_BUDGET_MS = 100.0;
    const MAX_COMPILED_CSS_CHARS = 380000;
    const FILTER_SVG_ID = "uh-dark-filter-svg";
    const FILTER_STYLE_ID = "uh-dark-filter-style";

    const BG_PROPS = new Set(["background", "background-color", "background-image"]);
    const FG_PROPS = new Set(["color", "caret-color", "text-decoration-color", "fill", "stroke"]);
    const BORDER_PROPS = new Set([
        "border", "border-color", "border-top", "border-right", "border-bottom", "border-left",
        "border-top-color", "border-right-color", "border-bottom-color", "border-left-color",
        "border-block-color", "border-inline-color", "outline", "outline-color", "column-rule-color"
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

    function compileDeclaration(prop, val, important) {
        const role = classifyPropRole(prop);
        if (!role) return null;

        let effectiveRole = role;
        if (role === "var") {
            effectiveRole = DC.inferCustomPropRole(prop, val);
            if (!effectiveRole) return null;
        }

        // Preserve non-gradient url() background-images untouched (handled by viewport media guard)
        if (prop.toLowerCase() === "background-image" && !/gradient\s*\(/i.test(val)) {
            return null;
        }

        const rewritten = DC.rewriteCssValueColors(val, effectiveRole);
        if (!rewritten) return null;
        return `${prop}: ${rewritten}${important ? " !important" : ""};`;
    }

    // Parse a CSSStyleDeclaration via CSSOM without regex fragility
    function compileCssStyleDecl(styleDecl) {
        if (!styleDecl || !styleDecl.length) return "";
        const out = [];
        for (let i = 0; i < styleDecl.length; i++) {
            const prop = styleDecl[i];
            if (!prop) continue;
            const val = styleDecl.getPropertyValue(prop);
            if (!val) continue;
            const imp = styleDecl.getPropertyPriority(prop) === "important";
            const compiled = compileDeclaration(prop, val, imp);
            if (compiled) out.push(compiled);
        }
        return out.join(" ");
    }

    // Recursively compile CSSRuleList preserving @layer, @media, @supports, @container, @scope
    function compileRuleList(rules, budget, depth) {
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
                // CSSStyleRule
                const decls = compileCssStyleDecl(r.style);
                if (decls) {
                    chunks.push(`${r.selectorText} { ${decls} }`);
                }
            } else if (type === 4 && r.cssRules) {
                // CSSMediaRule
                const cond = (r.conditionText || (r.media && r.media.mediaText) || "").trim();
                if (cond && /\bprint\b/i.test(cond) && !/\bscreen\b/i.test(cond)) continue;
                // Skip explicit prefers-color-scheme: light blocks
                if (cond && /prefers-color-scheme\s*:\s*light/i.test(cond)) continue;
                const inner = compileRuleList(r.cssRules, budget, depth + 1);
                if (budget.tripped) return "";
                if (inner) chunks.push(`@media ${cond} {\n${inner}\n}`);
            } else if (type === 12 && r.cssRules) {
                // CSSSupportsRule
                const inner = compileRuleList(r.cssRules, budget, depth + 1);
                if (budget.tripped) return "";
                if (inner) chunks.push(`@supports ${r.conditionText} {\n${inner}\n}`);
            } else if (r.cssRules && typeof r.name === "string" && r.constructor && r.constructor.name === "CSSLayerBlockRule") {
                // CSSLayerBlockRule (@layer foo { ... })
                const inner = compileRuleList(r.cssRules, budget, depth + 1);
                if (budget.tripped) return "";
                if (inner) {
                    const layerHead = r.name ? `@layer ${r.name}` : "@layer";
                    chunks.push(`${layerHead} {\n${inner}\n}`);
                }
            } else if (r.cssRules && r.conditionText && r.constructor && r.constructor.name === "CSSContainerRule") {
                // CSSContainerRule (@container ...)
                const inner = compileRuleList(r.cssRules, budget, depth + 1);
                if (budget.tripped) return "";
                if (inner) chunks.push(`@container ${r.conditionText} {\n${inner}\n}`);
            } else if (r.cssRules && r.cssRules.length > 0 && type !== 7 && type !== 8) {
                // Generic nested grouping rule (@scope, etc.)
                const inner = compileRuleList(r.cssRules, budget, depth + 1);
                if (budget.tripped) return "";
                if (inner) chunks.push(inner);
            }
        }
        return chunks.join("\n");
    }

    // Parse raw fetched CSS text using Gecko's native offscreen CSSStyleSheet parser
    // (10x faster and 100% spec-compliant for @layer, @media, @supports, CSS nesting)
    function compileRawCssText(cssText, budget) {
        if (!cssText || typeof cssText !== "string") return "";
        if (performance.now() >= budget.deadline) {
            budget.tripped = true;
            return "";
        }
        try {
            const parserSheet = new CSSStyleSheet();
            parserSheet.replaceSync(cssText);
            return compileRuleList(parserSheet.cssRules, budget, 0);
        } catch (_e) {
            // Fallback lightweight block parser if constructable stylesheet fails on malformed CSS
            return compileCssTextFallback(cssText, budget);
        }
    }

    function compileCssTextFallback(cssText, budget) {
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
                const c = compileDeclaration(prop, val, imp);
                if (c) compiled.push(c);
            }
            if (compiled.length > 0) {
                out.push(`${sel} { ${compiled.join(" ")} }`);
            }
        }
        return out.join("\n");
    }

    function compileSingleRuleText(ruleText) {
        if (!ruleText || typeof ruleText !== "string") return "";
        const budget = { deadline: performance.now() + 8.0, tripped: false };
        return compileRawCssText(ruleText, budget);
    }

    // Rewrite inline style="" attribute safely while preserving non-color properties
    function compileInlineStyleAttr(el) {
        if (!el || el.nodeType !== 1 || !el.style || !el.style.length) return false;
        if (el.getAttribute("data-uh-dk-inl") === el.getAttribute("style")) return false;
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
            const role = classifyPropRole(p);
            const effectiveRole = role === "var" ? DC.inferCustomPropRole(p, val) : role;
            if (!effectiveRole) continue;
            if (p === "background-image" && !/gradient\s*\(/i.test(val)) continue;
            const rewritten = DC.rewriteCssValueColors(val, effectiveRole);
            if (rewritten && rewritten !== val) {
                const prio = st.getPropertyPriority(p);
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

    // -------------------------------------------------------------------------
    // Filter+ Circuit Breaker (<feColorMatrix> SVG fallback when parse > 100ms)
    // -------------------------------------------------------------------------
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
                // Luminance-inverting hue-preserving Filter+ color matrix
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

    // -------------------------------------------------------------------------
    // Stylesheet Pipeline Controller
    // -------------------------------------------------------------------------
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
        const inFlightHrefs = new Set();
        const dynamicRulesChunks = [];
        let cumulativeParseMs = 0;
        let circuitTripped = false;
        let flushTimer = 0;

        function reset() {
            compiledByKey.clear();
            inFlightHrefs.clear();
            dynamicRulesChunks.length = 0;
            cumulativeParseMs = 0;
            circuitTripped = false;
            if (flushTimer) { clearTimeout(flushTimer); flushTimer = 0; }
            deactivateFilterPlusFallback();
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
            if (circuitTripped) return;
            const compiled = compileSingleRuleText(ruleText);
            if (!compiled) return;
            dynamicRulesChunks.push(compiled);
            if (dynamicRulesChunks.length > 600) {
                dynamicRulesChunks.splice(0, 100);
            }
            const el = getOrCreateStyleEl(opts.DYNAMIC_STYLE_ID);
            if (el) {
                el.textContent = dynamicRulesChunks.join("\n");
            }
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
                    if (typeof opts.onSheetSettled === "function") opts.onSheetSettled();
                    return;
                }
                const remaining = Math.max(4, PARSE_BUDGET_MS - cumulativeParseMs);
                const t0 = performance.now();
                const budget = { deadline: t0 + remaining, tripped: false };
                const compiled = compileRawCssText(res.css, budget);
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
                if (typeof opts.onSheetSettled === "function") opts.onSheetSettled();
            });
        }

        function scanAllStylesheets() {
            const st = opts.getState();
            if (!st.enabled || st.bypassed || circuitTripped) return "";

            const t0 = performance.now();
            const remaining = Math.max(4, PARSE_BUDGET_MS - cumulativeParseMs);
            const budget = { deadline: t0 + remaining, tripped: false };
            let anyUpdated = false;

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
                        try {
                            const rules = sheet.cssRules;
                            const compiled = compileRuleList(rules, budget, 0);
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
                            const compiled = compileRuleList(rules, budget, 0);
                            if (budget.tripped) break;
                            compiledByKey.set(sig, compiled);
                            anyUpdated = true;
                        } catch (_e) {}
                    }
                }
            }

            // Also inspect document.adoptedStyleSheets (Lit / Web Components / modern frameworks)
            try {
                const adopted = document.adoptedStyleSheets;
                if (adopted && adopted.length) {
                    for (let i = 0; i < adopted.length; i++) {
                        const sheet = adopted[i];
                        if (!sheet || sheet.__uhDarkOwn) continue;
                        const key = `adopted:${i}:${sheet.cssRules ? sheet.cssRules.length : 0}`;
                        if (compiledByKey.has(key)) continue;
                        const compiled = compileRuleList(sheet.cssRules, budget, 0);
                        if (budget.tripped) break;
                        compiledByKey.set(key, compiled);
                        anyUpdated = true;
                    }
                }
            } catch (_e) {}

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
            }, typeof delayMs === "number" ? delayMs : 40);
        }

        return {
            scanAllStylesheets,
            scheduleScan,
            appendDynamicRule,
            compileInlineStyleAttr,
            hasInFlight: () => inFlightHrefs.size > 0,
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
