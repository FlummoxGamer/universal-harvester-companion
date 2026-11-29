// -----------------------------------------------------------------------------
// UH Bridge Content Module: Dynamic Cross-Origin CSS Dark Mode Engine
//   - Instant document_start anti-flash dark base + color-scheme signaling
//   - Privileged background cross-origin stylesheet fetching with URL rebasing
//   - Perceptual HSL/luminance CSS rule, custom-property (--*), gradient,
//     border, shadow, pseudo-element, SVG, and inline-style transformer
//   - Post-paint viewport luminance detection to avoid double-darkening native dark sites
// -----------------------------------------------------------------------------
(function (C) {
    const api = C.api;

    const BASE_STYLE_ID = "__uh_dm_base";
    const FALLBACK_STYLE_ID = "__uh_dm_fallback";
    const AMOLED_STYLE_ID = "__uh_dm_amoled";
    const MIRROR_ATTR = "data-uh-dm-mirror";
    const SHEET_ID_ATTR = "data-uh-dm-sid";
    const ACTIVE_ATTR = "data-uh-dark";

    const COLOR_CACHE = new Map();
    const FETCHED_CSS_CACHE = new Map();
    const PROCESSED_NODE_SIG = new WeakMap();
    const ORIGINAL_INLINE_STYLE = new WeakMap();
    const PROBED_NAMED_COLORS = new Map();

    let activeCfg = { forceDark: false, amoled: false, bypassed: false };
    let modeState = "off"; // "off" | "dynamic" | "amoled_native"
    let domObserver = null;
    let rescanTimer = null;
    let verifyTimers = [];
    let sheetCounter = 1;
    let colorProbeEl = null;

    // Palette targets
    function palette(amoled) {
        return amoled ? {
            bgCanvas: "#000000",
            bgSurface: "#0b0c0e",
            bgElevated: "#14161a",
            bgInput: "#101216",
            textPrimary: "#eceef2",
            textSecondary: "#b0b6c2",
            borderSubtle: "#262930",
            linkColor: "#8ab4f8",
            linkVisited: "#c58af9"
        } : {
            bgCanvas: "#121316",
            bgSurface: "#191b1f",
            bgElevated: "#22252b",
            bgInput: "#1d2026",
            textPrimary: "#e8eaed",
            textSecondary: "#aeb5c2",
            borderSubtle: "#313640",
            linkColor: "#8ab4f8",
            linkVisited: "#c58af9"
        };
    }

    // -------------------------------------------------------------------------
    // Color Parsing & Perceptual HSL Transform
    // -------------------------------------------------------------------------
    function clamp(v, lo, hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    function rgbToHsl(r, g, b) {
        const rn = r / 255, gn = g / 255, bn = b / 255;
        const max = Math.max(rn, gn, bn), min = Math.min(rn, gn, bn);
        let h = 0, s = 0;
        const l = (max + min) / 2;
        if (max !== min) {
            const d = max - min;
            s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
            switch (max) {
                case rn: h = ((gn - bn) / d + (gn < bn ? 6 : 0)) / 6; break;
                case gn: h = ((bn - rn) / d + 2) / 6; break;
                default: h = ((rn - gn) / d + 4) / 6; break;
            }
        }
        return [h * 360, s, l];
    }

    function hslToRgb(h, s, l) {
        const hn = (((h % 360) + 360) % 360) / 360;
        if (s <= 0.0001) {
            const v = Math.round(clamp(l, 0, 1) * 255);
            return [v, v, v];
        }
        const q = l < 0.5 ? l * (1 + s) : l + s - l * s;
        const p = 2 * l - q;
        const hue2rgb = (t) => {
            let tn = t;
            if (tn < 0) tn += 1;
            if (tn > 1) tn -= 1;
            if (tn < 1 / 6) return p + (q - p) * 6 * tn;
            if (tn < 1 / 2) return q;
            if (tn < 2 / 3) return p + (q - p) * (2 / 3 - tn) * 6;
            return p;
        };
        return [
            Math.round(clamp(hue2rgb(hn + 1 / 3), 0, 1) * 255),
            Math.round(clamp(hue2rgb(hn), 0, 1) * 255),
            Math.round(clamp(hue2rgb(hn - 1 / 3), 0, 1) * 255)
        ];
    }

    function relLuminance(r, g, b) {
        const lin = (c) => {
            const s = c / 255;
            return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
        };
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
    }

    function formatRgba(r, g, b, a) {
        const rr = clamp(Math.round(r), 0, 255);
        const gg = clamp(Math.round(g), 0, 255);
        const bb = clamp(Math.round(b), 0, 255);
        if (a === undefined || a >= 0.995) {
            return "rgb(" + rr + ", " + gg + ", " + bb + ")";
        }
        return "rgba(" + rr + ", " + gg + ", " + bb + ", " + Number(clamp(a, 0, 1).toFixed(3)) + ")";
    }

    const NAMED_CORE = {
        white: [255, 255, 255, 1],
        black: [0, 0, 0, 1],
        snow: [255, 250, 250, 1],
        ivory: [255, 255, 240, 1],
        ghostwhite: [248, 248, 255, 1],
        whitesmoke: [245, 245, 245, 1],
        aliceblue: [240, 248, 255, 1],
        linen: [250, 240, 230, 1],
        beige: [245, 245, 220, 1],
        seashell: [255, 245, 238, 1],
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
        darkslategray: [47, 79, 79, 1],
        navy: [0, 0, 128, 1],
        darkblue: [0, 0, 139, 1],
        mediumblue: [0, 0, 205, 1],
        blue: [0, 0, 255, 1],
        royalblue: [65, 105, 225, 1],
        dodgerblue: [30, 144, 255, 1],
        crimson: [220, 20, 60, 1],
        darkred: [139, 0, 0, 1],
        red: [255, 0, 0, 1],
        darkgreen: [0, 100, 0, 1],
        green: [0, 128, 0, 1],
        purple: [128, 0, 128, 1],
        indigo: [75, 0, 130, 1],
        maroon: [128, 0, 0, 1],
        brown: [165, 42, 42, 1],
        orange: [255, 165, 0, 1],
        gold: [255, 215, 0, 1],
        yellow: [255, 255, 0, 1],
        cyan: [0, 255, 255, 1],
        teal: [0, 128, 128, 1],
        canvas: [255, 255, 255, 1],
        canvastext: [0, 0, 0, 1],
        window: [255, 255, 255, 1],
        windowtext: [0, 0, 0, 1],
        field: [255, 255, 255, 1],
        fieldtext: [0, 0, 0, 1]
    };

    function parseColor(str) {
        if (!str) return null;
        const s = str.trim().toLowerCase();
        if (!s || s === "transparent" || s === "inherit" || s === "initial" || s === "unset" || s === "currentcolor" || s === "none") {
            return null;
        }
        if (COLOR_CACHE.has(s)) return COLOR_CACHE.get(s);

        let res = null;
        if (s[0] === "#") {
            const hex = s.slice(1);
            if (hex.length === 3 || hex.length === 4) {
                const r = parseInt(hex[0] + hex[0], 16);
                const g = parseInt(hex[1] + hex[1], 16);
                const b = parseInt(hex[2] + hex[2], 16);
                const a = hex.length === 4 ? parseInt(hex[3] + hex[3], 16) / 255 : 1;
                if (!Number.isNaN(r + g + b + a)) res = [r, g, b, a];
            } else if (hex.length === 6 || hex.length === 8) {
                const r = parseInt(hex.slice(0, 2), 16);
                const g = parseInt(hex.slice(2, 4), 16);
                const b = parseInt(hex.slice(4, 6), 16);
                const a = hex.length === 8 ? parseInt(hex.slice(6, 8), 16) / 255 : 1;
                if (!Number.isNaN(r + g + b + a)) res = [r, g, b, a];
            }
        } else if (s.startsWith("rgb")) {
            const m = s.match(/^rgba?\(\s*([0-9.]+%?)\s*[,\s]\s*([0-9.]+%?)\s*[,\s]\s*([0-9.]+%?)(?:\s*[,/]\s*([0-9.]+%?))?\s*\)$/);
            if (m) {
                const ch = (v) => v.endsWith("%") ? parseFloat(v) * 2.55 : parseFloat(v);
                const a = m[4] !== undefined ? (m[4].endsWith("%") ? parseFloat(m[4]) / 100 : parseFloat(m[4])) : 1;
                res = [clamp(ch(m[1]), 0, 255), clamp(ch(m[2]), 0, 255), clamp(ch(m[3]), 0, 255), clamp(a, 0, 1)];
            }
        } else if (s.startsWith("hsl")) {
            const m = s.match(/^hsla?\(\s*(-?[0-9.]+)(?:deg|rad|turn)?\s*[,\s]\s*([0-9.]+)%\s*[,\s]\s*([0-9.]+)%(?:\s*[,/]\s*([0-9.]+%?))?\s*\)$/);
            if (m) {
                let h = parseFloat(m[1]);
                if (s.includes("turn")) h *= 360;
                else if (s.includes("rad")) h *= 180 / Math.PI;
                const rgb = hslToRgb(h, parseFloat(m[2]) / 100, parseFloat(m[3]) / 100);
                const a = m[4] !== undefined ? (m[4].endsWith("%") ? parseFloat(m[4]) / 100 : parseFloat(m[4])) : 1;
                res = [rgb[0], rgb[1], rgb[2], clamp(a, 0, 1)];
            }
        } else if (NAMED_CORE[s]) {
            res = NAMED_CORE[s];
        } else if (/^[a-z]{3,22}$/.test(s)) {
            if (PROBED_NAMED_COLORS.has(s)) {
                res = PROBED_NAMED_COLORS.get(s);
            } else if (document.body) {
                try {
                    if (!colorProbeEl) {
                        colorProbeEl = document.createElement("span");
                        colorProbeEl.style.display = "none";
                        document.body.appendChild(colorProbeEl);
                    }
                    colorProbeEl.style.color = "";
                    colorProbeEl.style.color = s;
                    if (colorProbeEl.style.color) {
                        const cs = getComputedStyle(colorProbeEl).color;
                        res = parseColor(cs);
                    }
                } catch (_e) {}
                PROBED_NAMED_COLORS.set(s, res);
            }
        }

        if (COLOR_CACHE.size > 4000) COLOR_CACHE.clear();
        COLOR_CACHE.set(s, res);
        return res;
    }

    // Perceptual dark color mapping by semantic role: "bg" | "fg" | "border"
    function transformRgba(rgba, role, amoled) {
        if (!rgba) return null;
        const [r, g, b, a] = rgba;
        if (a <= 0.01) return null;
        const [h, s, l] = rgbToHsl(r, g, b);

        if (role === "bg") {
            const minL = amoled ? 0.0 : 0.075;
            const maxDarkL = amoled ? 0.135 : 0.195;
            // Already dark neutral or dark surface
            if (l <= 0.24) {
                if (amoled && s < 0.18 && l > 0.03) {
                    const nl = l * 0.42;
                    const [nr, ng, nb] = hslToRgb(h, s * 0.85, nl);
                    return formatRgba(nr, ng, nb, a);
                }
                return null;
            }
            // Vibrant saturated accent buttons/badges (keep brand hue recognizable, lower glare)
            if (s > 0.42 && l >= 0.30 && l <= 0.66) {
                const nl = clamp(l * 0.76, 0.22, 0.48);
                const ns = clamp(s * 0.92, 0.32, 0.85);
                const [nr, ng, nb] = hslToRgb(h, ns, nl);
                return formatRgba(nr, ng, nb, a);
            }
            // Light & mid-light surfaces: invert lightness smoothly into dark elevation scale
            // Preserves card depth: pure white (l=1.0) -> minL; light gray (l=0.92) -> slightly elevated
            const t = clamp((1 - l) / 0.76, 0, 1);
            const nl = minL + Math.pow(t, 0.82) * (maxDarkL - minL);
            const ns = s < 0.10 ? s * 0.45 : clamp(s * 0.68, 0.06, 0.42);
            const [nr, ng, nb] = hslToRgb(h, ns, nl);
            return formatRgba(nr, ng, nb, a);
        }

        if (role === "fg") {
            // Already bright readable text
            if (l >= 0.66) return null;
            // Very dark/black neutral text -> crisp off-white
            if (s < 0.14) {
                const nl = clamp(0.92 - l * 0.38, 0.64, 0.93);
                const [nr, ng, nb] = hslToRgb(h, s * 0.35, nl);
                return formatRgba(nr, ng, nb, a);
            }
            // Dark colored text / links (e.g. dark blue, dark red, dark green) -> luminous readable tint
            let targetL = clamp(0.66 + (0.66 - l) * 0.42, 0.64, 0.84);
            // Boost blue-violet hues slightly more since human eye perceives blue darker
            if (h >= 200 && h <= 285) {
                targetL = clamp(targetL + 0.07, 0.68, 0.86);
            }
            const targetS = clamp(s * 0.90, 0.28, 0.88);
            const [nr, ng, nb] = hslToRgb(h, targetS, targetL);
            return formatRgba(nr, ng, nb, a);
        }

        // Border / divider / outline
        if (l <= 0.34 && s < 0.22) {
            // Dark hairline on light site -> lift gently so borders remain visible on dark surface
            const nl = clamp(0.24 + l * 0.28, 0.22, 0.36);
            const [nr, ng, nb] = hslToRgb(h, s * 0.5, nl);
            return formatRgba(nr, ng, nb, a);
        }
        if (l > 0.60) {
            const nl = clamp(0.18 + (1 - l) * 0.36, 0.16, 0.34);
            const ns = clamp(s * 0.55, 0, 0.45);
            const [nr, ng, nb] = hslToRgb(h, ns, nl);
            return formatRgba(nr, ng, nb, a);
        }
        return null;
    }

    // Replace all color tokens inside a CSS value string (handles gradients, shorthands, shadows)
    const COLOR_TOKEN_RE = /#[0-9a-fA-F]{3,8}\b|rgba?\([^)]+\)|hsla?\([^)]+\)|\b(white|black|snow|ivory|ghostwhite|whitesmoke|aliceblue|linen|beige|seashell|gainsboro|lightgr[ae]y|silver|darkgr[ae]y|gr[ae]y|dimgr[ae]y|navy|darkblue|mediumblue|blue|royalblue|crimson|darkred|darkgreen|maroon|purple|indigo|canvas|canvastext|window|windowtext|field|fieldtext)\b/gi;

    function transformValueColors(value, role, amoled) {
        if (!value || value.length > 4000) return null;
        let changed = false;
        const out = value.replace(COLOR_TOKEN_RE, (tok) => {
            const parsed = parseColor(tok);
            if (!parsed) return tok;
            const mapped = transformRgba(parsed, role, amoled);
            if (!mapped) return tok;
            changed = true;
            return mapped;
        });
        return changed ? out : null;
    }

    function classifyPropertyRole(prop) {
        const p = prop.toLowerCase().trim();
        if (p.startsWith("--")) {
            if (/(text|fg|foreground|ink|font|title|heading|label|link|anchor|icon|placeholder|muted|subtle|copy|caption)/i.test(p)) {
                return "fg";
            }
            if (/(border|divider|separator|outline|ring|stroke|hairline|rule)/i.test(p)) {
                return "border";
            }
            if (/(bg|background|surface|canvas|card|panel|paper|sheet|modal|dialog|drawer|header|nav|footer|toolbar|sidebar|popover|menu|input|field|container|page|body|base|ground|fill|layer|elevation|chrome)/i.test(p)) {
                return "bg";
            }
            // Neutral CSS variable with unknown name: transform light values safely as surface
            return "var_auto";
        }
        if (p === "background" || p === "background-color" || p === "background-image") return "bg";
        if (p === "color" || p === "caret-color" || p === "text-decoration-color" || p === "text-fill-color" || p === "-webkit-text-fill-color") return "fg";
        if (p === "fill" || p === "stroke") return "fg";
        if (p.startsWith("border") || p.startsWith("outline") || p === "column-rule-color" || p === "box-shadow") return "border";
        return null;
    }

    function transformVarAutoValue(value, amoled) {
        // Only transform CSS custom properties whose value is purely a single color (avoid breaking numbers/sizes)
        const trimmed = value.trim();
        const parsed = parseColor(trimmed);
        if (!parsed) return null;
        const [, s, l] = rgbToHsl(parsed[0], parsed[1], parsed[2]);
        if (l >= 0.76) {
            return transformRgba(parsed, "bg", amoled);
        }
        if (l <= 0.22 && s < 0.20) {
            return transformRgba(parsed, "fg", amoled);
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Stylesheet CSS Text Parser & Rewriter (works on BOTH same-origin & fetched cross-origin CSS)
    // -------------------------------------------------------------------------
    function rebaseCssUrls(cssText, baseUrl) {
        if (!baseUrl) return cssText;
        return cssText.replace(/url\(\s*(['"]?)([^)'"]+)\1\s*\)/gi, (match, quote, raw) => {
            const u = raw.trim();
            if (!u || u.startsWith("data:") || u.startsWith("http://") || u.startsWith("https://") || u.startsWith("#") || u.startsWith("blob:")) {
                return match;
            }
            try {
                const abs = new URL(u, baseUrl).href;
                return "url(\"" + abs + "\")";
            } catch (_e) {
                return match;
            }
        });
    }

    function stripCssComments(css) {
        return css.replace(/\/\*[\s\S]*?\*\//g, "");
    }

    function transformDeclarationBlock(declBody, amoled) {
        const parts = splitTopLevel(declBody, ";");
        const outDecls = [];
        for (let i = 0; i < parts.length; i++) {
            const raw = parts[i].trim();
            if (!raw) continue;
            const colonIdx = raw.indexOf(":");
            if (colonIdx <= 0) continue;
            const prop = raw.slice(0, colonIdx).trim();
            let val = raw.slice(colonIdx + 1).trim();
            if (!val) continue;

            const role = classifyPropertyRole(prop);
            if (!role) continue;

            // Preserve photo/image url() backgrounds untouched (still transform fallback colors/gradients)
            if (prop.toLowerCase() === "background-image" && /url\(/i.test(val) && !/gradient\(/i.test(val)) {
                continue;
            }

            let important = false;
            if (/!important\s*$/i.test(val)) {
                important = true;
                val = val.replace(/!important\s*$/i, "").trim();
            }

            const transformed = role === "var_auto"
                ? transformVarAutoValue(val, amoled)
                : transformValueColors(val, role, amoled);

            if (transformed && transformed !== val) {
                outDecls.push(prop + ":" + transformed + (important ? " !important" : ""));
            }
        }
        return outDecls.length ? outDecls.join(";") : "";
    }

    function splitTopLevel(str, sep) {
        const out = [];
        let depthParen = 0;
        let quote = "";
        let start = 0;
        for (let i = 0; i < str.length; i++) {
            const ch = str[i];
            if (quote) {
                if (ch === "\\" && i + 1 < str.length) { i++; continue; }
                if (ch === quote) quote = "";
                continue;
            }
            if (ch === "'" || ch === "\"") { quote = ch; continue; }
            if (ch === "(") { depthParen++; continue; }
            if (ch === ")") { if (depthParen > 0) depthParen--; continue; }
            if (ch === sep && depthParen === 0) {
                out.push(str.slice(start, i));
                start = i + 1;
            }
        }
        if (start < str.length) out.push(str.slice(start));
        return out;
    }

    function rewriteCssText(rawCss, amoled, baseUrl) {
        if (!rawCss || rawCss.length < 6) return "";
        const css = stripCssComments(baseUrl ? rebaseCssUrls(rawCss, baseUrl) : rawCss);
        return walkCssBlocks(css, amoled, 0);
    }

    function walkCssBlocks(css, amoled, depth) {
        if (depth > 4) return "";
        const out = [];
        const len = css.length;
        let i = 0;

        while (i < len) {
            // Skip whitespace
            while (i < len && css.charCodeAt(i) <= 32) i++;
            if (i >= len) break;

            // Find prelude up to '{' or ';'
            let preludeStart = i;
            let quote = "";
            let paren = 0;
            while (i < len) {
                const ch = css[i];
                if (quote) {
                    if (ch === "\\" && i + 1 < len) { i += 2; continue; }
                    if (ch === quote) quote = "";
                    i++;
                    continue;
                }
                if (ch === "'" || ch === "\"") { quote = ch; i++; continue; }
                if (ch === "(") { paren++; i++; continue; }
                if (ch === ")") { if (paren > 0) paren--; i++; continue; }
                if (paren === 0 && (ch === "{" || ch === ";")) break;
                i++;
            }

            if (i >= len) break;
            const sep = css[i];
            const prelude = css.slice(preludeStart, i).trim();
            i++; // consume '{' or ';'

            if (sep === ";") {
                // Skip @charset, @import, @namespace statements
                continue;
            }

            // Read matching balanced '{ ... }'
            const bodyStart = i;
            let braceDepth = 1;
            quote = "";
            while (i < len && braceDepth > 0) {
                const ch = css[i];
                if (quote) {
                    if (ch === "\\" && i + 1 < len) { i += 2; continue; }
                    if (ch === quote) quote = "";
                    i++;
                    continue;
                }
                if (ch === "'" || ch === "\"") { quote = ch; i++; continue; }
                if (ch === "{") braceDepth++;
                else if (ch === "}") braceDepth--;
                i++;
            }
            const body = css.slice(bodyStart, Math.max(bodyStart, i - 1));
            if (!prelude) continue;

            const lowerPrelude = prelude.toLowerCase();
            if (lowerPrelude.startsWith("@keyframes") || lowerPrelude.startsWith("@-webkit-keyframes") || lowerPrelude.startsWith("@font-face") || lowerPrelude.startsWith("@page")) {
                continue;
            }
            if (lowerPrelude.startsWith("@media") || lowerPrelude.startsWith("@supports") || lowerPrelude.startsWith("@layer") || lowerPrelude.startsWith("@container") || lowerPrelude.startsWith("@scope")) {
                // Skip print media or prefers-color-scheme: light-only traps? Keep dark media as-is!
                if (lowerPrelude.includes("print") && !lowerPrelude.includes("screen")) continue;
                if (lowerPrelude.includes("prefers-color-scheme") && lowerPrelude.includes("dark")) continue;
                const inner = walkCssBlocks(body, amoled, depth + 1);
                if (inner) {
                    out.push(prelude + "{" + inner + "}");
                }
                continue;
            }
            if (lowerPrelude.startsWith("@")) {
                continue;
            }

            const transformed = transformDeclarationBlock(body, amoled);
            if (transformed) {
                out.push(prelude + "{" + transformed + "}");
            }
        }
        return out.join("\n");
    }

    function extractImportUrls(cssText, baseUrl) {
        const urls = [];
        const re = /@import\s+(?:url\(\s*)?['"]([^'"]+)['"]\s*\)?[^;]*;/gi;
        let m;
        while ((m = re.exec(cssText)) !== null && urls.length < 6) {
            try {
                const abs = new URL(m[1], baseUrl).href;
                if (abs.startsWith("http://") || abs.startsWith("https://")) {
                    urls.push(abs);
                }
            } catch (_e) {}
        }
        return urls;
    }

    // -------------------------------------------------------------------------
    // Stylesheet Processing (Same-Origin + Privileged Cross-Origin Fetch)
    // -------------------------------------------------------------------------
    function ensureMirrorStyle(targetNode, sid, cssText) {
        if (!cssText) {
            removeMirrorFor(sid);
            return;
        }
        let mirror = document.querySelector("style[" + MIRROR_ATTR + "='" + sid + "']");
        if (!mirror) {
            mirror = document.createElement("style");
            mirror.setAttribute(MIRROR_ATTR, sid);
            if (targetNode && targetNode.parentNode) {
                targetNode.parentNode.insertBefore(mirror, targetNode.nextSibling);
            } else {
                (document.head || document.documentElement).appendChild(mirror);
            }
        }
        if (mirror.textContent !== cssText) {
            mirror.textContent = cssText;
        }
    }

    function removeMirrorFor(sid) {
        const m = document.querySelector("style[" + MIRROR_ATTR + "='" + sid + "']");
        if (m) m.remove();
    }

    async function fetchRemoteCss(url) {
        if (FETCHED_CSS_CACHE.has(url)) return FETCHED_CSS_CACHE.get(url);
        try {
            const resp = await api.runtime.sendMessage({ type: "UH_FETCH_CSS", url: url });
            const text = resp && resp.ok && resp.css ? resp.css : "";
            FETCHED_CSS_CACHE.set(url, text);
            return text;
        } catch (_e) {
            FETCHED_CSS_CACHE.set(url, "");
            return "";
        }
    }

    function readSameOriginSheetCss(sheet) {
        try {
            const rules = sheet.cssRules;
            if (!rules || !rules.length) return "";
            const chunks = [];
            for (let i = 0; i < rules.length; i++) {
                chunks.push(rules[i].cssText);
            }
            return chunks.join("\n");
        } catch (_e) {
            return null; // Cross-origin SecurityError
        }
    }

    async function processStylesheetNode(node, amoled) {
        if (!node || modeState !== "dynamic") return;
        if (node.id === BASE_STYLE_ID || node.id === FALLBACK_STYLE_ID || node.id === AMOLED_STYLE_ID) return;
        if (node.hasAttribute(MIRROR_ATTR) || node.id === "__uh_cosmetic_css" || node.id === "__uh_reader_css") return;

        let sid = node.getAttribute(SHEET_ID_ATTR);
        if (!sid) {
            sid = "s" + (sheetCounter++);
            node.setAttribute(SHEET_ID_ATTR, sid);
        }

        const tag = node.tagName;
        if (tag === "STYLE") {
            const raw = node.textContent || "";
            const sig = (amoled ? "A:" : "D:") + raw.length + ":" + raw.slice(0, 64) + ":" + raw.slice(-64);
            if (PROCESSED_NODE_SIG.get(node) === sig) return;
            PROCESSED_NODE_SIG.set(node, sig);
            const rewritten = rewriteCssText(raw, amoled, window.location.href);
            ensureMirrorStyle(node, sid, rewritten);
            return;
        }

        if (tag === "LINK") {
            const rel = (node.getAttribute("rel") || "").toLowerCase();
            if (!rel.includes("stylesheet")) return;
            const href = node.href;
            if (!href || (!href.startsWith("http://") && !href.startsWith("https://"))) return;
            const sig = (amoled ? "A:" : "D:") + href;
            if (PROCESSED_NODE_SIG.get(node) === sig) return;
            PROCESSED_NODE_SIG.set(node, sig);

            let rawCss = null;
            if (node.sheet) {
                rawCss = readSameOriginSheetCss(node.sheet);
            }
            if (rawCss === null) {
                rawCss = await fetchRemoteCss(href);
            }
            if (modeState !== "dynamic" || !rawCss) return;

            let combined = rewriteCssText(rawCss, amoled, href);
            const imports = extractImportUrls(rawCss, href);
            for (let i = 0; i < imports.length; i++) {
                if (modeState !== "dynamic") return;
                const impCss = await fetchRemoteCss(imports[i]);
                if (impCss) {
                    const rewImp = rewriteCssText(impCss, amoled, imports[i]);
                    if (rewImp) combined = rewImp + "\n" + combined;
                }
            }
            if (modeState === "dynamic") {
                ensureMirrorStyle(node, sid, combined);
            }
        }
    }

    function processAllStylesheets(amoled) {
        if (modeState !== "dynamic") return;
        const nodes = document.querySelectorAll("style, link[rel~='stylesheet']");
        for (let i = 0; i < nodes.length; i++) {
            processStylesheetNode(nodes[i], amoled);
        }
        // Adopted stylesheets (modern web components / SPA frameworks)
        try {
            if (Array.isArray(document.adoptedStyleSheets) && document.adoptedStyleSheets.length) {
                const chunks = [];
                for (let i = 0; i < document.adoptedStyleSheets.length; i++) {
                    const txt = readSameOriginSheetCss(document.adoptedStyleSheets[i]);
                    if (txt) {
                        const rew = rewriteCssText(txt, amoled, window.location.href);
                        if (rew) chunks.push(rew);
                    }
                }
                if (chunks.length) {
                    ensureMirrorStyle(null, "adopted_doc", chunks.join("\n"));
                }
            }
        } catch (_e) {}
    }

    // -------------------------------------------------------------------------
    // Inline Style & Monochrome Dark SVG Icon Fixer (Restorable via WeakMap)
    // -------------------------------------------------------------------------
    function transformInlineStyleElement(el, amoled) {
        if (!el || el.nodeType !== 1 || modeState !== "dynamic") return;
        if (el.closest && el.closest("#uh-reader-overlay")) return;
        const inline = el.getAttribute("style");
        if (!inline) return;

        if (!ORIGINAL_INLINE_STYLE.has(el)) {
            ORIGINAL_INLINE_STYLE.set(el, inline);
        }
        const orig = ORIGINAL_INLINE_STYLE.get(el);
        const parts = splitTopLevel(orig, ";");
        let changed = false;

        for (let i = 0; i < parts.length; i++) {
            const raw = parts[i].trim();
            if (!raw) continue;
            const cIdx = raw.indexOf(":");
            if (cIdx <= 0) continue;
            const prop = raw.slice(0, cIdx).trim();
            let val = raw.slice(cIdx + 1).trim();
            const role = classifyPropertyRole(prop);
            if (!role) continue;
            if (prop.toLowerCase() === "background-image" && /url\(/i.test(val) && !/gradient\(/i.test(val)) continue;
            val = val.replace(/!important\s*$/i, "").trim();
            const mapped = role === "var_auto" ? transformVarAutoValue(val, amoled) : transformValueColors(val, role, amoled);
            if (mapped && mapped !== val) {
                try {
                    el.style.setProperty(prop, mapped, "important");
                    changed = true;
                } catch (_e) {}
            }
        }
        if (changed) {
            el.setAttribute("data-uh-dm-inline", "1");
        }
    }

    function processInlineStylesAndSvgs(root, amoled) {
        if (!root || modeState !== "dynamic") return;
        const styled = root.querySelectorAll("[style]");
        const limit = Math.min(styled.length, 1500);
        for (let i = 0; i < limit; i++) {
            transformInlineStyleElement(styled[i], amoled);
        }
        // Lift monochrome dark UI SVG icons (<= 44px) so icons stay visible
        const svgs = root.querySelectorAll("svg");
        const svgLimit = Math.min(svgs.length, 400);
        for (let i = 0; i < svgLimit; i++) {
            const svg = svgs[i];
            if (svg.hasAttribute("data-uh-dm-svg")) continue;
            const fill = svg.getAttribute("fill");
            if (fill) {
                const parsed = parseColor(fill);
                if (parsed && relLuminance(parsed[0], parsed[1], parsed[2]) < 0.14) {
                    const mapped = transformRgba(parsed, "fg", amoled);
                    if (mapped) {
                        svg.setAttribute("data-uh-dm-svg", fill);
                        svg.style.setProperty("fill", mapped, "important");
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Base & Fallback Stylesheets + Native-Dark Detection
    // -------------------------------------------------------------------------
    function injectBaseStyles(amoled) {
        const p = palette(amoled);
        const root = document.head || document.documentElement;
        if (!root) return;

        let base = document.getElementById(BASE_STYLE_ID);
        if (!base) {
            base = document.createElement("style");
            base.id = BASE_STYLE_ID;
            root.insertBefore(base, root.firstChild);
        }
        base.textContent = [
            "html[" + ACTIVE_ATTR + "='1'] { color-scheme: dark !important; background-color: " + p.bgCanvas + " !important; color: " + p.textPrimary + " !important; }",
            "html[" + ACTIVE_ATTR + "='1'] body { background-color: " + p.bgCanvas + "; color: " + p.textPrimary + "; }",
            "html[" + ACTIVE_ATTR + "='1'] input, html[" + ACTIVE_ATTR + "='1'] textarea, html[" + ACTIVE_ATTR + "='1'] select { background-color: " + p.bgInput + "; color: " + p.textPrimary + "; border-color: " + p.borderSubtle + "; }",
            "html[" + ACTIVE_ATTR + "='1'] ::placeholder { color: " + p.textSecondary + " !important; opacity: 0.78; }",
            "html[" + ACTIVE_ATTR + "='1'] a:link { color: " + p.linkColor + "; }",
            "html[" + ACTIVE_ATTR + "='1'] a:visited { color: " + p.linkVisited + "; }",
            "html[" + ACTIVE_ATTR + "='1'] img, html[" + ACTIVE_ATTR + "='1'] video, html[" + ACTIVE_ATTR + "='1'] picture, html[" + ACTIVE_ATTR + "='1'] canvas { filter: none !important; }",
            "html[" + ACTIVE_ATTR + "='1'] hr { border-color: " + p.borderSubtle + "; }"
        ].join("\n");
    }

    function injectAmoledNativeStyle() {
        const root = document.head || document.documentElement;
        if (!root) return;
        let el = document.getElementById(AMOLED_STYLE_ID);
        if (!el) {
            el = document.createElement("style");
            el.id = AMOLED_STYLE_ID;
            root.appendChild(el);
        }
        el.textContent = "html, body { background-color: #000000 !important; }";
    }

    function removeAllDarkArtifacts() {
        const html = document.documentElement;
        if (html) html.removeAttribute(ACTIVE_ATTR);

        const ids = [BASE_STYLE_ID, FALLBACK_STYLE_ID, AMOLED_STYLE_ID];
        for (let i = 0; i < ids.length; i++) {
            const el = document.getElementById(ids[i]);
            if (el) el.remove();
        }
        const mirrors = document.querySelectorAll("style[" + MIRROR_ATTR + "]");
        for (let i = 0; i < mirrors.length; i++) mirrors[i].remove();

        const inlineEls = document.querySelectorAll("[data-uh-dm-inline]");
        for (let i = 0; i < inlineEls.length; i++) {
            const el = inlineEls[i];
            const orig = ORIGINAL_INLINE_STYLE.get(el);
            if (orig !== undefined) el.setAttribute("style", orig);
            el.removeAttribute("data-uh-dm-inline");
        }
        const svgEls = document.querySelectorAll("[data-uh-dm-svg]");
        for (let i = 0; i < svgEls.length; i++) {
            const svg = svgEls[i];
            svg.style.removeProperty("fill");
            svg.removeAttribute("data-uh-dm-svg");
        }
    }

    /**
     * Accurately probes whether the page is ALREADY natively dark by temporarily
     * disabling our dark attribute and sampling real painted surfaces across the viewport.
     */
    function detectNativeDarkPage() {
        if (!document.body || !document.documentElement) return false;
        const html = document.documentElement;
        const hadAttr = html.hasAttribute(ACTIVE_ATTR);
        const mirrors = Array.from(document.querySelectorAll("style[" + MIRROR_ATTR + "], #" + BASE_STYLE_ID + ", #" + AMOLED_STYLE_ID));
        const prevDisabled = mirrors.map((s) => s.disabled);

        try {
            if (hadAttr) html.removeAttribute(ACTIVE_ATTR);
            for (let i = 0; i < mirrors.length; i++) mirrors[i].disabled = true;

            const vw = Math.max(window.innerWidth || 360, 100);
            const vh = Math.max(window.innerHeight || 640, 100);
            const points = [
                [vw * 0.5, vh * 0.2],
                [vw * 0.5, vh * 0.5],
                [vw * 0.5, vh * 0.78],
                [vw * 0.2, vh * 0.4],
                [vw * 0.8, vh * 0.6]
            ];

            let opaqueSamples = 0;
            let darkSamples = 0;
            let lightSamples = 0;

            for (let p = 0; p < points.length; p++) {
                const stack = document.elementsFromPoint ? document.elementsFromPoint(points[p][0], points[p][1]) : [];
                for (let k = 0; k < stack.length; k++) {
                    const el = stack[k];
                    if (el.id === "uh-reader-overlay") continue;
                    const bg = getComputedStyle(el).backgroundColor;
                    const rgba = parseColor(bg);
                    if (rgba && rgba[3] >= 0.72) {
                        opaqueSamples++;
                        const lum = relLuminance(rgba[0], rgba[1], rgba[2]);
                        if (lum < 0.16) darkSamples++;
                        else if (lum > 0.45) lightSamples++;
                        break;
                    }
                }
            }

            if (opaqueSamples === 0) {
                const bodyBg = parseColor(getComputedStyle(document.body).backgroundColor);
                const htmlBg = parseColor(getComputedStyle(html).backgroundColor);
                const eff = (bodyBg && bodyBg[3] >= 0.5) ? bodyBg : ((htmlBg && htmlBg[3] >= 0.5) ? htmlBg : null);
                if (!eff) return false; // Transparent default canvas -> white background in browser -> NOT dark
                if (relLuminance(eff[0], eff[1], eff[2]) >= 0.18) return false;
                const fg = parseColor(getComputedStyle(document.body).color);
                return !!(fg && relLuminance(fg[0], fg[1], fg[2]) > 0.42);
            }

            if (darkSamples >= Math.ceil(opaqueSamples * 0.75) && lightSamples === 0) {
                const fg = parseColor(getComputedStyle(document.body).color);
                const fgBright = !fg || relLuminance(fg[0], fg[1], fg[2]) > 0.35;
                return fgBright;
            }
            return false;
        } catch (_e) {
            return false;
        } finally {
            for (let i = 0; i < mirrors.length; i++) mirrors[i].disabled = prevDisabled[i];
            if (hadAttr) html.setAttribute(ACTIVE_ATTR, "1");
        }
    }

    // -------------------------------------------------------------------------
    // Lifecycle, Observers & Entry Point
    // -------------------------------------------------------------------------
    function clearVerifyTimers() {
        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [];
    }

    function stopObservers() {
        if (domObserver) {
            try { domObserver.disconnect(); } catch (_e) {}
            domObserver = null;
        }
        if (rescanTimer) {
            clearTimeout(rescanTimer);
            rescanTimer = null;
        }
        clearVerifyTimers();
    }

    function startDynamicObserver(amoled) {
        if (domObserver) {
            try { domObserver.disconnect(); } catch (_e) {}
        }
        const pendingInline = new Set();
        let sheetDirty = false;

        const flush = () => {
            rescanTimer = null;
            if (modeState !== "dynamic") return;
            if (sheetDirty) {
                sheetDirty = false;
                processAllStylesheets(amoled);
            }
            if (pendingInline.size > 0) {
                const list = Array.from(pendingInline);
                pendingInline.clear();
                for (let i = 0; i < list.length && i < 400; i++) {
                    transformInlineStyleElement(list[i], amoled);
                }
            }
        };

        const schedule = () => {
            if (!rescanTimer) rescanTimer = setTimeout(flush, 75);
        };

        domObserver = new MutationObserver((mutations) => {
            if (modeState !== "dynamic") return;
            for (let i = 0; i < mutations.length; i++) {
                const m = mutations[i];
                if (m.type === "attributes") {
                    const t = m.target;
                    if (t && t.nodeType === 1 && !t.hasAttribute(MIRROR_ATTR)) {
                        if (m.attributeName === "style") {
                            pendingInline.add(t);
                            schedule();
                        } else if (t === document.documentElement && (m.attributeName === "data-theme" || m.attributeName === "class")) {
                            scheduleNativeCheck();
                        }
                    }
                } else if (m.type === "childList") {
                    for (let j = 0; j < m.addedNodes.length; j++) {
                        const n = m.addedNodes[j];
                        if (!n || n.nodeType !== 1) continue;
                        if (n.hasAttribute && n.hasAttribute(MIRROR_ATTR)) continue;
                        if (n.id === BASE_STYLE_ID || n.id === AMOLED_STYLE_ID) continue;
                        const tag = n.tagName;
                        if (tag === "STYLE" || tag === "LINK") {
                            sheetDirty = true;
                            schedule();
                        } else {
                            if (n.hasAttribute && n.hasAttribute("style")) pendingInline.add(n);
                            if (n.querySelectorAll) {
                                const childSheets = n.querySelectorAll("style, link[rel~='stylesheet']");
                                if (childSheets.length) sheetDirty = true;
                                const childStyled = n.querySelectorAll("[style]");
                                for (let k = 0; k < childStyled.length && k < 120; k++) {
                                    pendingInline.add(childStyled[k]);
                                }
                            }
                            schedule();
                        }
                    }
                }
            }
        });

        try {
            domObserver.observe(document.documentElement || document, {
                childList: true,
                subtree: true,
                attributes: true,
                attributeFilter: ["style", "class", "data-theme"]
            });
        } catch (_e) {}
    }

    function scheduleNativeCheck() {
        clearVerifyTimers();
        const check = () => {
            if (!activeCfg.forceDark || activeCfg.bypassed) return;
            if (!document.body) return;
            if (detectNativeDarkPage()) {
                // Page is natively dark: remove dynamic overrides to preserve original dark styling
                modeState = activeCfg.amoled ? "amoled_native" : "off";
                removeAllDarkArtifacts();
                if (activeCfg.amoled) injectAmoledNativeStyle();
                stopObservers();
            } else if (modeState !== "dynamic") {
                activateDynamicDark(activeCfg.amoled);
            } else {
                processAllStylesheets(activeCfg.amoled);
                processInlineStylesAndSvgs(document, activeCfg.amoled);
            }
        };
        verifyTimers.push(setTimeout(check, 260));
        verifyTimers.push(setTimeout(check, 1100));
        verifyTimers.push(setTimeout(check, 2600));
    }

    function activateDynamicDark(amoled) {
        modeState = "dynamic";
        const html = document.documentElement;
        if (html) html.setAttribute(ACTIVE_ATTR, "1");
        injectBaseStyles(amoled);
        processAllStylesheets(amoled);
        if (document.body) {
            processInlineStylesAndSvgs(document, amoled);
        }
        startDynamicObserver(amoled);
    }

    function applySmartDarkMode(forceDark, amoled, bypassed) {
        activeCfg = {
            forceDark: forceDark === true,
            amoled: amoled === true,
            bypassed: bypassed === true
        };

        if (!activeCfg.forceDark || activeCfg.bypassed) {
            modeState = "off";
            stopObservers();
            removeAllDarkArtifacts();
            return;
        }

        // Apply immediately at document_start to eliminate white flash
        activateDynamicDark(activeCfg.amoled);

        if (document.readyState === "loading") {
            document.addEventListener("DOMContentLoaded", () => {
                if (modeState === "dynamic") {
                    processAllStylesheets(activeCfg.amoled);
                    processInlineStylesAndSvgs(document, activeCfg.amoled);
                }
                scheduleNativeCheck();
            }, { once: true });
        } else {
            scheduleNativeCheck();
        }
    }

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
