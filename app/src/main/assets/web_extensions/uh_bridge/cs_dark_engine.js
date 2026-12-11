// -----------------------------------------------------------------------------
// UH Bridge Content Module 2C: Two-Tier Zero-Jank Dark Engine Host
// Tier 1: 100% hands-off native dark for search engines & dark-capable sites
//         (plus pure-CSS #000000 canvas only when AMOLED is active).
// Tier 2: Automatic Frame-0 GPU-composited filter inversion for light-only
//         legacy websites with ZERO DOM walking, ZERO MutationObserver thrash,
//         and ZERO scroll lag.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss || !C.darkDetect || !C.darkSheets || !C.darkLightSync) return;

    const api = C.api;
    const DD = C.darkDetect;
    const LS = C.darkLightSync;

    const BASE_STYLE_ID = "uh-dyn-dark-base";
    const RULES_STYLE_ID = "uh-dyn-dark-rules";
    const LIGHT_RESET_STYLE_ID = "uh-dark-light-reset";
    const ACTIVE_CLASS = "uh-dark-dyn";
    const GPU_CLASS = "uh-dark-gpu";
    const READY_CLASS = "uh-dark-ready";
    const BYPASS_CLASS = "uh-dark-bypass";
    const ISLAND_BG_ATTR = "data-uh-dk-bg";

    let enabled = false;
    let enhanceDark = false;
    let darkBypassed = false;
    let siteMode = "pending"; // "pending" | "native" | "gpu"
    let bootedFromLocalCache = false;
    let verifyTimers = [];

    const getState = () => ({ enabled, enhanceDark, darkBypassed, siteMode });

    const sheetManager = C.darkSheets.createDarkSheetManager({
        BASE_STYLE_ID,
        RULES_STYLE_ID,
        LIGHT_RESET_STYLE_ID,
        ACTIVE_CLASS,
        GPU_CLASS,
        READY_CLASS,
        getState
    });

    function clearVerifyTimers() {
        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [];
    }

    function clearAllDarkArtifacts(applyLightReset) {
        clearVerifyTimers();
        LS.cancelLightResetCheck();
        sheetManager.removeStyleElements();
        const html = document.documentElement;
        if (html) {
            html.classList.remove(ACTIVE_CLASS, GPU_CLASS);
            html.classList.add(READY_CLASS, BYPASS_CLASS);
            if (applyLightReset) {
                html.style.setProperty("color-scheme", "light");
                sheetManager.ensureLightResetStyle();
            }
        }
    }

    function syncHtmlClasses() {
        const html = document.documentElement;
        if (!html) return;
        html.classList.remove(BYPASS_CLASS);
        if (siteMode === "native" && !enhanceDark) {
            html.classList.remove(ACTIVE_CLASS, GPU_CLASS);
            html.classList.add(READY_CLASS);
            return;
        }
        html.classList.add(ACTIVE_CLASS);
        if (siteMode === "gpu" && C.isTopFrame) {
            html.classList.add(GPU_CLASS);
        } else {
            html.classList.remove(GPU_CLASS);
        }
        if (siteMode !== "pending") {
            html.classList.add(READY_CLASS);
        }
    }

    function evaluateAndApply() {
        const html = document.documentElement;
        if (!html) return;

        if (!enabled || darkBypassed) {
            clearAllDarkArtifacts(false);
            return;
        }

        sheetManager.removeLightResetStyle();
        if (html.style.getPropertyValue("color-scheme") === "light") {
            html.style.removeProperty("color-scheme");
        }

        if (!document.body) {
            const hint = DD.readOriginHint();
            if (hint === "native" || DD.hasExplicitDarkMeta() || DD.hasDualColorSchemeMeta()) {
                siteMode = "native";
            } else if (hint === "gpu") {
                siteMode = "gpu";
            } else {
                siteMode = "pending";
            }
            syncHtmlClasses();
            sheetManager.ensureBaseStyle(true);
            return;
        }

        const isNative = DD.detectNativeDarkWithoutFlash(BASE_STYLE_ID, RULES_STYLE_ID, ISLAND_BG_ATTR);
        siteMode = isNative ? "native" : "gpu";
        DD.saveOriginHint(isNative);
        syncHtmlClasses();
        sheetManager.ensureBaseStyle(false);
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed) {
        const wasDarkActive = (enabled && !darkBypassed) || bootedFromLocalCache;
        enabled = isEnabled === true;
        enhanceDark = isEnhanceDark === true;
        darkBypassed = isBypassed === true;

        DD.saveBootDarkConfig(enabled, enhanceDark, darkBypassed);

        if (!enabled || darkBypassed) {
            bootedFromLocalCache = false;
            clearAllDarkArtifacts(wasDarkActive);
            if (wasDarkActive) {
                LS.scheduleUniversalLightVerifyAndReload(() => enabled && !darkBypassed, () => DD.hasExplicitDarkMeta());
            }
            return;
        }

        LS.cancelLightResetCheck();
        sheetManager.removeLightResetStyle();
        evaluateAndApply();

        // Single deferred verification for slow external stylesheets (zero ongoing polling/observers).
        clearVerifyTimers();
        verifyTimers = [
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body) evaluateAndApply();
            }, 180)
        ];
    }

    // Fast synchronous boot from cached preference so light-only sites render dark at Frame 0
    // while native-dark origins stay completely untouched.
    try {
        const bootCfg = DD.readBootDarkConfig();
        if (bootCfg && bootCfg.forceDarkWeb === true && bootCfg.darkBypassed !== true) {
            bootedFromLocalCache = true;
            enabled = true;
            enhanceDark = bootCfg.enhanceDark === true;
            darkBypassed = false;
            evaluateAndApply();
        }
    } catch (_e) {}

    if (!bootedFromLocalCache && api && api.storage && api.storage.local && api.storage.local.get) {
        try {
            api.storage.local.get("__uh_dk_ext_cfg").then((res) => {
                if (enabled || darkBypassed) return;
                const cfg = res && res.__uh_dk_ext_cfg;
                if (!cfg || cfg.forceDarkWeb !== true) {
                    if (document.documentElement) document.documentElement.classList.add(READY_CLASS);
                    return;
                }
                if (LS.isHostInBypassList(cfg.darkBypassHosts)) {
                    darkBypassed = true;
                    if (document.documentElement) {
                        document.documentElement.classList.add(BYPASS_CLASS, READY_CLASS);
                    }
                    return;
                }
                applySmartDarkMode(true, cfg.enhanceDark === true, false);
            }).catch(() => {});
        } catch (_e) {}
    }

    LS.bindVisibilitySync(getState, applySmartDarkMode);

    document.addEventListener("DOMContentLoaded", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
        } else if (document.documentElement) {
            document.documentElement.classList.add(READY_CLASS);
        }
    });

    window.addEventListener("load", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
        } else if (document.documentElement) {
            document.documentElement.classList.add(READY_CLASS);
        }
    });

    window.addEventListener("pageshow", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
        }
    });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
