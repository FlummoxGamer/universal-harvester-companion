// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B: Dynamic CSS & Perceptual Color Analysis Dark Engine
// Zero-flash document_start pre-paint curtain + CSSOM / CORS stylesheet parser
// + CSS custom-property remapping + Shadow DOM & light-island harmonization.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const api = C.api;
    const BASE_STYLE_ID = "uh-dyn-dark-base";
    const RULES_STYLE_ID = "uh-dyn-dark-rules";
    const ACTIVE_CLASS = "uh-dark-dyn";
    const PRESERVE_ATTR = "data-uh-dk-media";
    const ISLAND_BG_ATTR = "data-uh-dk-bg";
    const ISLAND_FG_ATTR = "data-uh-dk-fg";
    const ISLAND_BD_ATTR = "data-uh-dk-bd";
    const SVG_ATTR = "data-uh-dk-svg";
    const PROCESSED_SHEET_PROP = "__uhDarkProcessedSig";
    const GLOBAL_CFG_KEY = "__uh_dk_global_v2";
    const ORIGIN_HINT_KEY = "__uh_dk_origin_hint_v2";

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

    let enabled = false;
    let enhanceDark = false;
    let darkBypassed = false;
    let siteMode = "pending"; // "native" | "dynamic" | "pending"
    let mutationObserver = null;
    let stylesheetScanTimer = null;
    let domSweepTimer = null;
    let verifyTimers = [];
    let fetchedCssCache = new Map();
    let failedCssUrls = new Set();
    let inFlightCssUrls = new Set();
    let dynamicCssChunks = [];
    let dynamicChunkIndex = new Map();
    let rulesUpdateTimer = null;
    let shadowObservers = new WeakMap();
    let trackedShadowRoots = new Set();
    let viewportObserver = null;
    let idleSweepQueue = [];
    let idleSweepHandle = null;
    let queuedDomNodes = new WeakSet();
    let shadowAttachListenerBound = false;

    function getThemePalette() {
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

    function linearToSrgb(c) {
        if (c <= 0.0031308) return 12.92 * Math.max(0, c);
        return 1.055 * Math.pow(Math.max(0, c), 1 / 2.4) - 0.055;
    }

    function parseAngleDeg(raw) {
        if (!raw) return 0;
        const s = String(raw).trim().toLowerCase();
        const v = parseFloat(s);
        if (isNaN(v)) return 0;
        if (s.endsWith("rad")) return v * (180 / Math.PI);
        if (s.endsWith("grad")) return v * 0.9;
        if (s.endsWith("turn")) return v * 360;
        return v;
    }

    function parseAlphaToken(raw) {
        if (raw === undefined || raw === null || raw === "") return 1;
        const s = String(raw).trim();
        const v = s.endsWith("%") ? parseFloat(s) / 100 : parseFloat(s);
        return isNaN(v) ? 1 : clamp01(v);
    }

    function oklabToRgb(L, a, b) {
        const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
        const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
        const s_ = L - 0.0894841775 * a - 1.2914855480 * b;
        const l = l_ * l_ * l_;
        const m = m_ * m_ * m_;
        const s = s_ * s_ * s_;
        const r = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
        const g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
        const bOut = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s;
        return [
            clamp255(linearToSrgb(r) * 255),
            clamp255(linearToSrgb(g) * 255),
            clamp255(linearToSrgb(bOut) * 255)
        ];
    }

    function labToRgb(L, a, b) {
        const fy = (L + 16) / 116;
        const fx = a / 500 + fy;
        const fz = fy - b / 200;
        const eps = 216 / 24389;
        const k = 24389 / 27;
        const xr = (fx * fx * fx > eps) ? fx * fx * fx : (116 * fx - 16) / k;
        const yr = (L > k * eps) ? Math.pow((L + 16) / 116, 3) : L / k;
        const zr = (fz * fz * fz > eps) ? fz * fz * fz : (116 * fz - 16) / k;
        // D50 reference white
        const X50 = xr * 0.96422;
        const Y50 = yr * 1.00000;
        const Z50 = zr * 0.82521;
        // Bradford D50 -> D65
        const X65 = 0.9555766 * X50 - 0.0230393 * Y50 + 0.0631636 * Z50;
        const Y65 = -0.0282895 * X50 + 1.0099416 * Y50 + 0.0210077 * Z50;
        const Z65 = 0.0122982 * X50 - 0.0204830 * Y50 + 1.3299098 * Z50;
        // XYZ D65 -> linear sRGB
        const r = 3.2404542 * X65 - 1.5371385 * Y65 - 0.4985314 * Z65;
        const g = -0.9692660 * X65 + 1.8760108 * Y65 + 0.0415560 * Z65;
        const bOut = 0.0556434 * X65 - 0.2040259 * Y65 + 1.0572252 * Z65;
        return [
            clamp255(linearToSrgb(r) * 255),
            clamp255(linearToSrgb(g) * 255),
            clamp255(linearToSrgb(bOut) * 255)
        ];
    }

    function splitTopLevelCommas(str) {
        const out = [];
        let depth = 0;
        let cur = "";
        for (let i = 0; i < str.length; i++) {
            const ch = str[i];
            if (ch === "(") depth++;
            else if (ch === ")") depth = Math.max(0, depth - 1);
            if (ch === "," && depth === 0) {
                out.push(cur.trim());
                cur = "";
            } else {
                cur += ch;
            }
        }
        if (cur.trim()) out.push(cur.trim());
        return out;
    }

    function parseColorMix(s) {
        const inner = s.slice(s.indexOf("(") + 1, s.lastIndexOf(")")).trim();
        const parts = splitTopLevelCommas(inner);
        if (parts.length < 3) return null;

        function extractMixOperand(part) {
            let p = part.trim();
            let pct = null;
            const trail = p.match(/\s+([\d.]+)%\s*$/);
            if (trail) {
                pct = parseFloat(trail[1]) / 100;
                p = p.slice(0, p.length - trail[0].length).trim();
            } else {
                const lead = p.match(/^([\d.]+)%\s+/);
                if (lead) {
                    pct = parseFloat(lead[1]) / 100;
                    p = p.slice(lead[0].length).trim();
                }
            }
            const rgba = p === "transparent" ? [0, 0, 0, 0] : parseColorToken(p);
            return { rgba, pct };
        }

        const c1 = extractMixOperand(parts[1]);
        const c2 = extractMixOperand(parts[2]);
        if (!c1.rgba || !c2.rgba) return null;

        let p1 = c1.pct;
        let p2 = c2.pct;
        if (p1 === null && p2 === null) {
            p1 = 0.5;
            p2 = 0.5;
        } else if (p1 === null) {
            p1 = Math.max(0, 1 - p2);
        } else if (p2 === null) {
            p2 = Math.max(0, 1 - p1);
        }
        const sum = p1 + p2;
        if (sum <= 0) return null;
        let alphaMult = 1;
        if (sum < 1) {
            alphaMult = sum;
            p1 /= sum;
            p2 /= sum;
        } else if (sum > 1) {
            p1 /= sum;
            p2 /= sum;
        }
        const a1 = c1.rgba[3] * p1;
        const a2 = c2.rgba[3] * p2;
        const outA = clamp01((a1 + a2) * alphaMult);
        if (outA <= 0.001) return [0, 0, 0, 0];
        const denom = a1 + a2;
        const r = clamp255((c1.rgba[0] * a1 + c2.rgba[0] * a2) / denom);
        const g = clamp255((c1.rgba[1] * a1 + c2.rgba[1] * a2) / denom);
        const b = clamp255((c1.rgba[2] * a1 + c2.rgba[2] * a2) / denom);
        return [r, g, b, outA];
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
        if (s.startsWith("color-mix(") && s.endsWith(")")) {
            return parseColorMix(s);
        }
        const rgbMatch = s.match(/^rgba?\(\s*([\d.]+%?)\s*[,\s]\s*([\d.]+%?)\s*[,\s]\s*([\d.]+%?)(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/);
        if (rgbMatch) {
            const comp = (v) => v.endsWith("%") ? clamp255(parseFloat(v) * 2.55) : clamp255(parseFloat(v));
            const r = comp(rgbMatch[1]);
            const g = comp(rgbMatch[2]);
            const b = comp(rgbMatch[3]);
            const a = parseAlphaToken(rgbMatch[4]);
            if (isNaN(r) || isNaN(g) || isNaN(b) || isNaN(a)) return null;
            return [r, g, b, a];
        }
        const hslMatch = s.match(/^hsla?\(\s*([\d.-]+(?:deg|rad|grad|turn)?)\s*[,\s]\s*([\d.]+)%\s*[,\s]\s*([\d.]+)%(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/);
        if (hslMatch) {
            const h = (((parseAngleDeg(hslMatch[1]) % 360) + 360) % 360) / 360;
            const sat = clamp01(parseFloat(hslMatch[2]) / 100);
            const lit = clamp01(parseFloat(hslMatch[3]) / 100);
            const a = parseAlphaToken(hslMatch[4]);
            const rgb = hslToRgb(h, sat, lit);
            return [rgb[0], rgb[1], rgb[2], a];
        }
        const oklchMatch = s.match(/^oklch\(\s*([\d.]+%?)\s+([\d.]+%?)\s+([\d.-]+(?:deg|rad|grad|turn)?|none)(?:\s*\/\s*([\d.]+%?))?\s*\)$/);
        if (oklchMatch) {
            const L = oklchMatch[1].endsWith("%") ? parseFloat(oklchMatch[1]) / 100 : parseFloat(oklchMatch[1]);
            const C = oklchMatch[2].endsWith("%") ? (parseFloat(oklchMatch[2]) / 100) * 0.4 : parseFloat(oklchMatch[2]);
            const H = oklchMatch[3] === "none" ? 0 : parseAngleDeg(oklchMatch[3]);
            const rad = H * (Math.PI / 180);
            const rgb = oklabToRgb(L, C * Math.cos(rad), C * Math.sin(rad));
            return [rgb[0], rgb[1], rgb[2], parseAlphaToken(oklchMatch[4])];
        }
        const oklabMatch = s.match(/^oklab\(\s*([\d.]+%?)\s+([\d.-]+%?)\s+([\d.-]+%?)(?:\s*\/\s*([\d.]+%?))?\s*\)$/);
        if (oklabMatch) {
            const L = oklabMatch[1].endsWith("%") ? parseFloat(oklabMatch[1]) / 100 : parseFloat(oklabMatch[1]);
            const aComp = oklabMatch[2].endsWith("%") ? (parseFloat(oklabMatch[2]) / 100) * 0.4 : parseFloat(oklabMatch[2]);
            const bComp = oklabMatch[3].endsWith("%") ? (parseFloat(oklabMatch[3]) / 100) * 0.4 : parseFloat(oklabMatch[3]);
            const rgb = oklabToRgb(L, aComp, bComp);
            return [rgb[0], rgb[1], rgb[2], parseAlphaToken(oklabMatch[4])];
        }
        const labMatch = s.match(/^lab\(\s*([\d.]+%?)\s+([\d.-]+%?)\s+([\d.-]+%?)(?:\s*\/\s*([\d.]+%?))?\s*\)$/);
        if (labMatch) {
            const L = parseFloat(labMatch[1]);
            const aComp = labMatch[2].endsWith("%") ? (parseFloat(labMatch[2]) / 100) * 125 : parseFloat(labMatch[2]);
            const bComp = labMatch[3].endsWith("%") ? (parseFloat(labMatch[3]) / 100) * 125 : parseFloat(labMatch[3]);
            const rgb = labToRgb(L, aComp, bComp);
            return [rgb[0], rgb[1], rgb[2], parseAlphaToken(labMatch[4])];
        }
        const lchMatch = s.match(/^lch\(\s*([\d.]+%?)\s+([\d.]+%?)\s+([\d.-]+(?:deg|rad|grad|turn)?|none)(?:\s*\/\s*([\d.]+%?))?\s*\)$/);
        if (lchMatch) {
            const L = parseFloat(lchMatch[1]);
            const C = lchMatch[2].endsWith("%") ? (parseFloat(lchMatch[2]) / 100) * 150 : parseFloat(lchMatch[2]);
            const H = lchMatch[3] === "none" ? 0 : parseAngleDeg(lchMatch[3]);
            const rad = H * (Math.PI / 180);
            const rgb = labToRgb(L, C * Math.cos(rad), C * Math.sin(rad));
            return [rgb[0], rgb[1], rgb[2], parseAlphaToken(lchMatch[4])];
        }
        const colorFnMatch = s.match(/^color\(\s*(srgb|srgb-linear|display-p3)\s+([\d.-]+%?)\s+([\d.-]+%?)\s+([\d.-]+%?)(?:\s*\/\s*([\d.]+%?))?\s*\)$/);
        if (colorFnMatch) {
            const space = colorFnMatch[1];
            const toUnit = (v) => v.endsWith("%") ? parseFloat(v) / 100 : parseFloat(v);
            let r = toUnit(colorFnMatch[2]);
            let g = toUnit(colorFnMatch[3]);
            let b = toUnit(colorFnMatch[4]);
            if (space === "srgb-linear") {
                r = linearToSrgb(r);
                g = linearToSrgb(g);
                b = linearToSrgb(b);
            }
            return [clamp255(r * 255), clamp255(g * 255), clamp255(b * 255), parseAlphaToken(colorFnMatch[5])];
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
    function remapRgba(rgba, role) {
        if (!rgba) return null;
        const r = rgba[0], g = rgba[1], b = rgba[2], a = rgba[3];
        if (a <= 0.02) return null;

        const pal = getThemePalette();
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

    function rewriteColorsInValue(valueStr, role) {
        if (!valueStr || typeof valueStr !== "string") return null;
        if (valueStr.indexOf("url(") !== -1 && (role === "bg" || valueStr.indexOf("gradient") === -1)) {
            return null;
        }

        let changed = false;
        const COLOR_TOKEN_RE = /(color-mix\((?:[^()]+|\([^()]*\))*\)|(?:rgba?|hsla?|oklch|oklab|lch|lab|color)\([^)]*\)|#[0-9a-fA-F]{3,8}\b|\b(?:white|snow|honeydew|mintcream|azure|aliceblue|ghostwhite|whitesmoke|seashell|beige|oldlace|floralwhite|ivory|antiquewhite|linen|lavenderblush|mistyrose|gainsboro|lightgrey|lightgray|silver|darkgray|darkgrey|gray|grey|dimgray|dimgrey|black|navy|darkblue|midnightblue|lightyellow|cornsilk|lemonchiffon|lavender|papayawhip)\b)/gi;

        const replaced = valueStr.replace(COLOR_TOKEN_RE, (token) => {
            const parsed = parseColorToken(token);
            if (!parsed) return token;
            const next = remapRgba(parsed, role);
            if (next && next !== token) {
                changed = true;
                return next;
            }
            return token;
        });

        return changed ? replaced : null;
    }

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
        const rootCss = C.isTopFrame ? `
            html.${ACTIVE_CLASS} {
                color-scheme: dark !important;
                background-color: ${pal.bgHex} !important;
            }
            html.${ACTIVE_CLASS}.uh-reader-active {
                background-color: transparent !important;
            }
        ` : `
            html.${ACTIVE_CLASS} {
                color-scheme: dark !important;
            }
        `;

        if (isNative && !forcePrepaint) {
            if (enhanceDark) {
                // AMOLED globally overrides even native dark canvases with pitch-black #000000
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
                // Native dark sites stay authentic; ensure dark scrollbars & reader safety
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
            // Keep dynamic override sheet at end of <head> for crisp cascade authority
            document.head.appendChild(style);
        }
        return style;
    }

    function scheduleRulesFlush() {
        if (rulesUpdateTimer) return;
        rulesUpdateTimer = setTimeout(() => {
            rulesUpdateTimer = null;
            if (!enabled || darkBypassed || (siteMode === "native" && !enhanceDark)) return;
            const el = ensureRulesStyleElement();
            if (!el) return;
            const joined = dynamicCssChunks.join("\n");
            if (el.textContent !== joined) {
                el.textContent = joined;
            }
        }, 8);
    }

    // Apply zero-race synchronous pre-paint dark backdrop & observers BEFORE first frame paints!
    try {
        const bootCfg = readBootDarkConfig();
        if (bootCfg && bootCfg.forceDarkWeb === true && bootCfg.darkBypassed !== true) {
            enabled = true;
            enhanceDark = bootCfg.enhanceDark === true;
            darkBypassed = false;
            siteMode = readOriginHint();
            if (document.documentElement) {
                document.documentElement.classList.add(ACTIVE_CLASS);
                ensureBaseStyle(true);
                startObservers();
            }
        }
    } catch (_e) {}

    // -------------------------------------------------------------------------
    // Native Dark Detection (NEVER flashes by temporarily removing dark style!)
    // -------------------------------------------------------------------------
    function detectNativeDarkWithoutFlash() {
        try {
            // 1. Check meta color-scheme
            const metas = document.querySelectorAll("meta[name='color-scheme'], meta[name='supported-color-schemes']");
            let hasExplicitDarkOnlyMeta = false;
            for (let i = 0; i < metas.length; i++) {
                const c = (metas[i].getAttribute("content") || "").toLowerCase().trim();
                if (c === "dark" || c === "only dark") {
                    hasExplicitDarkOnlyMeta = true;
                    break;
                }
            }

            // 2. Inspect authored inline & CSS rule background colors before UH overrides
            let nativeDarkBgScore = 0;
            let nativeLightBgScore = 0;
            let nativeLightText = false;

            // Check computed styles ONLY if we have not stamped our dark overrides onto body yet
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

            // Inspect computed backgrounds of layered containers and cards without removing ACTIVE_CLASS
            const middleContainers = document.querySelectorAll(
                "main, [role='main'], article, #main, #content, .content, .main-content, #page, .page, #app, #root, #__next, [class*='container'], [class*='wrapper'], [class*='content'], [class*='card'], [class*='panel'], [class*='modal'], [role='dialog'], body > div, body > section"
            );
            const maxMid = Math.min(middleContainers.length, 40);
            for (let i = 0; i < maxMid; i++) {
                const mid = middleContainers[i];
                if (!mid || mid.id === "uh-reader-overlay-root" || mid.hasAttribute(ISLAND_BG_ATTR)) continue;
                try {
                    const mRect = mid.getBoundingClientRect();
                    if (mRect.width < 80 || mRect.height < 32) continue;
                    const mBg = parseColorToken(getComputedStyle(mid).backgroundColor);
                    if (mBg && mBg[3] >= 0.35 && perceivedLum(mBg) >= 0.45) {
                        nativeLightBgScore += 3;
                        break;
                    }
                } catch (_e) {}
            }

            // Scan CSS stylesheets directly for dark html/body/:root OR light middle content selectors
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

            // Check standard dark-theme attributes/classes on the root document element
            if (html) {
                const dataTheme = (html.getAttribute("data-theme") || html.getAttribute("data-color-mode") || html.getAttribute("data-bs-theme") || "").toLowerCase();
                if (dataTheme === "dark" || html.hasAttribute("dark") || /\bdark\b/i.test(html.className || "")) {
                    nativeDarkBgScore += 2;
                }
            }

            if (nativeLightBgScore > 0) {
                return false;
            }
            if (hasExplicitDarkOnlyMeta) {
                return true;
            }
            if (nativeDarkBgScore >= 2 && (nativeLightBgScore === 0 || nativeLightText)) {
                return true;
            }
            return false;
        } catch (_e) {
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // CSS Rule Analysis Engine (CSSOM + CORS text parser + CSS Variables)
    // -------------------------------------------------------------------------
    function transformDeclarationBlock(styleTextOrObj, isCssStyleDecl) {
        const outProps = [];

        if (isCssStyleDecl && styleTextOrObj) {
            const len = styleTextOrObj.length || 0;
            for (let i = 0; i < len; i++) {
                const prop = styleTextOrObj.item(i);
                if (!prop) continue;
                const val = styleTextOrObj.getPropertyValue(prop);
                if (!val) continue;
                processPropValue(prop, val, outProps);
            }
        } else if (typeof styleTextOrObj === "string") {
            const decls = splitCssDeclarations(styleTextOrObj);
            for (let i = 0; i < decls.length; i++) {
                processPropValue(decls[i][0], decls[i][1], outProps);
            }
        }

        return outProps.length > 0 ? outProps.join("; ") : "";
    }

    function processPropValue(rawProp, rawVal, outProps) {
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
            const nextVar = rewriteColorsInValue(val, role);
            if (nextVar) {
                outProps.push(rawProp.trim() + ": " + nextVar);
            }
            return;
        }

        if (prop === "background-color" || prop === "background") {
            if (prop === "background" && val.indexOf("url(") !== -1 && val.indexOf("gradient") === -1) {
                // Keep photo urls intact, only remap trailing fallback solid color if present
                const tailReplaced = rewriteColorsInValue(val.replace(/url\([^)]*\)/gi, "__UH_URL__"), "bg");
                if (tailReplaced) {
                    const urlMatch = val.match(/url\([^)]*\)/i);
                    const restored = urlMatch ? tailReplaced.replace("__UH_URL__", urlMatch[0]) : tailReplaced;
                    outProps.push("background: " + restored + " !important");
                }
                return;
            }
            const nextBg = rewriteColorsInValue(val, "bg");
            if (nextBg) {
                outProps.push(prop + ": " + nextBg + " !important");
            }
            return;
        }

        if (prop === "background-image") {
            if (val.indexOf("gradient") !== -1) {
                const nextGrad = rewriteColorsInValue(val, "bg");
                if (nextGrad) {
                    outProps.push("background-image: " + nextGrad + " !important");
                }
            }
            return;
        }

        if (prop === "color" || prop === "caret-color" || prop === "text-decoration-color") {
            const nextFg = rewriteColorsInValue(val, "text");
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
            const nextBd = rewriteColorsInValue(val, "border");
            if (nextBd) {
                outProps.push(prop + ": " + nextBd + " !important");
            }
            return;
        }

        if (prop === "box-shadow") {
            const nextSh = rewriteColorsInValue(val, "shadow");
            if (nextSh) {
                outProps.push("box-shadow: " + nextSh + " !important");
            }
            return;
        }

        if (prop === "fill" || prop === "stroke") {
            const nextSvg = rewriteColorsInValue(val, "svg");
            if (nextSvg) {
                outProps.push(prop + ": " + nextSvg + " !important");
            }
        }
    }

    function scopeSelector(selectorText) {
        if (!selectorText) return "";
        const parts = selectorText.split(",");
        const scoped = [];
        for (let i = 0; i < parts.length; i++) {
            const sel = parts[i].trim();
            if (!sel) continue;
            if (sel.indexOf("#uh-reader") !== -1) continue;
            // Never alter inverted rules unless nested under non-reader guard
            if (/^html\b/i.test(sel)) {
                scoped.push("html." + ACTIVE_CLASS + ":not(.uh-reader-active)" + sel.slice(4));
            } else if (/^:root\b/i.test(sel)) {
                scoped.push("html." + ACTIVE_CLASS + ":not(.uh-reader-active)" + sel.slice(5));
            } else {
                scoped.push("html." + ACTIVE_CLASS + ":not(.uh-reader-active) " + sel);
            }
        }
        return scoped.join(", ");
    }

    function processCssRuleList(rules, outCssParts) {
        if (!rules) return;
        const max = Math.min(rules.length, 2400);
        for (let i = 0; i < max; i++) {
            const rule = rules[i];
            if (!rule) continue;
            if (rule.type === 1) {
                // Style rule
                const decl = transformDeclarationBlock(rule.style, true);
                if (decl) {
                    const sel = scopeSelector(rule.selectorText);
                    if (sel) {
                        outCssParts.push(sel + " { " + decl + "; }");
                    }
                }
            } else if (rule.type === 4) {
                // @media rule
                const cond = rule.conditionText || "";
                // Skip light-mode-only media blocks when site expects dark or vice versa
                if (/prefers-color-scheme\s*:\s*light/i.test(cond)) continue;
                const innerParts = [];
                processCssRuleList(rule.cssRules, innerParts);
                if (innerParts.length > 0) {
                    outCssParts.push("@media " + cond + " {\n" + innerParts.join("\n") + "\n}");
                }
            } else if (rule.type === 12) {
                // @supports
                const innerParts = [];
                processCssRuleList(rule.cssRules, innerParts);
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

    function pushDecl(stmt, res) {
        const idx = stmt.indexOf(":");
        if (idx <= 0) return;
        const prop = stmt.slice(0, idx).trim();
        const val = stmt.slice(idx + 1).trim();
        if (prop && val) res.push([prop, val]);
    }

    function transformRawCssText(rawCss) {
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
                        // @keyframes, @font-face, @import etc.
                        idx = skipBalancedBraces(css, idx);
                        continue;
                    }
                    const bodyEnd = findClosingBrace(css, idx);
                    const declText = css.slice(idx, bodyEnd);
                    idx = bodyEnd + 1;
                    const transformed = transformDeclarationBlock(declText, false);
                    if (transformed) {
                        const scoped = scopeSelector(header);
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
                return;
            }
            const transformed = transformRawCssText(resp.css);
            fetchedCssCache.set(href, transformed);
            if (enabled && !darkBypassed && (siteMode !== "native" || enhanceDark)) {
                setChunkOutput(chunkKey, transformed);
            }
        }).catch(() => {
            inFlightCssUrls.delete(href);
            failedCssUrls.add(href);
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
                // CORS stylesheet blocked from CSSOM read -> fetch transparently via background proxy!
                if (sheet.href && (sheet.href.startsWith("http://") || sheet.href.startsWith("https://"))) {
                    sheet[PROCESSED_SHEET_PROP] = sig;
                    fetchExternalStylesheet(sheet.href, "css_cors_" + sheet.href);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Inline Style, Light-Island Sweep & Full Shadow DOM Engine
    // -------------------------------------------------------------------------
    const SKIP_SWEEP_TAGS = new Set([
        "script", "style", "meta", "link", "title", "head", "noscript",
        "br", "wbr", "source", "track", "param", "base"
    ]);

    function rewriteShadowStylesheets(shadowRoot) {
        if (!shadowRoot) return;
        const parts = [];
        try {
            const styleTags = shadowRoot.querySelectorAll ? shadowRoot.querySelectorAll("style") : [];
            for (let i = 0; i < styleTags.length; i++) {
                const st = styleTags[i];
                if (!st || st.id === "uh-shadow-dark" || st.id === "uh-shadow-dark-rules") continue;
                let handled = false;
                if (st.sheet) {
                    try {
                        const rules = st.sheet.cssRules;
                        if (rules && rules.length > 0) {
                            processCssRuleList(rules, parts);
                            handled = true;
                        }
                    } catch (_e) {}
                }
                if (!handled && st.textContent) {
                    const rewritten = rewriteRawCssText(st.textContent);
                    if (rewritten) parts.push(rewritten);
                }
            }
        } catch (_e) {}

        try {
            const adopted = shadowRoot.adoptedStyleSheets;
            if (adopted && adopted.length > 0) {
                for (let i = 0; i < adopted.length; i++) {
                    const sheet = adopted[i];
                    if (!sheet) continue;
                    try {
                        const rules = sheet.cssRules;
                        if (rules && rules.length > 0) {
                            processCssRuleList(rules, parts);
                        }
                    } catch (_e) {}
                }
            }
        } catch (_e) {}

        let rulesStyle = shadowRoot.getElementById
            ? shadowRoot.getElementById("uh-shadow-dark-rules")
            : (shadowRoot.querySelector ? shadowRoot.querySelector("#uh-shadow-dark-rules") : null);
        if (parts.length > 0) {
            if (!rulesStyle) {
                rulesStyle = document.createElement("style");
                rulesStyle.id = "uh-shadow-dark-rules";
                try { shadowRoot.appendChild(rulesStyle); } catch (_e) {}
            }
            if (rulesStyle) {
                const cssText = parts.join("\n");
                if (rulesStyle.textContent !== cssText) {
                    rulesStyle.textContent = cssText;
                }
            }
        } else if (rulesStyle) {
            rulesStyle.textContent = "";
        }
    }

    function processShadowRoot(shadowRoot) {
        if (!shadowRoot || !enabled || darkBypassed) return;
        trackedShadowRoots.add(shadowRoot);

        const pal = getThemePalette();
        const baseCss = `
            :host { color-scheme: dark !important; }
            * { scrollbar-color: #3f4654 ${pal.bgHex}; }
            input, textarea, select {
                background-color: ${pal.inputHex} !important;
                color: ${pal.fgHex} !important;
                border-color: ${pal.borderHex} !important;
            }
        `;
        let shStyle = shadowRoot.getElementById
            ? shadowRoot.getElementById("uh-shadow-dark")
            : (shadowRoot.querySelector ? shadowRoot.querySelector("#uh-shadow-dark") : null);
        if (!shStyle) {
            shStyle = document.createElement("style");
            shStyle.id = "uh-shadow-dark";
            shStyle.textContent = baseCss;
            try { shadowRoot.appendChild(shStyle); } catch (_e) {}
        } else if (shStyle.textContent !== baseCss) {
            shStyle.textContent = baseCss;
        }

        rewriteShadowStylesheets(shadowRoot);

        if (!shadowObservers.has(shadowRoot)) {
            try {
                let shTimer = null;
                const obs = new MutationObserver((mutations) => {
                    if (!enabled || darkBypassed) return;
                    let hasStyleChange = false;
                    for (let i = 0; i < mutations.length; i++) {
                        const m = mutations[i];
                        if (m.addedNodes) {
                            for (let j = 0; j < m.addedNodes.length; j++) {
                                const n = m.addedNodes[j];
                                if (n.nodeType !== 1) continue;
                                if (n.id === "uh-shadow-dark" || n.id === "uh-shadow-dark-rules") continue;
                                const tn = n.tagName ? n.tagName.toLowerCase() : "";
                                if (tn === "style" || tn === "link") hasStyleChange = true;
                            }
                        }
                    }
                    if (shTimer) return;
                    shTimer = setTimeout(() => {
                        shTimer = null;
                        if (!enabled || darkBypassed) return;
                        if (hasStyleChange) rewriteShadowStylesheets(shadowRoot);
                        sweepDomLightIslands(shadowRoot);
                    }, 24);
                });
                obs.observe(shadowRoot, {
                    childList: true,
                    subtree: true,
                    attributes: true,
                    attributeFilter: ["style", "class"]
                });
                shadowObservers.set(shadowRoot, obs);
            } catch (_e) {}
        }

        sweepDomLightIslands(shadowRoot);
    }

    function ensureShadowAttachListener() {
        if (shadowAttachListenerBound) return;
        shadowAttachListenerBound = true;
        try {
            document.addEventListener("__uh_shadow_attached", (ev) => {
                if (!enabled || darkBypassed) return;
                const host = (ev && ev.composedPath && ev.composedPath()[0]) || (ev && ev.target);
                if (host && host.shadowRoot) {
                    processShadowRoot(host.shadowRoot);
                }
            }, true);
        } catch (_e) {}
    }

    function patchElementInlineAndComputed(el, forceRecheck) {
        if (!el || el.nodeType !== 1) return;
        if (el.id === "uh-reader-overlay-root" || (el.closest && el.closest("#uh-reader-overlay-root"))) return;

        if (el.shadowRoot) {
            processShadowRoot(el.shadowRoot);
        }

        const tag = el.tagName ? el.tagName.toLowerCase() : "";
        if (SKIP_SWEEP_TAGS.has(tag)) return;
        if (tag === "img" || tag === "video" || tag === "picture" || tag === "canvas" || tag === "iframe") {
            el.setAttribute(PRESERVE_ATTR, "1");
            return;
        }

        // Capture authored background before patching
        if (el === document.body || el === document.documentElement) {
            if (!el.hasAttribute("data-uh-orig-bg")) {
                const rawInline = el.style && el.style.backgroundColor ? el.style.backgroundColor : "";
                if (rawInline) el.setAttribute("data-uh-orig-bg", rawInline);
            }
        }

        const nativeGuardOnly = siteMode === "native" && !enhanceDark;

        // Handle explicit inline styles (style="background:#fff; color:#111")
        if (el.style && el.getAttribute("style")) {
            const st = el.style;
            if (st.backgroundColor && (forceRecheck || !el.hasAttribute(ISLAND_BG_ATTR))) {
                const p = parseColorToken(st.backgroundColor);
                if (p && (!nativeGuardOnly || perceivedLum(p) >= 0.56)) {
                    const remapped = remapRgba(p, "bg");
                    if (remapped) {
                        if (!el.hasAttribute(ISLAND_BG_ATTR)) {
                            el.setAttribute("data-uh-orig-inline-bg", el.style.getPropertyValue("background-color") || "");
                        }
                        el.setAttribute(ISLAND_BG_ATTR, "1");
                        st.setProperty("background-color", remapped, "important");
                    }
                }
            }
            if (st.color && (forceRecheck || !el.hasAttribute(ISLAND_FG_ATTR))) {
                const p = parseColorToken(st.color);
                if (p && (!nativeGuardOnly || perceivedLum(p) < 0.25)) {
                    const remapped = remapRgba(p, "text");
                    if (remapped) {
                        if (!el.hasAttribute(ISLAND_FG_ATTR)) {
                            el.setAttribute("data-uh-orig-inline-fg", el.style.getPropertyValue("color") || "");
                        }
                        el.setAttribute(ISLAND_FG_ATTR, "1");
                        st.setProperty("color", remapped, "important");
                    }
                }
            }
            if (!nativeGuardOnly && st.borderColor && (forceRecheck || !el.hasAttribute(ISLAND_BD_ATTR))) {
                const p = parseColorToken(st.borderColor);
                const remapped = remapRgba(p, "border");
                if (remapped) {
                    if (!el.hasAttribute(ISLAND_BD_ATTR)) {
                        el.setAttribute("data-uh-orig-inline-bd", el.style.getPropertyValue("border-color") || "");
                    }
                    el.setAttribute(ISLAND_BD_ATTR, "1");
                    st.setProperty("border-color", remapped, "important");
                }
            }
        }

        // Computed safety net: catch light islands left behind by CSS vars, dynamic classes, Shadow DOM, or hybrid dark pages
        try {
            const cs = getComputedStyle(el);
            if (!cs) return;

            if (forceRecheck || !el.hasAttribute(ISLAND_BG_ATTR)) {
                const bg = parseColorToken(cs.backgroundColor);
                if (bg && bg[3] >= 0.25) {
                    const lum = perceivedLum(bg);
                    const hsl = rgbToHsl(bg[0], bg[1], bg[2]);
                    const lightThreshold = nativeGuardOnly ? 0.60 : 0.40;
                    const isLightIsland = lum >= lightThreshold;
                    const isAmoledGraySurface = enhanceDark && bg[3] >= 0.45 && lum > 0.008 && lum <= 0.20 && hsl[1] < 0.24;
                    if (isLightIsland || isAmoledGraySurface) {
                        const rect = el.getBoundingClientRect();
                        const minW = nativeGuardOnly ? 36 : 14;
                        const minH = nativeGuardOnly ? 20 : 12;
                        if ((isLightIsland && rect.width >= minW && rect.height >= minH) ||
                            (isAmoledGraySurface && rect.width >= 64 && rect.height >= 28)) {
                            const remappedBg = remapRgba(bg, "bg");
                            if (remappedBg) {
                                if (!el.hasAttribute(ISLAND_BG_ATTR)) {
                                    el.setAttribute("data-uh-orig-inline-bg", el.style.getPropertyValue("background-color") || "");
                                }
                                el.setAttribute(ISLAND_BG_ATTR, "1");
                                el.style.setProperty("background-color", remappedBg, "important");
                            }
                        }
                    }
                }
            }

            // Catch CSS linear/radial-gradient white fade-outs!
            if (cs.backgroundImage && cs.backgroundImage.indexOf("gradient") !== -1 && (forceRecheck || !el.hasAttribute("data-uh-dk-grad"))) {
                const remappedGrad = rewriteColorsInValue(cs.backgroundImage, "bg");
                if (remappedGrad) {
                    if (!el.hasAttribute("data-uh-dk-grad")) {
                        el.setAttribute("data-uh-orig-inline-bgi", el.style.getPropertyValue("background-image") || "");
                    }
                    el.setAttribute("data-uh-dk-grad", "1");
                    el.style.setProperty("background-image", remappedGrad, "important");
                }
            }

            // Catch inset white box-shadow fill tricks (autofill / card highlight overlays)
            if (cs.boxShadow && cs.boxShadow.indexOf("inset") !== -1 && !el.hasAttribute("data-uh-dk-sh")) {
                const remappedSh = rewriteColorsInValue(cs.boxShadow, "shadow");
                if (remappedSh) {
                    el.setAttribute("data-uh-dk-sh", "1");
                    el.setAttribute("data-uh-orig-inline-sh", el.style.getPropertyValue("box-shadow") || "");
                    el.style.setProperty("box-shadow", remappedSh, "important");
                }
            }

            if ((forceRecheck || !el.hasAttribute(ISLAND_FG_ATTR)) && tag !== "svg" && tag !== "path") {
                const fg = parseColorToken(cs.color);
                if (fg && fg[3] >= 0.35 && perceivedLum(fg) < (nativeGuardOnly ? 0.22 : 0.32)) {
                    const remappedFg = remapRgba(fg, "text");
                    if (remappedFg) {
                        if (!el.hasAttribute(ISLAND_FG_ATTR)) {
                            el.setAttribute("data-uh-orig-inline-fg", el.style.getPropertyValue("color") || "");
                        }
                        el.setAttribute(ISLAND_FG_ATTR, "1");
                        el.style.setProperty("color", remappedFg, "important");
                    }
                }
            }

            if ((tag === "svg" || tag === "path" || tag === "circle" || tag === "rect" || tag === "polygon") && !el.hasAttribute(SVG_ATTR)) {
                const fillC = parseColorToken(cs.fill);
                if (fillC && fillC[3] >= 0.35 && perceivedLum(fillC) < 0.28) {
                    const remappedFill = remapRgba(fillC, "svg");
                    if (remappedFill) {
                        el.setAttribute(SVG_ATTR, "1");
                        el.style.setProperty("fill", remappedFill, "important");
                    }
                }
                const strokeC = parseColorToken(cs.stroke);
                if (strokeC && strokeC[3] >= 0.35 && perceivedLum(strokeC) < 0.28) {
                    const remappedStroke = remapRgba(strokeC, "svg");
                    if (remappedStroke) {
                        el.setAttribute(SVG_ATTR, "1");
                        el.style.setProperty("stroke", remappedStroke, "important");
                    }
                }
            }
        } catch (_e) {}
    }

    function ensureViewportObserver() {
        if (viewportObserver || typeof IntersectionObserver !== "function") return;
        try {
            viewportObserver = new IntersectionObserver((entries) => {
                if (!enabled || darkBypassed) return;
                for (let i = 0; i < entries.length; i++) {
                    const entry = entries[i];
                    if (entry.isIntersecting && entry.target) {
                        try { viewportObserver.unobserve(entry.target); } catch (_e) {}
                        patchElementInlineAndComputed(entry.target, false);
                    }
                }
            }, { rootMargin: "420px 0px" });
        } catch (_e) {}
    }

    function flushIdleSweepQueue() {
        idleSweepHandle = null;
        if (!enabled || darkBypassed || idleSweepQueue.length === 0) {
            idleSweepQueue = [];
            return;
        }
        const batch = idleSweepQueue.splice(0, 140);
        for (let i = 0; i < batch.length; i++) {
            const el = batch[i];
            if (el && el.isConnected) {
                patchElementInlineAndComputed(el, false);
            }
        }
        if (idleSweepQueue.length > 0) {
            scheduleIdleDrain();
        }
    }

    function scheduleIdleDrain() {
        if (idleSweepHandle !== null) return;
        if (typeof requestIdleCallback === "function") {
            idleSweepHandle = requestIdleCallback(flushIdleSweepQueue, { timeout: 120 });
        } else {
            idleSweepHandle = setTimeout(flushIdleSweepQueue, 24);
        }
    }

    function sweepDomLightIslands(rootNode) {
        if (!enabled || darkBypassed) return;
        const root = rootNode || document.body;
        if (!root) return;

        ensureViewportObserver();

        try {
            if (root === document.body) {
                patchElementInlineAndComputed(document.documentElement, false);
                patchElementInlineAndComputed(document.body, false);
            } else if (root.nodeType === 1) {
                patchElementInlineAndComputed(root, false);
            }

            const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
            const vh = window.innerHeight || 900;
            let syncPatched = 0;
            let node = walker.nextNode();
            while (node) {
                const tag = node.tagName ? node.tagName.toLowerCase() : "";
                if (!SKIP_SWEEP_TAGS.has(tag) && node.id !== "uh-reader-overlay-root") {
                    if (node.shadowRoot) {
                        processShadowRoot(node.shadowRoot);
                    }
                    if (syncPatched < 280) {
                        const rect = node.getBoundingClientRect ? node.getBoundingClientRect() : null;
                        if (!rect || (rect.bottom >= -420 && rect.top <= vh + 420)) {
                            patchElementInlineAndComputed(node, false);
                            syncPatched++;
                        } else if (!queuedDomNodes.has(node)) {
                            queuedDomNodes.add(node);
                            if (viewportObserver) {
                                try { viewportObserver.observe(node); } catch (_e) {}
                            }
                            idleSweepQueue.push(node);
                        }
                    } else if (!queuedDomNodes.has(node)) {
                        queuedDomNodes.add(node);
                        if (viewportObserver) {
                            try { viewportObserver.observe(node); } catch (_e) {}
                        }
                        idleSweepQueue.push(node);
                    }
                }
                node = walker.nextNode();
            }

            if (idleSweepQueue.length > 0) {
                scheduleIdleDrain();
            }
        } catch (_e) {}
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
        if (domSweepTimer) return;
        domSweepTimer = setTimeout(() => {
            domSweepTimer = null;
            sweepDomLightIslands(target || document.body);
        }, 16);
    }

    function clearAllDarkArtifacts() {
        stopObservers();
        resetElementDarkCacheAttributes(document);
        trackedShadowRoots.forEach((sr) => {
            try {
                const obs = shadowObservers.get(sr);
                if (obs) obs.disconnect();
                shadowObservers.delete(sr);
                const sBase = sr.getElementById ? sr.getElementById("uh-shadow-dark") : (sr.querySelector ? sr.querySelector("#uh-shadow-dark") : null);
                if (sBase) sBase.remove();
                const sRules = sr.getElementById ? sr.getElementById("uh-shadow-dark-rules") : (sr.querySelector ? sr.querySelector("#uh-shadow-dark-rules") : null);
                if (sRules) sRules.remove();
                resetElementDarkCacheAttributes(sr);
            } catch (_e) {}
        });
        trackedShadowRoots.clear();

        const html = document.documentElement;
        if (html) html.classList.remove(ACTIVE_CLASS);
        const s1 = document.getElementById(BASE_STYLE_ID);
        if (s1) s1.remove();
        const s2 = document.getElementById(RULES_STYLE_ID);
        if (s2) s2.remove();
        dynamicCssChunks = [];
        dynamicChunkIndex.clear();
    }

    function stopObservers() {
        if (mutationObserver) {
            try { mutationObserver.disconnect(); } catch (_e) {}
            mutationObserver = null;
        }
        if (viewportObserver) {
            try { viewportObserver.disconnect(); } catch (_e) {}
            viewportObserver = null;
        }
        if (idleSweepHandle !== null) {
            try {
                if (typeof cancelIdleCallback === "function") cancelIdleCallback(idleSweepHandle);
                else clearTimeout(idleSweepHandle);
            } catch (_e) {}
            idleSweepHandle = null;
        }
        idleSweepQueue = [];
        queuedDomNodes = new WeakSet();
        if (stylesheetScanTimer) {
            clearTimeout(stylesheetScanTimer);
            stylesheetScanTimer = null;
        }
        if (domSweepTimer) {
            clearTimeout(domSweepTimer);
            domSweepTimer = null;
        }
        if (rulesUpdateTimer) {
            clearTimeout(rulesUpdateTimer);
            rulesUpdateTimer = null;
        }
        for (let i = 0; i < verifyTimers.length; i++) {
            clearTimeout(verifyTimers[i]);
        }
        verifyTimers = [];
    }

    function startObservers() {
        stopObservers();
        ensureShadowAttachListener();
        if (!enabled || darkBypassed || !document.documentElement) return;
        try {
            mutationObserver = new MutationObserver((mutations) => {
                if (!enabled || darkBypassed) return;
                let addedStyles = false;
                const dirtySubtrees = [];
                const dirtyAttrTargets = [];
                for (let i = 0; i < mutations.length; i++) {
                    const m = mutations[i];
                    if (m.addedNodes && m.addedNodes.length > 0) {
                        for (let j = 0; j < m.addedNodes.length; j++) {
                            const n = m.addedNodes[j];
                            if (n.nodeType !== 1) continue;
                            if (n.id === BASE_STYLE_ID || n.id === RULES_STYLE_ID || n.id === "uh-reader-overlay-root") continue;
                            const t = n.tagName ? n.tagName.toLowerCase() : "";
                            if (t === "style" || t === "link") addedStyles = true;
                            else dirtySubtrees.push(n);
                        }
                    } else if (m.type === "attributes" && m.target && m.target.nodeType === 1) {
                        if (m.target.id !== BASE_STYLE_ID && m.target.id !== RULES_STYLE_ID && m.target.id !== "uh-reader-overlay-root") {
                            dirtyAttrTargets.push(m.target);
                        }
                    }
                }
                if (addedStyles) scheduleStylesheetScan();
                for (let i = 0; i < Math.min(dirtyAttrTargets.length, 40); i++) {
                    patchElementInlineAndComputed(dirtyAttrTargets[i], true);
                }
                if (dirtySubtrees.length > 0) {
                    if (dirtySubtrees.length <= 6) {
                        for (let i = 0; i < dirtySubtrees.length; i++) {
                            sweepDomLightIslands(dirtySubtrees[i]);
                        }
                    } else {
                        scheduleDomSweep(document.body);
                    }
                }
            });
            mutationObserver.observe(document.documentElement, {
                childList: true,
                subtree: true,
                attributes: true,
                attributeFilter: ["style", "class"]
            });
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
            // Still harmonize stray light cards/widgets & Shadow DOM on hybrid dark sites
            scheduleDomSweep(document.body);
        } else {
            analyzeAllStylesheets();
            sweepDomLightIslands(document.body);
        }
    }

    function resetElementDarkCacheAttributes(scopeRoot) {
        const root = scopeRoot || document;
        try {
            const patched = root.querySelectorAll(`[${ISLAND_BG_ATTR}], [${ISLAND_FG_ATTR}], [${ISLAND_BD_ATTR}], [data-uh-dk-grad], [data-uh-dk-sh], [${SVG_ATTR}]`);
            for (let i = 0; i < patched.length; i++) {
                const el = patched[i];
                if (el.hasAttribute(ISLAND_BG_ATTR)) {
                    const origBg = el.getAttribute("data-uh-orig-inline-bg");
                    if (origBg) el.style.setProperty("background-color", origBg);
                    else el.style.removeProperty("background-color");
                    el.removeAttribute("data-uh-orig-inline-bg");
                }
                if (el.hasAttribute(ISLAND_FG_ATTR)) {
                    const origFg = el.getAttribute("data-uh-orig-inline-fg");
                    if (origFg) el.style.setProperty("color", origFg);
                    else el.style.removeProperty("color");
                    el.removeAttribute("data-uh-orig-inline-fg");
                }
                if (el.hasAttribute(ISLAND_BD_ATTR)) {
                    const origBd = el.getAttribute("data-uh-orig-inline-bd");
                    if (origBd) el.style.setProperty("border-color", origBd);
                    else el.style.removeProperty("border-color");
                    el.removeAttribute("data-uh-orig-inline-bd");
                }
                if (el.hasAttribute("data-uh-dk-grad")) {
                    const origBgi = el.getAttribute("data-uh-orig-inline-bgi");
                    if (origBgi) el.style.setProperty("background-image", origBgi);
                    else el.style.removeProperty("background-image");
                    el.removeAttribute("data-uh-orig-inline-bgi");
                }
                if (el.hasAttribute("data-uh-dk-sh")) {
                    const origSh = el.getAttribute("data-uh-orig-inline-sh");
                    if (origSh) el.style.setProperty("box-shadow", origSh);
                    else el.style.removeProperty("box-shadow");
                    el.removeAttribute("data-uh-orig-inline-sh");
                }
                el.removeAttribute(ISLAND_BG_ATTR);
                el.removeAttribute(ISLAND_FG_ATTR);
                el.removeAttribute(ISLAND_BD_ATTR);
                el.removeAttribute("data-uh-dk-grad");
                el.removeAttribute("data-uh-dk-sh");
                el.removeAttribute(SVG_ATTR);
            }
        } catch (_e) {}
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

        try {
            window.postMessage({ type: "UH_ENABLE_SHADOW_HOOK" }, "*");
        } catch (_e) {}

        if (amoledChanged) {
            resetElementDarkCacheAttributes(document);
            trackedShadowRoots.forEach((sr) => resetElementDarkCacheAttributes(sr));
        }

        // Reset sheet cache if AMOLED toggle changed or re-evaluated
        try {
            if (document.styleSheets) {
                for (let i = 0; i < document.styleSheets.length; i++) {
                    delete document.styleSheets[i][PROCESSED_SHEET_PROP];
                }
            }
        } catch (_e) {}
        dynamicCssChunks = [];
        dynamicChunkIndex.clear();
        queuedDomNodes = new WeakSet();

        evaluateAndApply();
        startObservers();

        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [
            setTimeout(evaluateAndApply, 24),
            setTimeout(() => {
                evaluateAndApply();
                if (enabled && !darkBypassed) {
                    if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
                    sweepDomLightIslands(document.body);
                }
            }, 140),
            setTimeout(() => {
                if (enabled && !darkBypassed) {
                    evaluateAndApply();
                    if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
                    sweepDomLightIslands(document.body);
                }
            }, 520),
            setTimeout(() => {
                if (enabled && !darkBypassed) {
                    if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
                    sweepDomLightIslands(document.body);
                }
            }, 1350)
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
            sweepDomLightIslands(document.body);
        }
    });

    // Zero-flash bfcache restore on Back/Forward navigation
    window.addEventListener("pageshow", (ev) => {
        if (enabled && !darkBypassed) {
            if (ev && ev.persisted) {
                resetElementDarkCacheAttributes();
                startObservers();
            }
            evaluateAndApply();
            if (siteMode !== "native" || enhanceDark) analyzeAllStylesheets();
            sweepDomLightIslands(document.body);
        }
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
