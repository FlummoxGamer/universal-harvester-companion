// -----------------------------------------------------------------------------
// UH Bridge FP Module 3C: Unified Surface, Screen/MediaQuery, Storage,
// Permissions, 1ms Timer Coarsening & Intl Locale Alignment
// Must remain self-contained because cs_fp_sync.js injects installSurfaceGuard
// directly into the page world via Function.prototype.toString().
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installSurfaceGuard(fpState, utils) {
        var win = utils.win || window;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;

        // 1) Crowd-blended Android Screen & DPR Lockstep
        var targetDpr = 2;
        var bucketW = 360;
        var bucketH = 800;
        try {
            var computeMetrics = function () {
                if (fpState.strict) {
                    targetDpr = 2;
                    bucketW = 360;
                    bucketH = 800;
                    return;
                }
                var realDpr = Number(win.devicePixelRatio) || 2;
                targetDpr = realDpr >= 2.6 ? 3 : 2;
                var realW = (win.screen && Number(win.screen.width)) || 360;
                var realH = (win.screen && Number(win.screen.height)) || 800;
                var isLandscape = realW > realH;
                var baseShort = targetDpr === 3 ? 412 : 360;
                var baseLong = targetDpr === 3 ? 915 : 800;
                bucketW = isLandscape ? baseLong : baseShort;
                bucketH = isLandscape ? baseShort : baseLong;
            };
            computeMetrics();

            var origDprDesc = Object.getOwnPropertyDescriptor(win, "devicePixelRatio");
            defineProtoGetter(win, "devicePixelRatio", function () {
                if (fpState.disabled && origDprDesc && origDprDesc.get) return origDprDesc.get.call(this);
                return fpState.strict ? 2 : targetDpr;
            });

            var scrProto = (typeof win.Screen !== "undefined" && win.Screen.prototype) || (win.screen && Object.getPrototypeOf(win.screen));
            if (scrProto) {
                var origW = Object.getOwnPropertyDescriptor(scrProto, "width");
                var origH = Object.getOwnPropertyDescriptor(scrProto, "height");
                var origAW = Object.getOwnPropertyDescriptor(scrProto, "availWidth");
                var origAH = Object.getOwnPropertyDescriptor(scrProto, "availHeight");
                var origCD = Object.getOwnPropertyDescriptor(scrProto, "colorDepth");
                var origPD = Object.getOwnPropertyDescriptor(scrProto, "pixelDepth");

                defineProtoGetter(scrProto, "width", function () {
                    if (fpState.disabled && origW && origW.get) return origW.get.call(this);
                    return bucketW;
                });
                defineProtoGetter(scrProto, "height", function () {
                    if (fpState.disabled && origH && origH.get) return origH.get.call(this);
                    return bucketH;
                });
                defineProtoGetter(scrProto, "availWidth", function () {
                    if (fpState.disabled && origAW && origAW.get) return origAW.get.call(this);
                    return bucketW;
                });
                defineProtoGetter(scrProto, "availHeight", function () {
                    if (fpState.disabled && origAH && origAH.get) return origAH.get.call(this);
                    return bucketH;
                });
                defineProtoGetter(scrProto, "colorDepth", function () {
                    if (fpState.disabled && origCD && origCD.get) return origCD.get.call(this);
                    return 24;
                });
                defineProtoGetter(scrProto, "pixelDepth", function () {
                    if (fpState.disabled && origPD && origPD.get) return origPD.get.call(this);
                    return 24;
                });
                defineProtoGetter(scrProto, "availLeft", function () { return 0; });
                defineProtoGetter(scrProto, "availTop", function () { return 0; });
            }

            // Align window outer dimensions with inner viewport to prevent chrome-height fingerprinting
            var origOuterW = Object.getOwnPropertyDescriptor(win, "outerWidth");
            var origOuterH = Object.getOwnPropertyDescriptor(win, "outerHeight");
            defineProtoGetter(win, "outerWidth", function () {
                if (fpState.disabled && origOuterW && origOuterW.get) return origOuterW.get.call(this);
                return win.innerWidth || bucketW;
            });
            defineProtoGetter(win, "outerHeight", function () {
                if (fpState.disabled && origOuterH && origOuterH.get) return origOuterH.get.call(this);
                return win.innerHeight || bucketH;
            });
            defineProtoGetter(win, "screenX", function () { return 0; });
            defineProtoGetter(win, "screenY", function () { return 0; });
            defineProtoGetter(win, "screenLeft", function () { return 0; });
            defineProtoGetter(win, "screenTop", function () { return 0; });
        } catch (_e) {}

        // 2) CSS Media Query Consistency (aligns fingerprinting queries without breaking responsive layout)
        try {
            if (typeof win.matchMedia === "function") {
                var origMatchMedia = win.matchMedia.bind(win);
                win.matchMedia = cloak(function matchMedia(query) {
                    var res = origMatchMedia(query);
                    if (fpState.disabled || !query) return res;
                    var q = String(query).toLowerCase().replace(/\s+/g, " ").trim();
                    var overrideMatch = null;
                    if (q.indexOf("color-gamut") !== -1) {
                        overrideMatch = q.indexOf("srgb") !== -1;
                    } else if (q.indexOf("prefers-reduced-motion") !== -1) {
                        overrideMatch = q.indexOf("no-preference") !== -1;
                    } else if (q.indexOf("forced-colors") !== -1) {
                        overrideMatch = q.indexOf("none") !== -1;
                    } else if (q.indexOf("inverted-colors") !== -1) {
                        overrideMatch = q.indexOf("none") !== -1;
                    } else if (q.indexOf("monochrome") !== -1 && q.indexOf("min-monochrome") === -1) {
                        overrideMatch = q.indexOf("0") !== -1;
                    } else if (q.indexOf("any-pointer") !== -1 || q.indexOf("pointer:") !== -1) {
                        if (q.indexOf("coarse") !== -1) overrideMatch = true;
                        else if (q.indexOf("fine") !== -1) overrideMatch = false;
                    } else if (q.indexOf("any-hover") !== -1 || q.indexOf("hover:") !== -1) {
                        if (q.indexOf("none") !== -1) overrideMatch = true;
                        else if (q.indexOf("hover: hover") !== -1 || q.indexOf("any-hover: hover") !== -1) overrideMatch = false;
                    } else if (q.indexOf("-webkit-min-device-pixel-ratio") !== -1 || q.indexOf("resolution:") !== -1) {
                        var dprNum = q.match(/([\d.]+)\s*(dppx|\))/);
                        if (dprNum) {
                            var val = parseFloat(dprNum[1]);
                            if (!isNaN(val)) overrideMatch = targetDpr >= val;
                        }
                    }
                    if (overrideMatch === null) return res;
                    try {
                        return Object.create(res, {
                            matches: { get: function () { return overrideMatch; }, enumerable: true }
                        });
                    } catch (_e) {
                        return res;
                    }
                }, "matchMedia");
            }
        } catch (_e) {}

        // 3) Storage Quota Normalization (prevents disk capacity & incognito quota probing)
        try {
            if (win.navigator && win.navigator.storage && typeof win.navigator.storage.estimate === "function") {
                var origEstimate = win.navigator.storage.estimate;
                win.navigator.storage.estimate = cloak(function estimate() {
                    if (fpState.disabled) return origEstimate.apply(this, arguments);
                    return Promise.resolve({
                        quota: 10737418240,
                        usage: 0
                    });
                }, "estimate");
            }
        } catch (_e) {}

        // 4) Permissions API Fingerprinting Shield
        try {
            if (win.navigator && win.navigator.permissions && typeof win.navigator.permissions.query === "function") {
                var origPermQuery = win.navigator.permissions.query;
                var sensitivePerms = {
                    notifications: true,
                    geolocation: true,
                    camera: true,
                    microphone: true,
                    midi: true,
                    "clipboard-read": true
                };
                win.navigator.permissions.query = cloak(function query(desc) {
                    if (fpState.disabled || !desc || !sensitivePerms[String(desc.name || "").toLowerCase()]) {
                        return origPermQuery.apply(this, arguments);
                    }
                    return origPermQuery.apply(this, arguments).catch(function () {
                        return {
                            name: String(desc.name || ""),
                            state: "prompt",
                            onchange: null,
                            addEventListener: function () {},
                            removeEventListener: function () {},
                            dispatchEvent: function () { return false; }
                        };
                    });
                }, "query");
            }
        } catch (_e) {}

        // 5) High-Resolution Timer Coarsening (1ms Standard / 2ms Strict)
        try {
            if (win.Performance && win.Performance.prototype && typeof win.Performance.prototype.now === "function") {
                var origNow = win.Performance.prototype.now;
                win.Performance.prototype.now = cloak(function now() {
                    var v = origNow.apply(this, arguments);
                    if (fpState.disabled) return v;
                    var step = fpState.strict ? 2 : 1;
                    return Math.floor(v / step) * step;
                }, "now");
            }
            if (win.Event && win.Event.prototype) {
                var tsDesc = Object.getOwnPropertyDescriptor(win.Event.prototype, "timeStamp");
                if (tsDesc && typeof tsDesc.get === "function") {
                    var origTs = tsDesc.get;
                    defineProtoGetter(win.Event.prototype, "timeStamp", function () {
                        var v = origTs.call(this);
                        if (fpState.disabled || typeof v !== "number") return v;
                        var step = fpState.strict ? 2 : 1;
                        return Math.floor(v / step) * step;
                    });
                }
            }
        } catch (_e) {}

        // 6) Intl Locale & Calendar Alignment (matches navigator.language)
        try {
            if (win.Intl && win.Intl.DateTimeFormat && win.Intl.DateTimeFormat.prototype &&
                typeof win.Intl.DateTimeFormat.prototype.resolvedOptions === "function") {
                var origResolved = win.Intl.DateTimeFormat.prototype.resolvedOptions;
                win.Intl.DateTimeFormat.prototype.resolvedOptions = cloak(function resolvedOptions() {
                    var opts = origResolved.apply(this, arguments);
                    if (fpState.disabled || !opts || typeof opts !== "object") return opts;
                    try {
                        opts.locale = fpState.strict ? "en-US" : (fpState.crowdLang || "en-US");
                        opts.calendar = "gregory";
                        opts.numberingSystem = "latn";
                    } catch (_e) {}
                    return opts;
                }, "resolvedOptions");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSurfaceGuard = installSurfaceGuard;
})(globalThis);
