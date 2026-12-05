// -----------------------------------------------------------------------------
// UH Bridge Content Module 0: Synchronous document_start Guard Orchestrator
// Composes modular anti-fingerprinting & popunder guards into the page world,
// with unified captcha exemption and strict-CSP Xray fallback.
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
        if (window.__uhSyncArmed) return;
        window.__uhSyncArmed = true;

        var cfg = bootCfg || {};
        if (isCaptchaFrame()) return;

        var utils = createPageUtils();

        if (cfg.antiFingerprint !== false && !cfg.paused) {
            window.__uhFpHardened = true;
            window.__uhStrictFpInstalled = true;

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

        var shieldActive = !cfg.paused && (cfg.compat === true || cfg.shieldLevel === undefined || cfg.shieldLevel > 0);
        if (cfg.blockPopups !== false && shieldActive) {
            installPopupGuard(utils);
        }
    }

    // Build synchronous boot config from verified sessionStorage/localStorage snapshot.
    // Defaults safely to PASSIVE (off) so first visits with Privacy Guard disabled never
    // inject synchronous anti-fingerprint or popup-guard scripts into page world.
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
        var cached = sessionStorage.getItem("__uh_boot_cfg") || localStorage.getItem("__uh_boot_cfg_v2");
        if (cached) {
            var parsed = JSON.parse(cached);
            if (parsed && typeof parsed === "object") {
                bootCfg = Object.assign(bootCfg, parsed);
            }
        }
    } catch (_e) {}

    // Hard early bailout: zero injections when site is paused or protections are OFF
    var shouldInstallFp = !bootCfg.paused && bootCfg.antiFingerprint === true;
    var shouldInstallPopups = !bootCfg.paused && bootCfg.blockPopups === true && (bootCfg.compat === true || (bootCfg.shieldLevel || 0) > 0);
    if (!shouldInstallFp && !shouldInstallPopups) {
        return;
    }

    // Early outer bailout: never inject even a <script> node or flag into captcha frames
    if (typeof ns.isCaptchaFrame === "function" && ns.isCaptchaFrame()) {
        return;
    }

    // 1) Primary path: synchronous inline <script> injection BEFORE any page script runs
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

    // 2) Strict-CSP Fallback: synchronous wrappedJSObject injection when inline script was blocked
    if (shouldInstallFp && typeof ns.runStrictCspFallback === "function") {
        ns.runStrictCspFallback(bootCfg, ns.isCaptchaFrame);
    }
})(globalThis);
