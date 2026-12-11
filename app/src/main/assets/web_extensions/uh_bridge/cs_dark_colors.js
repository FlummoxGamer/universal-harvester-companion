// -----------------------------------------------------------------------------
// UH Bridge Content Module 2A-1: Dark Engine Palettes, CSS Color 4 & WCAG Math
// Supports hex, rgb/hsl/hwb, oklch/oklab, lab/lch, color(srgb/display-p3),
// color-mix(), light-dark(), Tailwind var(--tw-*-opacity) alpha tails, and
// WCAG 2.1 contrast enforcement for dark & AMOLED surfaces and highlights.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const NAMED_COLORS = {
        white: [255, 255, 255, 1], snow: [255, 250, 250, 1], honeydew: [240, 255, 240, 1],
        mintcream: [245, 255, 250, 1], azure: [240, 255, 255, 1], aliceblue: [240, 248, 255, 1],
        ghostwhite: [248, 248, 255, 1], whitesmoke: [245, 245, 245, 1], seashell: [255, 245, 238, 1],
        beige: [245, 245, 220, 1], oldlace: [253, 245, 230, 1], floralwhite: [255, 250, 240, 1],
        ivory: [255, 255, 240, 1], antiquewhite: [250, 235, 215, 1], linen: [250, 240, 230, 1],
        lavenderblush: [255, 240, 245, 1], mistyrose: [255, 228, 225, 1], gainsboro: [220, 220, 220, 1],
        lightgrey: [211, 211, 211, 1], lightgray: [211, 211, 211, 1], silver: [192, 192, 192, 1],
        darkgray: [169, 169, 169, 1], darkgrey: [169, 169, 169, 1], gray: [128, 128, 128, 1],
        grey: [128, 128, 128, 1], dimgray: [105, 105, 105, 1], dimgrey: [105, 105, 105, 1],
        slategray: [112, 128, 144, 1], slategrey: [112, 128, 144, 1],
        darkslategray: [47, 79, 79, 1], darkslategrey: [47, 79, 79, 1],
        lightslategray: [119, 136, 153, 1], lightslategrey: [119, 136, 153, 1],
        black: [0, 0, 0, 1], red: [255, 0, 0, 1], darkred: [139, 0, 0, 1], maroon: [128, 0, 0, 1],
        blue: [0, 0, 255, 1], navy: [0, 0, 128, 1], darkblue: [0, 0, 139, 1], midnightblue: [25, 25, 112, 1],
        indigo: [75, 0, 130, 1], darkgreen: [0, 100, 0, 1], green: [0, 128, 0, 1],
        yellow: [255, 255, 0, 1], lightyellow: [255, 255, 224, 1], cornsilk: [255, 248, 220, 1],
        lemonchiffon: [255, 250, 205, 1], lightgoldenrodyellow: [250, 250, 210, 1],
        lavender: [230, 230, 250, 1], papayawhip: [255, 239, 213, 1], wheat: [245, 222, 179, 1],
        bisque: [255, 228, 196, 1], blanchedalmond: [255, 235, 205, 1], moccasin: [255, 228, 181, 1],
        navajowhite: [255, 222, 173, 1], peachpuff: [255, 218, 185, 1], lightcyan: [224, 255, 255, 1],
        lightblue: [173, 216, 230, 1], powderblue: [176, 224, 230, 1], lightsteelblue: [176, 196, 222, 1],
        palegoldenrod: [238, 232, 170, 1], khaki: [240, 230, 140, 1], thistle: [216, 191, 216, 1],
        pink: [255, 192, 203, 1], lightpink: [255, 182, 193, 1], lightgreen: [144, 238, 144, 1],
        palegreen: [152, 251, 152, 1]
    };

    function getThemePalette(enhanceDark) {
        if (enhanceDark) {
            return {
                bgHex: "#000000", bgAltHex: "#050608", cardHex: "#0a0b0e", elevatedHex: "#12151c",
                inputHex: "#0f1116", fgHex: "#f0f2f5", fgMutedHex: "#a7b0be", borderHex: "#1c2028",
                linkHex: "#7db7ff", linkVisitedHex: "#b79cff", baseL: 0, cardL: 0.045, maxBgL: 0.115
            };
        }
        return {
            bgHex: "#121418", bgAltHex: "#171a20", cardHex: "#1c2028", elevatedHex: "#242933",
            inputHex: "#20242d", fgHex: "#e8eaed", fgMutedHex: "#9aa0a6", borderHex: "#2e3440",
            linkHex: "#82b9ff", linkVisitedHex: "#b9a3ff", baseL: 0.078, cardL: 0.132, maxBgL: 0.205
        };
    }

    function clamp01(n) { return n < 0 ? 0 : (n > 1 ? 1 : n); }
    function clamp255(n) { return n < 0 ? 0 : (n > 255 ? 255 : Math.round(n)); }

    function linearToSrgb255(x) {
        const c = clamp01(x);
        const s = c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055;
        return clamp255(s * 255);
    }

    function srgbChannel(v) {
        const c = clamp01(v / 255);
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    function parseAngleDeg(raw) {
        if (!raw) return NaN;
        const s = raw.trim().toLowerCase();
        if (s === "none") return 0;
        const n = parseFloat(s);
        if (!Number.isFinite(n)) return NaN;
        if (s.endsWith("rad")) return n * (180 / Math.PI);
        if (s.endsWith("grad")) return n * 0.9;
        if (s.endsWith("turn")) return n * 360;
        return n;
    }

    function parseAlpha(raw) {
        if (raw === undefined || raw === null || raw === "") return 1;
        const s = String(raw).trim().toLowerCase();
        if (s === "none") return 0;
        const n = parseFloat(s);
        if (!Number.isFinite(n)) return NaN;
        return clamp01(s.endsWith("%") ? n / 100 : n);
    }

    function parsePctOrNum(raw, pctScale) {
        const s = String(raw || "").trim().toLowerCase();
        if (s === "none") return 0;
        const n = parseFloat(s);
        if (!Number.isFinite(n)) return NaN;
        return s.endsWith("%") ? (n / 100) * pctScale : n;
    }

    function rgbToHsl(r, g, b) {
        r /= 255; g /= 255; b /= 255;
        const max = Math.max(r, g, b), min = Math.min(r, g, b);
        let h = 0, s = 0;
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

    function oklabToRgb(L, a, b) {
        const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
        const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
        const s_ = L - 0.0894841775 * a - 1.2914855480 * b;
        const l = l_ * l_ * l_;
        const m = m_ * m_ * m_;
        const s = s_ * s_ * s_;
        const r = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
        const g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
        const bl = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s;
        return [linearToSrgb255(r), linearToSrgb255(g), linearToSrgb255(bl)];
    }

    function labToRgb(L, a, b) {
        const fy = (L + 16) / 116;
        const fx = a / 500 + fy;
        const fz = fy - b / 200;
        const eps = 216 / 24389, kappa = 24389 / 27;
        const xr = fx * fx * fx > eps ? fx * fx * fx : (116 * fx - 16) / kappa;
        const yr = L > kappa * eps ? Math.pow((L + 16) / 116, 3) : L / kappa;
        const zr = fz * fz * fz > eps ? fz * fz * fz : (116 * fz - 16) / kappa;
        // D50 white point
        const X50 = xr * 0.96422, Y50 = yr * 1.0, Z50 = zr * 0.82521;
        // Bradford D50 -> D65
        const X = 0.9555766 * X50 - 0.0230393 * Y50 + 0.0631636 * Z50;
        const Y = -0.0282895 * X50 + 1.0099416 * Y50 + 0.0210077 * Z50;
        const Z = 0.0122982 * X50 - 0.0204830 * Y50 + 1.3299098 * Z50;
        const r = 3.2404542 * X - 1.5371385 * Y - 0.4985314 * Z;
        const g = -0.9692660 * X + 1.8760108 * Y + 0.0415560 * Z;
        const bl = 0.0556434 * X - 0.2040259 * Y + 1.0572252 * Z;
        return [linearToSrgb255(r), linearToSrgb255(g), linearToSrgb255(bl)];
    }

    function splitTopLevelCommas(str) {
        const parts = [];
        let depth = 0, start = 0;
        for (let i = 0; i < str.length; i++) {
            const ch = str[i];
            if (ch === "(") depth++;
            else if (ch === ")" && depth > 0) depth--;
            else if (ch === "," && depth === 0) {
                parts.push(str.slice(start, i).trim());
                start = i + 1;
            }
        }
        parts.push(str.slice(start).trim());
        return parts;
    }

    function formatRgba(r, g, b, a) {
        if (a === undefined || a >= 0.995) return "rgb(" + r + ", " + g + ", " + b + ")";
        return "rgba(" + r + ", " + g + ", " + b + ", " + (Math.round(clamp01(a) * 1000) / 1000) + ")";
    }

    function parseColorToken(str, depth) {
        if (!str || (depth && depth > 3)) return null;
        const s = String(str).trim().toLowerCase();
        if (!s || s === "transparent" || s === "none" || s === "inherit" || s === "initial" || s === "unset" || s === "currentcolor") return null;
        if (NAMED_COLORS[s]) return NAMED_COLORS[s].slice();

        if (s[0] === "#") {
            const hex = s.slice(1);
            if (/^[0-9a-f]{3}$/.test(hex)) {
                return [parseInt(hex[0] + hex[0], 16), parseInt(hex[1] + hex[1], 16), parseInt(hex[2] + hex[2], 16), 1];
            }
            if (/^[0-9a-f]{4}$/.test(hex)) {
                return [parseInt(hex[0] + hex[0], 16), parseInt(hex[1] + hex[1], 16), parseInt(hex[2] + hex[2], 16), parseInt(hex[3] + hex[3], 16) / 255];
            }
            if (/^[0-9a-f]{6}$/.test(hex)) {
                return [parseInt(hex.slice(0, 2), 16), parseInt(hex.slice(2, 4), 16), parseInt(hex.slice(4, 6), 16), 1];
            }
            if (/^[0-9a-f]{8}$/.test(hex)) {
                return [parseInt(hex.slice(0, 2), 16), parseInt(hex.slice(2, 4), 16), parseInt(hex.slice(4, 6), 16), parseInt(hex.slice(6, 8), 16) / 255];
            }
            return null;
        }

        const rgbMatch = s.match(/^rgba?\(\s*([\d.]+%?|none)\s*[,\s]\s*([\d.]+%?|none)\s*[,\s]\s*([\d.]+%?|none)(?:\s*[,/]\s*([\d.]+%?|none))?\s*\)$/);
        if (rgbMatch) {
            const r = clamp255(parsePctOrNum(rgbMatch[1], 255));
            const g = clamp255(parsePctOrNum(rgbMatch[2], 255));
            const b = clamp255(parsePctOrNum(rgbMatch[3], 255));
            const a = parseAlpha(rgbMatch[4]);
            return (isNaN(r) || isNaN(g) || isNaN(b) || isNaN(a)) ? null : [r, g, b, a];
        }

        const hslMatch = s.match(/^hsla?\(\s*([\d.-]+(?:deg|rad|grad|turn)?|none)\s*[,\s]\s*([\d.]+%?|none)\s*[,\s]\s*([\d.]+%?|none)(?:\s*[,/]\s*([\d.]+%?|none))?\s*\)$/);
        if (hslMatch) {
            const hDeg = parseAngleDeg(hslMatch[1]);
            const sat = clamp01(parsePctOrNum(hslMatch[2], 100) / 100);
            const lit = clamp01(parsePctOrNum(hslMatch[3], 100) / 100);
            const a = parseAlpha(hslMatch[4]);
            if (isNaN(hDeg) || isNaN(sat) || isNaN(lit) || isNaN(a)) return null;
            const rgb = hslToRgb((((hDeg % 360) + 360) % 360) / 360, sat, lit);
            return [rgb[0], rgb[1], rgb[2], a];
        }

        const hwbMatch = s.match(/^hwb\(\s*([\d.-]+(?:deg|rad|grad|turn)?|none)\s+([\d.]+%?|none)\s+([\d.]+%?|none)(?:\s*\/\s*([\d.]+%?|none))?\s*\)$/);
        if (hwbMatch) {
            const hDeg = parseAngleDeg(hwbMatch[1]);
            let w = clamp01(parsePctOrNum(hwbMatch[2], 100) / 100);
            let bl = clamp01(parsePctOrNum(hwbMatch[3], 100) / 100);
            const a = parseAlpha(hwbMatch[4]);
            if (isNaN(hDeg) || isNaN(w) || isNaN(bl) || isNaN(a)) return null;
            if (w + bl >= 1) {
                const gray = clamp255((w / (w + bl)) * 255);
                return [gray, gray, gray, a];
            }
            const rgb = hslToRgb((((hDeg % 360) + 360) % 360) / 360, 1, 0.5);
            const scale = 1 - w - bl;
            return [
                clamp255((rgb[0] / 255 * scale + w) * 255),
                clamp255((rgb[1] / 255 * scale + w) * 255),
                clamp255((rgb[2] / 255 * scale + w) * 255),
                a
            ];
        }

        const oklchMatch = s.match(/^oklch\(\s*([\d.]+%?|none)\s+([\d.]+%?|none)\s+([\d.-]+(?:deg|rad|grad|turn)?|none)(?:\s*\/\s*([\d.]+%?|none))?\s*\)$/);
        if (oklchMatch) {
            const L = clamp01(parsePctOrNum(oklchMatch[1], 1));
            const ch = parsePctOrNum(oklchMatch[2], 0.4);
            const hRad = parseAngleDeg(oklchMatch[3]) * (Math.PI / 180);
            const a = parseAlpha(oklchMatch[4]);
            if (isNaN(L) || isNaN(ch) || isNaN(hRad) || isNaN(a)) return null;
            const rgb = oklabToRgb(L, ch * Math.cos(hRad), ch * Math.sin(hRad));
            return [rgb[0], rgb[1], rgb[2], a];
        }

        const oklabMatch = s.match(/^oklab\(\s*([\d.]+%?|none)\s+([\d.-]+%?|none)\s+([\d.-]+%?|none)(?:\s*\/\s*([\d.]+%?|none))?\s*\)$/);
        if (oklabMatch) {
            const L = clamp01(parsePctOrNum(oklabMatch[1], 1));
            const ca = parsePctOrNum(oklabMatch[2], 0.4);
            const cb = parsePctOrNum(oklabMatch[3], 0.4);
            const a = parseAlpha(oklabMatch[4]);
            if (isNaN(L) || isNaN(ca) || isNaN(cb) || isNaN(a)) return null;
            const rgb = oklabToRgb(L, ca, cb);
            return [rgb[0], rgb[1], rgb[2], a];
        }

        const lchMatch = s.match(/^lch\(\s*([\d.]+%?|none)\s+([\d.]+%?|none)\s+([\d.-]+(?:deg|rad|grad|turn)?|none)(?:\s*\/\s*([\d.]+%?|none))?\s*\)$/);
        if (lchMatch) {
            const L = parsePctOrNum(lchMatch[1], 100);
            const ch = parsePctOrNum(lchMatch[2], 150);
            const hRad = parseAngleDeg(lchMatch[3]) * (Math.PI / 180);
            const a = parseAlpha(lchMatch[4]);
            if (isNaN(L) || isNaN(ch) || isNaN(hRad) || isNaN(a)) return null;
            const rgb = labToRgb(L, ch * Math.cos(hRad), ch * Math.sin(hRad));
            return [rgb[0], rgb[1], rgb[2], a];
        }

        const labMatch = s.match(/^lab\(\s*([\d.]+%?|none)\s+([\d.-]+%?|none)\s+([\d.-]+%?|none)(?:\s*\/\s*([\d.]+%?|none))?\s*\)$/);
        if (labMatch) {
            const L = parsePctOrNum(labMatch[1], 100);
            const ca = parsePctOrNum(labMatch[2], 125);
            const cb = parsePctOrNum(labMatch[3], 125);
            const a = parseAlpha(labMatch[4]);
            if (isNaN(L) || isNaN(ca) || isNaN(cb) || isNaN(a)) return null;
            const rgb = labToRgb(L, ca, cb);
            return [rgb[0], rgb[1], rgb[2], a];
        }

        const colorFn = s.match(/^color\(\s*(srgb|srgb-linear|display-p3)\s+([\d.-]+%?|none)\s+([\d.-]+%?|none)\s+([\d.-]+%?|none)(?:\s*\/\s*([\d.]+%?|none))?\s*\)$/);
        if (colorFn) {
            const space = colorFn[1];
            const c1 = parsePctOrNum(colorFn[2], 1);
            const c2 = parsePctOrNum(colorFn[3], 1);
            const c3 = parsePctOrNum(colorFn[4], 1);
            const a = parseAlpha(colorFn[5]);
            if (isNaN(c1) || isNaN(c2) || isNaN(c3) || isNaN(a)) return null;
            if (space === "srgb") return [clamp255(c1 * 255), clamp255(c2 * 255), clamp255(c3 * 255), a];
            if (space === "srgb-linear") return [linearToSrgb255(c1), linearToSrgb255(c2), linearToSrgb255(c3), a];
            // display-p3 -> linear sRGB
            const lin = (v) => v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
            const lr = lin(clamp01(c1)), lg = lin(clamp01(c2)), lb = lin(clamp01(c3));
            return [
                linearToSrgb255(1.2249401 * lr - 0.2249401 * lg),
                linearToSrgb255(-0.0420569 * lr + 1.0420569 * lg),
                linearToSrgb255(-0.0196376 * lr - 0.0786361 * lg + 1.0982737 * lb),
                a
            ];
        }

        if (s.startsWith("light-dark(") && s.endsWith(")")) {
            const args = splitTopLevelCommas(s.slice(11, -1));
            if (args.length === 2) {
                return parseColorToken(args[1], (depth || 0) + 1) || parseColorToken(args[0], (depth || 0) + 1);
            }
        }

        if (s.startsWith("color-mix(") && s.endsWith(")")) {
            const args = splitTopLevelCommas(s.slice(10, -1));
            if (args.length === 3) {
                const extractSide = (part) => {
                    const m = part.match(/^(.*?)\s+([\d.]+)%$/);
                    if (m) return { color: parseColorToken(m[1], (depth || 0) + 1), pct: parseFloat(m[2]) / 100 };
                    const m2 = part.match(/^([\d.]+)%\s+(.*)$/);
                    if (m2) return { color: parseColorToken(m2[2], (depth || 0) + 1), pct: parseFloat(m2[1]) / 100 };
                    return { color: parseColorToken(part, (depth || 0) + 1), pct: null };
                };
                const s1 = extractSide(args[1]), s2 = extractSide(args[2]);
                if (s1.color && s2.color) {
                    let w1 = s1.pct, w2 = s2.pct;
                    if (w1 === null && w2 === null) { w1 = 0.5; w2 = 0.5; }
                    else if (w1 === null) { w1 = clamp01(1 - w2); }
                    else if (w2 === null) { w2 = clamp01(1 - w1); }
                    const sum = w1 + w2;
                    if (sum > 0) {
                        const n1 = w1 / sum, n2 = w2 / sum;
                        return [
                            clamp255(s1.color[0] * n1 + s2.color[0] * n2),
                            clamp255(s1.color[1] * n1 + s2.color[1] * n2),
                            clamp255(s1.color[2] * n1 + s2.color[2] * n2),
                            clamp01(s1.color[3] * n1 + s2.color[3] * n2)
                        ];
                    }
                }
            }
        }

        return null;
    }

    function perceivedLum(rgba) {
        return (0.2126 * rgba[0] + 0.7152 * rgba[1] + 0.0722 * rgba[2]) / 255;
    }

    function relLuminance(rgba) {
        return 0.2126 * srgbChannel(rgba[0]) + 0.7152 * srgbChannel(rgba[1]) + 0.0722 * srgbChannel(rgba[2]);
    }

    function contrastRatio(fgRgba, bgRgba) {
        const l1 = relLuminance(fgRgba);
        const l2 = relLuminance(bgRgba);
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }

    function liftTextToMinContrast(fgRgba, bgRgba, minRatio) {
        if (!fgRgba || !bgRgba) return null;
        const target = minRatio || 4.6;
        if (contrastRatio(fgRgba, bgRgba) >= target) return null;
        const hsl = rgbToHsl(fgRgba[0], fgRgba[1], fgRgba[2]);
        let low = Math.max(hsl[2], 0.54);
        let high = 0.96;
        let best = hslToRgb(hsl[0], Math.min(hsl[1], 0.85), high);
        for (let step = 0; step < 8; step++) {
            const mid = (low + high) * 0.5;
            const candidate = hslToRgb(hsl[0], Math.min(hsl[1], 0.85), mid);
            if (contrastRatio([candidate[0], candidate[1], candidate[2], 1], bgRgba) >= target) {
                best = candidate;
                high = mid;
            } else {
                low = mid;
            }
        }
        return formatRgba(best[0], best[1], best[2], fgRgba[3]);
    }

    function resolveEffectiveBgRgba(el, fallbackHex) {
        let cur = el;
        let hops = 0;
        while (cur && hops < 10) {
            try {
                const p = parseColorToken(getComputedStyle(cur).backgroundColor);
                if (p && p[3] >= 0.45) return p;
            } catch (_e) {}
            cur = cur.parentElement;
            hops++;
        }
        return parseColorToken(fallbackHex || "#121418");
    }

    function remapRgba(rgba, role, enhanceDark, siteMode) {
        if (!rgba) return null;
        const r = rgba[0], g = rgba[1], b = rgba[2], a = rgba[3];
        if (a <= 0.02) return null;

        const pal = getThemePalette(enhanceDark);
        const hsl = rgbToHsl(r, g, b);
        const h = hsl[0], s = hsl[1], l = hsl[2];
        const lum = perceivedLum(rgba);

        // Native-dark sites in AMOLED mode: deepen dark-grey canvas to #000000 and
        // elevated dark-grey cards to subtle OLED dark cards (#0A0B0E - #12151C).
        if (siteMode === "native") {
            if (!enhanceDark) return null;
            if (role === "bg") {
                if (s >= 0.28 || l > 0.30 || l <= 0.004) return null;
                if (l <= 0.13) return formatRgba(0, 0, 0, a);
                const cardL = clamp01(0.036 + (l - 0.13) * 0.24);
                const out = hslToRgb(h, s * 0.35, cardL);
                return formatRgba(out[0], out[1], out[2], a);
            }
            if (role === "border") {
                if (s < 0.24 && l >= 0.16 && l <= 0.42) {
                    const out = hslToRgb(h, s * 0.4, clamp01(l * 0.56));
                    return formatRgba(out[0], out[1], out[2], a);
                }
                return null;
            }
            return null;
        }

        if (role === "bg") {
            if (s > 0.54 && l >= 0.24 && l <= 0.64) {
                const out = hslToRgb(h, Math.min(s, 0.80), Math.min(l, 0.44));
                return formatRgba(out[0], out[1], out[2], a);
            }
            if (l >= 0.94 && lum >= 0.92 && s < 0.16) {
                return enhanceDark ? formatRgba(0, 0, 0, a) : formatRgba(18, 20, 24, a);
            }
            if (l >= 0.80 && l < 0.94 && s < 0.22) {
                return enhanceDark ? formatRgba(10, 11, 14, a) : formatRgba(28, 32, 40, a);
            }
            const lightCutoffL = enhanceDark ? 0.40 : 0.35;
            const lightCutoffLum = enhanceDark ? 0.38 : 0.34;
            if (l >= lightCutoffL || lum >= lightCutoffLum) {
                const invertOffset = clamp01(1 - l);
                const targetL = clamp01(pal.baseL + invertOffset * (pal.maxBgL - pal.baseL));
                const targetS = s > 0.14 ? Math.min(s * 0.58, 0.32) : s * 0.35;
                const out = hslToRgb(h, targetS, targetL);
                return formatRgba(out[0], out[1], out[2], a);
            }
            if (l > pal.maxBgL && s < 0.30) {
                const targetL = pal.baseL + (l - 0.18) * 0.36;
                const out = hslToRgb(h, Math.min(s, 0.42), clamp01(targetL));
                return formatRgba(out[0], out[1], out[2], a);
            }
            if (enhanceDark && l > 0.005 && l <= 0.22 && s < 0.24) {
                if (l <= 0.11) return formatRgba(0, 0, 0, a);
                const out = hslToRgb(h, s * 0.35, clamp01(0.036 + (l - 0.11) * 0.26));
                return formatRgba(out[0], out[1], out[2], a);
            }
            return null;
        }

        if (role === "text") {
            const minL = enhanceDark ? 0.66 : 0.70;
            const minLum = enhanceDark ? 0.56 : 0.58;
            if (l >= minL && lum >= minLum) return null;
            if (s > 0.30) {
                const targetL = clamp01((enhanceDark ? 0.68 : 0.70) + (1 - l) * 0.12);
                const out = hslToRgb(h, clamp01(Math.min(0.88, s * 0.90 + 0.08)), targetL);
                return formatRgba(out[0], out[1], out[2], a);
            }
            if (l < minL) {
                const targetL = clamp01(0.78 + (minL - l) * 0.22);
                const out = hslToRgb(h, s * 0.30, Math.min(0.94, targetL));
                return formatRgba(out[0], out[1], out[2], a);
            }
            return null;
        }

        if (role === "border") {
            if (l > 0.46) {
                const targetL = clamp01((enhanceDark ? 0.13 : 0.22) + (1 - l) * 0.09);
                const out = hslToRgb(h, Math.min(s, 0.32), targetL);
                return formatRgba(out[0], out[1], out[2], Math.min(a, 0.85));
            }
            return null;
        }

        if (role === "svg") {
            if (l < 0.45 && s < 0.28) {
                const out = hslToRgb(h, s, 0.88);
                return formatRgba(out[0], out[1], out[2], a);
            }
            if (l > 0.85 && s < 0.20) {
                const out = hslToRgb(h, s, enhanceDark ? 0.06 : 0.14);
                return formatRgba(out[0], out[1], out[2], a);
            }
            return null;
        }

        if (role === "shadow" && l > 0.55) {
            return formatRgba(0, 0, 0, Math.max(0.45, Math.min(a, 0.72)));
        }

        return null;
    }

    function remapBareRgbTriplet(valueStr, role, enhanceDark, siteMode) {
        if (!valueStr || typeof valueStr !== "string") return null;
        const m = valueStr.trim().match(/^(\d{1,3})\s*([,\s])\s*(\d{1,3})\s*[,\s]\s*(\d{1,3})$/);
        if (!m) return null;
        const r = Number(m[1]), g = Number(m[3]), b = Number(m[4]);
        if (r > 255 || g > 255 || b > 255) return null;
        const remapped = remapRgba([r, g, b, 1], role, enhanceDark, siteMode);
        if (!remapped) return null;
        const parsed = parseColorToken(remapped);
        if (!parsed) return null;
        const sep = m[2] === "," ? ", " : " ";
        return parsed[0] + sep + parsed[1] + sep + parsed[2];
    }

    const COLOR_FUNC_START_RE = /^(rgba?|hsla?|hwb|oklch|oklab|lch|lab|color|color-mix|light-dark)\(/i;
    const SIMPLE_COLOR_RE = /(#[0-9a-fA-F]{3,8}\b|\b(?:white|snow|honeydew|mintcream|azure|aliceblue|ghostwhite|whitesmoke|seashell|beige|oldlace|floralwhite|ivory|antiquewhite|linen|lavenderblush|mistyrose|gainsboro|lightgrey|lightgray|silver|darkgray|darkgrey|gray|grey|dimgray|dimgrey|slategray|slategrey|darkslategray|darkslategrey|lightslategray|lightslategrey|black|navy|darkblue|midnightblue|darkred|maroon|indigo|darkgreen|lightyellow|cornsilk|lemonchiffon|lightgoldenrodyellow|lavender|papayawhip|wheat|bisque|blanchedalmond|moccasin|navajowhite|peachpuff|lightcyan|lightblue|powderblue|lightsteelblue|palegoldenrod|khaki|thistle|pink|lightpink|lightgreen|palegreen)\b)/gi;

    function rewriteFuncColorWithVarAlpha(token, role, enhanceDark, siteMode) {
        // Supports Tailwind opacity patterns like:
        // rgb(255 255 255 / var(--tw-bg-opacity)) or rgba(255, 255, 255, var(--tw-bg-opacity, 1))
        const tailMatch = token.match(/^([a-z-]+\()([^/]+?)\s*\/\s*(var\([^)]*(?:\([^)]*\)[^)]*)*\))\s*\)$/i) ||
            token.match(/^(rgba?\()([^,]+,\s*[^,]+,\s*[^,]+)\s*,\s*(var\([^)]*(?:\([^)]*\)[^)]*)*\))\s*\)$/i);
        if (!tailMatch) return null;
        const baseColor = parseColorToken(tailMatch[1] + tailMatch[2].trim() + ")");
        if (!baseColor) return null;
        const remapped = remapRgba([baseColor[0], baseColor[1], baseColor[2], 1], role, enhanceDark, siteMode);
        if (!remapped) return null;
        const parsed = parseColorToken(remapped);
        if (!parsed) return null;
        return `rgb(${parsed[0]} ${parsed[1]} ${parsed[2]} / ${tailMatch[3]})`;
    }

    function rewriteColorsInValue(valueStr, role, enhanceDark, siteMode) {
        if (!valueStr || typeof valueStr !== "string") return null;
        if (valueStr.indexOf("url(") !== -1 && (role === "bg" || valueStr.indexOf("gradient") === -1)) return null;

        let changed = false;
        let out = "";
        let i = 0;
        const len = valueStr.length;

        while (i < len) {
            const slice = valueStr.slice(i);
            const fnMatch = COLOR_FUNC_START_RE.exec(slice);
            if (fnMatch && (i === 0 || !/[a-zA-Z0-9_-]/.test(valueStr[i - 1]))) {
                let depth = 0;
                let end = i + fnMatch[0].length - 1;
                for (; end < len; end++) {
                    if (valueStr[end] === "(") depth++;
                    else if (valueStr[end] === ")") {
                        depth--;
                        if (depth === 0) { end++; break; }
                    }
                }
                const token = valueStr.slice(i, end);
                let next = null;
                if (token.indexOf("var(") !== -1) {
                    next = rewriteFuncColorWithVarAlpha(token, role, enhanceDark, siteMode);
                } else {
                    const parsed = parseColorToken(token);
                    if (parsed) next = remapRgba(parsed, role, enhanceDark, siteMode);
                }
                if (next && next !== token) {
                    changed = true;
                    out += next;
                } else {
                    out += token;
                }
                i = end;
                continue;
            }
            out += valueStr[i];
            i++;
        }

        const finalOut = out.replace(SIMPLE_COLOR_RE, (token) => {
            const parsed = parseColorToken(token);
            if (!parsed) return token;
            const next = remapRgba(parsed, role, enhanceDark, siteMode);
            if (next && next !== token) { changed = true; return next; }
            return token;
        });

        return changed ? finalOut : null;
    }

    function classifyHighlightVariant(bgRgba) {
        if (!bgRgba) return "amber";
        const hsl = rgbToHsl(bgRgba[0], bgRgba[1], bgRgba[2]);
        const hDeg = hsl[0] * 360;
        if (hsl[1] < 0.14) return "slate";
        if (hDeg >= 180 && hDeg <= 260) return "blue";
        if (hDeg > 260 && hDeg <= 325) return "violet";
        if (hDeg >= 90 && hDeg < 180) return "emerald";
        return "amber";
    }

    C.darkColors = {
        getThemePalette, clamp01, clamp255, rgbToHsl, hslToRgb, formatRgba,
        parseColorToken, perceivedLum, relLuminance, contrastRatio,
        liftTextToMinContrast, resolveEffectiveBgRgba, remapRgba,
        remapBareRgbTriplet, rewriteColorsInValue, classifyHighlightVariant
    };
    C.darkCss = C.darkColors;
})(globalThis.__uhCs);
