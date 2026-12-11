// -----------------------------------------------------------------------------
// UH Next-Gen Web Dark Engine — Module 1: Stylo OKLCH Color Compiler
// Compiles CSS colors, gradients, and --custom-properties into native Gecko
// Rust Stylo `oklch(from <color> ...)` expressions driven by :root variables so
// DARK <-> AMOLED switching happens instantaneously with zero stylesheet re-parse.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const ENGINE_VERSION = "uhdk5.1";

    const SUPPORTS_OKLCH_RELATIVE = (() => {
        try {
            return typeof CSS !== "undefined" &&
                typeof CSS.supports === "function" &&
                CSS.supports("color", "oklch(from rgb(255 255 255) calc(1 - l) c h)");
        } catch (_e) {
            return false;
        }
    })();

    const NAMED_COLORS = {
        white: [255, 255, 255, 1],
        black: [0, 0, 0, 1],
        snow: [255, 250, 250, 1],
        ivory: [255, 255, 240, 1],
        ghostwhite: [248, 248, 255, 1],
        whitesmoke: [245, 245, 245, 1],
        aliceblue: [240, 248, 255, 1],
        linen: [250, 240, 230, 1],
        beige: [245, 245, 220, 1],
        azure: [240, 255, 255, 1],
        honeydew: [240, 255, 240, 1],
        mintcream: [245, 255, 250, 1],
        seashell: [255, 245, 238, 1],
        floralwhite: [255, 250, 240, 1],
        oldlace: [253, 245, 230, 1],
        cornsilk: [255, 248, 220, 1],
        lavender: [230, 230, 250, 1],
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
        slategray: [112, 128, 144, 1],
        darkslategray: [47, 79, 79, 1],
        navy: [0, 0, 128, 1],
        darkblue: [0, 0, 139, 1],
        blue: [0, 0, 255, 1],
        royalblue: [65, 105, 225, 1],
        dodgerblue: [30, 144, 255, 1],
        red: [255, 0, 0, 1],
        crimson: [220, 20, 60, 1],
        darkred: [139, 0, 0, 1],
        maroon: [128, 0, 0, 1],
        green: [0, 128, 0, 1],
        darkgreen: [0, 100, 0, 1],
        teal: [0, 128, 128, 1],
        purple: [128, 0, 128, 1],
        indigo: [75, 0, 130, 1],
        yellow: [255, 255, 0, 1],
        gold: [255, 215, 0, 1],
        orange: [255, 165, 0, 1],
        wheat: [245, 222, 179, 1],
        canvas: [255, 255, 255, 1],
        canvastext: [0, 0, 0, 1],
        window: [255, 255, 255, 1],
        windowtext: [0, 0, 0, 1],
        buttonface: [240, 240, 240, 1],
        buttontext: [0, 0, 0, 1],
        field: [255, 255, 255, 1],
        fieldtext: [0, 0, 0, 1]
    };

    const COLOR_CACHE = new Map();
    const COLOR_CACHE_MAX = 1500;

    function clamp01(v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    function srgbToLinear(c) {
        const v = c / 255;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    // Fast accurate sRGB -> OKLCH (L in [0..1], C in [0..0.4], H in [0..360])
    function rgbToOklch(r, g, b) {
        const lr = srgbToLinear(r);
        const lg = srgbToLinear(g);
        const lb = srgbToLinear(b);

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

    function relLuminance(rgba) {
        if (!rgba) return 0;
        return 0.2126 * srgbToLinear(rgba[0]) +
            0.7152 * srgbToLinear(rgba[1]) +
            0.0722 * srgbToLinear(rgba[2]);
    }

    function contrastRatio(c1, c2) {
        const l1 = relLuminance(c1);
        const l2 = relLuminance(c2);
        const hi = Math.max(l1, l2);
        const lo = Math.min(l1, l2);
        return (hi + 0.05) / (lo + 0.05);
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
        return [
            Math.round((r1 + m) * 255),
            Math.round((g1 + m) * 255),
            Math.round((b1 + m) * 255)
        ];
    }

    function parseAlpha(raw) {
        if (raw === undefined || raw === null || raw === "") return 1;
        const s = String(raw).trim();
        if (s.endsWith("%")) return clamp01(parseFloat(s) / 100);
        const n = parseFloat(s);
        return Number.isFinite(n) ? clamp01(n) : 1;
    }

    function parseColorToken(raw) {
        if (!raw || typeof raw !== "string") return null;
        const s = raw.trim().toLowerCase();
        if (!s || s === "transparent" || s === "inherit" || s === "initial" ||
            s === "unset" || s === "revert" || s === "currentcolor" || s === "none") {
            return null;
        }
        if (NAMED_COLORS[s]) return NAMED_COLORS[s];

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
            const ch = (v) => v.endsWith("%") ? Math.round(clamp01(parseFloat(v) / 100) * 255) : Math.round(Math.max(0, Math.min(255, parseFloat(v))));
            return [ch(rgbM[1]), ch(rgbM[2]), ch(rgbM[3]), parseAlpha(rgbM[4])];
        }

        const hslM = /^hsla?\(\s*([-\d.]+)(?:deg|rad|turn)?[,\s]+([\d.]+)%[,\s]+([\d.]+)%(?:[,\s/]+([\d.]+%?))?\s*\)$/.exec(s);
        if (hslM) {
            const rgb = hslToRgb(parseFloat(hslM[1]), clamp01(parseFloat(hslM[2]) / 100), clamp01(parseFloat(hslM[3]) / 100));
            return [rgb[0], rgb[1], rgb[2], parseAlpha(hslM[4])];
        }

        return null;
    }

    function canonicalRgbCss(rgba) {
        const a = rgba[3];
        if (a >= 0.995) return `rgb(${rgba[0]} ${rgba[1]} ${rgba[2]})`;
        return `rgb(${rgba[0]} ${rgba[1]} ${rgba[2]} / ${Number(a.toFixed(3))})`;
    }

    // Mode-agnostic Stylo OKLCH color compiler:
    // Emits a single CSS value expression controlled by :root variables so switching
    // DARK <-> AMOLED updates the entire document instantly without re-parsing CSS.
    function compileColorToken(rawToken, role) {
        const key = `${role}|${rawToken}`;
        if (COLOR_CACHE.has(key)) return COLOR_CACHE.get(key);

        const rgba = parseColorToken(rawToken);
        if (!rgba) return null;
        if (rgba[3] <= 0.02) return null;

        const [L, Cval, H] = rgbToOklch(rgba[0], rgba[1], rgba[2]);
        const src = canonicalRgbCss(rgba);
        let out = null;

        if (role === "bg") {
            const isVividBrand = Cval >= 0.115 && L >= 0.28 && L <= 0.78;
            if (isVividBrand) {
                // Keep signature brand CTAs/buttons vivid and recognizable (e.g., royal blue, crimson)
                out = SUPPORTS_OKLCH_RELATIVE
                    ? `oklch(from ${src} clamp(0.36, l, 0.62) calc(c * var(--uh-dk-brand-c)) h / alpha)`
                    : rawToken;
            } else if (L >= 0.94 && Cval < 0.03) {
                // Primary page canvas / pure white -> base surface (#121316 DARK / #000000 AMOLED)
                out = rgba[3] >= 0.995
                    ? "var(--uh-dk-bg)"
                    : `oklch(var(--uh-dk-l-min) 0 0 / ${Number(rgba[3].toFixed(3))})`;
            } else if (L >= 0.56) {
                // Light elevated cards, inputs, headers, tinted callouts
                if (SUPPORTS_OKLCH_RELATIVE) {
                    if (Cval < 0.035) {
                        out = `oklch(from ${src} clamp(var(--uh-dk-l-card), calc(var(--uh-dk-l-max) - (l - 0.56) * var(--uh-dk-l-span)), var(--uh-dk-l-max)) calc(c * var(--uh-dk-chroma)) h / alpha)`;
                    } else {
                        // Tinted pastel background -> deep legible tinted card
                        out = `oklch(from ${src} clamp(var(--uh-dk-l-card), calc(var(--uh-dk-l-elev) + 0.05), 0.29) calc(min(c, 0.09) * var(--uh-dk-chroma)) h / alpha)`;
                    }
                } else {
                    out = L >= 0.82 ? "var(--uh-dk-card)" : "var(--uh-dk-elev)";
                }
            } else if (L >= 0.05 && L <= 0.34 && Cval < 0.045) {
                // Native dark-gray background (#0d1117, #0f0f0f, #1a1b1e):
                // Untouched in DARK (--uh-dk-native-scale: 1), clamped down toward #000000 in AMOLED!
                if (SUPPORTS_OKLCH_RELATIVE) {
                    out = `oklch(from ${src} clamp(var(--uh-dk-l-min), calc(l * var(--uh-dk-native-scale)), var(--uh-dk-l-elev)) calc(c * var(--uh-dk-native-c)) h / alpha)`;
                }
            }
        } else if (role === "fg") {
            if (L < 0.58) {
                // Dark ink / dark accent text -> crisp high-contrast readable text
                if (SUPPORTS_OKLCH_RELATIVE) {
                    if (Cval < 0.04) {
                        out = `oklch(from ${src} clamp(0.76, calc(var(--uh-dk-text-max) - l * 0.24), var(--uh-dk-text-max)) 0 0 / alpha)`;
                    } else {
                        // Colored links / semantic accents: lift brightness for WCAG >= 4.5:1 while keeping hue
                        out = `oklch(from ${src} clamp(0.72, calc(0.84 - l * 0.16), var(--uh-dk-text-max)) calc(min(c * 1.15, 0.19) * var(--uh-dk-fg-c)) h / alpha)`;
                    }
                } else {
                    out = Cval >= 0.05 && H >= 195 && H <= 285 ? "var(--uh-dk-link)" : "var(--uh-dk-fg)";
                }
            } else if (L > 0.90 && Cval < 0.03) {
                // Pure #FFFFFF text: gently cap at --uh-dk-text-max (0.89 in AMOLED) to stop OLED halation
                if (SUPPORTS_OKLCH_RELATIVE) {
                    out = `oklch(from ${src} min(l, var(--uh-dk-text-max)) c h / alpha)`;
                }
            }
        } else if (role === "border") {
            if (L > 0.42 || L < 0.12) {
                if (SUPPORTS_OKLCH_RELATIVE) {
                    out = `oklch(from ${src} clamp(var(--uh-dk-l-border), calc(var(--uh-dk-l-border) + 0.06), 0.34) calc(c * 0.65) h / alpha)`;
                } else {
                    out = "var(--uh-dk-border)";
                }
            }
        } else if (role === "shadow") {
            if (L > 0.45) {
                out = `rgb(0 0 0 / ${Number(Math.min(0.65, Math.max(0.22, rgba[3])).toFixed(2))})`;
            }
        }

        if (COLOR_CACHE.size >= COLOR_CACHE_MAX) COLOR_CACHE.clear();
        COLOR_CACHE.set(key, out);
        return out;
    }

    // Rewrite every color literal inside a CSS value string (supports gradients, shadows, shorthands)
    const COLOR_LITERAL_RE = /#[0-9a-f]{3,8}\b|rgba?\([^)]+\)|hsla?\([^)]+\)|\b(?:white|black|snow|ivory|ghostwhite|whitesmoke|aliceblue|linen|beige|azure|honeydew|mintcream|seashell|floralwhite|oldlace|cornsilk|lavender|gainsboro|lightgr[ae]y|silver|darkgr[ae]y|gr[ae]y|dimgr[ae]y|slategr[ae]y|darkslategr[ae]y|navy|darkblue|blue|royalblue|dodgerblue|red|crimson|darkred|maroon|green|darkgreen|teal|purple|indigo|yellow|gold|orange|wheat|canvas|canvastext|window|windowtext|buttonface|buttontext|field|fieldtext)\b/gi;

    function rewriteCssValueColors(value, role) {
        if (!value || typeof value !== "string") return null;
        if (value.indexOf("oklch(from ") !== -1 || value.indexOf("var(--uh-dk-") !== -1) return null;

        // If the site uses native CSS light-dark(), preserve it and let color-scheme: dark handle it
        if (/\blight-dark\s*\(/i.test(value)) {
            return null;
        }

        let changed = false;
        const rewritten = value.replace(COLOR_LITERAL_RE, (match) => {
            const compiled = compileColorToken(match, role);
            if (compiled && compiled !== match) {
                changed = true;
                return compiled;
            }
            return match;
        });
        return changed ? rewritten : null;
    }

    function inferCustomPropRole(propName, val) {
        const n = propName.toLowerCase();
        if (/(?:^|[-_])(bg|background|surface|canvas|paper|card|panel|sheet|modal|popover|header|footer|nav|sidebar|body|fill|container|backdrop|well|tint|highlight)(?:$|[-_])/.test(n)) {
            return "bg";
        }
        if (/(?:^|[-_])(text|fg|foreground|ink|font|heading|title|label|link|icon|placeholder|muted|caption|copy)(?:$|[-_])/.test(n)) {
            return "fg";
        }
        if (/(?:^|[-_])(border|stroke|divider|outline|line|ring|separator)(?:$|[-_])/.test(n)) {
            return "border";
        }
        if (/(?:^|[-_])(shadow)(?:$|[-_])/.test(n)) {
            return "shadow";
        }
        // Fallback: inspect single color literal's lightness
        const rgba = parseColorToken(val);
        if (!rgba || rgba[3] < 0.35) return null;
        const [L, Cval] = rgbToOklch(rgba[0], rgba[1], rgba[2]);
        if (L >= 0.86 && Cval < 0.04) return "bg";
        if (L <= 0.24 && Cval < 0.04) return "fg";
        return null;
    }

    // Generates the :root CSS custom properties for instant DARK <-> AMOLED theme switching
    function buildRootVariablesCss(mode) {
        const isAmoled = mode === "AMOLED";
        if (isAmoled) {
            return [
                `:root, :host {`,
                `  color-scheme: dark !important;`,
                `  --uh-dk-l-min: 0.00;`,
                `  --uh-dk-l-card: 0.065;`,
                `  --uh-dk-l-elev: 0.11;`,
                `  --uh-dk-l-max: 0.115;`,
                `  --uh-dk-l-span: 0.11;`,
                `  --uh-dk-l-border: 0.18;`,
                `  --uh-dk-text-max: 0.89;`,
                `  --uh-dk-chroma: 0.82;`,
                `  --uh-dk-fg-c: 0.92;`,
                `  --uh-dk-brand-c: 0.94;`,
                `  --uh-dk-native-scale: 0.32;`,
                `  --uh-dk-native-c: 0.55;`,
                `  --uh-dk-bg: #000000;`,
                `  --uh-dk-card: #0b0c0f;`,
                `  --uh-dk-elev: #14161b;`,
                `  --uh-dk-border: #252830;`,
                `  --uh-dk-fg: #dcdfe4;`,
                `  --uh-dk-fg-muted: #9da4b0;`,
                `  --uh-dk-link: #7ab3ff;`,
                `  --uh-dk-img-bright: 0.82;`,
                `}`
            ].join("\n");
        }
        return [
            `:root, :host {`,
            `  color-scheme: dark !important;`,
            `  --uh-dk-l-min: 0.14;`,
            `  --uh-dk-l-card: 0.18;`,
            `  --uh-dk-l-elev: 0.22;`,
            `  --uh-dk-l-max: 0.24;`,
            `  --uh-dk-l-span: 0.14;`,
            `  --uh-dk-l-border: 0.27;`,
            `  --uh-dk-text-max: 0.94;`,
            `  --uh-dk-chroma: 0.88;`,
            `  --uh-dk-fg-c: 0.98;`,
            `  --uh-dk-brand-c: 0.98;`,
            `  --uh-dk-native-scale: 1.00;`,
            `  --uh-dk-native-c: 1.00;`,
            `  --uh-dk-bg: #121316;`,
            `  --uh-dk-card: #1a1c21;`,
            `  --uh-dk-elev: #22252c;`,
            `  --uh-dk-border: #323640;`,
            `  --uh-dk-fg: #eaedf2;`,
            `  --uh-dk-fg-muted: #a6adb9;`,
            `  --uh-dk-link: #82b8ff;`,
            `  --uh-dk-img-bright: 0.90;`,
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
            `html.uh-dark-dyn:not(.uh-reader-active) select {`,
            `  background-color: var(--uh-dk-card) !important;`,
            `  color: var(--uh-dk-fg) !important;`,
            `  border-color: var(--uh-dk-border) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) ::placeholder {`,
            `  color: var(--uh-dk-fg-muted) !important;`,
            `  opacity: 0.88;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='yellow'] {`,
            `  background-color: #3a3110 !important; color: #f6e7a8 !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='blue'] {`,
            `  background-color: #162942 !important; color: #c7e0ff !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='green'] {`,
            `  background-color: #143222 !important; color: #bff0d2 !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-hi='neutral'] {`,
            `  background-color: var(--uh-dk-elev) !important; color: var(--uh-dk-fg) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-img='invert'] {`,
            `  filter: invert(0.92) hue-rotate(180deg) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-img='dim'] {`,
            `  filter: brightness(var(--uh-dk-img-bright)) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-bg-icon='invert'] {`,
            `  filter: invert(0.90) hue-rotate(180deg) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) canvas[data-uh-dk-2d='1'] {`,
            `  filter: brightness(var(--uh-dk-img-bright)) contrast(1.04) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill^='#0'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill^='#1'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill^='#2'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill='black'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] path[fill='rgb(0, 0, 0)'] {`,
            `  fill: var(--uh-dk-fg) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] [stroke^='#0'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] [stroke^='#1'],`,
            `html.uh-dark-dyn:not(.uh-reader-active) svg[data-uh-dk-svg='1'] [stroke='black'] {`,
            `  stroke: var(--uh-dk-fg) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-fg='1'] {`,
            `  color: var(--uh-dk-fg) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-fg='link'] {`,
            `  color: var(--uh-dk-link) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-surface='base'] {`,
            `  background-color: var(--uh-dk-bg) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-surface='card'] {`,
            `  background-color: var(--uh-dk-card) !important;`,
            `  border-color: var(--uh-dk-border) !important;`,
            `}`,
            `html.uh-dark-dyn:not(.uh-reader-active) [data-uh-dk-surface='elev'] {`,
            `  background-color: var(--uh-dk-elev) !important;`,
            `  border-color: var(--uh-dk-border) !important;`,
            `}`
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
            `[data-uh-dk-surface='base'] { background-color: var(--uh-dk-bg) !important; }`,
            `[data-uh-dk-surface='card'] { background-color: var(--uh-dk-card) !important; border-color: var(--uh-dk-border) !important; }`,
            `[data-uh-dk-surface='elev'] { background-color: var(--uh-dk-elev) !important; border-color: var(--uh-dk-border) !important; }`,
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
        SUPPORTS_OKLCH_RELATIVE,
        rgbToOklch,
        relLuminance,
        contrastRatio,
        parseColorToken,
        compileColorToken,
        rewriteCssValueColors,
        inferCustomPropRole,
        buildRootVariablesCss,
        buildBaseSurfaceCss,
        buildShadowSharedCss,
        classifyHighlightVariant
    };
})(globalThis.__uhCs);
