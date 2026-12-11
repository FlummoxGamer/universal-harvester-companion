// -----------------------------------------------------------------------------
// UH Bridge Content Module 2A-2: Dark Engine Native-Dark Detection & Cache
// Detects whether a site natively supports dark mode without ever causing a
// light flash by inspecting metadata, root stylesheets, and visible containers.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const DC = C.darkCss;
    const GLOBAL_CFG_KEY = "__uh_dk_global_v2";
    const ORIGIN_HINT_KEY = "__uh_dk_origin_hint_v2";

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

    function detectNativeDarkWithoutFlash(baseStyleId, rulesStyleId, islandBgAttr) {
        try {
            const hasExplicitDarkOnlyMeta = hasExplicitDarkMeta();
            const prefersDarkActive = !!(window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches);
            const hasDualDarkMeta = prefersDarkActive && hasDualColorSchemeMeta();

            let nativeDarkBgScore = hasDualDarkMeta ? 2 : 0;
            let nativeLightBgScore = 0;
            let nativeLightText = false;

            const html = document.documentElement;
            const body = document.body;
            const mainEl = document.querySelector("main, [role='main'], #app, #root, #__next");

            const rootTargets = [body, html, mainEl].filter(Boolean);
            for (let i = 0; i < rootTargets.length; i++) {
                const el = rootTargets[i];
                const rawBg = el.getAttribute("data-uh-orig-bg");
                if (rawBg) {
                    const p = DC.parseColorToken(rawBg);
                    if (p && p[3] >= 0.35) {
                        const lum = DC.perceivedLum(p);
                        if (lum < 0.24) nativeDarkBgScore++;
                        else if (lum > 0.55) nativeLightBgScore++;
                    }
                }
            }

            const middleContainers = document.querySelectorAll(
                "main, [role='main'], article, #main, #content, .content, .main-content, #page, .page, #app, #root, #__next, [class*='container'], [class*='wrapper'], [class*='content'], [class*='card'], body > *"
            );
            const maxMid = Math.min(middleContainers.length, 60);
            for (let i = 0; i < maxMid; i++) {
                const mid = middleContainers[i];
                if (!mid || mid.id === "uh-reader-overlay-root" || mid.hasAttribute(islandBgAttr)) continue;
                try {
                    const mBg = DC.parseColorToken(getComputedStyle(mid).backgroundColor);
                    if (!mBg || mBg[3] < 0.35 || DC.perceivedLum(mBg) < 0.45) continue;
                    if ((mid.clientWidth || 0) < 90 || (mid.clientHeight || 0) < 36) continue;
                    nativeLightBgScore += 3;
                    break;
                } catch (_e) {}
            }

            const inspectRules = (rules, depth) => {
                if (!rules || depth > 3) return;
                const maxR = Math.min(rules.length, 320);
                for (let rIdx = 0; rIdx < maxR; rIdx++) {
                    const r = rules[rIdx];
                    if (!r) continue;
                    if (r.type === 1 && r.selectorText) {
                        const sel = r.selectorText.trim();
                        const isRootSel = /^(html|body|:root)(\s*,\s*(html|body|:root))*$/i.test(sel);
                        const isMidSel = /^(main|article|#main|#content|\.content|\.main-content|\.page|#page|#app|#root|#__next)$/i.test(sel);
                        if (isRootSel || isMidSel) {
                            const bgc = r.style && (r.style.backgroundColor || r.style.background);
                            const p = DC.parseColorToken(bgc);
                            if (p && p[3] >= 0.35) {
                                const lum = DC.perceivedLum(p);
                                if (isRootSel && lum < 0.24) nativeDarkBgScore += 2;
                                else if (lum > 0.52) nativeLightBgScore += (isMidSel ? 3 : 2);
                            }
                            if (isRootSel) {
                                const col = r.style && r.style.color;
                                const pc = DC.parseColorToken(col);
                                if (pc && pc[3] >= 0.4 && DC.perceivedLum(pc) > 0.65) {
                                    nativeLightText = true;
                                }
                            }
                        }
                    } else if (r.type === 4 && r.conditionText && /prefers-color-scheme\s*:\s*dark/i.test(r.conditionText)) {
                        if (prefersDarkActive && r.cssRules && r.cssRules.length > 0) {
                            nativeDarkBgScore += 2;
                        }
                    } else if (r.cssRules && r.cssRules.length > 0 && r.type !== 4) {
                        inspectRules(r.cssRules, depth + 1);
                    }
                }
            };

            if (document.styleSheets) {
                const maxSheets = Math.min(document.styleSheets.length, 24);
                for (let sIdx = 0; sIdx < maxSheets; sIdx++) {
                    const sheet = document.styleSheets[sIdx];
                    if (!sheet || !sheet.ownerNode) continue;
                    const id = sheet.ownerNode.id || "";
                    if (id === baseStyleId || id === rulesStyleId) continue;
                    try {
                        if (sheet.cssRules) inspectRules(sheet.cssRules, 0);
                    } catch (_e) {}
                }
            }

            if (html) {
                const dataTheme = (html.getAttribute("data-theme") || html.getAttribute("data-color-mode") || html.getAttribute("data-bs-theme") || "").toLowerCase();
                if (dataTheme === "dark" || html.hasAttribute("dark")) {
                    nativeDarkBgScore += 1;
                }
            }

            if (nativeLightBgScore > 0) return false;
            if (hasExplicitDarkOnlyMeta) return true;
            if (nativeDarkBgScore >= 2 && (nativeLightBgScore === 0 || nativeLightText)) return true;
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
        detectNativeDarkWithoutFlash
    };
})(globalThis.__uhCs);
