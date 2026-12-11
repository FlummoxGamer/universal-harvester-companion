// -----------------------------------------------------------------------------
// UH Bridge Content Module 2C: Zero-Filter 120fps Instant Dark & AMOLED Host
// Boots synchronously at document_start from dynamic extension config (zero
// light-mode flash on first visits), keeps Normal Dark 100% hands-off on
// native-dark sites, and drives pure CSSOM remapping with zero CSS filters.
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
    const NATIVE_OK_CLASS = "uh-dark-native-ok";
    const READY_CLASS = "uh-dark-ready";
    const BYPASS_CLASS = "uh-dark-bypass";
    const ISLAND_BG_ATTR = "data-uh-dk-bg";

    let enabled = false;
    let enhanceDark = false;
    let darkBypassed = false;
    let siteMode = "pending"; // "pending" | "native" | "cssom"
    let bootedFromSyncConfig = false;
    let verifyTimers = [];
    let headObserver = null;

    const getState = () => ({ enabled, enhanceDark, darkBypassed, siteMode });

    const sheetManager = C.darkSheets.createDarkSheetManager({
        BASE_STYLE_ID,
        RULES_STYLE_ID,
        LIGHT_RESET_STYLE_ID,
        ACTIVE_CLASS,
        READY_CLASS,
        getState
    });

    function clearVerifyTimers() {
        for (let i = 0; i < verifyTimers.length; i++) clearTimeout(verifyTimers[i]);
        verifyTimers = [];
    }

    function stopHeadObserver() {
        if (headObserver) {
            try { headObserver.disconnect(); } catch (_e) {}
            headObserver = null;
        }
    }

    function attachLinkLoadListener(node) {
        if (!node || node.nodeType !== 1) return;
        const tag = node.tagName;
        if (tag === "LINK" && String(node.rel || "").toLowerCase().includes("stylesheet")) {
            if (!node.__uhDkLoadBound) {
                node.__uhDkLoadBound = true;
                node.addEventListener("load", () => {
                    if (enabled && !darkBypassed) {
                        sheetManager.scheduleFlush();
                    }
                }, { passive: true, once: true });
            }
        }
    }

    function ensureHeadSheetObserver() {
        if (headObserver || !enabled || darkBypassed) return;
        if (siteMode === "native" && !enhanceDark) return;
        const target = document.head || document.documentElement;
        if (!target || typeof MutationObserver !== "function") return;

        // Strictly observes <head> direct children for new <style>/<link> nodes only
        // (zero body subtree watching, zero scroll-frame overhead).
        headObserver = new MutationObserver((mutations) => {
            if (!enabled || darkBypassed) return;
            let sawStyleSheet = false;
            for (let i = 0; i < mutations.length; i++) {
                const added = mutations[i].addedNodes;
                if (!added) continue;
                for (let j = 0; j < added.length; j++) {
                    const n = added[j];
                    if (!n || n.nodeType !== 1) continue;
                    const id = n.id || "";
                    if (id === BASE_STYLE_ID || id === RULES_STYLE_ID || id === LIGHT_RESET_STYLE_ID) continue;
                    const tag = n.tagName;
                    if (tag === "STYLE") {
                        sawStyleSheet = true;
                    } else if (tag === "LINK" && String(n.rel || "").toLowerCase().includes("stylesheet")) {
                        sawStyleSheet = true;
                        attachLinkLoadListener(n);
                    }
                }
            }
            if (sawStyleSheet) {
                sheetManager.scheduleFlush();
            }
        });
        try {
            headObserver.observe(target, { childList: true });
        } catch (_e) {}
    }

    function clearAllDarkArtifacts(applyLightReset) {
        clearVerifyTimers();
        stopHeadObserver();
        LS.cancelLightResetCheck();
        sheetManager.removeStyleElements();
        const html = document.documentElement;
        if (html) {
            html.classList.remove(ACTIVE_CLASS, NATIVE_OK_CLASS);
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
            html.classList.remove(ACTIVE_CLASS);
            html.classList.add(NATIVE_OK_CLASS, READY_CLASS);
            return;
        }
        html.classList.remove(NATIVE_OK_CLASS);
        html.classList.add(ACTIVE_CLASS);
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
            } else if (hint === "cssom") {
                siteMode = "cssom";
            } else {
                // Default immediately to cssom on unknown origins so first paint is already dark
                // while we re-verify as soon as <body> & stylesheets arrive.
                siteMode = "cssom";
            }
            syncHtmlClasses();
            sheetManager.ensureBaseStyle();
            if (siteMode === "cssom" || enhanceDark) {
                sheetManager.analyzeAllStylesheets();
                ensureHeadSheetObserver();
            }
            return;
        }

        const isNative = DD.detectNativeDarkWithoutFlash(BASE_STYLE_ID, RULES_STYLE_ID, ISLAND_BG_ATTR);
        siteMode = isNative ? "native" : "cssom";
        DD.saveOriginHint(isNative);
        syncHtmlClasses();
        sheetManager.ensureBaseStyle();

        if (siteMode === "native" && !enhanceDark) {
            stopHeadObserver();
            return;
        }

        // Bind load listeners to any stylesheet links already in <head>
        try {
            const links = document.querySelectorAll("link[rel~='stylesheet']");
            for (let i = 0; i < links.length; i++) attachLinkLoadListener(links[i]);
        } catch (_e) {}

        sheetManager.analyzeAllStylesheets();
        ensureHeadSheetObserver();
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed) {
        const wasDarkActive = (enabled && !darkBypassed) || bootedFromSyncConfig;
        enabled = isEnabled === true;
        enhanceDark = isEnhanceDark === true;
        darkBypassed = isBypassed === true;

        DD.saveBootDarkConfig(enabled, enhanceDark, darkBypassed);

        if (!enabled || darkBypassed) {
            bootedFromSyncConfig = false;
            clearAllDarkArtifacts(wasDarkActive);
            if (wasDarkActive) {
                LS.scheduleUniversalLightVerifyAndReload(() => enabled && !darkBypassed, () => DD.hasExplicitDarkMeta());
            }
            return;
        }

        LS.cancelLightResetCheck();
        sheetManager.removeLightResetStyle();
        evaluateAndApply();

        clearVerifyTimers();
        verifyTimers = [
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body) evaluateAndApply();
            }, 140),
            setTimeout(() => {
                if (enabled && !darkBypassed && document.body && (siteMode !== "native" || enhanceDark)) {
                    sheetManager.analyzeAllStylesheets();
                }
            }, 600)
        ];
    }

    // Hook for bg_privacy_sync.js synchronous document_start injector if it executes after us.
    globalThis.__uhDarkOnDynamicBoot = function (cfg) {
        if (!cfg || typeof cfg !== "object") return;
        const wantEnabled = cfg.forceDarkWeb === true;
        const wantEnhance = cfg.enhanceDark === true;
        const wantBypassed = cfg.darkBypassed === true;
        if (!bootedFromSyncConfig || enabled !== wantEnabled || enhanceDark !== wantEnhance || darkBypassed !== wantBypassed) {
            bootedFromSyncConfig = wantEnabled && !wantBypassed;
            applySmartDarkMode(wantEnabled, wantEnhance, wantBypassed);
        }
    };

    // Instant Frame-0 synchronous boot from dynamic runtime config or origin cache.
    try {
        const bootCfg = DD.readBootDarkConfig();
        if (bootCfg && bootCfg.forceDarkWeb === true && bootCfg.darkBypassed !== true) {
            bootedFromSyncConfig = true;
            enabled = true;
            enhanceDark = bootCfg.enhanceDark === true;
            darkBypassed = false;
            evaluateAndApply();
        } else if (bootCfg && bootCfg.darkBypassed === true) {
            darkBypassed = true;
            if (document.documentElement) {
                document.documentElement.classList.add(BYPASS_CLASS, READY_CLASS);
            }
        }
    } catch (_e) {}

    if (!bootedFromSyncConfig && !darkBypassed && api && api.storage && api.storage.local && api.storage.local.get) {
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
