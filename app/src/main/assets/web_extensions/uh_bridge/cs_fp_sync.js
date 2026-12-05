// -----------------------------------------------------------------------------
// UH Bridge Content Module 0: Synchronous document_start Guard Orchestrator
// Composes modular anti-fingerprinting & popunder guards into the page world
// before page scripts run, with zero window globals and strict-CSP fallback.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    var ns = root.__uhFpSync || {};

    function __uhSyncPageGuard(
        bootCfg,
        isCaptchaFrame,
        createPageUtils,
        installSensorsGuard,
        installAudioAndFontGuard,
        installPopupGuard
    ) {
        var API_KEY = Symbol.for("uh.page.internal.api");
        var S = window[API_KEY] || (window[API_KEY] = {});
        if (S.syncArmed) return;
        S.syncArmed = true;

        var cfg = bootCfg || {};
        if (isCaptchaFrame()) return;

        var utils = createPageUtils();

        if (cfg.antiFingerprint === true && !cfg.paused && !S.fpHardened) {
            S.fpHardened = true;

            var originBase = utils.getRegistrableBase(window.location.hostname || "local");
            var salt = cfg.fpSessionSalt || "";
            if (!salt) {
                try {
                    salt = sessionStorage.getItem("__uh_fp_rand") || "";
                    if (!salt) {
                        if (typeof crypto !== "undefined" && crypto.getRandomValues) {
                            var buf = new Uint32Array(2);
                            crypto.getRandomValues(buf);
                            salt = buf[0].toString(16) + buf[1].toString(16);
                        } else {
                            salt = String(Math.random()).slice(2) + String(Date.now());
                        }
                        sessionStorage.setItem("__uh_fp_rand", salt);
                    }
                } catch (_e) {
                    salt = String(Math.random()).slice(2) + "_" + Math.floor(performance.timeOrigin || 1);
                }
            }
            var fpSeed = utils.fnv1a(salt + "|" + originBase);
            var deltaSign = function (idx) {
                return (utils.fnv1a(fpSeed + ":s:" + idx) & 1) === 0 ? 1 : -1;
            };

            installSensorsGuard(fpSeed, deltaSign, utils);
            installAudioAndFontGuard(fpSeed, deltaSign, utils);
        }

        var shieldActive = !cfg.paused && (cfg.shieldLevel === undefined || cfg.shieldLevel > 0);
        if (cfg.blockPopups === true && shieldActive && !S.popupGuardInstalled) {
            installPopupGuard(utils);
        }
    }

    var bootCfg = {
        shieldLevel: 0,
        paused: false,
        blockPopups: false,
        antiFingerprint: false,
        strictFingerprint: false,
        dnt: false,
        fpSessionSalt: ""
    };
    try {
        if (root.__uhFpBoot && typeof root.__uhFpBoot === "object") {
            bootCfg = Object.assign(bootCfg, root.__uhFpBoot);
        }
    } catch (_e) {}
    try {
        var cached = sessionStorage.getItem("__uh_boot_cfg") || localStorage.getItem("__uh_boot_cfg_v2");
        if (cached) {
            var parsed = JSON.parse(cached);
            if (parsed && typeof parsed === "object") {
                bootCfg = Object.assign(bootCfg, parsed);
            }
        }
    } catch (_e) {}

    var shouldInstallFp = !bootCfg.paused && bootCfg.antiFingerprint === true;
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
            typeof ns.installSensorsGuard === "function" &&
            typeof ns.installAudioAndFontGuard === "function" &&
            typeof ns.installPopupGuard === "function"
        ) {
            var s = document.createElement("script");
            s.textContent = "(" + __uhSyncPageGuard.toString() + ")(" +
                JSON.stringify(bootCfg) + ", " +
                ns.isCaptchaFrame.toString() + ", " +
                ns.createPageUtils.toString() + ", " +
                ns.installSensorsGuard.toString() + ", " +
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
