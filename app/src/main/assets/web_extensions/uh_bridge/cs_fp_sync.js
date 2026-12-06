// -----------------------------------------------------------------------------
// UH Bridge Content Module 0: Synchronous document_start Guard Orchestrator
// Eliminates static-vs-dynamic boot races by arming farbling synchronously at
// document_start with live seed updates, iframe hooking, and strict-CSP fallback.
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

        var resolveInitialSalt = function (rawSalt) {
            if (rawSalt) return rawSalt;
            try {
                var saved = sessionStorage.getItem("__uh_fp_rand") || "";
                if (!saved) {
                    if (typeof crypto !== "undefined" && crypto.getRandomValues) {
                        var buf = new Uint32Array(2);
                        crypto.getRandomValues(buf);
                        saved = buf[0].toString(16) + buf[1].toString(16);
                    } else {
                        saved = String(Math.random()).slice(2) + String(Date.now());
                    }
                    sessionStorage.setItem("__uh_fp_rand", saved);
                }
                return saved;
            } catch (_e) {
                return String(Math.random()).slice(2) + "_" + Math.floor(performance.timeOrigin || 1);
            }
        };

        var originBase = utils.getRegistrableBase(window.location.hostname || "local");
        var fpState = {
            originBase: originBase,
            salt: resolveInitialSalt(cfg.fpSessionSalt || ""),
            seed: 0,
            disabled: cfg.paused === true || cfg.antiFingerprint === false
        };
        fpState.seed = utils.fnv1a(fpState.salt + "|" + fpState.originBase);
        S.fpState = fpState;

        var patchTargetWindow = function (targetWin) {
            if (!targetWin) return;
            try {
                var targetS = targetWin[API_KEY] || (targetWin[API_KEY] = {});
                if (targetS.fpHardened) return;
                targetS.fpHardened = true;
                var targetUtils = targetWin === window ? utils : createPageUtils(targetWin);
                installGraphicsGuard(fpState, targetUtils);
                installSensorsGuard(fpState, targetUtils);
                installSurfaceGuard(fpState, targetUtils);
                installAudioAndFontGuard(fpState, targetUtils);
            } catch (_e) {}
        };

        if (!fpState.disabled && !S.fpHardened) {
            patchTargetWindow(window);

            // Hook HTMLIFrameElement contentWindow/contentDocument so about:blank / same-origin
            // iframes never leak pristine unfarbled APIs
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

        // Accept synchronous dynamic boot update (real fpSessionSalt or paused/disabled flag)
        document.addEventListener("UH_FP_LIVE_UPDATE", function (ev) {
            try {
                var d = ev && ev.detail;
                if (!d || typeof d !== "object") return;
                if (d.paused === true || d.antiFingerprint === false) {
                    fpState.disabled = true;
                } else {
                    fpState.disabled = false;
                    if (d.fpSessionSalt && d.fpSessionSalt !== fpState.salt) {
                        fpState.salt = d.fpSessionSalt;
                        fpState.seed = utils.fnv1a(fpState.salt + "|" + fpState.originBase);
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

    // Default active on cold boot so first visit & cross-origin test iframes are protected immediately;
    // dynamic boot or cached site config immediately disables if paused or user turned off Anti-FP.
    var bootCfg = {
        shieldLevel: 2,
        paused: false,
        blockPopups: true,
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

    // Callback invoked immediately if dynamic contentScripts.register fires right after static script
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

    var shouldInstallFp = !bootCfg.paused && bootCfg.antiFingerprint !== false;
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
