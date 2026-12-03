// -----------------------------------------------------------------------------
// UH Bridge Content Module 2A: Dark Engine Perceptual Color & CSS Rule Engine
// Stateless color parsing, HSL perceptual remapping, CSSOM & raw CSS parser.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const NAMED_COLORS = {
        white: [255, 255, 255, 1],
        snow: [255, 250, 250, 1],
        honeydew: [240, 255, 240, 1],
        mintcream: [245, 255, 250, 1],
        azure: [240, 255, 255, 1],
        aliceblue: [240, 248, 255, 1],
        ghostwhite: [248, 248, 255, 1],
        whitesmoke: [245, 245, 245, 1],
        seashell: [255, 245, 238, 1],
        beige: [245, 245, 220, 1],
        oldlace: [253, 245, 230, 1],
        floralwhite: [255, 250, 240, 1],
        ivory: [255, 255, 240, 1],
        antiquewhite: [250, 235, 215, 1],
        linen: [250, 240, 230, 1],
        lavenderblush: [255, 240, 245, 1],
        mistyrose: [255, 228, 225, 1],
        gainsboro: [220, 220, 220, 1],
        lightgrey: [211, 211, 211, 1],
        lightgray: [211, 211, 211, 1],
        silver: [192, 192, 192, 1],
        darkgray: [169, 169, 169, 1],
        darkgrey: [169, 169, 169, 1],
        gray: [128, 128, 128, 1],
        grey: [128, 128, 128, 1],
        dimgray: [105, 105, 105, 1],
        dimgrey: [105, 105, 105, 1],
        black: [0, 0, 0, 1],
        red: [255, 0, 0, 1],
        blue: [0, 0, 255, 1],
        navy: [0, 0, 128, 1],
        darkblue: [0, 0, 139, 1],
        midnightblue: [25, 25, 112, 1],
        yellow: [255, 255, 0, 1],
        lightyellow: [255, 255, 224, 1],
        cornsilk: [255, 248, 220, 1],
        lemonchiffon: [255, 250, 205, 1],
        lavender: [230, 230, 250, 1],
        papayawhip: [255, 239, 213, 1]
    };

    function getThemePalette(enhanceDark) {
        if (enhanceDark) {
            return {
                bgHex: "#000000",
                bgAltHex: "#050608",
                cardHex: "#0c0d10",
                inputHex: "#101216",
                fgHex: "#ebeef3",
                fgMutedHex: "#a7b0be",
                borderHex: "#242830",
                linkHex: "#7db7ff",
                linkVisitedHex: "#b79cff",
                baseL: 0,
                cardL: 0.055,
                maxBgL: 0.14
            };
        }
        return {
            bgHex: "#131519",
            bgAltHex: "#191c22",
            cardHex: "#1e222a",
            inputHex: "#20242d",
            fgHex: "#e6e9ef",
            fgMutedHex: "#a8b1bf",
            borderHex: "#2e3440",
            linkHex: "#79b4ff",
            linkVisitedHex: "#b69eff",
            baseL: 0.082,
            cardL: 0.135,
            maxBgL: 0.22
        };
    }

    function clamp01(n) {
        return n < 0 ? 0 : (n > 1 ? 1 : n);
    }

    function clamp255(n) {
        return n < 0 ? 0 : (n > 255 ? 255 : Math.round(n));
    }

    function rgbToHsl(r, g, b) {
        r /= 255;
        g /= 255;
        b /= 255;
        const max = Math.max(r, g, b);
        const min = Math.min(r, g, b);
        let h = 0;
        let s = 0;
        const l = (max + min) / 2;
        if (max !== min) {
            const d = max - min;
            s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
            switch (max) {
                case r: h = (g - b) / d + (g < b ? 6 : 0); break;
                case g: h = (b - r) / d + 2; break;
                case b: h = (r - g) / d + 4; break;
            }
            h /= 6;
        }
        return [h, s, l];
    }

    function hue2rgb(p, q, t) {
        if (t < 0) t += 1;
        if (t > 1) t -= 1;
        if (t < 1 / 6) return p + (q - p) * 6 * t;
        if (t < 1 / 2) return q;
        if (t < 2 / 3) return p + (q - p) * (2 / 3 - t) * 6;
        return p;
    }

    function hslToRgb(h, s, l) {
        if (s === 0) {
            const v = clamp255(l * 255);
            return [v, v, v];
        }
        const q = l < 0.5 ? l * (1 + s) : l + s - l * s;
        const p = 2 * l - q;
        return [
            clamp255(hue2rgb(p, q, h + 1 / 3) * 255),
            clamp255(hue2rgb(p, q, h) * 255),
            clamp255(hue2rgb(p, q, h - 1 / 3) * 255)
        ];
    }

    function formatRgba(r, g, b, a) {
        if (a === undefined || a >= 0.995) {
            return "rgb(" + r + ", " + g + ", " + b + ")";
        }
        const alphaRounded = Math.round(clamp01(a) * 1000) / 1000;
        return "rgba(" + r + ", " + g + ", " + b + ", " + alphaRounded + ")";
    }

    function parseColorToken(str) {
        if (!str) return null;
        const s = String(str).trim().toLowerCase();
        if (!s || s === "transparent" || s === "none" || s === "inherit" || s === "initial" || s === "unset" || s === "currentcolor") {
            return null;
        }
        if (NAMED_COLORS[s]) {
            return NAMED_COLORS[s].slice();
        }
        if (s[0] === "#") {
            const hex = s.slice(1);
            if (/^[0-9a-f]{3}$/.test(hex)) {
                return [
                    parseInt(hex[0] + hex[0], 16),
                    parseInt(hex[1] + hex[1], 16),
                    parseInt(hex[2] + hex[2], 16),
                    1
                ];
            }
            if (/^[0-9a-f]{4}$/.test(hex)) {
                return [
                    parseInt(hex[0] + hex[0], 16),
                    parseInt(hex[1] + hex[1], 16),
                    parseInt(hex[2] + hex[2], 16),
                    parseInt(hex[3] + hex[3], 16) / 255
                ];
            }
            if (/^[0-9a-f]{6}$/.test(hex)) {
                return [
                    parseInt(hex.slice(0, 2), 16),
                    parseInt(hex.slice(2, 4), 16),
                    parseInt(hex.slice(4, 6), 16),
                    1
                ];
            }
            if (/^[0-9a-f]{8}$/.test(hex)) {
                return [
                    parseInt(hex.slice(0, 2), 16),
                    parseInt(hex.slice(2, 4), 16),
                    parseInt(hex.slice(4, 6), 16),
                    parseInt(hex.slice(6, 8), 16) / 255
                ];
            }
            return null;
        }
        const rgbMatch = s.match(/^rgba?\(\s*([\d.]+%?)\s*[,\s]\s*([\d.]+%?)\s*[,\s]\s*([\d.]+%?)(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/);
        if (rgbMatch) {
            const comp = (v) => v.endsWith("%") ? clamp255(parseFloat(v) * 2.55) : clamp255(parseFloat(v));
            const r = comp(rgbMatch[1]);
            const g = comp(rgbMatch[2]);
            const b = comp(rgbMatch[3]);
            let a = 1;
            if (rgbMatch[4] !== undefined) {
                a = rgbMatch[4].endsWith("%") ? parseFloat(rgbMatch[4]) / 100 : parseFloat(rgbMatch[4]);
            }
            if (isNaN(r) || isNaN(g) || isNaN(b) || isNaN(a)) return null;
            return [r, g, b, clamp01(a)];
        }
        const hslMatch = s.match(/^hsla?\(\s*([\d.-]+)(?:deg)?\s*[,\s]\s*([\d.]+)%\s*[,\s]\s*([\d.]+)%(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/);
        if (hslMatch) {
            const h = (((parseFloat(hslMatch[1]) % 360) + 360) % 360) / 360;
            const sat = clamp01(parseFloat(hslMatch[2]) / 100);
            const lit = clamp01(parseFloat(hslMatch[3]) / 100);
            let a = 1;
            if (hslMatch[4] !== undefined) {
                a = hslMatch[4].endsWith("%") ? parseFloat(hslMatch[4]) / 100 : parseFloat(hslMatch[4]);
            }
            const rgb = hslToRgb(h, sat, lit);
            return [rgb[0], rgb[1], rgb[2], clamp01(a)];
        }
        return null;
    }

    function perceivedLum(rgba) {
        return (0.2126 * rgba[0] + 0.7152 * rgba[1] + 0.0722 * rgba[2]) / 255;
    }

    /**
     * Remaps a parsed [r, g, b, a] color for a given CSS role while keeping
     * photos, brand accents, and hue personality intact.
     */
    function remapRgba(rgba, role, enhanceDark, siteMode) {
        if (!rgba) return null;
        const r = rgba[0], g = rgba[1], b = rgba[2], a = rgba[3];
        if (a <= 0.02) return null;

        const pal = getThemePalette(enhanceDark);
        const hsl = rgbToHsl(r, g, b);
        const h = hsl[0], s = hsl[1], l = hsl[2];
        const lum = perceivedLum(rgba);

        if (role === "bg") {
            // Saturated brand hero/button colors: preserve brand identity, lightly tame neon glare
            if (s > 0.56 && l >= 0.24 && l <= 0.64) {
                if (siteMode === "native" && enhanceDark) return null;
                const newL = Math.min(l, 0.44);
                const newS = Math.min(s, 0.80);
                const out = hslToRgb(h, newS, newL);
                return formatRgba(out[0], out[1], out[2], a);
            }
            // Pure/near-white in AMOLED mode -> exact pitch-black #000000
            if (enhanceDark && l >= 0.90 && lum >= 0.88 && s < 0.18) {
                return formatRgba(0, 0, 0, a);
            }
            // Light or white backgrounds -> invert perceptually into dark charcoal / AMOLED hierarchy
            if (l >= 0.42 || lum >= 0.40) {
                const invertOffset = clamp01(1 - l);
                const targetL = clamp01(pal.baseL + invertOffset * (pal.maxBgL - pal.baseL));
                const targetS = s > 0.14 ? Math.min(s * 0.65, 0.36) : s * 0.4;
                const out = hslToRgb(h, targetS, targetL);
                return formatRgba(out[0], out[1], out[2], a);
            }
            // Mid-dark colors (0.22..0.42)
            if (l > pal.maxBgL) {
                if (siteMode === "native" && enhanceDark && s >= 0.24) return null;
                const targetL = pal.baseL + (l - 0.18) * 0.38;
                const out = hslToRgb(h, Math.min(s, 0.48), clamp01(targetL));
                return formatRgba(out[0], out[1], out[2], a);
            }
            // Already dark / native dark surfaces: crush neutral dark-gray down to pitch-black #000000 in AMOLED
            if (enhanceDark && l > 0.005 && l <= 0.22 && s < 0.24) {
                if (l <= 0.11) {
                    return formatRgba(0, 0, 0, a);
                }
                const targetL = clamp01((l - 0.09) * 0.42);
                const out = hslToRgb(h, s * 0.35, targetL);
                return formatRgba(out[0], out[1], out[2], a);
            }
            return null;
        }

        if (role === "text") {
            // Already bright enough for dark bg
            if (l >= 0.66 && lum >= 0.55) return null;
            // Rich colored text (links, syntax tokens, badges): lift lightness cleanly
            if (s > 0.32) {
                const targetL = clamp01(0.64 + (1 - l) * 0.14);
                const targetS = clamp01(Math.min(0.88, s * 0.92 + 0.08));
                const out = hslToRgb(h, targetS, targetL);
                return formatRgba(out[0], out[1], out[2], a);
            }
            // Neutral dark/gray text -> clean off-white hierarchy
            if (l < 0.66) {
                const targetL = clamp01(0.76 + (0.66 - l) * 0.24);
                const out = hslToRgb(h, s * 0.35, Math.min(0.94, targetL));
                return formatRgba(out[0], out[1], out[2], a);
            }
            return null;
        }

        if (role === "border") {
            if (l > 0.48) {
                const targetL = clamp01((enhanceDark ? 0.17 : 0.24) + (1 - l) * 0.10);
                const out = hslToRgb(h, Math.min(s, 0.35), targetL);
                return formatRgba(out[0], out[1], out[2], Math.min(a, 0.85));
            }
            return null;
        }

        if (role === "svg") {
            if (l < 0.42 && s < 0.28) {
                const out = hslToRgb(h, s, 0.86);
                return formatRgba(out[0], out[1], out[2], a);
            }
            if (l > 0.85 && s < 0.20) {
                const out = hslToRgb(h, s, enhanceDark ? 0.10 : 0.16);
                return formatRgba(out[0], out[1], out[2], a);
            }
            return null;
        }

        if (role === "shadow") {
            // Turn white glow or bright outer borders dark
            if (l > 0.55) {
                return formatRgba(0, 0, 0, Math.max(0.45, Math.min(a, 0.72)));
            }
            return null;
        }

        return null;
    }

    function rewriteColorsInValue(valueStr, role, enhanceDark, siteMode) {
        if (!valueStr || typeof valueStr !== "string") return null;
        if (valueStr.indexOf("url(") !== -1 && (role === "bg" || valueStr.indexOf("gradient") === -1)) {
            return null;
        }

        let changed = false;
        const COLOR_TOKEN_RE = /(rgba?\([^)]*\)|hsla?\([^)]*\)|#[0-9a-fA-F]{3,8}\b|\b(?:white|snow|honeydew|mintcream|azure|aliceblue|ghostwhite|whitesmoke|seashell|beige|oldlace|floralwhite|ivory|antiquewhite|linen|lavenderblush|mistyrose|gainsboro|lightgrey|lightgray|silver|darkgray|darkgrey|gray|grey|dimgray|dimgrey|black|navy|darkblue|midnightblue|lightyellow|cornsilk|lemonchiffon|lavender|papayawhip)\b)/gi;

        const replaced = valueStr.replace(COLOR_TOKEN_RE, (token) => {
            const parsed = parseColorToken(token);
            if (!parsed) return token;
            const next = remapRgba(parsed, role, enhanceDark, siteMode);
            if (next && next !== token) {
                changed = true;
                return next;
            }
            return token;
        });

        return changed ? replaced : null;
    }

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

        // Custom CSS Properties (--color-bg, --surface, --text-primary, etc.)
        if (rawProp.trim().startsWith("--")) {
            let role = "bg";
            if (/text|fg|foreground|ink|font|label|title|heading|muted|subtext/i.test(prop)) {
                role = "text";
            } else if (/border|divider|outline|hairline|stroke|line/i.test(prop)) {
                role = "border";
            } else if (/shadow/i.test(prop)) {
                role = "shadow";
            }
            const nextVar = rewriteColorsInValue(val, role, enhanceDark, siteMode);
            if (nextVar) {
                outProps.push(rawProp.trim() + ": " + nextVar);
            }
            return;
        }

        if (prop === "background-color" || prop === "background") {
            if (prop === "background" && val.indexOf("url(") !== -1 && val.indexOf("gradient") === -1) {
                // Keep photo urls intact, only remap trailing fallback solid color if present
                const tailReplaced = rewriteColorsInValue(val.replace(/url\([^)]*\)/gi, "__UH_URL__"), "bg", enhanceDark, siteMode);
                if (tailReplaced) {
                    const urlMatch = val.match(/url\([^)]*\)/i);
                    const restored = urlMatch ? tailReplaced.replace("__UH_URL__", urlMatch[0]) : tailReplaced;
                    outProps.push("background: " + restored + " !important");
                }
                return;
            }
            const nextBg = rewriteColorsInValue(val, "bg", enhanceDark, siteMode);
            if (nextBg) {
                outProps.push(prop + ": " + nextBg + " !important");
            }
            return;
        }

        if (prop === "background-image") {
            if (val.indexOf("gradient") !== -1) {
                const nextGrad = rewriteColorsInValue(val, "bg", enhanceDark, siteMode);
                if (nextGrad) {
                    outProps.push("background-image: " + nextGrad + " !important");
                }
            }
            return;
        }

        if (prop === "color" || prop === "caret-color" || prop === "text-decoration-color") {
            const nextFg = rewriteColorsInValue(val, "text", enhanceDark, siteMode);
            if (nextFg) {
                outProps.push(prop + ": " + nextFg + " !important");
            }
            return;
        }

        if (
            prop === "border-color" ||
            prop === "border-top-color" ||
            prop === "border-right-color" ||
            prop === "border-bottom-color" ||
            prop === "border-left-color" ||
            prop === "border" ||
            prop === "border-top" ||
            prop === "border-right" ||
            prop === "border-bottom" ||
            prop === "border-left" ||
            prop === "outline-color" ||
            prop === "outline" ||
            prop === "column-rule-color"
        ) {
            const nextBd = rewriteColorsInValue(val, "border", enhanceDark, siteMode);
            if (nextBd) {
                outProps.push(prop + ": " + nextBd + " !important");
            }
            return;
        }

        if (prop === "box-shadow") {
            const nextSh = rewriteColorsInValue(val, "shadow", enhanceDark, siteMode);
            if (nextSh) {
                outProps.push("box-shadow: " + nextSh + " !important");
            }
            return;
        }

        if (prop === "fill" || prop === "stroke") {
            const nextSvg = rewriteColorsInValue(val, "svg", enhanceDark, siteMode);
            if (nextSvg) {
                outProps.push(prop + ": " + nextSvg + " !important");
            }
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
                if (!val) continue;
                processPropValue(prop, val, outProps, enhanceDark, siteMode);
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
            if (!sel) continue;
            if (sel.indexOf("#uh-reader") !== -1) continue;
            // Never alter inverted rules unless nested under non-reader guard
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
                    if (sel) {
                        outCssParts.push(sel + " { " + decl + "; }");
                    }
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

    // Minimal resilient CSS text parser for CORS stylesheets fetched via background.js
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

    function skipBalancedBraces(str, start) {
        return Math.min(str.length, findClosingBrace(str, start) + 1);
    }

    function transformRawCssText(rawCss, enhanceDark, siteMode, activeClass) {
        if (!rawCss || rawCss.length < 4) return "";
        const css = stripCssComments(rawCss);
        const out = [];
        let i = 0;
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
                if (ch === '"' || ch === "'") {
                    quote = ch;
                    buf += ch;
                    idx++;
                    continue;
                }
                if (stopChar && ch === stopChar) {
                    return { next: idx + 1 };
                }
                if (ch === "{") {
                    const header = buf.trim();
                    buf = "";
                    idx++;
                    if (header.startsWith("@media") || header.startsWith("@supports") || header.startsWith("@layer")) {
                        if (header.startsWith("@media") && /prefers-color-scheme\s*:\s*light/i.test(header)) {
                            idx = skipBalancedBraces(css, idx);
                            continue;
                        }
                        const nestedStart = out.length;
                        const sub = parseBlock(idx, "}");
                        idx = sub.next;
                        const nested = out.splice(nestedStart);
                        if (nested.length > 0) {
                            out.push(header + " {\n" + nested.join("\n") + "\n}");
                        }
                        continue;
                    }
                    if (header.startsWith("@")) {
                        idx = skipBalancedBraces(css, idx);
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

        parseBlock(i, null);
        return out.join("\n");
    }

    C.darkCss = {
        getThemePalette,
        clamp01,
        clamp255,
        rgbToHsl,
        hslToRgb,
        formatRgba,
        parseColorToken,
        perceivedLum,
        remapRgba,
        rewriteColorsInValue,
        scopeSelector,
        transformDeclarationBlock,
        processCssRuleList,
        transformRawCssText
    };
})(globalThis.__uhCs);
