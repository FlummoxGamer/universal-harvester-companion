// -----------------------------------------------------------------------------
// UH Bridge Content Module 2D: Universal Dark->Light Sync & Tab Visibility Sync
// Handles all open websites (Wikipedia, Search Results, webapps) when switching
// Dark Mode -> Light Mode, and auto-syncs background tabs when focused/visible.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const api = C.api;
    const DC = C.darkCss;
    const LIGHT_RELOAD_GUARD_KEY = "__uh_dk_light_reload_ts";
    let lightResetCheckTimer = null;
    let pendingLightVerify = false;

    function isElementRenderedDark(el) {
        if (!el) return false;
        try {
            const bg = getComputedStyle(el).backgroundColor;
            const p = DC.parseColorToken(bg);
            return Boolean(p && p[3] >= 0.35 && DC.perceivedLum(p) < 0.42);
        } catch (_e) {
            return false;
        }
    }

    function hasSiteDarkThemeClass(html, body) {
        const check = (el, isHtml) => {
            if (!el) return false;
            const cls = (el.className && typeof el.className === "string") ? el.className : "";
            if (/\bskin-theme-clientpref-night\b/i.test(cls)) return true;
            if (/\b(?:theme-dark|dark-theme|dark-mode|night-mode)\b/i.test(cls)) return true;
            if (isHtml && /\bdark\b/i.test(cls)) return true;
            if (el.hasAttribute("dark")) return true;
            const themeAttr = (el.getAttribute("data-theme") || el.getAttribute("data-bs-theme") ||
                el.getAttribute("data-color-mode") || el.getAttribute("data-color-scheme") || "").toLowerCase();
            return themeAttr === "dark" || themeAttr === "night" || themeAttr === "dim";
        };
        return check(html, true) || check(body, false);
    }

    function cancelLightResetCheck() {
        pendingLightVerify = false;
        if (lightResetCheckTimer) {
            clearTimeout(lightResetCheckTimer);
            lightResetCheckTimer = null;
        }
    }

    function performUniversalLightVerify(isDarkActiveFn, hasExplicitDarkMetaFn) {
        if (isDarkActiveFn()) return;
        if (document.visibilityState === "hidden") {
            pendingLightVerify = true;
            return;
        }
        pendingLightVerify = false;
        const html = document.documentElement;
        const body = document.body;
        const primaryMain = document.querySelector(
            "#rcnt, #center_col, #search, #results, #search-results, .main-column, #b_results, #links, .results, #content, #bodyContent, main, [role='main']"
        );
        const stillDark = isElementRenderedDark(html) ||
            isElementRenderedDark(body) ||
            isElementRenderedDark(primaryMain) ||
            hasSiteDarkThemeClass(html, body) ||
            (hasExplicitDarkMetaFn && hasExplicitDarkMetaFn());

        if (!stillDark) return;
        try {
            const prevTs = Number(sessionStorage.getItem(LIGHT_RELOAD_GUARD_KEY) || "0");
            const now = Date.now();
            if (now - prevTs < 3000) return;
            sessionStorage.setItem(LIGHT_RELOAD_GUARD_KEY, String(now));
        } catch (_e) {}
        try {
            window.location.reload();
        } catch (_e) {}
    }

    function scheduleUniversalLightVerifyAndReload(isDarkActiveFn, hasExplicitDarkMetaFn) {
        if (!C.isTopFrame) return;
        cancelLightResetCheck();
        if (document.visibilityState === "hidden") {
            pendingLightVerify = true;
            return;
        }
        lightResetCheckTimer = setTimeout(() => {
            lightResetCheckTimer = null;
            performUniversalLightVerify(isDarkActiveFn, hasExplicitDarkMetaFn);
        }, 160);
    }

    function isHostInBypassList(bypassList) {
        if (!Array.isArray(bypassList) || bypassList.length === 0) return false;
        const curHost = (window.location.hostname || "").toLowerCase().replace(/^www\./, "");
        return bypassList.some((h) => {
            const norm = String(h || "").toLowerCase().replace(/^www\./, "");
            return norm && (curHost === norm || curHost.endsWith("." + norm));
        });
    }

    function bindVisibilitySync(getStateFn, applySmartDarkModeFn) {
        if (window.__uhDarkVisBound) return;
        window.__uhDarkVisBound = true;
        const syncFromStorage = () => {
            if (document.visibilityState === "hidden") return;
            if (!api || !api.storage || !api.storage.local || !api.storage.local.get) return;
            api.storage.local.get("__uh_dk_ext_cfg").then((res) => {
                const cfg = res && res.__uh_dk_ext_cfg;
                if (!cfg) return;
                const wantEnabled = cfg.forceDarkWeb === true;
                const wantEnhance = cfg.enhanceDark === true;
                const wantBypassed = isHostInBypassList(cfg.darkBypassHosts);
                const cur = getStateFn();
                if (cur.enabled !== wantEnabled || cur.enhanceDark !== wantEnhance || cur.darkBypassed !== wantBypassed) {
                    applySmartDarkModeFn(wantEnabled, wantEnhance, wantBypassed);
                } else if (pendingLightVerify && (!wantEnabled || wantBypassed)) {
                    performUniversalLightVerify(
                        () => {
                            const s = getStateFn();
                            return s.enabled && !s.darkBypassed;
                        },
                        () => C.darkDetect && C.darkDetect.hasExplicitDarkMeta()
                    );
                }
            }).catch(() => {});
        };
        document.addEventListener("visibilitychange", syncFromStorage);
        window.addEventListener("focus", syncFromStorage);
    }

    C.darkLightSync = {
        cancelLightResetCheck,
        scheduleUniversalLightVerifyAndReload,
        isHostInBypassList,
        bindVisibilitySync
    };
})(globalThis.__uhCs);
