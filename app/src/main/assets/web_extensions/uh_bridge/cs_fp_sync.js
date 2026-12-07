// -----------------------------------------------------------------------------
// UH Bridge Content Module 0: Unified Synchronous document_start Guard Host
// Installs all modular anti-fingerprinting guards synchronously in page world,
// with automatic zero-duplication Xray fallback whenever strict CSP blocks inline scripts.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    var ns = root.__uhFpSync || {};

    function __uhSyncPageGuard(
        bootCfg,
        isCaptchaFrame,
        createPageUtils,
        selectWebGlProfile,
        installGraphicsGuard,
        installSensorsGuard,
        installSurfaceGuard,
        installAudioAndFontGuard,
        installFontsGuard,
        installPopupGuard
    ) {
        var API_KEY = Symbol.for("uh.page.internal.api");
        var S = window[API_KEY] || (window[API_KEY] = {});
        if (S.syncArmed) return;
        S.syncArmed = true;
        S.isVerificationChallengePage = isCaptchaFrame;

        var cfg = bootCfg || {};
        if (isCaptchaFrame()) return;

        var utils = createPageUtils(window, false);

        var resolveVisitNonce = function () {
            try {
                if (window.top && window.top !== window) {
                    var topS = window.top[API_KEY];
                    if (topS && topS.visitNonce) return topS.visitNonce;
                }
            } catch (_e) {}
            if (S.visitNonce) return S.visitNonce;
            var nonce = "";
            try {
                if (typeof crypto !== "undefined" && crypto.getRandomValues) {
                    var buf = new Uint32Array(2);
                    crypto.getRandomValues(buf);
                    nonce = buf[0].toString(16) + buf[1].toString(16);
                }
            } catch (_e) {}
            if (!nonce) {
                nonce = String(Math.random()).slice(2) + "_" + Date.now();
            }
            S.visitNonce = nonce;
            return nonce;
        };

        var originBase = utils.getRegistrableBase(window.location.hostname || "local");
        var visitNonce = resolveVisitNonce();
        var fpState = {
            originBase: originBase,
            sessionKey: cfg.fpSessionSalt || "uh_session_default",
            salt: (cfg.fpSessionSalt || "") + ":" + visitNonce,
            seed: 0,
            strict: cfg.paused !== true && cfg.antiFingerprint !== false && cfg.fpMode !== 0,
            disabled: cfg.paused === true || cfg.antiFingerprint === false || cfg.fpMode === 0,
            geoIpSync: cfg.fpGeoIpSync === true,
            geoTz: cfg.fpGeoTz || "",
            geoOffsetMin: typeof cfg.fpGeoOffsetMin === "number" ? cfg.fpGeoOffsetMin : null,
            geoLocale: cfg.fpGeoLocale || ""
        };
        fpState.seed = utils.fnv1a(fpState.salt + "|" + fpState.originBase);
        S.fpState = fpState;

        var patchTargetWindow = function (targetWin) {
            if (!targetWin) return;
            try {
                var targetS = targetWin[API_KEY] || (targetWin[API_KEY] = {});
                if (targetS.fpHardened) return;
                targetS.fpHardened = true;
                targetS.visitNonce = visitNonce;
                var targetUtils = targetWin === window ? utils : createPageUtils(targetWin, false);
                installGraphicsGuard(fpState, targetUtils, selectWebGlProfile);
                installSensorsGuard(fpState, targetUtils);
                installSurfaceGuard(fpState, targetUtils);
                installAudioAndFontGuard(fpState, targetUtils);
                installFontsGuard(fpState, targetUtils);
            } catch (_e) {}
        };

        if (!fpState.disabled && !S.fpHardened) {
            patchTargetWindow(window);

            try {
                var cwDesc = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, "contentWindow");
                if (cwDesc && typeof cwDesc.get === "function") {
                    var origCw = cwDesc.get;
                    utils.defineProtoGetter(HTMLIFrameElement.prototype, "contentWindow", function () {
                        var cw = origCw.call(this);
                        if (cw && !fpState.disabled) {
                            try { patchTargetWindow(cw); } catch (_e) {}
                        }
                        return cw;
                    });
                }
                var cdDesc = Object.getOwnPropertyDescriptor(HTMLIFrameElement.prototype, "contentDocument");
                if (cdDesc && typeof cdDesc.get === "function") {
                    var origCd = cdDesc.get;
                    utils.defineProtoGetter(HTMLIFrameElement.prototype, "contentDocument", function () {
                        var cd = origCd.call(this);
                        if (cd && cd.defaultView && !fpState.disabled) {
                            try { patchTargetWindow(cd.defaultView); } catch (_e) {}
                        }
                        return cd;
                    });
                }
            } catch (_e) {}
        }

        document.addEventListener("UH_FP_LIVE_UPDATE", function (ev) {
            try {
                var d = ev && ev.detail;
                if (!d || typeof d !== "object") return;
                fpState.geoIpSync = d.fpGeoIpSync === true;
                fpState.geoTz = d.fpGeoTz || "";
                fpState.geoOffsetMin = typeof d.fpGeoOffsetMin === "number" ? d.fpGeoOffsetMin : null;
                fpState.geoLocale = d.fpGeoLocale || "";
                if (d.paused === true || d.antiFingerprint === false || d.fpMode === 0) {
                    fpState.disabled = true;
                    fpState.strict = false;
                } else {
                    fpState.disabled = false;
                    fpState.strict = true;
                    if (d.fpSessionSalt) {
                        fpState.sessionKey = d.fpSessionSalt;
                        var nextSalt = d.fpSessionSalt + ":" + visitNonce;
                        if (nextSalt !== fpState.salt) {
                            fpState.salt = nextSalt;
                            fpState.seed = utils.fnv1a(fpState.salt + "|" + fpState.originBase);
                        }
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

        var shieldActive = !cfg.paused && (cfg.shieldLevel === undefined || cfg.shieldLevel > 0);
        if (cfg.blockPopups === true && shieldActive && !S.popupGuardInstalled) {
            installPopupGuard(utils);
        }
    }

    // Unified CSP-immune Xray installer reusing the exact same modular guards
    var xrayStateRef = null;
    var xrayFnv1a = null;
    function installViaXray(cfg) {
        try {
            var pageWin = window.wrappedJSObject;
            if (!pageWin || typeof exportFunction !== "function") return;
            var API_KEY = pageWin.Symbol && typeof pageWin.Symbol.for === "function"
                ? pageWin.Symbol.for("uh.page.internal.api")
                : "__uh_page_internal_api";
            var S = pageWin[API_KEY];
            if (S && (S.syncArmed || S.fpHardened)) return;

            var utils = ns.createPageUtils(pageWin, true);
            xrayFnv1a = utils.fnv1a;
            S = pageWin[API_KEY];
            if (S) {
                try { S.syncArmed = true; } catch (_e) {}
            }
            if (typeof ns.isCaptchaFrame === "function" && ns.isCaptchaFrame()) return;

            var visitNonce = "";
            try {
                if (window.top && window.top !== window && window.top.wrappedJSObject) {
                    var topS = window.top.wrappedJSObject[API_KEY];
                    if (topS && topS.visitNonce) visitNonce = String(topS.visitNonce);
                }
            } catch (_e) {}
            if (!visitNonce) {
                try {
                    var buf = new Uint32Array(2);
                    crypto.getRandomValues(buf);
                    visitNonce = buf[0].toString(16) + buf[1].toString(16);
                } catch (_e) {
                    visitNonce = String(Math.random()).slice(2) + "_" + Date.now();
                }
            }
            if (S) {
                try { S.visitNonce = visitNonce; } catch (_e) {}
            }

            var originBase = utils.getRegistrableBase(window.location.hostname || "local");
            xrayStateRef = {
                originBase: originBase,
                sessionKey: cfg.fpSessionSalt || "uh_session_default",
                visitNonce: visitNonce,
                salt: (cfg.fpSessionSalt || "") + ":" + visitNonce,
                seed: 0,
                strict: cfg.paused !== true && cfg.antiFingerprint !== false && cfg.fpMode !== 0,
                disabled: cfg.paused === true || cfg.antiFingerprint === false || cfg.fpMode === 0,
                geoIpSync: cfg.fpGeoIpSync === true,
                geoTz: cfg.fpGeoTz || "",
                geoOffsetMin: typeof cfg.fpGeoOffsetMin === "number" ? cfg.fpGeoOffsetMin : null,
                geoLocale: cfg.fpGeoLocale || ""
            };
            xrayStateRef.seed = utils.fnv1a(xrayStateRef.salt + "|" + originBase);

            if (!xrayStateRef.disabled) {
                if (S) {
                    try { S.fpHardened = true; } catch (_e) {}
                }
                ns.installGraphicsGuard(xrayStateRef, utils, ns.selectWebGlProfile);
                ns.installSensorsGuard(xrayStateRef, utils);
                ns.installSurfaceGuard(xrayStateRef, utils);
                ns.installAudioAndFontGuard(xrayStateRef, utils);
                ns.installFontsGuard(xrayStateRef, utils);
            }
        } catch (_e) {}
    }

    var bootCfg = {
        shieldLevel: 2,
        paused: false,
        blockPopups: true,
        fpMode: 2,
        antiFingerprint: true,
        strictFingerprint: true,
        fpGeoIpSync: false,
        fpGeoTz: "",
        fpGeoOffsetMin: null,
        fpGeoLocale: "",
        dnt: false,
        fpSessionSalt: ""
    };
    try {
        var cached = sessionStorage.getItem("__uh_boot_cfg") || localStorage.getItem("__uh_boot_cfg_v2");
        if (cached) {
            var parsed = JSON.parse(cached);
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

    root.__uhFpOnDynamicBoot = function (dynCfg) {
        if (!dynCfg || typeof dynCfg !== "object") return;
        bootCfg = Object.assign(bootCfg, dynCfg);
        if (xrayStateRef) {
            xrayStateRef.geoIpSync = dynCfg.fpGeoIpSync === true;
            xrayStateRef.geoTz = dynCfg.fpGeoTz || "";
            xrayStateRef.geoOffsetMin = typeof dynCfg.fpGeoOffsetMin === "number" ? dynCfg.fpGeoOffsetMin : null;
            xrayStateRef.geoLocale = dynCfg.fpGeoLocale || "";
            if (dynCfg.paused === true || dynCfg.antiFingerprint === false || dynCfg.fpMode === 0) {
                xrayStateRef.disabled = true;
                xrayStateRef.strict = false;
            } else {
                xrayStateRef.disabled = false;
                xrayStateRef.strict = true;
                if (dynCfg.fpSessionSalt && xrayFnv1a) {
                    xrayStateRef.sessionKey = dynCfg.fpSessionSalt;
                    var nextSalt = dynCfg.fpSessionSalt + ":" + xrayStateRef.visitNonce;
                    if (nextSalt !== xrayStateRef.salt) {
                        xrayStateRef.salt = nextSalt;
                        xrayStateRef.seed = xrayFnv1a(nextSalt + "|" + xrayStateRef.originBase);
                    }
                }
            }
        }
        try {
            var detail = typeof cloneInto === "function" ? cloneInto(dynCfg, window) : dynCfg;
            document.dispatchEvent(new CustomEvent("UH_FP_LIVE_UPDATE", { detail: detail }));
        } catch (_e) {}
    };

    var shouldInstallFp = !bootCfg.paused && bootCfg.antiFingerprint !== false && bootCfg.fpMode !== 0;
    var shouldInstallPopups = !bootCfg.paused && bootCfg.blockPopups === true && (bootCfg.shieldLevel || 0) > 0;
    if (!shouldInstallFp && !shouldInstallPopups) {
        return;
    }

    if (typeof ns.isCaptchaFrame === "function" && ns.isCaptchaFrame()) {
        return;
    }

    var pageGuardArmed = false;
    try {
        var rootEl = document.documentElement || document.head || document;
        if (rootEl &&
            typeof ns.isCaptchaFrame === "function" &&
            typeof ns.createPageUtils === "function" &&
            typeof ns.selectWebGlProfile === "function" &&
            typeof ns.installGraphicsGuard === "function" &&
            typeof ns.installSensorsGuard === "function" &&
            typeof ns.installSurfaceGuard === "function" &&
            typeof ns.installAudioAndFontGuard === "function" &&
            typeof ns.installFontsGuard === "function" &&
            typeof ns.installPopupGuard === "function"
        ) {
            var s = document.createElement("script");
            s.textContent = "(" + __uhSyncPageGuard.toString() + ")(" +
                JSON.stringify(bootCfg) + ", " +
                ns.isCaptchaFrame.toString() + ", " +
                ns.createPageUtils.toString() + ", " +
                ns.selectWebGlProfile.toString() + ", " +
                ns.installGraphicsGuard.toString() + ", " +
                ns.installSensorsGuard.toString() + ", " +
                ns.installSurfaceGuard.toString() + ", " +
                ns.installAudioAndFontGuard.toString() + ", " +
                ns.installFontsGuard.toString() + ", " +
                ns.installPopupGuard.toString() +
            ");";
            if (rootEl.firstChild) {
                rootEl.insertBefore(s, rootEl.firstChild);
            } else {
                rootEl.appendChild(s);
            }
            s.remove();

            var pw = window.wrappedJSObject;
            var key = pw && pw.Symbol && typeof pw.Symbol.for === "function"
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
