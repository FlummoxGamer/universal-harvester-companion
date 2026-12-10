// -----------------------------------------------------------------------------
// UH Bridge Content Module 0: Unified Synchronous document_start Guard Host
// Partitions every frame & third-party iframe by top-level tab eTLD+1 and
// installs all modular anti-fingerprinting guards synchronously in page world,
// with automatic zero-duplication Xray fallback whenever strict CSP blocks inline scripts.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    const ns = root.__uhFpSync || {};

    function __uhSyncPageGuard(
        bootCfg,
        isCaptchaFrame,
        createPageUtils,
        selectWebGlProfile,
        installGraphicsGuard,
        installSensorsGuard,
        installWorkersGuard,
        installSurfaceGuard,
        installAudioAndFontGuard,
        installFontsGuard,
        installPluginsMediaGuard,
        installIntlLocaleGuard,
        installWebRtcGeoGuard,
        installPopupGuard
    ) {
        const API_KEY = Symbol.for("uh.page.internal.api");
        const S = window[API_KEY] || (window[API_KEY] = {});
        if (S.syncArmed) return;
        S.syncArmed = true;
        S.isVerificationChallengePage = isCaptchaFrame;

        const cfg = bootCfg || {};
        const isChallenge = isCaptchaFrame();

        const utils = createPageUtils(window, false);

        // Top-level eTLD+1 partitioning across main frame, nested iframes & cross-origin embeds
        const resolveTopOriginBase = (inputCfg) => {
            if (inputCfg && inputCfg.topOriginBase) {
                return String(inputCfg.topOriginBase).toLowerCase();
            }
            if (inputCfg && inputCfg.topHost) {
                return utils.getRegistrableBase(inputCfg.topHost);
            }
            try {
                if (window.top && window.top.location && window.top.location.hostname) {
                    return utils.getRegistrableBase(window.top.location.hostname);
                }
            } catch (_e) {}
            try {
                if (document.referrer) {
                    const refHost = new URL(document.referrer).hostname;
                    if (refHost) return utils.getRegistrableBase(refHost);
                }
            } catch (_e) {}
            return utils.getRegistrableBase(window.location.hostname || "local");
        };

        const computeSeed = (sessionKey, originBase) =>
            utils.fnv1a(`${String(sessionKey || "uh_session")}|${String(originBase || "local")}`);

        const originBase = resolveTopOriginBase(cfg);
        const sessionKey = cfg.fpSessionSalt || "uh_session";
        const fpState = {
            originBase,
            sessionKey,
            seed: computeSeed(sessionKey, originBase),
            disabled: cfg.paused === true || cfg.antiFingerprint === false
        };
        S.fpState = fpState;

        const patchTargetWindow = (targetWin) => {
            if (!targetWin) return;
            try {
                const targetS = targetWin[API_KEY] || (targetWin[API_KEY] = {});
                if (targetS.fpHardened) return;
                targetS.fpHardened = true;
                const targetUtils = targetWin === window ? utils : createPageUtils(targetWin, false);
                if (!isChallenge) {
                    installGraphicsGuard(fpState, targetUtils, selectWebGlProfile);
                }
                installSensorsGuard(fpState, targetUtils);
                installWorkersGuard(fpState, targetUtils, selectWebGlProfile);
                installSurfaceGuard(fpState, targetUtils);
                if (!isChallenge) {
                    installAudioAndFontGuard(fpState, targetUtils);
                    installFontsGuard(fpState, targetUtils);
                }
                installPluginsMediaGuard(fpState, targetUtils);
                installIntlLocaleGuard(fpState, targetUtils);
                installWebRtcGeoGuard(fpState, targetUtils);
            } catch (_e) {}
        };

        if (!fpState.disabled && !S.fpHardened) {
            patchTargetWindow(window);

            try {
                const cwDesc = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, "contentWindow");
                if (cwDesc && typeof cwDesc.get === "function") {
                    const origCw = cwDesc.get;
                    utils.defineProtoGetter(HTMLIFrameElement.prototype, "contentWindow", function () {
                        const cw = origCw.call(this);
                        if (cw && !fpState.disabled) {
                            try { patchTargetWindow(cw); } catch (_e) {}
                        }
                        return cw;
                    });
                }
                const cdDesc = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, "contentDocument");
                if (cdDesc && typeof cdDesc.get === "function") {
                    const origCd = cdDesc.get;
                    utils.defineProtoGetter(HTMLIFrameElement.prototype, "contentDocument", function () {
                        const cd = origCd.call(this);
                        if (cd && cd.defaultView && !fpState.disabled) {
                            try { patchTargetWindow(cd.defaultView); } catch (_e) {}
                        }
                        return cd;
                    });
                }
            } catch (_e) {}
        }

        document.addEventListener("UH_FP_LIVE_UPDATE", (ev) => {
            try {
                const d = ev && ev.detail;
                if (!d || typeof d !== "object") return;
                if (d.paused === true || d.antiFingerprint === false) {
                    fpState.disabled = true;
                } else {
                    fpState.disabled = false;
                    let seedChanged = false;
                    if (d.fpSessionSalt && d.fpSessionSalt !== fpState.sessionKey) {
                        fpState.sessionKey = d.fpSessionSalt;
                        seedChanged = true;
                    }
                    const nextBase = d.topOriginBase
                        ? String(d.topOriginBase).toLowerCase()
                        : (d.topHost ? utils.getRegistrableBase(d.topHost) : "");
                    if (nextBase && nextBase !== fpState.originBase) {
                        fpState.originBase = nextBase;
                        seedChanged = true;
                    }
                    if (seedChanged) {
                        fpState.seed = computeSeed(fpState.sessionKey, fpState.originBase);
                    }
                    if (!S.fpHardened) {
                        patchTargetWindow(window);
                    }
                }
                if (d.blockPopups === true && !d.paused && (d.shieldLevel === undefined || d.shieldLevel > 0) && !S.popupGuardInstalled) {
                    installPopupGuard(utils);
                }
            } catch (_e) {}
        });

        const shieldActive = !cfg.paused && (cfg.shieldLevel === undefined || cfg.shieldLevel > 0);
        if (cfg.blockPopups === true && shieldActive && !S.popupGuardInstalled) {
            installPopupGuard(utils);
        }
    }

    // Unified CSP-immune Xray installer reusing the exact same modular guards
    let xrayStateRef = null;
    let xrayUtilsRef = null;
    function installViaXray(cfg) {
        try {
            const pageWin = window.wrappedJSObject;
            if (!pageWin || typeof exportFunction !== "function") return;
            const API_KEY = pageWin.Symbol && typeof pageWin.Symbol.for === "function"
                ? pageWin.Symbol.for("uh.page.internal.api")
                : "__uh_page_internal_api";
            let S = pageWin[API_KEY];
            if (S && (S.syncArmed || S.fpHardened)) return;

            const utils = ns.createPageUtils(pageWin, true);
            xrayUtilsRef = utils;
            S = pageWin[API_KEY];
            if (S) {
                try { S.syncArmed = true; } catch (_e) {}
            }
            const isChallenge = typeof ns.isCaptchaFrame === "function" && ns.isCaptchaFrame();

            const resolveTopBase = () => {
                if (cfg && cfg.topOriginBase) return String(cfg.topOriginBase).toLowerCase();
                if (cfg && cfg.topHost) return utils.getRegistrableBase(cfg.topHost);
                try {
                    if (window.top && window.top.location && window.top.location.hostname) {
                        return utils.getRegistrableBase(window.top.location.hostname);
                    }
                } catch (_e) {}
                try {
                    if (document.referrer) {
                        const h = new URL(document.referrer).hostname;
                        if (h) return utils.getRegistrableBase(h);
                    }
                } catch (_e) {}
                return utils.getRegistrableBase(window.location.hostname || "local");
            };

            const originBase = resolveTopBase();
            const sessionKey = cfg.fpSessionSalt || "uh_session";
            xrayStateRef = {
                originBase,
                sessionKey,
                seed: utils.fnv1a(`${sessionKey}|${originBase}`),
                disabled: cfg.paused === true || cfg.antiFingerprint === false
            };

            if (!xrayStateRef.disabled) {
                if (S) {
                    try { S.fpHardened = true; } catch (_e) {}
                }
                if (!isChallenge) {
                    ns.installGraphicsGuard(xrayStateRef, utils, ns.selectWebGlProfile);
                }
                ns.installSensorsGuard(xrayStateRef, utils);
                ns.installSurfaceGuard(xrayStateRef, utils);
                if (!isChallenge) {
                    ns.installAudioAndFontGuard(xrayStateRef, utils);
                    ns.installFontsGuard(xrayStateRef, utils);
                }
                if (typeof ns.installPluginsMediaGuard === "function") ns.installPluginsMediaGuard(xrayStateRef, utils);
                if (typeof ns.installIntlLocaleGuard === "function") ns.installIntlLocaleGuard(xrayStateRef, utils);
                if (typeof ns.installWebRtcGeoGuard === "function") ns.installWebRtcGeoGuard(xrayStateRef, utils);
            }
        } catch (_e) {}
    }

    let bootCfg = {
        shieldLevel: 2,
        paused: false,
        blockPopups: true,
        antiFingerprint: true,
        dnt: false,
        fpSessionSalt: "",
        topHost: "",
        topOriginBase: ""
    };
    try {
        const cached = sessionStorage.getItem("__uh_boot_cfg") || localStorage.getItem("__uh_boot_cfg_v2");
        if (cached) {
            const parsed = JSON.parse(cached);
            if (parsed && typeof parsed === "object") {
                bootCfg = Object.assign(bootCfg, parsed);
            }
        }
    } catch (_e) {}
    try {
        if (root.__uhFpBoot && typeof root.__uhFpBoot === "object") {
            bootCfg = Object.assign(bootCfg, root.__uhFpBoot);
        }
    } catch (_e) {}

    root.__uhFpOnDynamicBoot = (dynCfg) => {
        if (!dynCfg || typeof dynCfg !== "object") return;
        bootCfg = Object.assign(bootCfg, dynCfg);
        if (xrayStateRef && xrayUtilsRef) {
            if (dynCfg.paused === true || dynCfg.antiFingerprint === false) {
                xrayStateRef.disabled = true;
            } else {
                xrayStateRef.disabled = false;
                let changed = false;
                if (dynCfg.fpSessionSalt && dynCfg.fpSessionSalt !== xrayStateRef.sessionKey) {
                    xrayStateRef.sessionKey = dynCfg.fpSessionSalt;
                    changed = true;
                }
                const nextBase = dynCfg.topOriginBase
                    ? String(dynCfg.topOriginBase).toLowerCase()
                    : (dynCfg.topHost ? xrayUtilsRef.getRegistrableBase(dynCfg.topHost) : "");
                if (nextBase && nextBase !== xrayStateRef.originBase) {
                    xrayStateRef.originBase = nextBase;
                    changed = true;
                }
                if (changed) {
                    xrayStateRef.seed = xrayUtilsRef.fnv1a(`${xrayStateRef.sessionKey}|${xrayStateRef.originBase}`);
                }
            }
        }
        try {
            const detail = typeof cloneInto === "function" ? cloneInto(dynCfg, window) : dynCfg;
            document.dispatchEvent(new CustomEvent("UH_FP_LIVE_UPDATE", { detail }));
        } catch (_e) {}
    };

    const shouldInstallFp = !bootCfg.paused && bootCfg.antiFingerprint !== false;
    const shouldInstallPopups = !bootCfg.paused && bootCfg.blockPopups === true && (bootCfg.shieldLevel || 0) > 0;
    if (!shouldInstallFp && !shouldInstallPopups) {
        return;
    }

    let pageGuardArmed = false;
    try {
        const rootEl = document.documentElement || document.head || document;
        if (rootEl &&
            typeof ns.isCaptchaFrame === "function" &&
            typeof ns.createPageUtils === "function" &&
            typeof ns.selectWebGlProfile === "function" &&
            typeof ns.installGraphicsGuard === "function" &&
            typeof ns.installSensorsGuard === "function" &&
            typeof ns.installWorkersGuard === "function" &&
            typeof ns.installSurfaceGuard === "function" &&
            typeof ns.installAudioAndFontGuard === "function" &&
            typeof ns.installFontsGuard === "function" &&
            typeof ns.installPluginsMediaGuard === "function" &&
            typeof ns.installIntlLocaleGuard === "function" &&
            typeof ns.installWebRtcGeoGuard === "function" &&
            typeof ns.installPopupGuard === "function"
        ) {
            const s = document.createElement("script");
            s.textContent = `(${__uhSyncPageGuard.toString()})(` +
                `${JSON.stringify(bootCfg)}, ` +
                `${ns.isCaptchaFrame.toString()}, ` +
                `${ns.createPageUtils.toString()}, ` +
                `${ns.selectWebGlProfile.toString()}, ` +
                `${ns.installGraphicsGuard.toString()}, ` +
                `${ns.installSensorsGuard.toString()}, ` +
                `${ns.installWorkersGuard.toString()}, ` +
                `${ns.installSurfaceGuard.toString()}, ` +
                `${ns.installAudioAndFontGuard.toString()}, ` +
                `${ns.installFontsGuard.toString()}, ` +
                `${ns.installPluginsMediaGuard.toString()}, ` +
                `${ns.installIntlLocaleGuard.toString()}, ` +
                `${ns.installWebRtcGeoGuard.toString()}, ` +
                `${ns.installPopupGuard.toString()}` +
            `);`;
            if (rootEl.firstChild) {
                rootEl.insertBefore(s, rootEl.firstChild);
            } else {
                rootEl.appendChild(s);
            }
            s.remove();

            const pw = window.wrappedJSObject;
            const key = pw && pw.Symbol && typeof pw.Symbol.for === "function"
                ? pw.Symbol.for("uh.page.internal.api")
                : null;
            if (pw && key && pw[key] && pw[key].syncArmed === true) {
                pageGuardArmed = true;
            }
        }
    } catch (_e) {}

    // Strict-CSP documents silently block inline <script>; arm immediately via Xray without duplication
    if (shouldInstallFp && !pageGuardArmed) {
        installViaXray(bootCfg);
    }
})(globalThis);
