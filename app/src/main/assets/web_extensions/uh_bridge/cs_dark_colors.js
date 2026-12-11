// -----------------------------------------------------------------------------
// UH Bridge Content Module 2A-1: Dark Engine Palettes, WCAG Contrast & Remapping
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
        black: [0, 0, 0, 1], red: [255, 0, 0, 1], blue: [0, 0, 255, 1], navy: [0, 0, 128, 1],
        darkblue: [0, 0, 139, 1], midnightblue: [25, 25, 112, 1], yellow: [255, 255, 0, 1],
        lightyellow: [255, 255, 224, 1], cornsilk: [255, 248, 220, 1], lemonchiffon: [255, 250, 205, 1],
        lavender: [230, 230, 250, 1], papayawhip: [255, 239, 213, 1]
    };

    function getThemePalette(enhanceDark) {
        if (enhanceDark) {
            return {
                bgHex: "#000000", bgAltHex: "#050608", cardHex: "#0a0b0e", inputHex: "#0f1116",
                fgHex: "#f0f2f5", fgMutedHex: "#a7b0be", borderHex: "#1a1d24",
                linkHex: "#7db7ff", linkVisitedHex: "#b79cff", baseL: 0, cardL: 0.045, maxBgL: 0.115
            };
        }
        return {
            bgHex: "#121418", bgAltHex: "#171a20", cardHex: "#1c2028", inputHex: "#20242d",
            fgHex: "#e8eaed", fgMutedHex: "#9aa0a6", borderHex: "#2e3440",
            linkHex: "#82b9ff", linkVisitedHex: "#b9a3ff", baseL: 0.078, cardL: 0.132, maxBgL: 0.205
        };
    }

    function clamp01(n) { return n < 0 ? 0 : (n > 1 ? 1 : n); }
    function clamp255(n) { return n < 0 ? 0 : (n > 255 ? 255 : Math.round(n)); }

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

    function formatRgba(r, g, b, a) {
        if (a === undefined || a >= 0.995) return "rgb(" + r + ", " + g + ", " + b + ")";
        return "rgba(" + r + ", " + g + ", " + b + ", " + (Math.round(clamp01(a) * 1000) / 1000) + ")";
    }

    function parseColorToken(str) {
        if (!str) return null;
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
        const rgbMatch = s.match(/^rgba?\(\s*([\d.]+%?)\s*[,\s]\s*([\d.]+%?)\s*[,\s]\s*([\d.]+%?)(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/);
        if (rgbMatch) {
            const comp = (v) => v.endsWith("%") ? clamp255(parseFloat(v) * 2.55) : clamp255(parseFloat(v));
            const r = comp(rgbMatch[1]), g = comp(rgbMatch[2]), b = comp(rgbMatch[3]);
            const a = rgbMatch[4] !== undefined ? (rgbMatch[4].endsWith("%") ? parseFloat(rgbMatch[4]) / 100 : parseFloat(rgbMatch[4])) : 1;
            return (isNaN(r) || isNaN(g) || isNaN(b) || isNaN(a)) ? null : [r, g, b, clamp01(a)];
        }
        const hslMatch = s.match(/^hsla?\(\s*([\d.-]+)(?:deg)?\s*[,\s]\s*([\d.]+)%\s*[,\s]\s*([\d.]+)%(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/);
        if (hslMatch) {
            const h = (((parseFloat(hslMatch[1]) % 360) + 360) % 360) / 360;
            const sat = clamp01(parseFloat(hslMatch[2]) / 100), lit = clamp01(parseFloat(hslMatch[3]) / 100);
            const a = hslMatch[4] !== undefined ? (hslMatch[4].endsWith("%") ? parseFloat(hslMatch[4]) / 100 : parseFloat(hslMatch[4])) : 1;
            const rgb = hslToRgb(h, sat, lit);
            return [rgb[0], rgb[1], rgb[2], clamp01(a)];
        }
        return null;
    }

    function perceivedLum(rgba) {
        return (0.2126 * rgba[0] + 0.7152 * rgba[1] + 0.0722 * rgba[2]) / 255;
    }

    function srgbChannel(v) {
        const c = clamp01(v / 255);
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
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
        if (contrastRatio(fgRgba, bgRgba) >= (minRatio || 4.6)) return null;
        const hsl = rgbToHsl(fgRgba[0], fgRgba[1], fgRgba[2]);
        let low = Math.max(hsl[2], 0.52);
        let high = 0.96;
        let best = hslToRgb(hsl[0], Math.min(hsl[1], 0.85), high);
        for (let step = 0; step < 8; step++) {
            const mid = (low + high) * 0.5;
            const candidate = hslToRgb(hsl[0], Math.min(hsl[1], 0.85), mid);
            if (contrastRatio([candidate[0], candidate[1], candidate[2], 1], bgRgba) >= (minRatio || 4.6)) {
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

        // Native-dark sites in AMOLED mode: strictly deepen dark-grey surfaces to
        // pure #000000 canvas + #0A0B0E OLED cards while keeping native text, brand
        // accents, icons, badges, and media 100% untouched.
        if (siteMode === "native") {
            if (!enhanceDark) return null;
            if (role === "bg") {
                if (s >= 0.28 || l > 0.28 || l <= 0.004) return null;
                if (l <= 0.13) {
                    return formatRgba(0, 0, 0, a);
                }
                // Elevated dark-grey cards (#202228 - #444852) -> subtle OLED cards (#0A0B0E - #12141A)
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
            // Preserve vivid brand buttons/badges, slightly tempering glare
            if (s > 0.54 && l >= 0.24 && l <= 0.64) {
                const out = hslToRgb(h, Math.min(s, 0.80), Math.min(l, 0.44));
                return formatRgba(out[0], out[1], out[2], a);
            }
            // Pure white / near-white page canvas -> #000000 (AMOLED) or #121418 (Normal Dark)
            if (l >= 0.94 && lum >= 0.92 && s < 0.16) {
                return enhanceDark ? formatRgba(0, 0, 0, a) : formatRgba(18, 20, 24, a);
            }
            // Off-white / light grey cards (#eceef2 - #f5f5f5) -> subtle elevated cards (#0a0b0e / #1c2028)
            if (l >= 0.80 && l < 0.94 && s < 0.20) {
                return enhanceDark ? formatRgba(10, 11, 14, a) : formatRgba(28, 32, 40, a);
            }
            const lightCutoffL = enhanceDark ? 0.40 : 0.35;
            const lightCutoffLum = enhanceDark ? 0.38 : 0.34;
            if (l >= lightCutoffL || lum >= lightCutoffLum) {
                const invertOffset = clamp01(1 - l);
                const targetL = clamp01(pal.baseL + invertOffset * (pal.maxBgL - pal.baseL));
                const targetS = s > 0.14 ? Math.min(s * 0.60, 0.34) : s * 0.35;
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
                const targetL = clamp01((enhanceDark ? 0.78 : 0.78) + (minL - l) * 0.22);
                const out = hslToRgb(h, s * 0.30, Math.min(0.94, targetL));
                return formatRgba(out[0], out[1], out[2], a);
            }
            return null;
        }

        if (role === "border") {
            if (l > 0.46) {
                const targetL = clamp01((enhanceDark ? 0.12 : 0.22) + (1 - l) * 0.09);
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

    function rewriteColorsInValue(valueStr, role, enhanceDark, siteMode) {
        if (!valueStr || typeof valueStr !== "string") return null;
        if (valueStr.indexOf("url(") !== -1 && (role === "bg" || valueStr.indexOf("gradient") === -1)) return null;
        let changed = false;
        const COLOR_TOKEN_RE = /(rgba?\([^)]*\)|hsla?\([^)]*\)|#[0-9a-fA-F]{3,8}\b|\b(?:white|snow|honeydew|mintcream|azure|aliceblue|ghostwhite|whitesmoke|seashell|beige|oldlace|floralwhite|ivory|antiquewhite|linen|lavenderblush|mistyrose|gainsboro|lightgrey|lightgray|silver|darkgray|darkgrey|gray|grey|dimgray|dimgrey|black|navy|darkblue|midnightblue|lightyellow|cornsilk|lemonchiffon|lavender|papayawhip)\b)/gi;
        const replaced = valueStr.replace(COLOR_TOKEN_RE, (token) => {
            const parsed = parseColorToken(token);
            if (!parsed) return token;
            const next = remapRgba(parsed, role, enhanceDark, siteMode);
            if (next && next !== token) { changed = true; return next; }
            return token;
        });
        return changed ? replaced : null;
    }

    C.darkColors = {
        getThemePalette, clamp01, clamp255, rgbToHsl, hslToRgb, formatRgba,
        parseColorToken, perceivedLum, relLuminance, contrastRatio,
        liftTextToMinContrast, resolveEffectiveBgRgba, remapRgba,
        remapBareRgbTriplet, rewriteColorsInValue
    };
    C.darkCss = C.darkColors;
})(globalThis.__uhCs);
