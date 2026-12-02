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
        const COLOR_TOKEN_RE = /(rgba?\([^)]*\)|hsla?\([^)]*\)|#[0-9a-fA-F]{3,8}\b|\b(?:white|snow|honeydew|mintcream|azure|aliceblue|ghostwhite|whitesmoke|seashell|beige|oldlace|floralwhite|ivory|antiquewhite|linen|lavenderblush|mistyrose|gainsboro|lightgrey|lightgray|silver|darkgray|darkgrey|gray|grey|dimgray|dimgrey|black|navy|darkblue|midnightblue|lightyellow|cornsilk|lemonchiffon|lavender|papayawhip)\b)/gi;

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
            html.${ACTIVE_CLASS}:not(.uh-reader-active) [data-uh-dk-pseudo-b="1"]::before {
                background-color: ${pal.cardHex} !important;
                background-image: none !important;
            }
            html.${ACTIVE_CLASS}:not(.uh-reader-active) [data-uh-dk-pseudo-a="1"]::after {
                background-color: ${pal.cardHex} !important;
                background-image: none !important;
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
    let bootedFromLocalCache = false;
    try {
        const bootCfg = readBootDarkConfig();
        if (bootCfg && bootCfg.forceDarkWeb === true && bootCfg.darkBypassed !== true) {
            bootedFromLocalCache = true;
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

    // Zero-delay first-visit fallback via extension-wide browser.storage.local (~2ms, no Kotlin IPC wait)
    if (!bootedFromLocalCache && api && api.storage && api.storage.local && api.storage.local.get) {
        try {
            api.storage.local.get("__uh_dk_ext_cfg").then((res) => {
                if (enabled || darkBypassed) return;
                const cfg = res && res.__uh_dk_ext_cfg;
                if (!cfg || cfg.forceDarkWeb !== true) return;
                const curHost = (location.hostname || "").toLowerCase().replace(/^www\./, "");
                const bypassList = Array.isArray(cfg.darkBypassHosts) ? cfg.darkBypassHosts : [];
                const isBypassed = bypassList.some((h) => {
                    const norm = String(h || "").toLowerCase().replace(/^www\./, "");
                    return norm && (curHost === norm || curHost.endsWith("." + norm));
                });
                if (isBypassed) {
                    if (document.documentElement) document.documentElement.classList.add("uh-dark-bypass");
                    return;
                }
                applySmartDarkMode(true, cfg.enhanceDark === true, false);
            }).catch(() => {});
        } catch (_e) {}
    }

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

            // Inspect computed backgrounds of layered middle containers without removing ACTIVE_CLASS (zero flash)
            const middleContainers = document.querySelectorAll(
                "main, [role='main'], article, #main, #content, .content, .main-content, #page, .page, #app, #root, #__next, [class*='container'], [class*='wrapper'], [class*='content'], [class*='card'], body > *"
            );
            const maxMid = Math.min(middleContainers.length, 60);
            for (let i = 0; i < maxMid; i++) {
                const mid = middleContainers[i];
                if (!mid || mid.id === "uh-reader-overlay-root" || mid.hasAttribute(ISLAND_BG_ATTR)) continue;
                try {
                    const mRect = mid.getBoundingClientRect();
                    if (mRect.width < 90 || mRect.height < 36) continue;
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

            // Require an actual dark surface signal alongside dark theme attributes to prevent false positives
            if (html) {
                const dataTheme = (html.getAttribute("data-theme") || html.getAttribute("data-color-mode") || html.getAttribute("data-bs-theme") || "").toLowerCase();
                if (dataTheme === "dark" || html.hasAttribute("dark")) {
                    nativeDarkBgScore += 1;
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
    // Inline Style, Light-Island Sweep & Shadow DOM Analyzer
    // -------------------------------------------------------------------------
    const processedShadowRoots = new WeakSet();

    function processShadowRoot(shadowRoot) {
        if (!shadowRoot) return;
        const pal = getThemePalette();
        const extraParts = [];
        try {
            const sheets = shadowRoot.styleSheets || [];
            for (let i = 0; i < sheets.length; i++) {
                const sh = sheets[i];
                if (!sh || (sh.ownerNode && sh.ownerNode.id === "uh-shadow-dark")) continue;
                try {
                    if (sh.cssRules) processCssRuleList(sh.cssRules, extraParts);
                } catch (_e) {}
            }
        } catch (_e) {}
        try {
            const adopted = shadowRoot.adoptedStyleSheets || [];
            for (let i = 0; i < adopted.length; i++) {
                try {
                    if (adopted[i] && adopted[i].cssRules) processCssRuleList(adopted[i].cssRules, extraParts);
                } catch (_e) {}
            }
        } catch (_e) {}

        let shStyle = shadowRoot.getElementById ? shadowRoot.getElementById("uh-shadow-dark") : shadowRoot.querySelector("#uh-shadow-dark");
        if (!shStyle) {
            shStyle = document.createElement("style");
            shStyle.id = "uh-shadow-dark";
            try { shadowRoot.appendChild(shStyle); } catch (_e) {}
        }
        shStyle.textContent = `
            :host { color-scheme: dark !important; }
            * { scrollbar-color: #3f4654 ${pal.bgHex}; }
            input, textarea, select {
                background-color: ${pal.inputHex} !important;
                color: ${pal.fgHex} !important;
                border-color: ${pal.borderHex} !important;
            }
            [data-uh-dk-pseudo-b="1"]::before {
                background-color: ${pal.cardHex} !important;
                background-image: none !important;
            }
            [data-uh-dk-pseudo-a="1"]::after {
                background-color: ${pal.cardHex} !important;
                background-image: none !important;
            }
            ${extraParts.join("\n")}
        `;
        if (!processedShadowRoots.has(shadowRoot)) {
            processedShadowRoots.add(shadowRoot);
            sweepDomLightIslands(shadowRoot);
        }
    }

    function patchElementInlineAndComputed(el) {
        if (!el || el.nodeType !== 1) return;
        if (el.id === "uh-reader-overlay-root" || (el.closest && el.closest("#uh-reader-overlay-root"))) return;

        if (el.shadowRoot) {
            processShadowRoot(el.shadowRoot);
        }

        const tag = el.tagName ? el.tagName.toLowerCase() : "";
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

        // Handle explicit inline styles (style="background:#fff; color:#111")
        if (el.style && el.getAttribute("style")) {
            const st = el.style;
            if (st.backgroundColor && !el.hasAttribute(ISLAND_BG_ATTR)) {
                const p = parseColorToken(st.backgroundColor);
                const remapped = remapRgba(p, "bg");
                if (remapped) {
                    el.setAttribute(ISLAND_BG_ATTR, "1");
                    el.setAttribute("data-uh-orig-inline-bg", el.style.getPropertyValue("background-color") || "");
                    st.setProperty("background-color", remapped, "important");
                }
            }
            if (st.color && !el.hasAttribute(ISLAND_FG_ATTR)) {
                const p = parseColorToken(st.color);
                const remapped = remapRgba(p, "text");
                if (remapped) {
                    el.setAttribute(ISLAND_FG_ATTR, "1");
                    el.setAttribute("data-uh-orig-inline-fg", el.style.getPropertyValue("color") || "");
                    st.setProperty("color", remapped, "important");
                }
            }
            if (st.borderColor && !el.hasAttribute(ISLAND_BD_ATTR)) {
                const p = parseColorToken(st.borderColor);
                const remapped = remapRgba(p, "border");
                if (remapped) {
                    el.setAttribute(ISLAND_BD_ATTR, "1");
                    el.setAttribute("data-uh-orig-inline-bd", el.style.getPropertyValue("border-color") || "");
                    st.setProperty("border-color", remapped, "important");
                }
            }
        }

        // Computed safety net: catch light islands left behind by dynamic JS classes / utility styles
        try {
            const cs = getComputedStyle(el);
            if (!cs) return;

            if (!el.hasAttribute(ISLAND_BG_ATTR)) {
                const bg = parseColorToken(cs.backgroundColor);
                if (bg && bg[3] >= 0.25) {
                    const lum = perceivedLum(bg);
                    const hsl = rgbToHsl(bg[0], bg[1], bg[2]);
                    const isLightIsland = lum >= 0.40;
                    const isAmoledGraySurface = enhanceDark && bg[3] >= 0.45 && lum > 0.008 && lum <= 0.20 && hsl[1] < 0.24;
                    if (isLightIsland || isAmoledGraySurface) {
                        const rect = el.getBoundingClientRect();
                        if ((isLightIsland && rect.width >= 16 && rect.height >= 14) ||
                            (isAmoledGraySurface && rect.width >= 64 && rect.height >= 28)) {
                            const remappedBg = remapRgba(bg, "bg");
                            if (remappedBg) {
                                el.setAttribute(ISLAND_BG_ATTR, "1");
                                el.setAttribute("data-uh-orig-inline-bg", el.style.getPropertyValue("background-color") || "");
                                el.style.setProperty("background-color", remappedBg, "important");
                            }
                        }
                    }
                }
            }

            // Catch CSS linear-gradient white fade-outs!
            if (cs.backgroundImage && cs.backgroundImage.indexOf("gradient") !== -1 && !el.hasAttribute("data-uh-dk-grad")) {
                const remappedGrad = rewriteColorsInValue(cs.backgroundImage, "bg");
                if (remappedGrad) {
                    el.setAttribute("data-uh-dk-grad", "1");
                    el.setAttribute("data-uh-orig-inline-bgi", el.style.getPropertyValue("background-image") || "");
                    el.style.setProperty("background-image", remappedGrad, "important");
                }
            }

            // Neutralize bright pseudo-element backdrops & white fade overlays (::before / ::after)
            if ((tag === "div" || tag === "section" || tag === "article" || tag === "main" || tag === "aside" || tag === "header" || tag === "footer" || tag === "nav" || tag.indexOf("-") !== -1)) {
                if (!el.hasAttribute("data-uh-dk-pseudo-b")) {
                    const psb = getComputedStyle(el, "::before");
                    if (psb && psb.content && psb.content !== "none") {
                        const pb = parseColorToken(psb.backgroundColor);
                        const lightBg = pb && pb[3] >= 0.35 && perceivedLum(pb) >= 0.45;
                        const lightGrad = psb.backgroundImage && psb.backgroundImage.indexOf("gradient") !== -1 && !!rewriteColorsInValue(psb.backgroundImage, "bg");
                        if (lightBg || lightGrad) {
                            el.setAttribute("data-uh-dk-pseudo-b", "1");
                        }
                    }
                }
                if (!el.hasAttribute("data-uh-dk-pseudo-a")) {
                    const psa = getComputedStyle(el, "::after");
                    if (psa && psa.content && psa.content !== "none") {
                        const pa = parseColorToken(psa.backgroundColor);
                        const lightBg = pa && pa[3] >= 0.35 && perceivedLum(pa) >= 0.45;
                        const lightGrad = psa.backgroundImage && psa.backgroundImage.indexOf("gradient") !== -1 && !!rewriteColorsInValue(psa.backgroundImage, "bg");
                        if (lightBg || lightGrad) {
                            el.setAttribute("data-uh-dk-pseudo-a", "1");
                        }
                    }
                }
            }

            if (!el.hasAttribute(ISLAND_FG_ATTR) && tag !== "svg" && tag !== "path") {
                const fg = parseColorToken(cs.color);
                if (fg && fg[3] >= 0.35 && perceivedLum(fg) < 0.32) {
                    const remappedFg = remapRgba(fg, "text");
                    if (remappedFg) {
                        el.setAttribute(ISLAND_FG_ATTR, "1");
                        el.setAttribute("data-uh-orig-inline-fg", el.style.getPropertyValue("color") || "");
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

    const SKIP_SWEEP_TAGS = new Set(["SCRIPT", "STYLE", "LINK", "META", "NOSCRIPT", "HEAD", "TITLE", "BASE", "BR", "WBR", "PARAM", "SOURCE", "TRACK"]);
    let chunkSweepGen = 0;
    let scrollDarkTimer = null;
    let scrollDarkBound = false;

    function sweepDomLightIslands(rootNode) {
        if (!enabled || darkBypassed) return;
        const root = rootNode && (rootNode.getElementsByTagName || rootNode.querySelectorAll) ? rootNode : document.body;
        if (!root) return;

        try {
            if (root === document.body) {
                patchElementInlineAndComputed(document.documentElement);
                patchElementInlineAndComputed(document.body);
            } else if (root.nodeType === 1) {
                patchElementInlineAndComputed(root);
            }
            // getElementsByTagName("*") covers all standard containers AND custom web components (<ytd-*>, <shreddit-*>, etc.)
            const list = root.getElementsByTagName ? root.getElementsByTagName("*") : root.querySelectorAll("*");
            const total = list.length;
            if (total === 0) return;

            const vh = window.innerHeight || 800;
            const deferred = [];
            const immediateBudget = Math.min(total, 650);
            for (let i = 0; i < total; i++) {
                const el = list[i];
                if (!el || SKIP_SWEEP_TAGS.has(el.tagName)) continue;
                if (i < immediateBudget) {
                    patchElementInlineAndComputed(el);
                } else {
                    let nearViewport = false;
                    try {
                        const r = el.getBoundingClientRect();
                        nearViewport = r.bottom >= -200 && r.top <= vh + 450 && r.width > 0;
                    } catch (_e) {}
                    if (nearViewport) {
                        patchElementInlineAndComputed(el);
                    } else {
                        deferred.push(el);
                    }
                }
            }

            // Stream remaining offscreen elements without any 1,400-element cap
            if (deferred.length > 0) {
                const gen = ++chunkSweepGen;
                let cursor = 0;
                const CHUNK = 320;
                const pump = () => {
                    if (!enabled || darkBypassed || gen !== chunkSweepGen) return;
                    const end = Math.min(cursor + CHUNK, deferred.length);
                    for (let k = cursor; k < end; k++) {
                        const el = deferred[k];
                        if (el && el.isConnected) patchElementInlineAndComputed(el);
                    }
                    cursor = end;
                    if (cursor < deferred.length) {
                        setTimeout(pump, 16);
                    }
                };
                setTimeout(pump, 16);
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

    const pendingSweepRoots = new Set();

    function scheduleDomSweep(target) {
        if (!enabled || darkBypassed) return;
        if (target && target !== document.body && target.nodeType === 1) {
            pendingSweepRoots.add(target);
        }
        if (domSweepTimer) return;
        domSweepTimer = setTimeout(() => {
            domSweepTimer = null;
            if (pendingSweepRoots.size > 0 && pendingSweepRoots.size <= 16) {
                const roots = Array.from(pendingSweepRoots);
                pendingSweepRoots.clear();
                for (let i = 0; i < roots.length; i++) {
                    if (roots[i] && roots[i].isConnected) sweepDomLightIslands(roots[i]);
                }
            } else {
                pendingSweepRoots.clear();
                sweepDomLightIslands(document.body);
            }
        }, 16);
    }

    function onDarkScrollSweep() {
        if (!enabled || darkBypassed || scrollDarkTimer) return;
        scrollDarkTimer = setTimeout(() => {
            scrollDarkTimer = null;
            if (!enabled || darkBypassed || !document.body) return;
            sweepDomLightIslands(document.body);
        }, 240);
    }

    function clearAllDarkArtifacts() {
        stopObservers();
        resetElementDarkCacheAttributes();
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
        chunkSweepGen++;
        pendingSweepRoots.clear();
        if (mutationObserver) {
            try { mutationObserver.disconnect(); } catch (_e) {}
            mutationObserver = null;
        }
        if (stylesheetScanTimer) {
            clearTimeout(stylesheetScanTimer);
            stylesheetScanTimer = null;
        }
        if (domSweepTimer) {
            clearTimeout(domSweepTimer);
            domSweepTimer = null;
        }
        if (scrollDarkTimer) {
            clearTimeout(scrollDarkTimer);
            scrollDarkTimer = null;
        }
        if (scrollDarkBound) {
            try { window.removeEventListener("scroll", onDarkScrollSweep, true); } catch (_e) {}
            scrollDarkBound = false;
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
        if (!enabled || darkBypassed || !document.documentElement) return;
        try {
            mutationObserver = new MutationObserver((mutations) => {
                if (!enabled || darkBypassed) return;
                let addedStyles = false;
                let addedDom = false;
                for (let i = 0; i < mutations.length; i++) {
                    const m = mutations[i];
                    if (m.addedNodes && m.addedNodes.length > 0) {
                        for (let j = 0; j < m.addedNodes.length; j++) {
                            const n = m.addedNodes[j];
                            if (n.nodeType !== 1) continue;
                            if (n.id === BASE_STYLE_ID || n.id === RULES_STYLE_ID || n.id === "uh-reader-overlay-root") continue;
                            const t = n.tagName ? n.tagName.toLowerCase() : "";
                            if (t === "style" || t === "link") addedStyles = true;
                            else {
                                addedDom = true;
                                pendingSweepRoots.add(n);
                            }
                        }
                    } else if (m.type === "attributes" && m.target && m.target.nodeType === 1) {
                        addedDom = true;
                        pendingSweepRoots.add(m.target);
                    }
                }
                if (addedStyles) scheduleStylesheetScan();
                if (addedDom) scheduleDomSweep(null);
            });
            mutationObserver.observe(document.documentElement, {
                childList: true,
                subtree: true,
                attributes: true,
                attributeFilter: ["style", "class"]
            });
            window.addEventListener("scroll", onDarkScrollSweep, { passive: true, capture: true });
            scrollDarkBound = true;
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
            // Still harmonize any stray light widgets on dark sites cleanly
            scheduleDomSweep(document.body);
        } else {
            analyzeAllStylesheets();
            sweepDomLightIslands(document.body);
        }
    }

    function resetElementDarkCacheAttributes() {
        try {
            const patched = document.querySelectorAll(`[${ISLAND_BG_ATTR}], [${ISLAND_FG_ATTR}], [${ISLAND_BD_ATTR}], [data-uh-dk-grad], [${SVG_ATTR}], [data-uh-dk-pseudo-b], [data-uh-dk-pseudo-a]`);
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
                el.removeAttribute(ISLAND_BG_ATTR);
                el.removeAttribute(ISLAND_FG_ATTR);
                el.removeAttribute(ISLAND_BD_ATTR);
                el.removeAttribute("data-uh-dk-grad");
                el.removeAttribute(SVG_ATTR);
                el.removeAttribute("data-uh-dk-pseudo-b");
                el.removeAttribute("data-uh-dk-pseudo-a");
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

        if (amoledChanged) {
            resetElementDarkCacheAttributes();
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
