// -----------------------------------------------------------------------------
// UH Bridge Content Module 2A-2: Dark Engine Native-Dark Detection & Cache
// Reads synchronous document_start runtime boot config first (zero delay on
// first-time visits), measures unmodified native page luminance via a flash-free
// synchronous probe class, and caches per-origin hints.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const DC = C.darkCss;
    const GLOBAL_CFG_KEY = "__uh_dk_global_v3";
    const ORIGIN_HINT_KEY = "__uh_dk_origin_hint_v4";
    const PROBE_CLASS = "uh-dark-probe";

    function readBootDarkConfig() {
        try {
            const dyn = globalThis.__uhDarkBoot;
            if (dyn && typeof dyn === "object" && typeof dyn.forceDarkWeb === "boolean") {
                return dyn;
            }
        } catch (_e) {}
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
            localStorage.setItem(ORIGIN_HINT_KEY, isNative ? "native" : "cssom");
        } catch (_e) {}
    }

    function readOriginHint() {
        try {
            const v = localStorage.getItem(ORIGIN_HINT_KEY);
            if (v === "native" || v === "cssom") return v;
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
        const html = document.documentElement;
        const body = document.body;
        if (!html || !body) return false;

        const baseStyle = document.getElementById(baseStyleId);
        const rulesStyle = document.getElementById(rulesStyleId);
        const prevBaseDisabled = baseStyle && baseStyle.sheet ? baseStyle.sheet.disabled : false;
        const prevRulesDisabled = rulesStyle && rulesStyle.sheet ? rulesStyle.sheet.disabled : false;

        // Synchronously neutralize our injected prepaint/base/rules CSS within this single
        // JS turn (before paint) so computed luminance reflects the site's genuine native theme.
        html.classList.add(PROBE_CLASS);
        if (baseStyle && baseStyle.sheet) baseStyle.sheet.disabled = true;
        if (rulesStyle && rulesStyle.sheet) rulesStyle.sheet.disabled = true;

        try {
            const prefersDarkActive = !!(window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches);
            const hasExplicitDarkOnlyMeta = hasExplicitDarkMeta();
            const hasDualDarkMeta = prefersDarkActive && hasDualColorSchemeMeta();
            const hasMarker = hasDarkThemeMarker(html, true) || hasDarkThemeMarker(body, false);

            let cssColorSchemeDark = false;
            try {
                if (prefersDarkActive) {
                    const bcs = (getComputedStyle(body).colorScheme || "").toLowerCase();
                    const hcs = (getComputedStyle(html).colorScheme || "").toLowerCase();
                    if (/\bdark\b/.test(bcs) || /\bdark\b/.test(hcs)) cssColorSchemeDark = true;
                }
            } catch (_e) {}

            const htmlLum = readOpaqueBgLum(html);
            const bodyLum = readOpaqueBgLum(body);
            const effectiveRootLum = bodyLum >= 0 ? bodyLum : htmlLum;
            const rootIsDark = effectiveRootLum >= 0 && effectiveRootLum < 0.32;
            const rootIsLight = effectiveRootLum >= 0 && effectiveRootLum > 0.62;

            let bodyHasLightText = false;
            try {
                const tc = DC.parseColorToken(getComputedStyle(body).color);
                if (tc && tc[3] >= 0.4 && DC.perceivedLum(tc) > 0.62) {
                    bodyHasLightText = true;
                }
            } catch (_e) {}

            // Sample actual rendered viewport center points (skipping top navbar/banner) so a
            // light page with a dark header or unused prefers-color-scheme rule (e.g. xe.com)
            // is never misclassified as native dark.
            let vpDarkCount = 0;
            let vpLightCount = 0;
            try {
                const vw = window.innerWidth || 0;
                const vh = window.innerHeight || 0;
                if (vw > 40 && vh > 120 && typeof document.elementsFromPoint === "function") {
                    const yFracs = [0.22, 0.38, 0.54, 0.70, 0.84];
                    const sx = Math.round(vw * 0.5);
                    for (let yi = 0; yi < yFracs.length; yi++) {
                        const sy = Math.round(vh * yFracs[yi]);
                        const stack = document.elementsFromPoint(sx, sy);
                        if (!stack) continue;
                        for (let si = 0; si < stack.length; si++) {
                            const node = stack[si];
                            if (!node || node.nodeType !== 1) continue;
                            if (node.id === "uh-reader-overlay-root") continue;
                            if (islandBgAttr && node.hasAttribute(islandBgAttr)) continue;
                            const lum = readOpaqueBgLum(node);
                            if (lum >= 0) {
                                if (lum < 0.30) vpDarkCount++;
                                else if (lum > 0.56) vpLightCount++;
                                break;
                            }
                        }
                    }
                }
            } catch (_e) {}

            const viewportIsMostlyLight = vpLightCount >= 2 && vpLightCount > vpDarkCount;
            const viewportIsMostlyDark = vpDarkCount >= 2 && vpDarkCount > vpLightCount;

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
                else if (lum > 0.60) lightContainerCount++;
            }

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

            // Hard veto: if the actual visible page canvas is predominantly light, it is NOT native dark.
            if (viewportIsMostlyLight) {
                return false;
            }
            if (rootIsDark && (viewportIsMostlyDark || lightContainerCount < 2 || darkContainerCount >= lightContainerCount)) {
                return true;
            }
            if ((hasExplicitDarkOnlyMeta || hasMarker) && !rootIsLight && vpLightCount <= vpDarkCount && lightContainerCount <= darkContainerCount + 1) {
                return true;
            }
            if ((hasDualDarkMeta || cssColorSchemeDark || hasPrefersDarkMedia) && !rootIsLight && vpLightCount === 0) {
                if (viewportIsMostlyDark || sheetDarkRoot || (bodyHasLightText && lightContainerCount === 0 && (darkContainerCount >= 2 || effectiveRootLum < 0))) {
                    return true;
                }
            }
            if (!rootIsLight && viewportIsMostlyDark && darkContainerCount >= 2 && darkContainerCount > lightContainerCount && bodyHasLightText) {
                return true;
            }
            return false;
        } catch (_e) {
            return false;
        } finally {
            if (baseStyle && baseStyle.sheet) baseStyle.sheet.disabled = prevBaseDisabled;
            if (rulesStyle && rulesStyle.sheet) rulesStyle.sheet.disabled = prevRulesDisabled;
            html.classList.remove(PROBE_CLASS);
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
