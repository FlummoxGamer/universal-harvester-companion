// -----------------------------------------------------------------------------
// UH Bridge Content Module 2A-2: Dark Engine CSSOM & Raw CSS Transformer
// Merges color primitives from C.darkColors into C.darkCss for callers.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkColors) return;
    const DC = C.darkColors;

    function pushDecl(stmt, res) {
        const idx = stmt.indexOf(":");
        if (idx <= 0) return;
        const prop = stmt.slice(0, idx).trim();
        const val = stmt.slice(idx + 1).trim();
        if (prop && val) res.push([prop, val]);
    }

    function splitCssDeclarations(block) {
        const res = [];
        let cur = "";
        let depth = 0;
        let quote = "";
        for (let i = 0; i < block.length; i++) {
            const ch = block[i];
            if (quote) {
                cur += ch;
                if (ch === quote && block[i - 1] !== "\\") quote = "";
                continue;
            }
            if (ch === '"' || ch === "'") {
                quote = ch;
                cur += ch;
            } else if (ch === "(") {
                depth++;
                cur += ch;
            } else if (ch === ")") {
                if (depth > 0) depth--;
                cur += ch;
            } else if (ch === ";" && depth === 0) {
                pushDecl(cur, res);
                cur = "";
            } else {
                cur += ch;
            }
        }
        pushDecl(cur, res);
        return res;
    }

    // Page-wide custom-property usage role index: maps `--obfuscatedVar` -> "text" | "svg" | "border" | "shadow" | "bg"
    // based on actual property consumption (`color: var(--YLNNHc)`), solving obfuscated search-engine variables.
    const varRoleIndex = new Map();
    const VAR_REF_RE = /var\(\s*(--[a-zA-Z0-9_-]+)/g;
    const ROLE_PRIORITY = { bg: 1, shadow: 2, border: 3, svg: 4, text: 5 };

    function recordVarRole(varName, role) {
        if (!varName || !role) return false;
        const prev = varRoleIndex.get(varName);
        if (!prev || (ROLE_PRIORITY[role] || 0) > (ROLE_PRIORITY[prev] || 0)) {
            varRoleIndex.set(varName, role);
            return prev !== role;
        }
        return false;
    }

    function roleForPropertyName(propLower) {
        if (propLower === "color" || propLower === "caret-color" || propLower === "text-decoration-color") return "text";
        if (propLower === "fill" || propLower === "stroke") return "svg";
        if (
            propLower === "border-color" || propLower === "border-top-color" || propLower === "border-right-color" ||
            propLower === "border-bottom-color" || propLower === "border-left-color" || propLower === "border" ||
            propLower === "border-top" || propLower === "border-right" || propLower === "border-bottom" ||
            propLower === "border-left" || propLower === "outline-color" || propLower === "outline" ||
            propLower === "column-rule-color"
        ) return "border";
        if (propLower === "box-shadow") return "shadow";
        if (propLower === "background-color" || propLower === "background" || propLower === "background-image") return "bg";
        return "";
    }

    function indexVarsInDeclaration(rawProp, rawVal) {
        if (!rawProp || !rawVal || rawVal.indexOf("var(") === -1) return false;
        const propLower = rawProp.trim().toLowerCase();
        if (propLower.startsWith("--")) return false;
        const role = roleForPropertyName(propLower);
        if (!role) return false;
        let updated = false;
        VAR_REF_RE.lastIndex = 0;
        let m;
        while ((m = VAR_REF_RE.exec(rawVal)) !== null) {
            if (recordVarRole(m[1], role)) updated = true;
        }
        return updated;
    }

    function indexRuleListVarRoles(rules) {
        if (!rules) return false;
        let updated = false;
        const max = Math.min(rules.length, 25000);
        for (let i = 0; i < max; i++) {
            const rule = rules[i];
            if (!rule) continue;
            if (rule.type === 1 && rule.style) {
                const st = rule.style;
                const len = st.length || 0;
                for (let j = 0; j < len; j++) {
                    const p = st.item(j);
                    if (!p || p.charCodeAt(0) === 45) continue; // skip --custom props
                    const v = st.getPropertyValue(p);
                    if (v && v.indexOf("var(") !== -1 && indexVarsInDeclaration(p, v)) {
                        updated = true;
                    }
                }
            }
            if (rule.cssRules && rule.cssRules.length > 0) {
                if (rule.type === 4 && /prefers-color-scheme\s*:\s*light/i.test(rule.conditionText || "")) continue;
                if (indexRuleListVarRoles(rule.cssRules)) updated = true;
            }
        }
        return updated;
    }

    function indexRawCssVarRoles(rawCss) {
        if (!rawCss || rawCss.indexOf("var(") === -1) return false;
        let updated = false;
        const declRe = /([a-z-]+)\s*:\s*([^;{}]*var\(\s*--[^;{}]*)/gi;
        let m;
        while ((m = declRe.exec(rawCss)) !== null) {
            if (indexVarsInDeclaration(m[1], m[2])) updated = true;
        }
        return updated;
    }

    function resetVarRoleIndex() {
        varRoleIndex.clear();
    }

    function processPropValue(rawProp, rawVal, outProps, enhanceDark, siteMode) {
        const trimmedProp = rawProp.trim();
        const prop = trimmedProp.toLowerCase();
        const val = rawVal.replace(/\s*!important\s*$/i, "").trim();
        if (!val) return;

        if (trimmedProp.startsWith("--")) {
            let role = varRoleIndex.get(trimmedProp) || "";
            if (!role) {
                if (/text|fg|foreground|ink|font|label|title|heading|muted|subtext|link|anchor|caption|placeholder|icon/i.test(prop)) {
                    role = "text";
                } else if (/border|divider|outline|hairline|stroke|line|separator/i.test(prop)) {
                    role = "border";
                } else if (/shadow/i.test(prop)) {
                    role = "shadow";
                } else {
                    role = "bg";
                }
            }
            const nextVar = DC.rewriteColorsInValue(val, role, enhanceDark, siteMode);
            if (nextVar) outProps.push(trimmedProp + ": " + nextVar);
            return;
        }

        if (prop === "background-color" || prop === "background") {
            if (prop === "background" && val.indexOf("url(") !== -1 && val.indexOf("gradient") === -1) {
                const tailReplaced = DC.rewriteColorsInValue(val.replace(/url\([^)]*\)/gi, "__UH_URL__"), "bg", enhanceDark, siteMode);
                if (tailReplaced) {
                    const urlMatch = val.match(/url\([^)]*\)/i);
                    const restored = urlMatch ? tailReplaced.replace("__UH_URL__", urlMatch[0]) : tailReplaced;
                    outProps.push("background: " + restored + " !important");
                }
                return;
            }
            const nextBg = DC.rewriteColorsInValue(val, "bg", enhanceDark, siteMode);
            if (nextBg) outProps.push(prop + ": " + nextBg + " !important");
            return;
        }

        if (prop === "background-image") {
            if (val.indexOf("gradient") !== -1) {
                const nextGrad = DC.rewriteColorsInValue(val, "bg", enhanceDark, siteMode);
                if (nextGrad) outProps.push("background-image: " + nextGrad + " !important");
            }
            return;
        }

        if (prop === "color" || prop === "caret-color" || prop === "text-decoration-color") {
            const nextFg = DC.rewriteColorsInValue(val, "text", enhanceDark, siteMode);
            if (nextFg) outProps.push(prop + ": " + nextFg + " !important");
            return;
        }

        if (
            prop === "border-color" || prop === "border-top-color" || prop === "border-right-color" ||
            prop === "border-bottom-color" || prop === "border-left-color" || prop === "border" ||
            prop === "border-top" || prop === "border-right" || prop === "border-bottom" ||
            prop === "border-left" || prop === "outline-color" || prop === "outline" ||
            prop === "column-rule-color"
        ) {
            const nextBd = DC.rewriteColorsInValue(val, "border", enhanceDark, siteMode);
            if (nextBd) outProps.push(prop + ": " + nextBd + " !important");
            return;
        }

        if (prop === "box-shadow") {
            const nextSh = DC.rewriteColorsInValue(val, "shadow", enhanceDark, siteMode);
            if (nextSh) outProps.push("box-shadow: " + nextSh + " !important");
            return;
        }

        if (prop === "fill" || prop === "stroke") {
            const nextSvg = DC.rewriteColorsInValue(val, "svg", enhanceDark, siteMode);
            if (nextSvg) outProps.push(prop + ": " + nextSvg + " !important");
        }
    }

    function transformDeclarationBlock(styleTextOrObj, isCssStyleDecl, enhanceDark, siteMode) {
        const outProps = [];
        if (isCssStyleDecl && styleTextOrObj) {
            const len = styleTextOrObj.length || 0;
            for (let i = 0; i < len; i++) {
                const prop = styleTextOrObj.item(i);
                if (!prop) continue;
                const val = styleTextOrObj.getPropertyValue(prop);
                if (val) processPropValue(prop, val, outProps, enhanceDark, siteMode);
            }
        } else if (typeof styleTextOrObj === "string") {
            const decls = splitCssDeclarations(styleTextOrObj);
            for (let i = 0; i < decls.length; i++) {
                processPropValue(decls[i][0], decls[i][1], outProps, enhanceDark, siteMode);
            }
        }
        return outProps.length > 0 ? outProps.join("; ") : "";
    }

    function scopeSelector(selectorText, activeClass) {
        if (!selectorText) return "";
        const parts = selectorText.split(",");
        const scoped = [];
        for (let i = 0; i < parts.length; i++) {
            const sel = parts[i].trim();
            if (!sel || sel.indexOf("#uh-reader") !== -1) continue;
            if (/^html\b/i.test(sel)) {
                scoped.push("html." + activeClass + ":not(.uh-reader-active)" + sel.slice(4));
            } else if (/^:root\b/i.test(sel)) {
                scoped.push("html." + activeClass + ":not(.uh-reader-active)" + sel.slice(5));
            } else {
                scoped.push("html." + activeClass + ":not(.uh-reader-active) " + sel);
            }
        }
        return scoped.join(", ");
    }

    function resolveGroupingHeader(rule) {
        if (!rule) return "";
        const ctor = (rule.constructor && rule.constructor.name) || "";
        if (rule.type === 4 || ctor === "CSSMediaRule") {
            const cond = rule.conditionText || "";
            if (/prefers-color-scheme\s*:\s*light/i.test(cond)) return "__SKIP__";
            return cond ? ("@media " + cond) : "";
        }
        if (rule.type === 12 || ctor === "CSSSupportsRule") {
            return "@supports " + (rule.conditionText || "");
        }
        if (ctor === "CSSContainerRule") {
            const prefix = rule.containerName ? (rule.containerName + " ") : "";
            const cond = rule.containerQuery || rule.conditionText || "";
            return cond ? ("@container " + prefix + cond) : "";
        }
        if (ctor === "CSSLayerBlockRule") {
            // Unwrap @layer so our transformed rules win cascade cleanly regardless of layer order
            return "";
        }
        if (ctor === "CSSScopeRule") {
            const start = rule.start ? ("(" + rule.start + ")") : "";
            const end = rule.end ? (" to (" + rule.end + ")") : "";
            return (start || end) ? ("@scope " + start + end).trim() : "";
        }
        if (ctor === "CSSStartingStyleRule") {
            return "@starting-style";
        }
        return "";
    }

    function processCssRuleList(rules, outCssParts, enhanceDark, siteMode, activeClass, isNestedInStyle) {
        if (!rules) return;
        const max = Math.min(rules.length, 25000);
        for (let i = 0; i < max; i++) {
            const rule = rules[i];
            if (!rule) continue;
            if (rule.type === 1) {
                const decl = transformDeclarationBlock(rule.style, true, enhanceDark, siteMode);
                const nestedParts = [];
                if (rule.cssRules && rule.cssRules.length > 0) {
                    processCssRuleList(rule.cssRules, nestedParts, enhanceDark, siteMode, activeClass, true);
                }
                if (decl || nestedParts.length > 0) {
                    const sel = isNestedInStyle ? (rule.selectorText || "") : scopeSelector(rule.selectorText, activeClass);
                    if (sel) {
                        const body = (decl ? (decl + ";") : "") + (nestedParts.length > 0 ? ("\n" + nestedParts.join("\n")) : "");
                        outCssParts.push(sel + " { " + body + " }");
                    }
                }
            } else if (rule.cssRules && rule.cssRules.length > 0) {
                const header = resolveGroupingHeader(rule);
                if (header === "__SKIP__") continue;
                const innerParts = [];
                processCssRuleList(rule.cssRules, innerParts, enhanceDark, siteMode, activeClass, isNestedInStyle);
                if (innerParts.length > 0) {
                    if (header) {
                        outCssParts.push(header + " {\n" + innerParts.join("\n") + "\n}");
                    } else {
                        for (let k = 0; k < innerParts.length; k++) outCssParts.push(innerParts[k]);
                    }
                }
            }
        }
    }

    function stripCssComments(text) {
        return text.replace(/\/\*[\s\S]*?\*\//g, "");
    }

    function findClosingBrace(str, start) {
        let depth = 1;
        let quote = "";
        for (let i = start; i < str.length; i++) {
            const ch = str[i];
            if (quote) {
                if (ch === quote && str[i - 1] !== "\\") quote = "";
                continue;
            }
            if (ch === '"' || ch === "'") quote = ch;
            else if (ch === "{") depth++;
            else if (ch === "}") {
                depth--;
                if (depth === 0) return i;
            }
        }
        return str.length;
    }

    function transformRawCssText(rawCss, enhanceDark, siteMode, activeClass) {
        if (!rawCss || rawCss.length < 4) return "";
        const css = stripCssComments(rawCss);
        indexRawCssVarRoles(css);
        const out = [];
        const n = css.length;

        function parseBlock(startIdx, stopChar) {
            let buf = "";
            let quote = "";
            let idx = startIdx;
            while (idx < n) {
                const ch = css[idx];
                if (quote) {
                    buf += ch;
                    if (ch === quote && css[idx - 1] !== "\\") quote = "";
                    idx++;
                    continue;
                }
                if (ch === '"' || ch === "'") { quote = ch; buf += ch; idx++; continue; }
                if (stopChar && ch === stopChar) return { next: idx + 1 };
                if (ch === "{") {
                    const header = buf.trim();
                    buf = "";
                    idx++;
                    const isGroupAtRule = header.startsWith("@media") || header.startsWith("@supports") ||
                        header.startsWith("@layer") || header.startsWith("@container") || header.startsWith("@scope");
                    if (isGroupAtRule) {
                        if (header.startsWith("@media") && /prefers-color-scheme\s*:\s*light/i.test(header)) {
                            idx = Math.min(n, findClosingBrace(css, idx) + 1);
                            continue;
                        }
                        const nestedStart = out.length;
                        idx = parseBlock(idx, "}").next;
                        const nested = out.splice(nestedStart);
                        if (nested.length > 0) {
                            if (header.startsWith("@layer")) {
                                for (let k = 0; k < nested.length; k++) out.push(nested[k]);
                            } else {
                                out.push(header + " {\n" + nested.join("\n") + "\n}");
                            }
                        }
                        continue;
                    }
                    if (header.startsWith("@")) {
                        idx = Math.min(n, findClosingBrace(css, idx) + 1);
                        continue;
                    }
                    const bodyEnd = findClosingBrace(css, idx);
                    const declText = css.slice(idx, bodyEnd);
                    idx = bodyEnd + 1;
                    const transformed = transformDeclarationBlock(declText, false, enhanceDark, siteMode);
                    if (transformed) {
                        const scoped = scopeSelector(header, activeClass);
                        if (scoped) out.push(scoped + " { " + transformed + "; }");
                    }
                } else if (ch === ";") {
                    buf = "";
                    idx++;
                } else {
                    buf += ch;
                    idx++;
                }
            }
            return { next: idx };
        }

        parseBlock(0, null);
        return out.join("\n");
    }

    C.darkCss = Object.assign({}, DC, {
        scopeSelector,
        transformDeclarationBlock,
        processCssRuleList,
        transformRawCssText,
        indexRuleListVarRoles,
        indexRawCssVarRoles,
        resetVarRoleIndex
    });
})(globalThis.__uhCs);
