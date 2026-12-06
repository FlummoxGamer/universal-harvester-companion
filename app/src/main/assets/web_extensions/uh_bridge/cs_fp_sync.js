// -----------------------------------------------------------------------------
// UH Bridge Content Module 0: Synchronous document_start Guard Orchestrator
// Uses per-visit randomized nonces (consistent within a document + same-origin
// iframe tree, rotated across visits) and CSP-immune Xray fallback parity.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    var ns = root.__uhFpSync || {};

    function __uhSyncPageGuard(
        bootCfg,
        isCaptchaFrame,
        createPageUtils,
        installGraphicsGuard,
        installSensorsGuard,
        installSurfaceGuard,
        installAudioAndFontGuard,
        installPopupGuard
    ) {
        var API_KEY = Symbol.for("uh.page.internal.api");
        var S = window[API_KEY] || (window[API_KEY] = {});
        if (S.syncArmed) return;
        S.syncArmed = true;
        S.isVerificationChallengePage = isCaptchaFrame;

        var cfg = bootCfg || {};
        if (isCaptchaFrame()) return;

        var utils = createPageUtils(window);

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
            salt: (cfg.fpSessionSalt || "") + ":" + visitNonce,
            seed: 0,
            strict: cfg.strictFingerprint === true || cfg.fpMode === 2,
            disabled: cfg.paused === true || cfg.antiFingerprint === false || cfg.fpMode === 0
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
                var targetUtils = targetWin === window ? utils : createPageUtils(targetWin);
                installGraphicsGuard(fpState, targetUtils);
                installSensorsGuard(fpState, targetUtils);
                installSurfaceGuard(fpState, targetUtils);
                installAudioAndFontGuard(fpState, targetUtils);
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
                fpState.strict = d.strictFingerprint === true || d.fpMode === 2;
                if (d.paused === true || d.antiFingerprint === false || d.fpMode === 0) {
                    fpState.disabled = true;
                } else {
                    fpState.disabled = false;
                    if (d.fpSessionSalt) {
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

    var bootCfg = {
        shieldLevel: 2,
        paused: false,
        blockPopups: true,
        fpMode: 1,
        antiFingerprint: true,
        strictFingerprint: false,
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
        try {
            var detail = typeof cloneInto === "function" ? cloneInto(dynCfg, window) : dynCfg;
            document.dispatchEvent(new CustomEvent("UH_FP_LIVE_UPDATE", { detail: detail }));
        } catch (_e) {}
        if (typeof root.__uhCspFpUpdate === "function") {
            try { root.__uhCspFpUpdate(dynCfg); } catch (_e) {}
        }
    };

    var shouldInstallFp = !bootCfg.paused && bootCfg.antiFingerprint !== false && bootCfg.fpMode !== 0;
    var shouldInstallPopups = !bootCfg.paused && bootCfg.blockPopups === true && (bootCfg.shieldLevel || 0) > 0;
    if (!shouldInstallFp && !shouldInstallPopups) {
        return;
    }

    if (typeof ns.isCaptchaFrame === "function" && ns.isCaptchaFrame()) {
        return;
    }

    try {
        var rootEl = document.documentElement || document.head || document;
        if (rootEl &&
            typeof ns.isCaptchaFrame === "function" &&
            typeof ns.createPageUtils === "function" &&
            typeof ns.installGraphicsGuard === "function" &&
            typeof ns.installSensorsGuard === "function" &&
            typeof ns.installSurfaceGuard === "function" &&
            typeof ns.installAudioAndFontGuard === "function" &&
            typeof ns.installPopupGuard === "function"
        ) {
            var s = document.createElement("script");
            s.textContent = "(" + __uhSyncPageGuard.toString() + ")(" +
                JSON.stringify(bootCfg) + ", " +
                ns.isCaptchaFrame.toString() + ", " +
                ns.createPageUtils.toString() + ", " +
                ns.installGraphicsGuard.toString() + ", " +
                ns.installSensorsGuard.toString() + ", " +
                ns.installSurfaceGuard.toString() + ", " +
                ns.installAudioAndFontGuard.toString() + ", " +
                ns.installPopupGuard.toString() +
            ");";
            if (rootEl.firstChild) {
                rootEl.insertBefore(s, rootEl.firstChild);
            } else {
                rootEl.appendChild(s);
            }
            s.remove();
        }
    } catch (_e) {}

    if (shouldInstallFp && typeof ns.runStrictCspFallback === "function") {
        ns.runStrictCspFallback(bootCfg, ns.isCaptchaFrame);
    }
})(globalThis);
