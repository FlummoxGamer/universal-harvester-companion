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

    function processPropValue(rawProp, rawVal, outProps, enhanceDark, siteMode) {
        const prop = rawProp.trim().toLowerCase();
        const val = rawVal.replace(/\s*!important\s*$/i, "").trim();
        if (!val) return;

        if (rawProp.trim().startsWith("--")) {
            let role = "bg";
            if (/text|fg|foreground|ink|font|label|title|heading|muted|subtext/i.test(prop)) {
                role = "text";
            } else if (/border|divider|outline|hairline|stroke|line/i.test(prop)) {
                role = "border";
            } else if (/shadow/i.test(prop)) {
                role = "shadow";
            }
            const nextVar = DC.rewriteColorsInValue(val, role, enhanceDark, siteMode);
            if (nextVar) outProps.push(rawProp.trim() + ": " + nextVar);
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

    function processCssRuleList(rules, outCssParts, enhanceDark, siteMode, activeClass) {
        if (!rules) return;
        const max = Math.min(rules.length, 2400);
        for (let i = 0; i < max; i++) {
            const rule = rules[i];
            if (!rule) continue;
            if (rule.type === 1) {
                const decl = transformDeclarationBlock(rule.style, true, enhanceDark, siteMode);
                if (decl) {
                    const sel = scopeSelector(rule.selectorText, activeClass);
                    if (sel) outCssParts.push(sel + " { " + decl + "; }");
                }
            } else if (rule.type === 4) {
                const cond = rule.conditionText || "";
                if (/prefers-color-scheme\s*:\s*light/i.test(cond)) continue;
                const innerParts = [];
                processCssRuleList(rule.cssRules, innerParts, enhanceDark, siteMode, activeClass);
                if (innerParts.length > 0) {
                    outCssParts.push("@media " + cond + " {\n" + innerParts.join("\n") + "\n}");
                }
            } else if (rule.type === 12) {
                const innerParts = [];
                processCssRuleList(rule.cssRules, innerParts, enhanceDark, siteMode, activeClass);
                if (innerParts.length > 0) {
                    outCssParts.push("@supports " + (rule.conditionText || "") + " {\n" + innerParts.join("\n") + "\n}");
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
                    if (header.startsWith("@media") || header.startsWith("@supports") || header.startsWith("@layer")) {
                        if (header.startsWith("@media") && /prefers-color-scheme\s*:\s*light/i.test(header)) {
                            idx = Math.min(n, findClosingBrace(css, idx) + 1);
                            continue;
                        }
                        const nestedStart = out.length;
                        idx = parseBlock(idx, "}").next;
                        const nested = out.splice(nestedStart);
                        if (nested.length > 0) out.push(header + " {\n" + nested.join("\n") + "\n}");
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
        transformRawCssText
    });
})(globalThis.__uhCs);
