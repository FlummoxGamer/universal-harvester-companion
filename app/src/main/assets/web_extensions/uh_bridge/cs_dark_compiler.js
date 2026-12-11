// -----------------------------------------------------------------------------
// UH Dynamic Web Dark Engine — Module 1: Clean-Room Color & Variable Compiler
// Implements perceptual HSL/OKLCH contrast curves, dual bg/fg/border CSS custom
// property graph projection (handling --on-surface and obfuscated tokens),
// safe balanced-paren gradient/CSS Color 4 parsing, and OLED halation protection.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const ENGINE_VERSION = "uhdk6.0";

    const NAMED_COLORS = {
        transparent: null,
        aliceblue: [240, 248, 255, 1], antiquewhite: [250, 235, 215, 1], aqua: [0, 255, 255, 1],
        aquamarine: [127, 255, 212, 1], azure: [240, 255, 255, 1], beige: [245, 245, 220, 1],
        bisque: [255, 228, 196, 1], black: [0, 0, 0, 1], blanchedalmond: [255, 235, 205, 1],
        blue: [0, 0, 255, 1], blueviolet: [138, 43, 226, 1], brown: [165, 42, 42, 1],
        burlywood: [222, 184, 135, 1], cadetblue: [95, 158, 160, 1], chartreuse: [127, 255, 0, 1],
        chocolate: [210, 105, 30, 1], coral: [255, 127, 80, 1], cornflowerblue: [100, 149, 237, 1],
        cornsilk: [255, 248, 220, 1], crimson: [220, 20, 60, 1], cyan: [0, 255, 255, 1],
        darkblue: [0, 0, 139, 1], darkcyan: [0, 139, 139, 1], darkgoldenrod: [184, 134, 11, 1],
        darkgray: [169, 169, 169, 1], darkgrey: [169, 169, 169, 1], darkgreen: [0, 100, 0, 1],
        darkkhaki: [189, 183, 107, 1], darkmagenta: [139, 0, 139, 1], darkolivegreen: [85, 107, 47, 1],
        darkorange: [255, 140, 0, 1], darkorchid: [153, 50, 204, 1], darkred: [139, 0, 0, 1],
        darksalmon: [233, 150, 122, 1], darkseagreen: [143, 188, 143, 1], darkslateblue: [72, 61, 139, 1],
        darkslategray: [47, 79, 79, 1], darkslategrey: [47, 79, 79, 1], darkturquoise: [0, 206, 209, 1],
        darkviolet: [148, 0, 211, 1], deeppink: [255, 20, 147, 1], deepskyblue: [0, 191, 255, 1],
        dimgray: [105, 105, 105, 1], dimgrey: [105, 105, 105, 1], dodgerblue: [30, 144, 255, 1],
        firebrick: [178, 34, 34, 1], floralwhite: [255, 250, 240, 1], forestgreen: [34, 139, 34, 1],
        fuchsia: [255, 0, 255, 1], gainsboro: [220, 220, 220, 1], ghostwhite: [248, 248, 255, 1],
        gold: [255, 215, 0, 1], goldenrod: [218, 165, 32, 1], gray: [128, 128, 128, 1],
        grey: [128, 128, 128, 1], green: [0, 128, 0, 1], greenyellow: [173, 255, 47, 1],
        honeydew: [240, 255, 240, 1], hotpink: [255, 105, 180, 1], indianred: [205, 92, 92, 1],
        indigo: [75, 0, 130, 1], ivory: [255, 255, 240, 1], khaki: [240, 230, 140, 1],
        lavender: [230, 230, 250, 1], lavenderblush: [255, 240, 245, 1], lawngreen: [124, 252, 0, 1],
        lemonchiffon: [255, 250, 205, 1], lightblue: [173, 216, 230, 1], lightcoral: [240, 128, 128, 1],
        lightcyan: [224, 255, 255, 1], lightgoldenrodyellow: [250, 250, 210, 1],
        lightgray: [211, 211, 211, 1], lightgrey: [211, 211, 211, 1], lightgreen: [144, 238, 144, 1],
        lightpink: [255, 182, 193, 1], lightsalmon: [255, 160, 122, 1], lightseagreen: [32, 178, 170, 1],
        lightskyblue: [135, 206, 250, 1], lightslategray: [119, 136, 153, 1], lightslategrey: [119, 136, 153, 1],
        lightsteelblue: [176, 196, 222, 1], lightyellow: [255, 255, 224, 1], lime: [0, 255, 0, 1],
        limegreen: [50, 205, 50, 1], linen: [250, 240, 230, 1], magenta: [255, 0, 255, 1],
        maroon: [128, 0, 0, 1], mediumaquamarine: [102, 205, 170, 1], mediumblue: [0, 0, 205, 1],
        mediumorchid: [186, 85, 211, 1], mediumpurple: [147, 112, 219, 1], mediumseagreen: [60, 179, 113, 1],
        mediumslateblue: [123, 104, 238, 1], mediumspringgreen: [0, 250, 154, 1],
        mediumturquoise: [72, 209, 204, 1], mediumvioletred: [199, 21, 133, 1],
        midnightblue: [25, 25, 112, 1], mintcream: [245, 255, 250, 1], mistyrose: [255, 228, 225, 1],
        moccasin: [255, 228, 181, 1], navajowhite: [255, 222, 173, 1], navy: [0, 0, 128, 1],
        oldlace: [253, 245, 230, 1], olive: [128, 128, 0, 1], olivedrab: [107, 142, 35, 1],
        orange: [255, 165, 0, 1], orangered: [255, 69, 0, 1], orchid: [218, 112, 214, 1],
        palegoldenrod: [238, 232, 170, 1], palegreen: [152, 251, 152, 1], paleturquoise: [175, 238, 238, 1],
        palevioletred: [219, 112, 147, 1], papayawhip: [255, 239, 213, 1], peachpuff: [255, 218, 185, 1],
        peru: [205, 133, 63, 1], pink: [255, 192, 203, 1], plum: [221, 160, 221, 1],
        powderblue: [176, 224, 230, 1], purple: [128, 0, 128, 1], rebeccapurple: [102, 51, 153, 1],
        red: [255, 0, 0, 1], rosybrown: [188, 143, 143, 1], royalblue: [65, 105, 225, 1],
        saddlebrown: [139, 69, 19, 1], salmon: [250, 128, 114, 1], sandybrown: [244, 164, 96, 1],
        seagreen: [46, 139, 87, 1], seashell: [255, 245, 238, 1], sienna: [160, 82, 45, 1],
        silver: [192, 192, 192, 1], skyblue: [135, 206, 235, 1], slateblue: [106, 90, 205, 1],
        slategray: [112, 128, 144, 1], slategrey: [112, 128, 144, 1], snow: [255, 250, 250, 1],
        springgreen: [0, 255, 127, 1], steelblue: [70, 130, 180, 1], tan: [210, 180, 140, 1],
        teal: [0, 128, 128, 1], thistle: [216, 191, 216, 1], tomato: [255, 99, 71, 1],
        turquoise: [64, 224, 208, 1], violet: [238, 130, 238, 1], wheat: [245, 222, 179, 1],
        white: [255, 255, 255, 1], whitesmoke: [245, 245, 245, 1], yellow: [255, 255, 0, 1],
        yellowgreen: [154, 205, 50, 1],
        canvas: [255, 255, 255, 1], canvastext: [0, 0, 0, 1], window: [255, 255, 255, 1],
        windowtext: [0, 0, 0, 1], buttonface: [240, 240, 240, 1], buttontext: [0, 0, 0, 1],
        field: [255, 255, 255, 1], fieldtext: [0, 0, 0, 1], linktext: [0, 0, 238, 1],
        visitedtext: [85, 26, 139, 1], activetext: [255, 0, 0, 1], graytext: [109, 109, 109, 1]
    };

    const PALETTES = {
        DARK: {
            bgRgb: [18, 19, 22], bgHex: "#121316",
            cardRgb: [26, 28, 33], cardHex: "#1a1c21",
            elevRgb: [35, 38, 45], elevHex: "#23262d",
            borderRgb: [50, 54, 64], borderHex: "#323640",
            fgRgb: [234, 237, 242], fgHex: "#eaedf2",
            fgMutedHex: "#a6adb9",
            linkHex: "#8ab4f8",
            bgMinL: 0.075, bgMaxL: 0.215, fgMinL: 0.66, fgMaxL: 0.93, borderL: 0.23, imgBright: 0.90
        },
        AMOLED: {
            bgRgb: [0, 0, 0], bgHex: "#000000",
            cardRgb: [11, 12, 15], cardHex: "#0b0c0f",
            elevRgb: [20, 22, 27], elevHex: "#14161b",
            borderRgb: [37, 40, 48], borderHex: "#252830",
            fgRgb: [220, 223, 228], fgHex: "#dcdfe4",
            fgMutedHex: "#9da4b0",
            linkHex: "#7ab3ff",
            bgMinL: 0.0, bgMaxL: 0.135, fgMinL: 0.64, fgMaxL: 0.875, borderL: 0.175, imgBright: 0.82
        }
    };

    const COLOR_CACHE = new Map();
    const COLOR_CACHE_MAX = 2400;

    function clamp01(v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
    function clampByte(v) { return Math.max(0, Math.min(255, Math.round(v))); }

    function srgbToLinear(c) {
        const v = c / 255;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    function linearToSrgbByte(v) {
        const c = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(clamp01(v), 1 / 2.4) - 0.055;
        return clampByte(clamp01(c) * 255);
    }

    function rgbToOklch(r, g, b) {
        const lr = srgbToLinear(r), lg = srgbToLinear(g), lb = srgbToLinear(b);
        const l = Math.cbrt(0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb);
        const m = Math.cbrt(0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb);
        const s = Math.cbrt(0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb);
        const L = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s;
        const a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s;
        const bk = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s;
        const Cval = Math.sqrt(a * a + bk * bk);
        let H = Math.atan2(bk, a) * (180 / Math.PI);
        if (H < 0) H += 360;
        return [clamp01(L), Cval, H];
    }

    function oklchToRgb(L, Cval, Hdeg) {
        const hr = Hdeg * (Math.PI / 180);
        const a = Cval * Math.cos(hr);
        const b = Cval * Math.sin(hr);
        const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
        const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
        const s_ = L - 0.0894841775 * a - 1.2914855480 * b;
        const l = l_ * l_ * l_;
        const m = m_ * m_ * m_;
        const s = s_ * s_ * s_;
        const lr = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
        const lg = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
        const lb = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s;
        return [linearToSrgbByte(lr), linearToSrgbByte(lg), linearToSrgbByte(lb)];
    }

    function rgbToHsl(r, g, b) {
        const rn = r / 255, gn = g / 255, bn = b / 255;
        const max = Math.max(rn, gn, bn), min = Math.min(rn, gn, bn);
        const l = (max + min) / 2;
        if (max === min) return [0, 0, l];
        const d = max - min;
        const s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
        let h = 0;
        if (max === rn) h = (gn - bn) / d + (gn < bn ? 6 : 0);
        else if (max === gn) h = (bn - rn) / d + 2;
        else h = (rn - gn) / d + 4;
        return [(h * 60) % 360, clamp01(s), clamp01(l)];
    }

    function hslToRgb(h, s, l) {
        const hue = ((h % 360) + 360) % 360;
        const c = (1 - Math.abs(2 * l - 1)) * s;
        const x = c * (1 - Math.abs(((hue / 60) % 2) - 1));
        const m = l - c / 2;
        let r1 = 0, g1 = 0, b1 = 0;
        if (hue < 60) { r1 = c; g1 = x; }
        else if (hue < 120) { r1 = x; g1 = c; }
        else if (hue < 180) { g1 = c; b1 = x; }
        else if (hue < 240) { g1 = x; b1 = c; }
        else if (hue < 300) { r1 = x; b1 = c; }
        else { r1 = c; b1 = x; }
        return [clampByte((r1 + m) * 255), clampByte((g1 + m) * 255), clampByte((b1 + m) * 255)];
    }

    function relLuminance(rgb) {
        if (!rgb) return 0;
        return 0.2126 * srgbToLinear(rgb[0]) + 0.7152 * srgbToLinear(rgb[1]) + 0.0722 * srgbToLinear(rgb[2]);
    }

    function contrastRatio(c1, c2) {
        const l1 = relLuminance(c1), l2 = relLuminance(c2);
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }

    function parseAlpha(raw) {
        if (raw === undefined || raw === null || raw === "") return 1;
        const s = String(raw).trim();
        if (s.endsWith("%")) return clamp01(parseFloat(s) / 100);
        const n = parseFloat(s);
        return Number.isFinite(n) ? clamp01(n) : 1;
    }

    function parseAngleDeg(raw) {
        const s = String(raw || "").trim().toLowerCase();
        const n = parseFloat(s);
        if (!Number.isFinite(n)) return 0;
        if (s.endsWith("rad")) return n * (180 / Math.PI);
        if (s.endsWith("turn")) return n * 360;
        if (s.endsWith("grad")) return n * 0.9;
        return n;
    }

    function parseColorToken(raw) {
        if (!raw || typeof raw !== "string") return null;
        const s = raw.trim().toLowerCase();
        if (!s || s === "inherit" || s === "initial" || s === "unset" || s === "revert" ||
            s === "currentcolor" || s === "none" || s.indexOf("var(") !== -1) {
            return null;
        }
        if (Object.prototype.hasOwnProperty.call(NAMED_COLORS, s)) {
            return NAMED_COLORS[s];
        }
        if (s[0] === "#") {
            const hex = s.slice(1);
            if (hex.length === 3 || hex.length === 4) {
                const r = parseInt(hex[0] + hex[0], 16);
                const g = parseInt(hex[1] + hex[1], 16);
                const b = parseInt(hex[2] + hex[2], 16);
                const a = hex.length === 4 ? parseInt(hex[3] + hex[3], 16) / 255 : 1;
                if (Number.isFinite(r) && Number.isFinite(g) && Number.isFinite(b)) return [r, g, b, a];
            } else if (hex.length === 6 || hex.length === 8) {
                const r = parseInt(hex.slice(0, 2), 16);
                const g = parseInt(hex.slice(2, 4), 16);
                const b = parseInt(hex.slice(4, 6), 16);
                const a = hex.length === 8 ? parseInt(hex.slice(6, 8), 16) / 255 : 1;
                if (Number.isFinite(r) && Number.isFinite(g) && Number.isFinite(b)) return [r, g, b, a];
            }
            return null;
        }
        const rgbM = /^rgba?\(\s*([\d.]+%?)[,\s]+([\d.]+%?)[,\s]+([\d.]+%?)(?:[,\s/]+([\d.]+%?))?\s*\)$/.exec(s);
        if (rgbM) {
            const ch = (v) => v.endsWith("%") ? clampByte(clamp01(parseFloat(v) / 100) * 255) : clampByte(parseFloat(v));
            return [ch(rgbM[1]), ch(rgbM[2]), ch(rgbM[3]), parseAlpha(rgbM[4])];
        }
        const hslM = /^hsla?\(\s*([-\d.]+(?:deg|rad|grad|turn)?)[,\s]+([\d.]+)%[,\s]+([\d.]+)%(?:[,\s/]+([\d.]+%?))?\s*\)$/.exec(s);
        if (hslM) {
            const rgb = hslToRgb(parseAngleDeg(hslM[1]), clamp01(parseFloat(hslM[2]) / 100), clamp01(parseFloat(hslM[3]) / 100));
            return [rgb[0], rgb[1], rgb[2], parseAlpha(hslM[4])];
        }
        const okM = /^oklch\(\s*([\d.]+%?)\s+([\d.]+%?)\s+([-\d.]+(?:deg|rad|grad|turn)?)(?:\s*\/\s*([\d.]+%?))?\s*\)$/.exec(s);
        if (okM) {
            const L = okM[1].endsWith("%") ? parseFloat(okM[1]) / 100 : parseFloat(okM[1]);
            const C = okM[2].endsWith("%") ? (parseFloat(okM[2]) / 100) * 0.4 : parseFloat(okM[2]);
            const H = parseAngleDeg(okM[3]);
            const rgb = oklchToRgb(clamp01(L), Math.max(0, C), H);
            return [rgb[0], rgb[1], rgb[2], parseAlpha(okM[4])];
        }
        const csM = /^color\(\s*srgb\s+([\d.]+)\s+([\d.]+)\s+([\d.]+)(?:\s*\/\s*([\d.]+%?))?\s*\)$/.exec(s);
        if (csM) {
            return [
                clampByte(clamp01(parseFloat(csM[1])) * 255),
                clampByte(clamp01(parseFloat(csM[2])) * 255),
                clampByte(clamp01(parseFloat(csM[3])) * 255),
                parseAlpha(csM[4])
            ];
        }
        return null;
    }

    function formatRgbAlpha(rgb, a) {
        if (a >= 0.995) {
            const hex = (n) => n.toString(16).padStart(2, "0");
            return `#${hex(rgb[0])}${hex(rgb[1])}${hex(rgb[2])}`;
        }
        return `rgba(${rgb[0]}, ${rgb[1]}, ${rgb[2]}, ${Number(clamp01(a).toFixed(3))})`;
    }

    function compileRgbToRole(rgba, role, mode) {
        if (!rgba || rgba[3] <= 0.02) return null;
        const m = mode === "AMOLED" ? "AMOLED" : "DARK";
        const P = PALETTES[m];
        const r = rgba[0], g = rgba[1], b = rgba[2], a = rgba[3];
        const [H, S, L] = rgbToHsl(r, g, b);
        const [okL, okC] = rgbToOklch(r, g, b);

        if (role === "bg") {
            const isNeutral = S < 0.14 || okC < 0.036;
            const isVividBrand = S >= 0.46 && okC >= 0.10 && L >= 0.25 && L <= 0.66;
            if (isVividBrand) {
                const targetL = Math.max(0.24, Math.min(0.48, L * 0.88));
                const targetS = Math.min(0.88, S * 0.92);
                return formatRgbAlpha(hslToRgb(H, targetS, targetL), a);
            }
            if (okL >= 0.945 && isNeutral) {
                return a >= 0.995 ? "var(--uh-dk-bg)" : formatRgbAlpha(P.bgRgb, a);
            }
            if (L >= 0.50 || okL >= 0.58) {
                const t = clamp01((L - 0.50) / 0.50); // 0 -> midtone, 1 -> white
                const targetL = P.bgMaxL - t * (P.bgMaxL - P.bgMinL);
                const targetS = isNeutral ? S * 0.45 : Math.min(0.45, S * 0.52);
                if (L >= 0.84 && isNeutral && a >= 0.995) {
                    return L >= 0.93 ? "var(--uh-dk-card)" : "var(--uh-dk-elev)";
                }
                return formatRgbAlpha(hslToRgb(H, targetS, targetL), a);
            }
            if (L >= 0.24 && L < 0.50) {
                const targetL = Math.max(P.bgMinL + 0.04, Math.min(P.bgMaxL + 0.04, L * 0.42));
                return formatRgbAlpha(hslToRgb(H, S * 0.68, targetL), a);
            }
            // Existing dark surface: preserve in DARK, clamp near-black toward #000 in AMOLED
            if (m === "AMOLED" && isNeutral && L > 0.005 && L < 0.24) {
                const clampedL = L <= 0.07 ? 0 : L * 0.32;
                return formatRgbAlpha(hslToRgb(H, S * 0.5, clampedL), a);
            }
            return null;
        }

        if (role === "fg") {
            const isNeutral = S < 0.16 || okC < 0.045;
            if (L <= 0.58 || okL <= 0.62) {
                if (isNeutral && L <= 0.19 && a >= 0.995) {
                    return "var(--uh-dk-fg)";
                }
                let targetL = P.fgMaxL - (L / 0.60) * (P.fgMaxL - P.fgMinL);
                targetL = Math.max(P.fgMinL, Math.min(P.fgMaxL, targetL));
                const targetS = isNeutral ? Math.min(0.08, S * 0.5) : Math.max(S * 0.85, Math.min(0.95, S * 1.1));
                let rgb = hslToRgb(H, targetS, targetL);
                // Ensure WCAG >= 4.8:1 legibility against active card background
                for (let step = 0; step < 3 && contrastRatio(rgb, P.cardRgb) < 4.8; step++) {
                    targetL = Math.min(0.90, targetL + 0.07);
                    rgb = hslToRgb(H, targetS, targetL);
                }
                return formatRgbAlpha(rgb, a);
            }
            if (L > 0.90 && isNeutral && a >= 0.995) {
                return "var(--uh-dk-fg)";
            }
            return null;
        }

        if (role === "border") {
            if (L > 0.36 || L < 0.09) {
                const t = L > 0.36 ? clamp01((L - 0.36) / 0.64) : 0.3;
                const targetL = P.borderL - (1 - t) * 0.04;
                const targetS = S < 0.15 ? S * 0.4 : Math.min(0.50, S * 0.60);
                if (S < 0.15 && L >= 0.72 && a >= 0.995) return "var(--uh-dk-border)";
                return formatRgbAlpha(hslToRgb(H, targetS, clamp01(targetL)), a);
            }
            return null;
        }

        if (role === "shadow") {
            if (L > 0.42) {
                return `rgba(0, 0, 0, ${Number(Math.min(0.65, Math.max(0.22, a)).toFixed(2))})`;
            }
            return null;
        }

        return null;
    }

    function compileColorToken(rawToken, role, mode) {
        const key = `${mode || "DARK"}|${role}|${rawToken}`;
        if (COLOR_CACHE.has(key)) return COLOR_CACHE.get(key);
        const rgba = parseColorToken(rawToken);
        const out = rgba ? compileRgbToRole(rgba, role, mode) : null;
        if (COLOR_CACHE.size >= COLOR_CACHE_MAX) COLOR_CACHE.clear();
        COLOR_CACHE.set(key, out);
        return out;
    }

    function roleVarPrefix(role) {
        if (role === "fg") return "--uh-fg--";
        if (role === "border") return "--uh-border--";
        return "--uh-bg--";
    }

    function isIdentCharCode(c) {
        return (c >= 48 && c <= 57) || (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c === 45 || c === 95;
    }

    function findMatchingParen(str, openIdx) {
        let depth = 0;
        let inQuote = 0;
        for (let i = openIdx; i < str.length; i++) {
            const ch = str.charCodeAt(i);
            if (inQuote) {
                if (ch === 92) { i++; continue; }
                if (ch === inQuote) inQuote = 0;
                continue;
            }
            if (ch === 34 || ch === 39) { inQuote = ch; continue; }
            if (ch === 40) depth++;
            else if (ch === 41) {
                depth--;
                if (depth === 0) return i;
            }
        }
        return -1;
    }

    // Balanced scanner: skips strings & url(...), prevents corrupting filenames like white-arrow.svg,
    // transforms color functions & tokens, and projects var(--x) -> var(--uh-<role>--x, var(--x)).
    function rewriteCssValue(value, role, mode, allowVarProjection) {
        if (!value || typeof value !== "string") return null;
        if (value.indexOf("--uh-dk-") !== -1) return null;

        let out = "";
        let changed = false;
        let i = 0;
        const len = value.length;

        while (i < len) {
            const ch = value.charCodeAt(i);

            // 1. Preserve string literals verbatim
            if (ch === 34 || ch === 39) {
                const start = i;
                const quote = ch;
                i++;
                while (i < len) {
                    if (value.charCodeAt(i) === 92) { i += 2; continue; }
                    if (value.charCodeAt(i) === quote) { i++; break; }
                    i++;
                }
                out += value.slice(start, i);
                continue;
            }

            // 2. Hex colors (#rgb .. #rrggbbaa)
            if (ch === 35) {
                let j = i + 1;
                while (j < len) {
                    const hc = value.charCodeAt(j);
                    const isHex = (hc >= 48 && hc <= 57) || (hc >= 65 && hc <= 70) || (hc >= 97 && hc <= 102);
                    if (!isHex) break;
                    j++;
                }
                const hexLen = j - (i + 1);
                const nextOk = j >= len || !isIdentCharCode(value.charCodeAt(j));
                if (nextOk && (hexLen === 3 || hexLen === 4 || hexLen === 6 || hexLen === 8)) {
                    const tok = value.slice(i, j);
                    const compiled = compileColorToken(tok, role, mode);
                    if (compiled && compiled !== tok) {
                        out += compiled;
                        changed = true;
                    } else {
                        out += tok;
                    }
                    i = j;
                    continue;
                }
                out += "#";
                i++;
                continue;
            }

            // 3. Identifiers & CSS functions (url, var, rgb, rgba, hsl, hsla, oklch, color, light-dark, named colors)
            if ((ch >= 65 && ch <= 90) || (ch >= 97 && ch <= 122) || ch === 45 || ch === 95) {
                const prevOk = i === 0 || !isIdentCharCode(value.charCodeAt(i - 1));
                let j = i + 1;
                while (j < len && isIdentCharCode(value.charCodeAt(j))) j++;
                const ident = value.slice(i, j);
                const lower = ident.toLowerCase();

                if (j < len && value.charCodeAt(j) === 40) {
                    const closeIdx = findMatchingParen(value, j);
                    if (closeIdx !== -1) {
                        const fullFn = value.slice(i, closeIdx + 1);
                        if (lower === "url" || lower === "light-dark") {
                            out += fullFn;
                            i = closeIdx + 1;
                            continue;
                        }
                        if (lower === "var") {
                            const inner = value.slice(j + 1, closeIdx);
                            if (allowVarProjection && role !== "shadow") {
                                const comma = inner.indexOf(",");
                                const varName = (comma === -1 ? inner : inner.slice(0, comma)).trim();
                                const prefix = roleVarPrefix(role);
                                if (varName.startsWith("--") && !varName.startsWith("--uh-")) {
                                    const projectedName = prefix + varName.slice(2);
                                    // Preserve original var(--x, ...) expression cleanly as fallback
                                    let rewrittenFallback = fullFn;
                                    if (comma !== -1) {
                                        const fb = inner.slice(comma + 1);
                                        const fbRewritten = rewriteCssValue(fb, role, mode, true);
                                        if (fbRewritten) {
                                            rewrittenFallback = `var(${varName}, ${fbRewritten})`;
                                        }
                                    }
                                    out += `var(${projectedName}, ${rewrittenFallback})`;
                                    changed = true;
                                    i = closeIdx + 1;
                                    continue;
                                }
                            }
                            out += fullFn;
                            i = closeIdx + 1;
                            continue;
                        }
                        if (lower === "rgb" || lower === "rgba" || lower === "hsl" || lower === "hsla" || lower === "oklch" || lower === "color") {
                            const inner = value.slice(j + 1, closeIdx);
                            if (inner.indexOf("var(") !== -1) {
                                const innerRewritten = rewriteCssValue(inner, role, mode, allowVarProjection);
                                if (innerRewritten) {
                                    out += `${ident}(${innerRewritten})`;
                                    changed = true;
                                } else {
                                    out += fullFn;
                                }
                            } else {
                                const compiled = compileColorToken(fullFn, role, mode);
                                if (compiled && compiled !== fullFn) {
                                    out += compiled;
                                    changed = true;
                                } else {
                                    out += fullFn;
                                }
                            }
                            i = closeIdx + 1;
                            continue;
                        }
                        // Gradients / color-mix / other functions: recurse inside parentheses
                        const innerFn = value.slice(j + 1, closeIdx);
                        const innerCompiled = rewriteCssValue(innerFn, role, mode, allowVarProjection);
                        if (innerCompiled) {
                            out += `${ident}(${innerCompiled})`;
                            changed = true;
                        } else {
                            out += fullFn;
                        }
                        i = closeIdx + 1;
                        continue;
                    }
                }

                // Standalone named color word
                const nextOk = j >= len || !isIdentCharCode(value.charCodeAt(j));
                if (prevOk && nextOk && Object.prototype.hasOwnProperty.call(NAMED_COLORS, lower)) {
                    const compiled = compileColorToken(lower, role, mode);
                    if (compiled && compiled !== lower) {
                        out += compiled;
                        changed = true;
                    } else {
                        out += ident;
                    }
                    i = j;
                    continue;
                }

                out += ident;
                i = j;
                continue;
            }

            out += value[i];
            i++;
        }

        return changed ? out : null;
    }

    function rewriteCssValueColors(value, role, mode) {
        return rewriteCssValue(value, role, mode || "DARK", true);
    }

    // Check foreground / "on-surface" / "text-on-bg" tokens BEFORE background / surface tokens!
    function inferCustomPropRole(propName, val) {
        const n = propName.toLowerCase();
        if (/on[-_]?(bg|background|surface|card|primary|secondary|tertiary|accent|error|warning|info|container|inverse|brand)/.test(n)) {
            return "fg";
        }
        if (/(?:^|[-_])(text|fg|foreground|ink|font|heading|title|label|link|icon|placeholder|muted|caption|copy)(?:$|[-_])/.test(n)) {
            return "fg";
        }
        if (/(?:^|[-_])(border|stroke|divider|outline|ring|separator)(?:$|[-_])/.test(n)) {
            return "border";
        }
        if (/(?:^|[-_])(shadow)(?:$|[-_])/.test(n)) {
            return "shadow";
        }
        if (/(?:^|[-_])(bg|background|surface|canvas|paper|card|panel|sheet|modal|popover|header|footer|nav|sidebar|body|container|backdrop|well|tint|highlight)(?:$|[-_])/.test(n)) {
            return "bg";
        }
        const rgba = parseColorToken(val);
        if (!rgba || rgba[3] < 0.35) return null;
        const [okL, okC] = rgbToOklch(rgba[0], rgba[1], rgba[2]);
        if (okL >= 0.86 && okC < 0.04) return "bg";
        if (okL <= 0.24 && okC < 0.04) return "fg";
        return null;
    }

    const RGB_TRIPLE_RE = /^\s*(\d{1,3})\s*(,|\s)\s*(\d{1,3})\s*(?:\2|\s)\s*(\d{1,3})\s*$/;

    function parseRgbTriple(val) {
        const m = RGB_TRIPLE_RE.exec(String(val || ""));
        if (!m) return null;
        const r = Number(m[1]), g = Number(m[3]), b = Number(m[4]);
        if (r > 255 || g > 255 || b > 255) return null;
        return { rgb: [r, g, b, 1], sep: m[2] === "," ? ", " : " " };
    }

    function roleRgbTripleString(rgba, sep, role, mode) {
        const P = PALETTES[mode === "AMOLED" ? "AMOLED" : "DARK"];
        const compiled = compileColorToken(formatRgbAlpha(rgba, 1), role, mode);
        let targetRgb = null;
        if (!compiled) {
            targetRgb = rgba;
        } else if (compiled === "var(--uh-dk-bg)") {
            targetRgb = P.bgRgb;
        } else if (compiled === "var(--uh-dk-card)") {
            targetRgb = P.cardRgb;
        } else if (compiled === "var(--uh-dk-elev)") {
            targetRgb = P.elevRgb;
        } else if (compiled === "var(--uh-dk-border)") {
            targetRgb = P.borderRgb;
        } else if (compiled === "var(--uh-dk-fg)") {
            targetRgb = P.fgRgb;
        } else {
            targetRgb = parseColorToken(compiled) || rgba;
        }
        return `${targetRgb[0]}${sep}${targetRgb[1]}${sep}${targetRgb[2]}`;
    }

    // Emits role-split --uh-bg--*, --uh-fg--*, --uh-border--* variables for shared/obfuscated tokens
    // plus optional safe semantic overwrite of clear named custom properties.
    function compileCustomPropDeclarations(propName, val, important, mode) {
        if (!propName || !propName.startsWith("--") || propName.startsWith("--uh-")) return null;
        if (!val || val.length > 280) return null;
        const suffix = important ? " !important" : "";
        const baseKey = propName.slice(2);
        const out = [];

        const triple = parseRgbTriple(val);
        if (triple) {
            out.push(`--uh-bg--${baseKey}: ${roleRgbTripleString(triple.rgb, triple.sep, "bg", mode)}${suffix};`);
            out.push(`--uh-fg--${baseKey}: ${roleRgbTripleString(triple.rgb, triple.sep, "fg", mode)}${suffix};`);
            out.push(`--uh-border--${baseKey}: ${roleRgbTripleString(triple.rgb, triple.sep, "border", mode)}${suffix};`);
            const role = inferCustomPropRole(propName, val);
            if (role && role !== "shadow") {
                out.push(`${propName}: ${roleRgbTripleString(triple.rgb, triple.sep, role, mode)}${suffix};`);
            }
            return out;
        }

        const bgVal = rewriteCssValue(val, "bg", mode, true);
        const fgVal = rewriteCssValue(val, "fg", mode, true);
        const bdVal = rewriteCssValue(val, "border", mode, true);

        if (bgVal || fgVal || bdVal) {
            if (bgVal) out.push(`--uh-bg--${baseKey}: ${bgVal}${suffix};`);
            if (fgVal) out.push(`--uh-fg--${baseKey}: ${fgVal}${suffix};`);
            if (bdVal) out.push(`--uh-border--${baseKey}: ${bdVal}${suffix};`);
            const role = inferCustomPropRole(propName, val);
            if (role) {
                const direct = role === "bg" ? bgVal : (role === "fg" ? fgVal : (role === "border" ? bdVal : rewriteCssValue(val, "shadow", mode, false)));
                if (direct) out.push(`${propName}: ${direct}${suffix};`);
            }
        }
        return out.length > 0 ? out : null;
    }

    function buildRootVariablesCss(mode) {
        const m = mode === "AMOLED" ? "AMOLED" : "DARK";
        const P = PALETTES[m];
        return [
            `:root, :host {`,
            `  color-scheme: dark !important;`,
            `  --uh-dk-bg: ${P.bgHex};`,
            `  --uh-dk-card: ${P.cardHex};`,
            `  --uh-dk-elev: ${P.elevHex};`,
            `  --uh-dk-border: ${P.borderHex};`,
            `  --uh-dk-fg: ${P.fgHex};`,
            `  --uh-dk-fg-muted: ${P.fgMutedHex};`,
            `  --uh-dk-link: ${P.linkHex};`,
            `  --uh-dk-img-bright: ${P.imgBright};`,
            `}`
        ].join("\n");
    }

    function buildBaseSurfaceCss(isNativeClampOnly) {
        const rules = [
            `html.uh-dark-dyn:not(.uh-reader-active),`,
            `html.uh-dark-dyn:not(.uh-reader-active) > body {`,
            `  color-scheme: dark !important;`,
            `  background-color: var(--uh-dk-bg) !important;`,
            `  color: var(--uh-dk-fg);`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) input:not([type='checkbox']):not([type='radio']):not([type='range']):not([type='color']),`,
            `html.uh-dark-dyn:not(.uh-reader-active) textarea,`,
            `html.uh-dark-dyn:not(.uh-reader-active) select,`,
            `html.uh-dark-dyn:not(.uh-reader-active) option,`,
            `html.uh-dark-dyn:not(.uh-reader-active) dialog {`,
            `  background-color: var(--uh-dk-card) !important;`,
            `  color: var(--uh-dk-fg) !important;`,
            `  border-color: var(--uh-dk-border) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) button { color-scheme: dark; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) ::placeholder {`,
            `  color: var(--uh-dk-fg-muted) !important;`,
            `  opacity: 0.90;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='yellow'] { background-color: #3a3110 !important; color: #f6e7a8 !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='blue'] { background-color: #162942 !important; color: #c7e0ff !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='green'] { background-color: #143222 !important; color: #bff0d2 !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='neutral'] { background-color: var(--uh-dk-elev) !important; color: var(--uh-dk-fg) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-img='invert'] { filter: invert(0.92) hue-rotate(180deg) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-img='dim'] { filter: brightness(var(--uh-dk-img-bright)) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-bg-icon='invert'] { filter: invert(0.90) hue-rotate(180deg) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) canvas[data-uh-dk-2d='1'] { filter: brightness(var(--uh-dk-img-bright)) contrast(1.04) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill^='#0'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill^='#1'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill^='#2'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill='black'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill='rgb(0, 0, 0)'] { fill: var(--uh-dk-fg) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] [stroke^='#0'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] [stroke^='#1'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] [stroke='black'] { stroke: var(--uh-dk-fg) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-fg='1'] { color: var(--uh-dk-fg) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-fg='link'] { color: var(--uh-dk-link) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-surface='base'] { background-color: var(--uh-dk-bg) !important; color: var(--uh-dk-fg) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-surface='card'] { background-color: var(--uh-dk-card) !important; color: var(--uh-dk-fg) !important; border-color: var(--uh-dk-border) !important; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-surface='elev'] { background-color: var(--uh-dk-elev) !important; color: var(--uh-dk-fg) !important; border-color: var(--uh-dk-border) !important; }`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) body > *,`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) main,`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) article,`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) section,`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) header,`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) nav,`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) aside,`,
            `html.uh-dark-dyn.uh-dark-base-shield:not(.uh-reader-active) footer { background-color: transparent; color: inherit; }`
        ];

        if (isNativeClampOnly) {
            rules.push(
                `html.uh-dark-amoled-clamp:not(.uh-reader-active),`,
                `html.uh-dark-amoled-clamp:not(.uh-reader-active) > body {`,
                `  background-color: #000000 !important;`,
                `  color-scheme: dark !important;`,
                `}`
            );
        }

        return rules.join("\n");
    }

    function buildShadowSharedCss(mode) {
        return [
            buildRootVariablesCss(mode),
            `:host { color-scheme: dark; }`,
            `input:not([type='checkbox']):not([type='radio']):not([type='range']):not([type='color']), textarea, select {`,
            `  background-color: var(--uh-dk-card) !important;`,
            `  color: var(--uh-dk-fg) !important;`,
            `  border-color: var(--uh-dk-border) !important;`,
            `}`,
            `[data-uh-dk-surface='base'] { background-color: var(--uh-dk-bg) !important; color: var(--uh-dk-fg) !important; }`,
            `[data-uh-dk-surface='card'] { background-color: var(--uh-dk-card) !important; color: var(--uh-dk-fg) !important; border-color: var(--uh-dk-border) !important; }`,
            `[data-uh-dk-surface='elev'] { background-color: var(--uh-dk-elev) !important; color: var(--uh-dk-fg) !important; border-color: var(--uh-dk-border) !important; }`,
            `[data-uh-dk-fg='1'] { color: var(--uh-dk-fg) !important; }`,
            `[data-uh-dk-fg='link'] { color: var(--uh-dk-link) !important; }`,
            `[data-uh-dk-img='invert'] { filter: invert(0.92) hue-rotate(180deg) !important; }`,
            `[data-uh-dk-img='dim'] { filter: brightness(var(--uh-dk-img-bright)) !important; }`
        ].join("\n");
    }

    function classifyHighlightVariant(rgba) {
        if (!rgba) return "neutral";
        const [, Cval, H] = rgbToOklch(rgba[0], rgba[1], rgba[2]);
        if (Cval < 0.04) return "neutral";
        if (H >= 55 && H <= 125) return "yellow";
        if (H >= 125 && H <= 185) return "green";
        if (H >= 195 && H <= 290) return "blue";
        return "yellow";
    }

    C.darkCompiler = {
        ENGINE_VERSION,
        PALETTES,
        rgbToOklch,
        rgbToHsl,
        relLuminance,
        contrastRatio,
        parseColorToken,
        compileColorToken,
        rewriteCssValueColors,
        inferCustomPropRole,
        compileCustomPropDeclarations,
        buildRootVariablesCss,
        buildBaseSurfaceCss,
        buildShadowSharedCss,
        classifyHighlightVariant
    };
})(globalThis.__uhCs);
