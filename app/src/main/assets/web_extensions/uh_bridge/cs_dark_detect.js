// -----------------------------------------------------------------------------
// UH Bridge Content Module 2A-2: Dark Engine Native-Dark Detection & Cache
// Accurately distinguishes native-dark sites and search engines from light-only
// legacy sites without false-failing on individual light cards, thumbnails, or
// badges, and caches origin hints for Frame-0 GPU dark-mode startup.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const DC = C.darkCss;
    const GLOBAL_CFG_KEY = "__uh_dk_global_v3";
    const ORIGIN_HINT_KEY = "__uh_dk_origin_hint_v3";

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

    function saveBootDarkConfig(enabled, enhanceDark, darkBypassed) {
        try {
            localStorage.setItem(GLOBAL_CFG_KEY, JSON.stringify({
                forceDarkWeb: enabled === true,
                enhanceDark: enhanceDark === true,
                darkBypassed: darkBypassed === true
            }));
        } catch (_e) {}
    }

    function saveOriginHint(isNative) {
        try {
            localStorage.setItem(ORIGIN_HINT_KEY, isNative ? "native" : "gpu");
        } catch (_e) {}
    }

    function readOriginHint() {
        try {
            const v = localStorage.getItem(ORIGIN_HINT_KEY);
            if (v === "native" || v === "gpu") return v;
            return "pending";
        } catch (_e) {
            return "pending";
        }
    }

    function hasExplicitDarkMeta() {
        try {
            const metas = document.querySelectorAll("meta[name='color-scheme'], meta[name='supported-color-schemes']");
            for (let i = 0; i < metas.length; i++) {
                const c = (metas[i].getAttribute("content") || "").toLowerCase().trim();
                if (c === "dark" || c === "only dark") return true;
            }
        } catch (_e) {}
        return false;
    }

    function hasDualColorSchemeMeta() {
        try {
            const metas = document.querySelectorAll("meta[name='color-scheme'], meta[name='supported-color-schemes']");
            for (let i = 0; i < metas.length; i++) {
                const c = (metas[i].getAttribute("content") || "").toLowerCase().trim();
                if (/\bdark\b/.test(c)) return true;
            }
        } catch (_e) {}
        return false;
    }

    function hasDarkThemeMarker(el, isHtml) {
        if (!el) return false;
        if (el.hasAttribute("dark")) return true;
        const themeAttr = (
            el.getAttribute("data-theme") ||
            el.getAttribute("data-color-mode") ||
            el.getAttribute("data-bs-theme") ||
            el.getAttribute("data-color-scheme") ||
            ""
        ).toLowerCase().trim();
        if (themeAttr === "dark" || themeAttr === "night" || themeAttr === "dim" || themeAttr === "black") {
            return true;
        }
        const cls = typeof el.className === "string" ? el.className : "";
        if (!cls) return false;
        if (/\b(?:theme-dark|dark-theme|dark-mode|night-mode|skin-theme-clientpref-night)\b/i.test(cls)) return true;
        if (isHtml && /\bdark\b/i.test(cls)) return true;
        return false;
    }

    function readOpaqueBgLum(el) {
        if (!el) return -1;
        try {
            const p = DC.parseColorToken(getComputedStyle(el).backgroundColor);
            if (!p || p[3] < 0.35) return -1;
            return DC.perceivedLum(p);
        } catch (_e) {
            return -1;
        }
    }

    function detectNativeDarkWithoutFlash(baseStyleId, rulesStyleId, islandBgAttr) {
        try {
            const html = document.documentElement;
            const body = document.body;
            const prefersDarkActive = !!(window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches);
            const hasExplicitDarkOnlyMeta = hasExplicitDarkMeta();
            const hasDualDarkMeta = prefersDarkActive && hasDualColorSchemeMeta();
            const hasMarker = hasDarkThemeMarker(html, true) || hasDarkThemeMarker(body, false);

            // Check native computed CSS color-scheme without touching our own style rules.
            let cssColorSchemeDark = false;
            try {
                if (prefersDarkActive && body) {
                    const bcs = (getComputedStyle(body).colorScheme || "").toLowerCase();
                    if (/\bdark\b/.test(bcs)) cssColorSchemeDark = true;
                }
            } catch (_e) {}

            // Inspect body background luminance directly (GPU filter on html does NOT alter computed colors).
            const bodyLum = readOpaqueBgLum(body);
            const bodyIsDark = bodyLum >= 0 && bodyLum < 0.32;
            const bodyIsLight = bodyLum >= 0 && bodyLum > 0.62;

            // Check computed body text luminance: light text on transparent/dark body confirms native dark.
            let bodyHasLightText = false;
            try {
                if (body) {
                    const tc = DC.parseColorToken(getComputedStyle(body).color);
                    if (tc && tc[3] >= 0.4 && DC.perceivedLum(tc) > 0.62) {
                        bodyHasLightText = true;
                    }
                }
            } catch (_e) {}

            // Sample primary structural layout containers using majority voting rather than
            // single-element veto (prevents a single white thumbnail/ad/card on search results
            // from falsely classifying a native-dark search engine as light-only).
            let darkContainerCount = 0;
            let lightContainerCount = 0;
            const landmarks = document.querySelectorAll(
                "main, [role='main'], article, #main, #rcnt, #center_col, #search, #rso, #b_results, #content, #app, #root, #__next, body > div, body > section"
            );
            const maxSample = Math.min(landmarks.length, 24);
            for (let i = 0; i < maxSample; i++) {
                const el = landmarks[i];
                if (!el || el.id === "uh-reader-overlay-root" || (islandBgAttr && el.hasAttribute(islandBgAttr))) continue;
                const lum = readOpaqueBgLum(el);
                if (lum < 0) continue;
                if (lum < 0.32) darkContainerCount++;
                else if (lum > 0.62) lightContainerCount++;
            }

            // Inspect accessible author stylesheets for dark root rules or prefers-color-scheme: dark media blocks.
            let hasPrefersDarkMedia = false;
            let sheetDarkRoot = false;
            let sheetLightRoot = false;
            const inspectRules = (rules, depth) => {
                if (!rules || depth > 2) return;
                const maxR = Math.min(rules.length, 200);
                for (let rIdx = 0; rIdx < maxR; rIdx++) {
                    const r = rules[rIdx];
                    if (!r) continue;
                    if (r.type === 1 && r.selectorText) {
                        const sel = r.selectorText.trim();
                        if (/^(html|body|:root)(\s*,\s*(html|body|:root))*$/i.test(sel)) {
                            const bgc = r.style && (r.style.backgroundColor || r.style.background);
                            const p = DC.parseColorToken(bgc);
                            if (p && p[3] >= 0.35) {
                                const lum = DC.perceivedLum(p);
                                if (lum < 0.30) sheetDarkRoot = true;
                                else if (lum > 0.62) sheetLightRoot = true;
                            }
                        }
                    } else if (r.type === 4 && r.conditionText && /prefers-color-scheme\s*:\s*dark/i.test(r.conditionText)) {
                        if (prefersDarkActive && r.cssRules && r.cssRules.length > 0) {
                            hasPrefersDarkMedia = true;
                        }
                    } else if (r.cssRules && r.cssRules.length > 0 && r.type !== 4) {
                        inspectRules(r.cssRules, depth + 1);
                    }
                }
            };

            if (document.styleSheets) {
                const maxSheets = Math.min(document.styleSheets.length, 16);
                for (let sIdx = 0; sIdx < maxSheets; sIdx++) {
                    const sheet = document.styleSheets[sIdx];
                    if (!sheet || !sheet.ownerNode) continue;
                    const id = sheet.ownerNode.id || "";
                    if (id === baseStyleId || id === rulesStyleId || id === "__uh_shield_cosmetic") continue;
                    try {
                        if (sheet.cssRules) inspectRules(sheet.cssRules, 0);
                    } catch (_e) {}
                }
            }

            // Decision tree:
            // 1. Body itself is natively dark and primary containers are not overwhelmingly light.
            if (bodyIsDark && (lightContainerCount < 3 || darkContainerCount >= lightContainerCount)) {
                return true;
            }
            // 2. Explicit dark-only meta or dark theme class/attribute, unless page is clearly rendered light.
            if ((hasExplicitDarkOnlyMeta || hasMarker) && !bodyIsLight && lightContainerCount <= darkContainerCount + 1) {
                return true;
            }
            // 3. Site declares dual light/dark color-scheme or dark media rules AND body isn't bright white.
            if ((hasDualDarkMeta || cssColorSchemeDark || hasPrefersDarkMedia) && !bodyIsLight) {
                if (darkContainerCount > 0 || bodyHasLightText || sheetDarkRoot || (!sheetLightRoot && lightContainerCount === 0)) {
                    return true;
                }
            }
            // 4. Transparent body with dark primary containers and light foreground text (common in dark SPAs).
            if (!bodyIsLight && darkContainerCount >= 2 && darkContainerCount > lightContainerCount && bodyHasLightText) {
                return true;
            }
            return false;
        } catch (_e) {
            return false;
        }
    }

    C.darkDetect = {
        readBootDarkConfig,
        saveBootDarkConfig,
        saveOriginHint,
        readOriginHint,
        hasExplicitDarkMeta,
        hasDualColorSchemeMeta,
        detectNativeDarkWithoutFlash
    };
})(globalThis.__uhCs);
